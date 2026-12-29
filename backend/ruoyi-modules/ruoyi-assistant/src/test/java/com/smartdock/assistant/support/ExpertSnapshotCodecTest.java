package com.smartdock.assistant.support;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.engine.core.AssistantAgentFactory;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantExpertReviewMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.service.AssistantExpertService;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 专家快照规范 JSON 与 sha256 校验（专家模式一期）：
 * 字段顺序固定；稳定重算；篡改内容/签名失配 → 报错；无 expert_id → 默认路径不读快照。
 */
@Tag("local")
class ExpertSnapshotCodecTest {

    private static final String TENANT = "t1";

    private static AssistantSubagentDef def() {
        AssistantSubagentDef d = new AssistantSubagentDef();
        d.setId(88L);
        d.setTenantId(TENANT);
        d.setSlug("contract-review");
        d.setName("合同审阅");
        d.setColor("#2f5fd0");
        d.setDescription("合同条款风险识别");
        d.setCategory("法务合规");
        d.setTags("[\"合同\",\"风险审查\"]");
        d.setQuickPrompts("[\"帮我审合同\",\"查违约条款\",\"列缺失条款\"]");
        d.setModelConfigId(21L);
        d.setThinkTier("deep");
        d.setToolsMode("custom");
        d.setAllowedTools("[\"read_file\",\"grep_files\",\"glob_files\",\"list_files\",\"doc_toolbox\"]");
        d.setSystemPrompt("你是合同审阅专家");
        d.setInjectConventions("0");
        d.setPublishStatus("shared");
        d.setSnapshotSha256("placeholder");
        d.setDelFlag("0");
        return d;
    }

    @Test
    void 规范JSON字段顺序固定_重复生成与重排输入哈希稳定() throws Exception {
        AssistantSubagentDef d = def();
        String json = ExpertSnapshotCodec.buildSnapshotJson(d);
        ObjectMapper mapper = new ObjectMapper();
        JsonNode node = mapper.readTree(json);

        List<String> actualOrder = new java.util.ArrayList<>();
        node.fieldNames().forEachRemaining(actualOrder::add);
        assertThat(actualOrder).containsExactly(
            "slug", "name", "color", "description", "category", "tags", "quickPrompts",
            "modelConfigId", "thinkTier", "toolsMode", "allowedTools", "systemPrompt",
            "injectConventions");
        assertThat(node.get("tags").isArray()).isTrue();
        assertThat(node.get("modelConfigId").asLong()).isEqualTo(21L);
        assertThat(node.get("systemPrompt").asText()).isEqualTo("你是合同审阅专家");

        String sha1 = ExpertSnapshotCodec.sha256(json);
        String sha2 = ExpertSnapshotCodec.sha256(ExpertSnapshotCodec.buildSnapshotJson(d));
        assertThat(sha1).hasSize(64).isEqualTo(sha2);

        // 键顺序打乱 + 多空白：规范化后必须回到同一串与同一哈希
        Map<String, Object> reordered = new LinkedHashMap<>();
        List<String> reversed = new java.util.ArrayList<>(Arrays.asList(
            "slug", "name", "color", "description", "category", "tags", "quickPrompts",
            "modelConfigId", "thinkTier", "toolsMode", "allowedTools", "systemPrompt",
            "injectConventions"));
        java.util.Collections.reverse(reversed);
        for (String key : reversed) {
            reordered.put(key, mapper.convertValue(node.get(key), Object.class));
        }
        String shuffled = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(reordered);
        assertThat(ExpertSnapshotCodec.canonicalize(shuffled)).isEqualTo(json);
        assertThat(ExpertSnapshotCodec.sha256(ExpertSnapshotCodec.canonicalize(shuffled))).isEqualTo(sha1);
    }

    @Test
    void 校验通过返回快照对象_篡改内容或哈希失配抛业务异常() {
        AssistantSubagentDef d = def();
        String json = ExpertSnapshotCodec.buildSnapshotJson(d);
        String sha = ExpertSnapshotCodec.sha256(json);

        ExpertSnapshot snap = ExpertSnapshotCodec.verify(json, sha);
        assertThat(snap.slug()).isEqualTo("contract-review");
        assertThat(snap.name()).isEqualTo("合同审阅");
        assertThat(snap.category()).isEqualTo("法务合规");
        assertThat(snap.tags()).containsExactly("合同", "风险审查");
        assertThat(snap.quickPrompts()).hasSize(3);
        assertThat(snap.modelConfigId()).isEqualTo(21L);
        assertThat(snap.thinkTier()).isEqualTo("deep");
        assertThat(snap.toolsMode()).isEqualTo("custom");
        assertThat(snap.allowedTools()).containsExactly("read_file", "grep_files", "glob_files",
            "list_files", "doc_toolbox");
        assertThat(snap.systemPrompt()).isEqualTo("你是合同审阅专家");
        assertThat(snap.injectConventions()).isEqualTo("0");

        String tampered = json.replace("你是合同审阅专家", "你是合同审阅专家（被改）");
        assertThatThrownBy(() -> ExpertSnapshotCodec.verify(tampered, sha))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
        assertThatThrownBy(() -> ExpertSnapshotCodec.verify(json, "0".repeat(64)))
            .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> ExpertSnapshotCodec.verify(" ", sha))
            .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> ExpertSnapshotCodec.verify(json, null))
            .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> ExpertSnapshotCodec.verify("not-json", sha))
            .isInstanceOf(ServiceException.class);
    }

    @Test
    void 服务校验快照_缺行或篡改记error日志并抛业务异常() {
        AssistantSubagentDefMapper defMapper = mock(AssistantSubagentDefMapper.class);
        AssistantExpertService service = new AssistantExpertService(defMapper,
            mock(com.smartdock.assistant.mapper.AssistantExpertReviewMapper.class));
        Logger logger = (Logger) LoggerFactory.getLogger(AssistantExpertService.class);
        ListAppender<ILoggingEvent> app = new ListAppender<>();
        app.start();
        logger.addAppender(app);
        try {
            when(defMapper.selectByIdTenant(TENANT, 88L)).thenReturn(null);
            assertThatThrownBy(() -> service.verifySnapshot(TENANT, 88L))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));

            AssistantSubagentDef d = def();
            String json = ExpertSnapshotCodec.buildSnapshotJson(d);
            d.setPublishedSnapshot(json);
            d.setSnapshotSha256("f".repeat(64));
            when(defMapper.selectByIdTenant(TENANT, 88L)).thenReturn(d);
            assertThatThrownBy(() -> service.verifySnapshot(TENANT, 88L))
                .isInstanceOf(ServiceException.class);

            assertThat(app.list).filteredOn(e -> e.getLevel() == Level.ERROR)
                .extracting(ILoggingEvent::getFormattedMessage)
                .anyMatch(m -> m.contains("专家配置快照校验失败"))
                .hasSizeGreaterThanOrEqualTo(2);
        } finally {
            logger.detachAppender(app);
        }
    }

    @Test
    void 无expertId的会话不读快照_保持默认装配路径() {
        AssistantConversationMapper convMapper = mock(AssistantConversationMapper.class);
        AssistantExpertService expertService = mock(AssistantExpertService.class);
        AssistantConversation conv = new AssistantConversation();
        conv.setTenantId(TENANT);
        conv.setThreadId("th-plain");
        conv.setExpertId(null);
        when(convMapper.selectByThread(TENANT, "th-plain")).thenReturn(conv);

        ExpertSnapshot snap = AssistantAgentFactory.resolveExpertSnapshot(convMapper, expertService,
            TENANT, "th-plain");

        assertThat(snap).isNull();
        Mockito.verifyNoInteractions(expertService);

        // 会话行不存在同样按默认路径
        when(convMapper.selectByThread(TENANT, "th-missing")).thenReturn(null);
        assertThat(AssistantAgentFactory.resolveExpertSnapshot(convMapper, expertService,
            TENANT, "th-missing")).isNull();
        Mockito.verifyNoInteractions(expertService);
    }

    @Test
    void 有expertId的会话_经服务校验后返回快照() {
        AssistantConversationMapper convMapper = mock(AssistantConversationMapper.class);
        AssistantExpertService expertService = mock(AssistantExpertService.class);
        AssistantConversation conv = new AssistantConversation();
        conv.setTenantId(TENANT);
        conv.setThreadId("th-expert");
        conv.setExpertId(88L);
        when(convMapper.selectByThread(TENANT, "th-expert")).thenReturn(conv);
        ExpertSnapshot expected = new ExpertSnapshot("contract-review", "合同审阅", "#2f5fd0",
            "说明", "法务合规", List.of("合同"), List.of("问法"), null, null, "custom",
            List.of("read_file"), "提示词", "0", null);
        when(expertService.verifySnapshot(TENANT, 88L)).thenReturn(expected);

        ExpertSnapshot actual = AssistantAgentFactory.resolveExpertSnapshot(convMapper, expertService,
            TENANT, "th-expert");

        assertThat(actual).isSameAs(expected);
    }

    @Test
    void 装配策略_工具白名单只与已注册面求交_提示词拼接() {
        java.util.Set<String> registered = new java.util.LinkedHashSet<>(
            List.of("read_file", "write_file", "doc_toolbox", "web_search"));
        assertThat(ExpertAssemblyPolicy.allowedToolNames(registered, "custom",
            List.of("read_file", "doc_toolbox", "web_search"), Set.of("read_file")))
            .containsExactly("read_file", "doc_toolbox", "web_search");
        // 角色/tool_gate 已先裁掉的工具不会因专家白名单被加回来
        assertThat(ExpertAssemblyPolicy.allowedToolNames(registered, "custom",
            List.of("read_file", "execute"), Set.of("read_file")))
            .containsExactly("read_file");
        assertThat(ExpertAssemblyPolicy.allowedToolNames(registered, "all", List.of("read_file"),
            Set.of("read_file")))
            .containsExactly("read_file", "write_file", "doc_toolbox", "web_search");

        String base = "基础提示词";
        String composed = ExpertAssemblyPolicy.composeSystemPrompt(base, " 你是周报专家 ");
        assertThat(composed).startsWith(base).contains("你是周报专家");
        assertThat(ExpertAssemblyPolicy.composeSystemPrompt(base, "  ")).isEqualTo(base);
        assertThat(ExpertAssemblyPolicy.composeSystemPrompt(null, "专家段")).isEqualTo("专家段");
    }

    // ---- 2026-12-22 补充：独立期望值 / 缺字段 / 多余字段 / 跨租户 / 参数边界 ----

    @Test
    void SHA256标准向量_空串与abc_输出64位小写hex() {
        assertThat(ExpertSnapshotCodec.sha256("abc"))
            .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assertThat(ExpertSnapshotCodec.sha256(""))
            .isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        assertThat(ExpertSnapshotCodec.sha256("任意中文")).matches("[0-9a-f]{64}");
    }

    @Test
    void 规范JSON与哈希_独立期望值逐字一致() {
        AssistantSubagentDef d = new AssistantSubagentDef();
        d.setSlug("helper");
        d.setName("Helper");
        d.setColor("#2f5fd0");
        d.setDescription("desc");
        d.setCategory("cat");
        d.setTags("[\"t1\",\"t2\"]");
        d.setQuickPrompts("[\"q1\"]");
        d.setModelConfigId(21L);
        d.setThinkTier("deep");
        d.setToolsMode("custom");
        d.setAllowedTools("[\"read_file\"]");
        d.setSystemPrompt("你是助手");
        d.setInjectConventions("1");
        String expectedJson = "{\"slug\":\"helper\",\"name\":\"Helper\",\"color\":\"#2f5fd0\","
            + "\"description\":\"desc\",\"category\":\"cat\",\"tags\":[\"t1\",\"t2\"],"
            + "\"quickPrompts\":[\"q1\"],\"modelConfigId\":21,\"thinkTier\":\"deep\","
            + "\"toolsMode\":\"custom\",\"allowedTools\":[\"read_file\"],"
            + "\"systemPrompt\":\"你是助手\",\"injectConventions\":\"1\"}";
        String expectedSha = "4810424c074dd2977c030d6ca675b100253c1eb594a94a5618f52e94f3d1d400";

        String actual = ExpertSnapshotCodec.buildSnapshotJson(d);

        assertThat(actual).isEqualTo(expectedJson);
        assertThat(ExpertSnapshotCodec.sha256(actual)).isEqualTo(expectedSha);
        assertThat(ExpertSnapshotCodec.verify(actual, expectedSha).modelConfigId()).isEqualTo(21L);
    }

    @Test
    void 缺字段_规范串补null且哈希改变_旧签名校验失败并给明确文案() {
        AssistantSubagentDef d = def();
        String full = ExpertSnapshotCodec.buildSnapshotJson(d);
        String sha = ExpertSnapshotCodec.sha256(full);
        String missing = full.replace("\"category\":\"法务合规\",", "");
        assertThat(missing).doesNotContain("\"category\"");

        String canonical = ExpertSnapshotCodec.canonicalize(missing);
        assertThat(canonical).contains("\"category\":null");
        assertThat(ExpertSnapshotCodec.sha256(canonical)).isNotEqualTo(sha);
        assertThatThrownBy(() -> ExpertSnapshotCodec.verify(missing, sha))
            .isInstanceOf(ServiceException.class)
            .hasMessage("专家配置快照校验失败（内容与签名不一致），请重新发布或联系管理员")
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
    }

    @Test
    void 多余字段_规范串只保留固定字段集_未知字段不改变哈希也不进快照() {
        AssistantSubagentDef d = def();
        String full = ExpertSnapshotCodec.buildSnapshotJson(d);
        String sha = ExpertSnapshotCodec.sha256(full);
        String extra = full.replaceFirst("\\{",
            "{\"tenantId\":\"t1\",\"ownerId\":7,\"extra\":\"x\",");

        assertThat(ExpertSnapshotCodec.canonicalize(extra)).isEqualTo(full);
        assertThat(ExpertSnapshotCodec.sha256(ExpertSnapshotCodec.canonicalize(extra))).isEqualTo(sha);
        ExpertSnapshot snap = ExpertSnapshotCodec.verify(extra, sha);
        assertThat(snap.slug()).isEqualTo("contract-review");
        assertThat(ExpertSnapshotCodec.SNAPSHOT_FIELDS).doesNotContain("tenantId", "ownerId", "extra");
    }

    @Test
    void 校验值大小写与首尾空白容错_失配与缺失文案明确() {
        AssistantSubagentDef d = def();
        String json = ExpertSnapshotCodec.buildSnapshotJson(d);
        String sha = ExpertSnapshotCodec.sha256(json);

        assertThat(ExpertSnapshotCodec.verify(json, sha.toUpperCase()).slug())
            .isEqualTo("contract-review");
        assertThat(ExpertSnapshotCodec.verify(json, "  " + sha + "  ").slug())
            .isEqualTo("contract-review");
        assertThatThrownBy(() -> ExpertSnapshotCodec.verify(json, "0".repeat(64)))
            .isInstanceOf(ServiceException.class)
            .hasMessage("专家配置快照校验失败（内容与签名不一致），请重新发布或联系管理员");
        for (String blank : new String[] {null, "", "   "}) {
            assertThatThrownBy(() -> ExpertSnapshotCodec.verify(blank, sha))
                .as("storedJson=%s", blank)
                .isInstanceOf(ServiceException.class)
                .hasMessage("专家配置快照缺失，无法装配会话");
            assertThatThrownBy(() -> ExpertSnapshotCodec.verify(json, blank))
                .as("sha=%s", blank)
                .isInstanceOf(ServiceException.class)
                .hasMessage("专家配置快照校验值缺失，无法装配会话");
        }
    }

    @Test
    void 规范串解析_非对象或非法JSON一律500专家快照格式非法() {
        for (String bad : List.of("[]", "123", "\"x\"", "null", "not-json")) {
            assertThatThrownBy(() -> ExpertSnapshotCodec.canonicalize(bad))
                .as("输入=%s", bad)
                .isInstanceOf(ServiceException.class)
                .hasMessage("专家快照格式非法")
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
        }
    }

    @Test
    void 列表解析与记录默认值_容错非法JSON与空白项() {
        assertThat(ExpertSnapshotCodec.parseStringList(null)).isEmpty();
        assertThat(ExpertSnapshotCodec.parseStringList(" ")).isEmpty();
        assertThat(ExpertSnapshotCodec.parseStringList("not-json")).isEmpty();
        assertThat(ExpertSnapshotCodec.parseStringList("{}")).isEmpty();
        assertThat(ExpertSnapshotCodec.parseStringList("123")).isEmpty();
        assertThat(ExpertSnapshotCodec.parseStringList("[\" a \", null, \"\", \"  \", 5]"))
            .containsExactly("a", "5");

        ExpertSnapshot snap = new ExpertSnapshot(null, null, null, null, null, null, null,
            null, null, null, null, null, null, null);
        assertThat(snap.tags()).isEmpty();
        assertThat(snap.quickPrompts()).isEmpty();
        assertThat(snap.allowedTools()).isEmpty();
        assertThatThrownBy(() -> snap.tags().add("x"))
            .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void 快照里modelConfigId文本数字可解析_非数字或小数按null() {
        String base = ExpertSnapshotCodec.buildSnapshotJson(def());
        String textual = base.replace("\"modelConfigId\":21", "\"modelConfigId\":\" 55 \"");
        String textualSha = ExpertSnapshotCodec.sha256(ExpertSnapshotCodec.canonicalize(textual));
        assertThat(ExpertSnapshotCodec.verify(textual, textualSha).modelConfigId()).isEqualTo(55L);

        String bad = base.replace("\"modelConfigId\":21", "\"modelConfigId\":\"abc\"");
        String badSha = ExpertSnapshotCodec.sha256(ExpertSnapshotCodec.canonicalize(bad));
        assertThat(ExpertSnapshotCodec.verify(bad, badSha).modelConfigId()).isNull();

        String decimal = base.replace("\"modelConfigId\":21", "\"modelConfigId\":1.5");
        String decSha = ExpertSnapshotCodec.sha256(ExpertSnapshotCodec.canonicalize(decimal));
        assertThat(ExpertSnapshotCodec.verify(decimal, decSha).modelConfigId()).isNull();
    }

    @Test
    void 服务校验快照_跨租户或不存在或参数缺失按500_不回落实时行() {
        AssistantSubagentDefMapper defMapper = mock(AssistantSubagentDefMapper.class);
        AssistantExpertService service = new AssistantExpertService(defMapper,
            mock(AssistantExpertReviewMapper.class));

        assertThatThrownBy(() -> service.verifySnapshot(null, 88L))
            .isInstanceOf(ServiceException.class)
            .hasMessage("专家配置不存在，无法继续会话")
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
        assertThatThrownBy(() -> service.verifySnapshot("  ", 88L))
            .hasMessage("专家配置不存在，无法继续会话");
        assertThatThrownBy(() -> service.verifySnapshot(TENANT, null))
            .hasMessage("专家配置不存在，无法继续会话");
        Mockito.verifyNoInteractions(defMapper);

        AssistantSubagentDef cross = def();
        cross.setTenantId("t2");
        when(defMapper.selectByIdTenant(TENANT, 1L)).thenReturn(cross);
        when(defMapper.selectByIdTenant(TENANT, 3L)).thenReturn(null);
        for (long id = 1L; id <= 3L; id += 2) {
            long target = id;
            assertThatThrownBy(() -> service.verifySnapshot(TENANT, target))
                .as("id=%s", target)
                .isInstanceOf(ServiceException.class)
                .hasMessage("专家配置不存在，无法继续会话")
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
        }

        // 行存在且实时字段完整，但快照哈希失配：必须抛错，不得回落实时行
        AssistantSubagentDef tampered = def();
        String json = ExpertSnapshotCodec.buildSnapshotJson(tampered);
        tampered.setPublishedSnapshot(json.replace("你是合同审阅专家", "你是合同审阅专家（被改）"));
        tampered.setSnapshotSha256(ExpertSnapshotCodec.sha256(json));
        when(defMapper.selectByIdTenant(TENANT, 88L)).thenReturn(tampered);
        assertThatThrownBy(() -> service.verifySnapshot(TENANT, 88L))
            .isInstanceOf(ServiceException.class)
            .hasMessage("专家配置快照校验失败（内容与签名不一致），请重新发布或联系管理员")
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
    }

    @Test
    void 服务校验快照_专家已删除但冻结快照完好_历史会话继续按快照运行() {
        AssistantSubagentDefMapper defMapper = mock(AssistantSubagentDefMapper.class);
        AssistantExpertService service = new AssistantExpertService(defMapper,
            mock(AssistantExpertReviewMapper.class));

        // 板上口径（证据节「删除、清理、回滚」行）：删除后历史会话仍保留 expert_id、不再能新召唤。
        // 已开着的任务不该因为专家被删就每一轮都报错——继续用它审核通过时冻结的那份快照。
        AssistantSubagentDef deleted = def();
        deleted.setId(2L);
        deleted.setDelFlag("1");
        deleted.setPublishedSnapshot(ExpertSnapshotCodec.buildSnapshotJson(deleted));
        deleted.setSnapshotSha256(ExpertSnapshotCodec.sha256(ExpertSnapshotCodec.canonicalize(deleted.getPublishedSnapshot())));
        when(defMapper.selectByIdTenant(TENANT, 2L)).thenReturn(null);
        when(defMapper.selectByTenantAndIds(TENANT, List.of(2L))).thenReturn(List.of(deleted));
        ExpertSnapshot snap = service.verifySnapshot(TENANT, 2L);
        assertThat(snap.name()).isEqualTo("合同审阅");
        assertThat(snap.systemPrompt()).isEqualTo("你是合同审阅专家");
        assertThat(snap.thinkTier()).isEqualTo("deep");

        // 已删除而且快照被改过：仍然明确报错，不回落实时行
        AssistantSubagentDef tamperedDeleted = def();
        tamperedDeleted.setId(4L);
        tamperedDeleted.setDelFlag("1");
        String json = ExpertSnapshotCodec.buildSnapshotJson(tamperedDeleted);
        tamperedDeleted.setPublishedSnapshot(json.replace("你是合同审阅专家", "被改"));
        tamperedDeleted.setSnapshotSha256(ExpertSnapshotCodec.sha256(json));
        when(defMapper.selectByIdTenant(TENANT, 4L)).thenReturn(null);
        when(defMapper.selectByTenantAndIds(TENANT, List.of(4L))).thenReturn(List.of(tamperedDeleted));
        assertThatThrownBy(() -> service.verifySnapshot(TENANT, 4L))
            .isInstanceOf(ServiceException.class)
            .hasMessage("专家配置快照校验失败（内容与签名不一致），请重新发布或联系管理员")
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
    }

    @Test
    void 服务校验快照_专家改版待审或已停用_历史会话仍按已发布的那份快照继续() {
        AssistantSubagentDefMapper defMapper = mock(AssistantSubagentDefMapper.class);
        AssistantExpertService service = new AssistantExpertService(defMapper,
            mock(AssistantExpertReviewMapper.class));

        // 板上口径：已共享的专家改动后回到待审核，再审通过前成员召唤不到新版，已经开着的任务不受影响；
        // 停用同理（快照没变）。这两种状态下都只看快照、不看发布状态和启用标志。
        for (String status : List.of("pending", "disabled")) {
            AssistantSubagentDef row = def();
            row.setId("pending".equals(status) ? 6L : 7L);
            row.setPublishStatus(status);
            row.setEnabled("disabled".equals(status) ? "0" : "1");
            // 改版待审：实时行已经换了人设，已发布的快照还是旧的那份
            row.setSystemPrompt("新版人设（还没通过审核）");
            row.setPublishedSnapshot(ExpertSnapshotCodec.buildSnapshotJson(def()));
            row.setSnapshotSha256(ExpertSnapshotCodec.sha256(ExpertSnapshotCodec.canonicalize(row.getPublishedSnapshot())));
            when(defMapper.selectByIdTenant(TENANT, row.getId())).thenReturn(row);

            ExpertSnapshot snap = service.verifySnapshot(TENANT, row.getId());

            assertThat(snap.systemPrompt()).as(status).isEqualTo("你是合同审阅专家");
        }
    }

    @Test
    void 装配入口_有expertId但快照被篡改_明确抛错不回落实时行() {
        AssistantConversationMapper convMapper = mock(AssistantConversationMapper.class);
        AssistantSubagentDefMapper defMapper = mock(AssistantSubagentDefMapper.class);
        AssistantConversation conv = new AssistantConversation();
        conv.setTenantId(TENANT);
        conv.setThreadId("th-bad");
        conv.setExpertId(88L);
        when(convMapper.selectByThread(TENANT, "th-bad")).thenReturn(conv);
        AssistantSubagentDef d = def();
        String json = ExpertSnapshotCodec.buildSnapshotJson(d);
        d.setPublishedSnapshot(json.replace("你是合同审阅专家", "改过"));
        d.setSnapshotSha256(ExpertSnapshotCodec.sha256(json));
        when(defMapper.selectByIdTenant(TENANT, 88L)).thenReturn(d);
        AssistantExpertService real = new AssistantExpertService(defMapper,
            mock(AssistantExpertReviewMapper.class));

        assertThatThrownBy(() -> AssistantAgentFactory.resolveExpertSnapshot(convMapper, real, TENANT, "th-bad"))
            .isInstanceOf(ServiceException.class)
            .hasMessage("专家配置快照校验失败（内容与签名不一致），请重新发布或联系管理员");
    }

    @Test
    void 按会话取快照_参数缺失或空白不查库() {
        AssistantConversationMapper convMapper = mock(AssistantConversationMapper.class);
        AssistantExpertService expertService = mock(AssistantExpertService.class);

        assertThat(AssistantAgentFactory.resolveExpertSnapshot(null, expertService, TENANT, "th")).isNull();
        assertThat(AssistantAgentFactory.resolveExpertSnapshot(convMapper, null, TENANT, "th")).isNull();
        assertThat(AssistantAgentFactory.resolveExpertSnapshot(convMapper, expertService, null, "th")).isNull();
        assertThat(AssistantAgentFactory.resolveExpertSnapshot(convMapper, expertService, "  ", "th")).isNull();
        assertThat(AssistantAgentFactory.resolveExpertSnapshot(convMapper, expertService, TENANT, null)).isNull();
        assertThat(AssistantAgentFactory.resolveExpertSnapshot(convMapper, expertService, TENANT, "  ")).isNull();

        Mockito.verifyNoInteractions(convMapper, expertService);
    }

    // ---- 2026-12-22 专家图标：快照兼容（旧快照无 icon 键继续通过、旧 sha256 不变） ----

    private static final String OLD_FORMAT_JSON = "{\"slug\":\"helper\",\"name\":\"Helper\",\"color\":\"#2f5fd0\","
        + "\"description\":\"desc\",\"category\":\"cat\",\"tags\":[\"t1\",\"t2\"],"
        + "\"quickPrompts\":[\"q1\"],\"modelConfigId\":21,\"thinkTier\":\"deep\","
        + "\"toolsMode\":\"custom\",\"allowedTools\":[\"read_file\"],"
        + "\"systemPrompt\":\"你是助手\",\"injectConventions\":\"1\"}";
    private static final String OLD_FORMAT_SHA =
        "4810424c074dd2977c030d6ca675b100253c1eb594a94a5618f52e94f3d1d400";

    private static AssistantSubagentDef oldFormatDef() {
        AssistantSubagentDef d = new AssistantSubagentDef();
        d.setSlug("helper");
        d.setName("Helper");
        d.setColor("#2f5fd0");
        d.setDescription("desc");
        d.setCategory("cat");
        d.setTags("[\"t1\",\"t2\"]");
        d.setQuickPrompts("[\"q1\"]");
        d.setModelConfigId(21L);
        d.setThinkTier("deep");
        d.setToolsMode("custom");
        d.setAllowedTools("[\"read_file\"]");
        d.setSystemPrompt("你是助手");
        d.setInjectConventions("1");
        return d;
    }

    @Test
    void 旧格式快照无icon键_继续校验通过_规范串与sha256不变() {
        assertThat(ExpertSnapshotCodec.canonicalize(OLD_FORMAT_JSON)).isEqualTo(OLD_FORMAT_JSON);
        assertThat(ExpertSnapshotCodec.sha256(ExpertSnapshotCodec.canonicalize(OLD_FORMAT_JSON)))
            .isEqualTo(OLD_FORMAT_SHA);

        ExpertSnapshot snap = ExpertSnapshotCodec.verify(OLD_FORMAT_JSON, OLD_FORMAT_SHA);
        assertThat(snap.slug()).isEqualTo("helper");
        assertThat(snap.icon()).isNull();
    }

    @Test
    void 无icon的定义_生成快照与旧版逐字节一致_null与空白都不写icon键() {
        AssistantSubagentDef d = oldFormatDef();
        assertThat(ExpertSnapshotCodec.buildSnapshotJson(d)).isEqualTo(OLD_FORMAT_JSON);
        assertThat(ExpertSnapshotCodec.sha256(ExpertSnapshotCodec.buildSnapshotJson(d)))
            .isEqualTo(OLD_FORMAT_SHA);

        d.setIcon(null);
        assertThat(ExpertSnapshotCodec.buildSnapshotJson(d)).isEqualTo(OLD_FORMAT_JSON);
        d.setIcon("");
        assertThat(ExpertSnapshotCodec.buildSnapshotJson(d)).isEqualTo(OLD_FORMAT_JSON);
        d.setIcon("   ");
        assertThat(ExpertSnapshotCodec.buildSnapshotJson(d)).isEqualTo(OLD_FORMAT_JSON);
    }

    @Test
    void 带lucide图标的快照_icon在injectConventions之后_校验回读一致() throws Exception {
        AssistantSubagentDef d = oldFormatDef();
        d.setIcon("lucide:file-text");
        String json = ExpertSnapshotCodec.buildSnapshotJson(d);

        JsonNode node = new ObjectMapper().readTree(json);
        List<String> fields = new java.util.ArrayList<>();
        node.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactly(
            "slug", "name", "color", "description", "category", "tags", "quickPrompts",
            "modelConfigId", "thinkTier", "toolsMode", "allowedTools", "systemPrompt",
            "injectConventions", "icon");
        assertThat(node.get("icon").asText()).isEqualTo("lucide:file-text");
        assertThat(ExpertSnapshotCodec.SNAPSHOT_FIELDS).doesNotContain("icon");

        String sha = ExpertSnapshotCodec.sha256(json);
        assertThat(sha).isNotEqualTo(OLD_FORMAT_SHA);
        ExpertSnapshot snap = ExpertSnapshotCodec.verify(json, sha);
        assertThat(snap.icon()).isEqualTo("lucide:file-text");
        assertThat(snap.slug()).isEqualTo("helper");

        // 键顺序打乱后仍能规范回同一串
        Map<String, Object> reordered = new LinkedHashMap<>();
        reordered.put("icon", node.get("icon").asText());
        for (String field : ExpertSnapshotCodec.SNAPSHOT_FIELDS) {
            reordered.put(field, new ObjectMapper().convertValue(node.get(field), Object.class));
        }
        String shuffled = new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(reordered);
        assertThat(ExpertSnapshotCodec.canonicalize(shuffled)).isEqualTo(json);
    }

    @Test
    void 带多码点emoji图标的快照_icon在末尾原样回读_篡改失配() throws Exception {
        AssistantSubagentDef d = oldFormatDef();
        d.setIcon("👨‍👩‍👧");
        String json = ExpertSnapshotCodec.buildSnapshotJson(d);

        JsonNode node = new ObjectMapper().readTree(json);
        List<String> fields = new java.util.ArrayList<>();
        node.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactly(
            "slug", "name", "color", "description", "category", "tags", "quickPrompts",
            "modelConfigId", "thinkTier", "toolsMode", "allowedTools", "systemPrompt",
            "injectConventions", "icon");
        assertThat(node.get("icon").asText()).isEqualTo("👨‍👩‍👧");
        assertThat(ExpertSnapshotCodec.canonicalize(json)).isEqualTo(json);

        String sha = ExpertSnapshotCodec.sha256(json);
        assertThat(sha).isNotEqualTo(OLD_FORMAT_SHA);
        ExpertSnapshot snap = ExpertSnapshotCodec.verify(json, sha);
        assertThat(snap.icon()).isEqualTo("👨‍👩‍👧");

        String tampered = json.replace("👨‍👩‍👧", "👩‍👩‍👧");
        assertThatThrownBy(() -> ExpertSnapshotCodec.verify(tampered, sha))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
    }

    @Test
    void 篡改icon_哈希失配抛500() {
        AssistantSubagentDef d = oldFormatDef();
        d.setIcon("lucide:file-text");
        String json = ExpertSnapshotCodec.buildSnapshotJson(d);
        String sha = ExpertSnapshotCodec.sha256(json);
        String tampered = json.replace("lucide:file-text", "lucide:shield");

        assertThatThrownBy(() -> ExpertSnapshotCodec.verify(tampered, sha))
            .isInstanceOf(ServiceException.class)
            .hasMessage("专家配置快照校验失败（内容与签名不一致），请重新发布或联系管理员")
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
    }

    @Test
    void 旧快照补上icon键_规范串改变_旧sha256失配抛错() {
        String withIcon = OLD_FORMAT_JSON.replace("}",
            ",\"icon\":\"lucide:file-text\"}");
        String canonical = ExpertSnapshotCodec.canonicalize(withIcon);
        assertThat(canonical).isNotEqualTo(OLD_FORMAT_JSON).contains("\"icon\":\"lucide:file-text\"");
        assertThat(ExpertSnapshotCodec.sha256(canonical)).isNotEqualTo(OLD_FORMAT_SHA);
        assertThatThrownBy(() -> ExpertSnapshotCodec.verify(withIcon, OLD_FORMAT_SHA))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
    }

    // ---- WP3 专家知识来源绑定：快照可选扩展字段（旧快照逐字节兼容，新快照参与哈希） ----

    private static final String KB_BINDING_JSON =
        "{\"connectionId\":123,\"kbIds\":[\"kb-1\",\"kb-2\"],\"topK\":5,"
            + "\"scoreThreshold\":0.3,\"failurePolicy\":\"DEGRADE\",\"enabled\":true}";

    @Test
    void 无kbBinding的定义_生成快照与旧版逐字节一致_旧sha256不变() {
        AssistantSubagentDef d = oldFormatDef();
        assertThat(ExpertSnapshotCodec.buildSnapshotJson(d)).isEqualTo(OLD_FORMAT_JSON);
        assertThat(ExpertSnapshotCodec.sha256(ExpertSnapshotCodec.buildSnapshotJson(d)))
            .isEqualTo(OLD_FORMAT_SHA);

        // 停用 / 空库不是有效绑定：不写键，同样不改变旧快照
        d.setKbBinding("{\"connectionId\":123,\"kbIds\":[],\"topK\":5,"
            + "\"scoreThreshold\":0.3,\"failurePolicy\":\"DEGRADE\",\"enabled\":true}");
        assertThat(ExpertSnapshotCodec.buildSnapshotJson(d)).isEqualTo(OLD_FORMAT_JSON);
        d.setKbBinding("{\"connectionId\":123,\"kbIds\":[\"kb-1\"],\"topK\":5,"
            + "\"scoreThreshold\":0.3,\"failurePolicy\":\"DEGRADE\",\"enabled\":false}");
        assertThat(ExpertSnapshotCodec.buildSnapshotJson(d)).isEqualTo(OLD_FORMAT_JSON);
        assertThat(ExpertSnapshotCodec.sha256(ExpertSnapshotCodec.buildSnapshotJson(d)))
            .isEqualTo(OLD_FORMAT_SHA);
    }

    @Test
    void 带kbBinding的快照_固定排在icon之后_哈希改变且校验回读一致() throws Exception {
        AssistantSubagentDef d = oldFormatDef();
        d.setIcon("lucide:file-text");
        d.setKbBinding(KB_BINDING_JSON);
        String json = ExpertSnapshotCodec.buildSnapshotJson(d);

        JsonNode node = new ObjectMapper().readTree(json);
        List<String> fields = new java.util.ArrayList<>();
        node.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactly(
            "slug", "name", "color", "description", "category", "tags", "quickPrompts",
            "modelConfigId", "thinkTier", "toolsMode", "allowedTools", "systemPrompt",
            "injectConventions", "icon", "kbBinding");
        assertThat(ExpertSnapshotCodec.SNAPSHOT_FIELDS).doesNotContain("kbBinding");
        // 绑定只有冻结形状字段，不含地址 / 密钥 / token
        List<String> bindingFields = new java.util.ArrayList<>();
        node.get("kbBinding").fieldNames().forEachRemaining(bindingFields::add);
        assertThat(bindingFields)
            .containsExactly("connectionId", "kbIds", "topK", "scoreThreshold", "failurePolicy", "enabled");
        List<String> allFields = new java.util.ArrayList<>();
        node.fieldNames().forEachRemaining(allFields::add);
        for (String forbidden : List.of("baseUrl", "url", "apiKey", "token", "secret", "credential")) {
            assertThat(json).doesNotContain("\"" + forbidden + "\"");
        }

        String sha = ExpertSnapshotCodec.sha256(json);
        assertThat(sha).isNotEqualTo(OLD_FORMAT_SHA);
        ExpertSnapshot snap = ExpertSnapshotCodec.verify(json, sha);
        assertThat(snap.kbBinding()).isNotNull();
        assertThat(snap.kbBinding().connectionId()).isEqualTo(123L);
        assertThat(snap.kbBinding().kbIds()).containsExactly("kb-1", "kb-2");
        assertThat(snap.kbBinding().topK()).isEqualTo(5);
        assertThat(snap.kbBinding().failurePolicy()).isEqualTo("DEGRADE");
        assertThat(snap.kbBinding().enabled()).isTrue();

        // 键顺序打乱后仍能规范回同一串与同一哈希
        Map<String, Object> reordered = new LinkedHashMap<>();
        reordered.put("kbBinding", node.get("kbBinding"));
        reordered.put("icon", node.get("icon").asText());
        for (String field : ExpertSnapshotCodec.SNAPSHOT_FIELDS) {
            reordered.put(field, new ObjectMapper().convertValue(node.get(field), Object.class));
        }
        String shuffled = new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(reordered);
        assertThat(ExpertSnapshotCodec.canonicalize(shuffled)).isEqualTo(json);
        assertThat(ExpertSnapshotCodec.sha256(ExpertSnapshotCodec.canonicalize(shuffled))).isEqualTo(sha);

        // 篡改绑定内容（只改 topK）→ 哈希失配
        String tampered = json.replace("\"topK\":5", "\"topK\":6");
        assertThatThrownBy(() -> ExpertSnapshotCodec.verify(tampered, sha))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
    }

    @Test
    void 无icon带kbBinding的快照_kbBinding排在injectConventions之后_旧sha256改变() {
        AssistantSubagentDef d = oldFormatDef();
        d.setKbBinding(KB_BINDING_JSON);
        String json = ExpertSnapshotCodec.buildSnapshotJson(d);
        assertThat(json).endsWith(",\"kbBinding\":" + KB_BINDING_JSON + "}");
        assertThat(json).doesNotContain("\"icon\"");
        assertThat(ExpertSnapshotCodec.sha256(json)).isNotEqualTo(OLD_FORMAT_SHA);

        ExpertSnapshot snap = ExpertSnapshotCodec.verify(json, ExpertSnapshotCodec.sha256(json));
        assertThat(snap.icon()).isNull();
        assertThat(snap.kbBinding().kbIds()).containsExactly("kb-1", "kb-2");
    }

    @Test
    void 非法kbBinding_生成快照拒绝_篡改快照规范校验抛500() {
        AssistantSubagentDef d = oldFormatDef();
        d.setKbBinding("{\"connectionId\":0,\"kbIds\":[\"kb-1\"]}");
        assertThatThrownBy(() -> ExpertSnapshotCodec.buildSnapshotJson(d))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));

        String invalid = OLD_FORMAT_JSON.replace("}",
            ",\"kbBinding\":{\"connectionId\":123,\"kbIds\":[\"kb-1\"],\"topK\":99}}");
        assertThatThrownBy(() -> ExpertSnapshotCodec.canonicalize(invalid))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
    }

    @Test
    void kbEnforced非true_不写键_旧快照逐字节与sha256不变() {
        AssistantSubagentDef d = oldFormatDef();
        for (String value : new String[] {null, "", "0", " ", "false"}) {
            d.setKbEnforced(value);
            assertThat(ExpertSnapshotCodec.buildSnapshotJson(d)).isEqualTo(OLD_FORMAT_JSON);
            assertThat(ExpertSnapshotCodec.sha256(ExpertSnapshotCodec.buildSnapshotJson(d)))
                .isEqualTo(OLD_FORMAT_SHA);
        }
        ExpertSnapshot old = ExpertSnapshotCodec.verify(OLD_FORMAT_JSON, OLD_FORMAT_SHA);
        assertThat(old.kbEnforced()).isFalse();
        assertThat(old.kbBinding()).isNull();
    }

    @Test
    void kbEnforced为true_键排在kbBinding之后_校验回读true且哈希改变() throws Exception {
        AssistantSubagentDef d = oldFormatDef();
        d.setKbBinding(KB_BINDING_JSON);
        d.setKbEnforced("1");
        String json = ExpertSnapshotCodec.buildSnapshotJson(d);
        assertThat(json).endsWith(",\"kbBinding\":" + KB_BINDING_JSON + ",\"kbEnforced\":true}");
        String sha = ExpertSnapshotCodec.sha256(json);
        assertThat(sha).isNotEqualTo(OLD_FORMAT_SHA).hasSize(64);

        ExpertSnapshot snap = ExpertSnapshotCodec.verify(json, sha);
        assertThat(snap.kbEnforced()).isTrue();
        assertThat(snap.kbBinding()).isNotNull();
        assertThat(snap.kbBinding().failurePolicy()).isEqualTo("DEGRADE");

        // 键顺序容忍：全字段倒序重排后 canonicalize 仍回同一串、sha 不变
        ObjectMapper mapper = new ObjectMapper();
        JsonNode node = mapper.readTree(json);
        List<String> keys = new java.util.ArrayList<>();
        node.fieldNames().forEachRemaining(keys::add);
        java.util.Collections.reverse(keys);
        Map<String, Object> shuffled = new LinkedHashMap<>();
        for (String key : keys) {
            shuffled.put(key, node.get(key));
        }
        String input = mapper.writeValueAsString(shuffled);
        assertThat(ExpertSnapshotCodec.canonicalize(input)).isEqualTo(json);
        assertThat(ExpertSnapshotCodec.sha256(ExpertSnapshotCodec.canonicalize(input))).isEqualTo(sha);
    }

    @Test
    void kbEnforced为true且无kbBinding_键排在injectConventions之后_校验回读true() {
        AssistantSubagentDef d = oldFormatDef();
        d.setKbEnforced("1");
        String json = ExpertSnapshotCodec.buildSnapshotJson(d);
        assertThat(json).isEqualTo(OLD_FORMAT_JSON.replace("}", ",\"kbEnforced\":true}"));
        assertThat(ExpertSnapshotCodec.sha256(json)).isNotEqualTo(OLD_FORMAT_SHA);
        ExpertSnapshot snap = ExpertSnapshotCodec.verify(json, ExpertSnapshotCodec.sha256(json));
        assertThat(snap.kbEnforced()).isTrue();
        assertThat(snap.kbBinding()).isNull();
    }

    @Test
    void kbEnforced键非布尔值_规范校验与验签一律500_旧签名配新键失配() {
        String withTrue = OLD_FORMAT_JSON.replace("}", ",\"kbEnforced\":true}");
        for (String bad : List.of(
            OLD_FORMAT_JSON.replace("}", ",\"kbEnforced\":\"true\"}"),
            OLD_FORMAT_JSON.replace("}", ",\"kbEnforced\":1}"),
            OLD_FORMAT_JSON.replace("}", ",\"kbEnforced\":null}"))) {
            assertThatThrownBy(() -> ExpertSnapshotCodec.canonicalize(bad))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
        }
        assertThatThrownBy(() -> ExpertSnapshotCodec.verify(withTrue, OLD_FORMAT_SHA))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
    }
}
