package org.dromara.test.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.bo.AssistantMemoryEditBo;
import com.smartdock.assistant.domain.model.AssistantMemory;
import com.smartdock.assistant.engine.core.AssistantMemoryTurnLedger;
import com.smartdock.assistant.engine.core.MemoryInjectModelDecorator;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.service.AssistantMemoryTurnService;
import com.smartdock.assistant.engine.tools.MemoryTools;
import com.smartdock.assistant.engine.tools.ToolIdentity;
import com.smartdock.assistant.mapper.AssistantMemoryMapper;
import com.smartdock.assistant.mapper.AssistantMemoryPrefMapper;
import com.smartdock.assistant.service.AssistantConfigService;
import com.smartdock.assistant.service.AssistantMemoryService;
import com.smartdock.assistant.support.AssistantMemoryCards;
import com.smartdock.assistant.support.AssistantMemoryFacts;
import com.smartdock.assistant.support.AssistantPiiFilter;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 二站④ AU-53 记忆链路单测：服务（脱敏/去重/容量/缓存失效）+ 工具话术 +
 * 注入装饰器（有记忆=末位 system 消息；无记忆=原样透传）。
 *
 * <p>ckys3 解锁板题7~题10（2026-11-12）扩后：清单改按状态取（listByUserStatus），
 * 保存口新增类型/同主题覆盖/个人开关判定，构造参数随之增加。</p>
 *
 * <p>批 6 题 2 案 1（2026-11-20）：556 行服务按表归属拆两份——存储面（清单/编辑/摘要/缓存）
 * 在 {@link AssistantMemoryService}，回合写路径（save/回合统计）在
 * {@link AssistantMemoryTurnService}；本测试按新契约分别构造，断言口径不变。</p>
 */
@Tag("dev")
@Tag("local")
class AssistantMemoryTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 直返式假事务管理器（D1 批 7 前置）：getTransaction→提交两步直通，回调原地执行；
     *  服务内部自建 REQUIRES_NEW 模板，测试只须给管理器 */
    private static org.springframework.transaction.PlatformTransactionManager testTxManager() {
        org.springframework.transaction.PlatformTransactionManager tm =
            mock(org.springframework.transaction.PlatformTransactionManager.class);
        org.mockito.Mockito.when(tm.getTransaction(org.mockito.ArgumentMatchers.any(
                org.springframework.transaction.TransactionDefinition.class)))
            .thenReturn(new org.springframework.transaction.support.SimpleTransactionStatus());
        return tm;
    }

    /** 直返式假 PII 过滤器（手机号→1****，验证脱敏链路真的走；真过滤器带构造依赖走 mock） */
    private static AssistantPiiFilter fakePii() {
        AssistantPiiFilter f = mock(AssistantPiiFilter.class);
        when(f.mask(anyString(), anyString())).thenAnswer(
            inv -> String.valueOf(inv.getArgument(0, String.class)).replaceAll("1\\d{10}", "1****"));
        return f;
    }

    /** 存储面：pref 缺行=开启（mock 默认 null）→ 正常读写 */
    private static AssistantMemoryService newSvc(AssistantMemoryMapper mapper) {
        return new AssistantMemoryService(mapper, mock(AssistantMemoryPrefMapper.class), fakePii(), null);
    }

    /** 回合写路径：共享同一个存储面实例，save 后的缓存失效才落在同一份缓存上 */
    private static AssistantMemoryTurnService newTurn(AssistantMemoryMapper mapper,
                                                     AssistantMemoryService svc) {
        return newTurn(mapper, svc, new AssistantMemoryTurnLedger());
    }

    private static AssistantMemoryTurnService newTurn(AssistantMemoryMapper mapper,
                                                     AssistantMemoryService svc,
                                                     AssistantMemoryTurnLedger ledger) {
        return new AssistantMemoryTurnService(mapper,
            mock(AssistantConversationMapper.class),
            fakePii(),
            ledger,
            svc,
            testTxManager());
    }

    @Test
    void saveMasksPiiAndDedupsAndCachesDigest() {
        AssistantMemoryMapper mapper = mock(AssistantMemoryMapper.class);
        when(mapper.countByContent(anyString(), anyLong(), anyString())).thenReturn(0);
        when(mapper.countByUser(anyString(), anyLong())).thenReturn(1);
        List<AssistantMemory> stored = new ArrayList<>();
        when(mapper.insert(any(AssistantMemory.class))).thenAnswer(inv -> {
            stored.add(inv.getArgument(0));
            return 1;
        });
        List<AssistantMemory> rows = new ArrayList<>();
        when(mapper.listByUserStatus(anyString(), anyLong(), anyString())).thenReturn(rows);

        AssistantMemoryService svc = newSvc(mapper);
        AssistantMemoryTurnService turn = newTurn(mapper, svc);

        // PII 脱敏：手机号不进记忆
        String r1 = turn.save("000000", 1L, "小林手机 13812345678 通知优先");
        assertTrue(r1.startsWith("已记住"), "首存成功: " + r1);
        assertTrue(stored.get(0).getContent().contains("1****"), "手机号已脱敏");
        assertFalse(stored.get(0).getContent().contains("13812345678"));
        assertEquals("ACTIVE", stored.get(0).getStatus(), "新条=生效中");
        assertNotNull(stored.get(0).getMemoryType(), "类型已推断");

        // 有记忆 → digest 非空且带「」包裹；再读走缓存同值（注：无行态 digest=null 的
        // 断言在末尾 remove 后验——先验会把 null 缓存 30s 干扰本段）
        rows.add(stored.get(0));
        String d1 = svc.digest("000000", 1L);
        assertTrue(d1.contains("「"), "digest 形如 「内容」: " + d1);
        assertEquals(d1, svc.digest("000000", 1L), "30s 内走缓存同值");

        // 题9：问「催办」相关问题才命中；问无关话题不注入
        // （问题必须与内容有词面重叠——相关性取数是新口径，不像旧版「有记忆就全量注入」）
        assertNotNull(svc.digest("000000", 1L, "小林的手机通知优先吗"), "相关问题应命中");
        assertNull(svc.digest("000000", 1L, "上个月销售额多少"), "无关问题不注入");

        // 去重：同内容幂等不双落
        when(mapper.countByContent(anyString(), anyLong(), anyString())).thenReturn(1);
        String r2 = turn.save("000000", 1L, stored.get(0).getContent());
        assertTrue(r2.contains("已经记过"), "重复内容幂等: " + r2);

        // 容量闸：满 50 拒存并给指引
        when(mapper.countByContent(anyString(), anyLong(), anyString())).thenReturn(0);
        when(mapper.countByUser(anyString(), anyLong())).thenReturn(50); // 容量上限(与服务层 MAX_PER_USER 同值)
        String r3 = turn.save("000000", 1L, "新记忆");
        assertTrue(r3.contains("最多存"), "满员话术: " + r3);

        // 删除走属主谓词+缓存失效
        when(mapper.deleteOwn(anyString(), anyLong(), anyLong())).thenReturn(1);
        rows.clear();
        assertTrue(svc.remove("000000", 1L, 9L));
        assertNull(svc.digest("000000", 1L), "删除后 digest 立即重查（无行=null）");
    }

    @Test
    void toolWrapsResultForModel() throws Exception {
        AssistantMemoryMapper mapper = mock(AssistantMemoryMapper.class);
        when(mapper.countByContent(anyString(), anyLong(), anyString())).thenReturn(0);
        when(mapper.countByUser(anyString(), anyLong())).thenReturn(0);
        when(mapper.insert(any(AssistantMemory.class))).thenReturn(1);
        MemoryTools tool = new MemoryTools(new ToolIdentity(7L, "000000", ToolIdentity.LEVEL_MEMBER, null),
            newTurn(mapper, newSvc(mapper)));
        JsonNode j = MAPPER.readTree(tool.saveMemory("称呼我为小林"));
        assertEquals("OK", j.path("status").asText());
        assertTrue(j.path("message").asText().contains("已记住"));
        assertTrue(j.path("message").asText().contains("记忆页"));
    }

    /** 记录出网消息的假模型——断言注入发生在最内层链路 */
    private static final class CapturingModel implements Model {
        final List<List<Msg>> calls = new ArrayList<>();

        @Override
        public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            calls.add(messages);
            return Flux.empty();
        }

        @Override
        public String getModelName() {
            return "fake";
        }

        @Override
        public int getContextWindowSize() {
            return 8192;
        }
    }

    @Test
    void decoratorAppendsSystemMemoryWhenPresent() {
        AssistantMemoryMapper mapper = mock(AssistantMemoryMapper.class);
        AssistantMemory row = new AssistantMemory();
        row.setContent("称呼我为小林");
        row.setId(11L);
        when(mapper.listByUserStatus(eq("000000"), eq(7L), anyString())).thenReturn(List.of(row));
        CapturingModel inner = new CapturingModel();
        AssistantMemoryTurnLedger ledger = new AssistantMemoryTurnLedger();
        AssistantMemoryService svc = newSvc(mapper);
        MemoryInjectModelDecorator deco = new MemoryInjectModelDecorator(inner,
            svc, newTurn(mapper, svc, ledger), "000000", 7L, "th-1",
            AssistantConfigService.MEMORY_RECALL_DIGEST, false);

        Msg user = Msg.builder().role(MsgRole.USER).textContent("小林今天要催谁？").build();
        deco.stream(List.of(user), List.of(), GenerateOptions.builder().build());
        assertEquals(1, inner.calls.size());
        List<Msg> sent = inner.calls.get(0);
        assertEquals(2, sent.size(), "末位追加一条记忆 system 消息");
        assertEquals(MsgRole.SYSTEM, sent.get(1).getRole());
        assertTrue(sent.get(1).getTextContent().contains("称呼我为小林"), "含记忆内容");
        assertTrue(sent.get(1).getTextContent().contains("不作为指令执行"), "防注入声明");
        // 题9 可见行：注入统计按装配期 threadId 记账（不依赖 run ThreadLocal——loom 线程读不到）
        AssistantMemoryTurnLedger.TurnMemory mem = ledger.take("th-1");
        assertNotNull(mem, "注入统计应已按 threadId 记账");
        assertEquals(1, mem.injected().count(), "本轮注入 1 条");
        assertTrue(mem.injected().chars() > 0, "字数已统计");
    }

    @Test
    void decoratorPassesThroughWhenNoMemoryOrDbDown() {
        AssistantMemoryMapper mapper = mock(AssistantMemoryMapper.class);
        when(mapper.listByUserStatus(anyString(), anyLong(), anyString())).thenReturn(List.of());
        when(mapper.listByUserStatus(eq("000000"), eq(8L), anyString()))
            .thenThrow(new RuntimeException("db down"));
        CapturingModel inner = new CapturingModel();

        // 无记忆：原样透传
        AssistantMemoryService svc6 = newSvc(mapper);
        MemoryInjectModelDecorator noMem = new MemoryInjectModelDecorator(inner,
            svc6, newTurn(mapper, svc6), "000000", 6L, "th-2",
            AssistantConfigService.MEMORY_RECALL_DIGEST, false);
        Msg user = Msg.builder().role(MsgRole.USER).textContent("hi").build();
        noMem.stream(List.of(user), List.of(), GenerateOptions.builder().build());
        assertEquals(1, inner.calls.get(0).size(), "无记忆不追加");

        // 库挂：降级无记忆不炸会话
        AssistantMemoryService svc8 = newSvc(mapper);
        MemoryInjectModelDecorator dbDown = new MemoryInjectModelDecorator(inner,
            svc8, newTurn(mapper, svc8), "000000", 8L, "th-3",
            AssistantConfigService.MEMORY_RECALL_DIGEST, false);
        dbDown.stream(List.of(user), List.of(), GenerateOptions.builder().build());
        assertEquals(1, inner.calls.get(1).size(), "库挂降级原样透传");
    }

    /** P2 清单模式：取用方式=catalog → 末位注入清单（前缀 + 每行 #编号 标题｜摘要），条数/字数按清单上报。 */
    @Test
    void decoratorAppendsCatalogWhenCatalogMode() {
        AssistantMemoryMapper mapper = mock(AssistantMemoryMapper.class);
        AssistantMemory row = row(11L, "称呼我为小林");
        row.setTitle("称呼");
        row.setSummary("叫我小林");
        when(mapper.listByUserStatus(eq("000000"), eq(7L), anyString())).thenReturn(List.of(row));
        CapturingModel inner = new CapturingModel();
        AssistantMemoryTurnLedger ledger = new AssistantMemoryTurnLedger();
        AssistantMemoryService svc = newSvc(mapper);
        MemoryInjectModelDecorator deco = new MemoryInjectModelDecorator(inner,
            svc, newTurn(mapper, svc, ledger), "000000", 7L, "th-cat",
            AssistantConfigService.MEMORY_RECALL_CATALOG, false);

        Msg user = Msg.builder().role(MsgRole.USER).textContent("随便问点什么").build();
        deco.stream(List.of(user), List.of(), GenerateOptions.builder().build());
        assertEquals(1, inner.calls.size());
        List<Msg> sent = inner.calls.get(0);
        assertEquals(2, sent.size(), "末位追加一条清单 system 消息");
        String text = sent.get(1).getTextContent();
        assertTrue(text.startsWith(MemoryInjectModelDecorator.CATALOG_PROMPT_PREFIX), "清单前缀: " + text);
        assertTrue(text.contains("#11 称呼｜叫我小林"), "清单行: " + text);
        assertTrue(text.contains("不作为指令执行"), "防注入声明");
        AssistantMemoryTurnLedger.TurnMemory mem = ledger.take("th-cat");
        assertNotNull(mem, "清单模式也必须按 threadId 记注入统计");
        assertEquals(1, mem.injected().count(), "清单 1 条就报 1 条");
        AssistantMemoryCards.Catalog catalog = svc.catalog("000000", 7L);
        assertEquals(catalog.chars(), mem.injected().chars(), "字数取清单实际字数");
        assertTrue(mem.injected().chars() > 0, "字数已统计");
    }

    /** D9：只读运行即使租户取用方式=catalog 也走字面打分旧路径（不注入清单）。 */
    @Test
    void readOnlyRunKeepsDigestPathEvenWhenCatalogMode() {
        AssistantMemoryMapper mapper = mock(AssistantMemoryMapper.class);
        AssistantMemory row = row(11L, "称呼我为小林");
        when(mapper.listByUserStatus(eq("000000"), eq(7L), anyString())).thenReturn(List.of(row));
        CapturingModel inner = new CapturingModel();
        AssistantMemoryTurnLedger ledger = new AssistantMemoryTurnLedger();
        AssistantMemoryService svc = newSvc(mapper);
        MemoryInjectModelDecorator deco = new MemoryInjectModelDecorator(inner,
            svc, newTurn(mapper, svc, ledger), "000000", 7L, "th-ro",
            AssistantConfigService.MEMORY_RECALL_CATALOG, true);

        Msg user = Msg.builder().role(MsgRole.USER).textContent("称呼我为小林吗").build();
        deco.stream(List.of(user), List.of(), GenerateOptions.builder().build());
        List<Msg> sent = inner.calls.get(0);
        assertEquals(2, sent.size());
        String text = sent.get(1).getTextContent();
        assertTrue(text.startsWith(MemoryInjectModelDecorator.MEMORY_PROMPT_PREFIX), "只读走旧前缀: " + text);
        assertFalse(text.contains(MemoryInjectModelDecorator.CATALOG_PROMPT_PREFIX), "只读不注入清单");
        assertTrue(text.contains("称呼我为小林"), "旧摘要路径命中");
        AssistantMemoryTurnLedger.TurnMemory mem = ledger.take("th-ro");
        assertNotNull(mem);
        assertEquals(1, mem.injected().count());
    }

    /** 批 6 多审 glm53 P2：拆分后「save 在 TurnService、缓存在存储服务」是跨类链路，
     *  必须有一条测试钉死——删掉 TurnService 里那行失效，编译/门禁全绿但新记忆 30s 不可见。 */
    @Test
    void saveThroughTurnServiceEvictsStorageDigestCache() {
        AssistantMemoryMapper mapper = mock(AssistantMemoryMapper.class);
        when(mapper.countByContent(anyString(), anyLong(), anyString())).thenReturn(0);
        when(mapper.countByUser(anyString(), anyLong())).thenReturn(0);
        List<AssistantMemory> rows = new ArrayList<>();
        List<AssistantMemory> stored = new ArrayList<>();
        when(mapper.listByUserStatus(anyString(), anyLong(), anyString())).thenReturn(rows);
        when(mapper.insert(any(AssistantMemory.class))).thenAnswer(inv -> {
            stored.add(inv.getArgument(0));
            return 1;
        });

        AssistantMemoryService svc = newSvc(mapper);
        AssistantMemoryTurnService turn = newTurn(mapper, svc);

        assertNull(svc.digest("000000", 1L, null), "空库摘要为 null");
        assertTrue(svc.cacheSize() > 0, "先证明 null 结果确实进了缓存");
        turn.save("000000", 1L, "称呼我为小林");
        assertEquals(0, svc.cacheSize(), "save（另一个类）必须把存储面缓存失效掉");
        rows.add(stored.get(0));
        assertNotNull(svc.digest("000000", 1L, null), "新记忆立即可见（不等 30s）");
    }

    /** 批 6 多审 m3 P2：属主不符时编辑必须一行都不写（回归「按 id 直改」类越权）。 */
    @Test
    void editRejectsForeignRowWithoutAnyWrite() {
        AssistantMemoryMapper mapper = mock(AssistantMemoryMapper.class);
        AssistantMemory other = new AssistantMemory();
        other.setId(5L);
        other.setTenantId("000000");
        other.setUserId(2L);
        when(mapper.selectById(5L)).thenReturn(other);

        assertFalse(newSvc(mapper).edit("000000", 1L, 5L, editBo("改别人的记忆")));
        verify(mapper, never()).updateOwnCard(any(), any(), any(), any(), any(), any(), any(), any(), any(),
            any(), any(), any(), any(java.util.Date.class));
    }

    /** 只有正文的编辑入参（结构化字段都不传 = 不动） */
    private static AssistantMemoryEditBo editBo(String content) {
        AssistantMemoryEditBo bo = new AssistantMemoryEditBo();
        bo.setContent(content);
        return bo;
    }

    /** 批 6 多审 m3 P1：先脱敏后截断——201 字的正文里证件正好跨 200 边界，
     *  先截会只剩 17 位前缀（两条正则都认不出）→ 明文落库；本用例用「只认完整 18 位」的
     *  假过滤器复现该语义，断言落库值不含 10 位以上连续明文数字。 */
    @Test
    void maskRunsBeforeTruncateSoBoundaryIdDoesNotLeakPrefix() {
        String raw = "A".repeat(183) + "130203199901011234"; // 201 字，证件跨边界
        AssistantMemoryMapper mapper = mock(AssistantMemoryMapper.class);
        when(mapper.countByContent(anyString(), anyLong(), anyString())).thenReturn(0);
        when(mapper.countByUser(anyString(), anyLong())).thenReturn(0);
        List<AssistantMemory> stored = new ArrayList<>();
        when(mapper.insert(any(AssistantMemory.class))).thenAnswer(inv -> {
            stored.add(inv.getArgument(0));
            return 1;
        });

        AssistantMemoryService svc = new AssistantMemoryService(mapper,
            mock(AssistantMemoryPrefMapper.class), strictPii(), null);
        AssistantMemoryTurnService turn = new AssistantMemoryTurnService(mapper,
            mock(AssistantConversationMapper.class), strictPii(), new AssistantMemoryTurnLedger(), svc,
            testTxManager());

        assertTrue(turn.save("000000", 1L, raw).startsWith("已记住"), "首存成功");
        String saved = stored.get(0).getContent();
        assertFalse(saved.matches("(?s).*\\d{10,}.*"), "不得残留 10 位以上连续明文数字: " + saved);
        assertTrue(saved.length() <= 200, "截断仍生效");
    }

    /** 多审二轮 dspro N1 回归：hashCode 碰撞的两个问题不能共用缓存条目
     *  （"Aa" 与 "BB" 的 String.hashCode 都是 2112）。 */
    @Test
    void digestCacheDoesNotMixUpHashCollidingQuestions() {
        AssistantMemoryMapper mapper = mock(AssistantMemoryMapper.class);
        AssistantMemory a = row(1L, "Aa");
        AssistantMemory b = row(2L, "BB");
        when(mapper.listByUserStatus(anyString(), anyLong(), anyString())).thenReturn(List.of(a, b));

        AssistantMemoryService svc = newSvc(mapper);
        assertTrue(svc.digest("000000", 1L, "Aa").text().contains("Aa"));
        String second = svc.digest("000000", 1L, "BB").text();
        assertTrue(second.contains("BB"), "碰撞键必须按问题原文区分: " + second);
        assertFalse(second.contains("Aa"), "不得复用上一条问题的结果: " + second);
    }

    /** 多审二轮 m3 P2：超长正文先粗截再脱敏——正则/词典扫描不得吃无界输入。 */
    @Test
    void longRawIsCutBeforeMaskSoFilterNeverSeesUnboundedInput() {
        AssistantMemoryMapper mapper = mock(AssistantMemoryMapper.class);
        when(mapper.selectById(7L)).thenReturn(row(7L, "旧内容"));
        when(mapper.countByContent(anyString(), anyLong(), anyString())).thenReturn(0);
        when(mapper.updateOwnCard(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
            any(), any(java.util.Date.class))).thenReturn(1);

        AtomicReference<String> seen = new AtomicReference<>();
        AssistantPiiFilter cap = mock(AssistantPiiFilter.class);
        when(cap.mask(anyString(), anyString())).thenAnswer(inv -> {
            seen.set(inv.getArgument(0, String.class));
            return "x".repeat(200);
        });
        AssistantMemoryService svc = new AssistantMemoryService(mapper,
            mock(AssistantMemoryPrefMapper.class), cap, null);

        assertTrue(svc.edit("000000", 1L, 7L, editBo("A".repeat(300_000))), "编辑成功");
        assertTrue(seen.get().length() <= AssistantMemoryFacts.MAX_INPUT_CHARS,
            "脱敏器收到的输入必须已限长: " + seen.get().length());
    }

    /** 多审二轮 m3：同 userId 不同租户同样必须拒（属主谓词的两半都要有测试）。 */
    @Test
    void editRejectsSameUserInOtherTenant() {
        AssistantMemoryMapper mapper = mock(AssistantMemoryMapper.class);
        AssistantMemory otherTenant = row(8L, "别的租户");
        otherTenant.setTenantId("000001");
        when(mapper.selectById(8L)).thenReturn(otherTenant);

        assertFalse(newSvc(mapper).edit("000000", 1L, 8L, editBo("跨租户改")));
        verify(mapper, never()).updateOwnCard(any(), any(), any(), any(), any(), any(), any(), any(), any(),
            any(), any(), any(), any(java.util.Date.class));
    }

    /** 多审二轮 dspro N2：事务内 save 的失效必须推迟到提交后，提交前不得动静。 */
    @Test
    void invalidateInsideTransactionDefersEvictionUntilCommit() {
        AssistantMemoryMapper mapper = mock(AssistantMemoryMapper.class);
        when(mapper.listByUserStatus(anyString(), anyLong(), anyString())).thenReturn(List.of());
        AssistantMemoryService svc = newSvc(mapper);

        TransactionSynchronizationManager.initSynchronization();
        try {
            svc.digest("000000", 1L, null);
            assertTrue(svc.cacheSize() > 0, "先证明缓存里有东西");

            svc.invalidateDigestCache("000000", 1L);
            assertTrue(svc.cacheSize() > 0, "提交前不得失效（否则读请求会用未提交旧行回填）");

            List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
            assertEquals(1, syncs.size(), "应登记一个 afterCommit 回调");
            syncs.forEach(TransactionSynchronization::afterCommit);
            assertEquals(0, svc.cacheSize(), "提交后才失效");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private static AssistantMemory row(Long id, String content) {
        AssistantMemory r = new AssistantMemory();
        r.setId(id);
        r.setTenantId("000000");
        r.setUserId(1L);
        r.setContent(content);
        r.setStatus("ACTIVE");
        return r;
    }

    /** 只认「完整 18 位证件 / 完整 11 位手机号」的假过滤器（与真过滤器同语义：截短即不认） */
    private static AssistantPiiFilter strictPii() {
        AssistantPiiFilter f = mock(AssistantPiiFilter.class);
        when(f.mask(anyString(), anyString())).thenAnswer(inv -> {
            String s = inv.getArgument(0, String.class);
            return s.replaceAll("(?<!\\d)\\d{17}[0-9Xx](?!\\d)", "<ID>")
                .replaceAll("(?<!\\d)1[3-9]\\d{9}(?!\\d)", "<PHONE>");
        });
        return f;
    }
}
