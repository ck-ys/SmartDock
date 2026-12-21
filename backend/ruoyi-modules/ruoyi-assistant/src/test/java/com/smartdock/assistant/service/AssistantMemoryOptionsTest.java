package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.assistant.domain.model.AssistantConfig;
import com.smartdock.assistant.infrastructure.AssistantAdmissionGate;
import com.smartdock.assistant.mapper.AssistantConfigMapper;
import com.smartdock.mapper.AiConfigMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.math.BigDecimal;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 记忆小开关（P1-2）：EffectiveConfig 三取值默认/回落、宽松 JSON 读、update 合并与非法值拒绝。
 */
@Tag("local")
class AssistantMemoryOptionsTest {

    private static final String TENANT = "996320";

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), AssistantConfig.class);
    }

    private static AssistantConfigService serviceWith(AssistantConfigMapper mapper) {
        return new AssistantConfigService(mapper, mock(AiConfigMapper.class), mock(AssistantAdmissionGate.class));
    }

    private static <T> T ignoringTenant(Supplier<T> action) {
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            tenant.when(() -> TenantHelper.ignore(any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
            return action.get();
        }
    }

    private static AssistantConfigService.EffectiveConfig cfgWithMemory(Map<String, String> options) {
        return new AssistantConfigService.EffectiveConfig(true, true, 50, BigDecimal.ZERO, "1", 60000,
            20, "0", "助手", Map.of(), null, options);
    }

    private static AssistantConfig body(String memoryOptions) {
        AssistantConfig body = new AssistantConfig();
        body.setTenantId(TENANT);
        body.setMemoryOptions(memoryOptions);
        return body;
    }

    // ===== EffectiveConfig 三个取值方法 =====

    @Test
    void defaultsWhenOptionsMissing() {
        AssistantConfigService.EffectiveConfig cfg = cfgWithMemory(Map.of());
        assertTrue(cfg.memoryAutoEnabled(), "缺 auto 键=默认开");
        assertEquals(AssistantConfigService.MEMORY_RECALL_CATALOG, cfg.memoryRecallMode(), "缺 recall 键=默认清单");
        assertEquals(AssistantConfigService.MEMORY_CONSOLIDATE_PREVIEW, cfg.memoryConsolidateMode(),
            "缺 consolidate 键=默认只出不改");
        // 防御：即使调用方传 null（契约说永不为 null），取值仍走默认
        AssistantConfigService.EffectiveConfig nullMap = cfgWithMemory(null);
        assertTrue(nullMap.memoryAutoEnabled());
        assertEquals("catalog", nullMap.memoryRecallMode());
        assertEquals("preview", nullMap.memoryConsolidateMode());
    }

    @Test
    void autoIsOffOnlyWhenValueZero() {
        assertFalse(cfgWithMemory(Map.of("auto", "0")).memoryAutoEnabled(), "auto=0 才是关");
        assertTrue(cfgWithMemory(Map.of("auto", "1")).memoryAutoEnabled(), "auto=1 开");
        assertTrue(cfgWithMemory(Map.of("auto", "anything")).memoryAutoEnabled(), "其它值按开");
    }

    @Test
    void invalidRecallAndConsolidateFallBackToDefaults() {
        AssistantConfigService.EffectiveConfig bad = cfgWithMemory(Map.of(
            "recall", "bogus", "consolidate", "bogus"));
        assertEquals("catalog", bad.memoryRecallMode(), "recall 非 catalog/digest 回落 catalog");
        assertEquals("preview", bad.memoryConsolidateMode(), "consolidate 非 preview/auto 回落 preview");

        AssistantConfigService.EffectiveConfig valid = cfgWithMemory(Map.of(
            "recall", "digest", "consolidate", "auto"));
        assertEquals("digest", valid.memoryRecallMode());
        assertEquals("auto", valid.memoryConsolidateMode());
    }

    // ===== 宽松读 JSON =====

    @Test
    void parseMemoryOptionsToleratesBadJsonAndStringifiesValues() {
        assertTrue(AssistantConfigService.parseMemoryOptions(null).isEmpty());
        assertTrue(AssistantConfigService.parseMemoryOptions("").isEmpty());
        assertTrue(AssistantConfigService.parseMemoryOptions("not json").isEmpty(), "坏 JSON -> 空表");
        assertTrue(AssistantConfigService.parseMemoryOptions("[1,2]").isEmpty(), "非对象 JSON -> 空表");
        assertTrue(AssistantConfigService.parseMemoryOptions("\"text\"").isEmpty(), "标量 JSON -> 空表");

        Map<String, String> parsed = AssistantConfigService.parseMemoryOptions(
            "{\"auto\":0,\"flag\":true,\"recall\":\"digest\",\"nested\":{\"a\":1}}");
        assertEquals("0", parsed.get("auto"), "数字转字符串");
        assertEquals("true", parsed.get("flag"), "布尔转字符串");
        assertEquals("digest", parsed.get("recall"), "字符串原样");
        assertEquals("{\"a\":1}", parsed.get("nested"), "对象转字符串");
    }

    @Test
    void effectiveReadsMemoryOptionsFromRowAndNoRowUsesDefaults() {
        AssistantConfigMapper mapper = mock(AssistantConfigMapper.class);
        AssistantConfig row = new AssistantConfig();
        row.setTenantId(TENANT);
        row.setMemoryOptions("{\"auto\":\"0\",\"recall\":\"digest\",\"consolidate\":\"auto\"}");
        when(mapper.selectById(TENANT)).thenReturn(row);
        AssistantConfigService service = serviceWith(mapper);

        ignoringTenant(() -> {
            AssistantConfigService.EffectiveConfig cfg = service.effective(TENANT);
            assertFalse(cfg.memoryAutoEnabled());
            assertEquals("digest", cfg.memoryRecallMode());
            assertEquals("auto", cfg.memoryConsolidateMode());
            return null;
        });

        when(mapper.selectById(TENANT)).thenReturn(null);
        ignoringTenant(() -> {
            AssistantConfigService.EffectiveConfig cfg = service.effective(TENANT);
            assertTrue(cfg.memoryOptions().isEmpty(), "无行=空表");
            assertTrue(cfg.memoryAutoEnabled());
            return null;
        });
    }

    // ===== update 合并 / 丢弃 / 报错 =====

    @Test
    void updateMergesMemoryOptionsAndKeepsUnmentionedKeys() {
        AssistantConfigMapper mapper = mock(AssistantConfigMapper.class);
        AssistantConfig existing = new AssistantConfig();
        existing.setTenantId(TENANT);
        existing.setMemoryOptions("{\"auto\":\"1\",\"recall\":\"digest\"}");
        when(mapper.selectById(TENANT)).thenReturn(existing);
        when(mapper.upsert(any(AssistantConfig.class))).thenReturn(1);

        AssistantConfig body = body("{\"recall\":\"catalog\"}");
        ignoringTenant(() -> {
            serviceWith(mapper).update(body);
            return null;
        });

        ArgumentCaptor<AssistantConfig> saved = ArgumentCaptor.forClass(AssistantConfig.class);
        verify(mapper).upsert(saved.capture());
        Map<String, String> stored = AssistantConfigService.parseMemoryOptions(saved.getValue().getMemoryOptions());
        assertEquals(Map.of("auto", "1", "recall", "catalog"), stored, "没提到的键保持原值，提到的键覆盖");
        assertEquals("{\"auto\":\"1\",\"recall\":\"catalog\"}", saved.getValue().getMemoryOptions(),
            "合并后的 memory_options 文本随同一条 upsert 落库（列已在 upsert 的列清单里）");
    }

    @Test
    void updateLeavesOptionsUntouchedWhenNotPassed() {
        AssistantConfigMapper mapper = mock(AssistantConfigMapper.class);
        AssistantConfig existing = new AssistantConfig();
        existing.setTenantId(TENANT);
        existing.setMemoryOptions("{\"recall\":\"digest\"}");
        when(mapper.selectById(TENANT)).thenReturn(existing);
        when(mapper.upsert(any(AssistantConfig.class))).thenReturn(1);

        AssistantConfig body = new AssistantConfig();
        body.setTenantId(TENANT);
        ignoringTenant(() -> {
            serviceWith(mapper).update(body);
            return null;
        });

        ArgumentCaptor<AssistantConfig> saved = ArgumentCaptor.forClass(AssistantConfig.class);
        verify(mapper).upsert(saved.capture());
        assertEquals("{\"recall\":\"digest\"}", saved.getValue().getMemoryOptions(), "不传=不动原值");
    }

    @Test
    void updateDropsUnknownKeysAndStoresNullWhenNothingLeft() {
        AssistantConfigMapper mapper = mock(AssistantConfigMapper.class);
        when(mapper.selectById(TENANT)).thenReturn(null);
        when(mapper.upsert(any(AssistantConfig.class))).thenReturn(1);

        AssistantConfig body = body("{\"unknown\":\"x\"}");
        ignoringTenant(() -> {
            serviceWith(mapper).update(body);
            return null;
        });

        ArgumentCaptor<AssistantConfig> saved = ArgumentCaptor.forClass(AssistantConfig.class);
        verify(mapper).upsert(saved.capture());
        assertNull(saved.getValue().getMemoryOptions(), "未知键全部丢弃后合并为空 -> 存 null");

        AssistantConfigMapper mapper2 = mock(AssistantConfigMapper.class);
        when(mapper2.selectById(TENANT)).thenReturn(null);
        when(mapper2.upsert(any(AssistantConfig.class))).thenReturn(1);
        AssistantConfig mixed = body("{\"unknown\":\"x\",\"auto\":\"0\"}");
        ignoringTenant(() -> {
            serviceWith(mapper2).update(mixed);
            return null;
        });
        ArgumentCaptor<AssistantConfig> saved2 = ArgumentCaptor.forClass(AssistantConfig.class);
        verify(mapper2).upsert(saved2.capture());
        Map<String, String> stored = AssistantConfigService.parseMemoryOptions(saved2.getValue().getMemoryOptions());
        assertEquals(Map.of("auto", "0"), stored, "未知键静默丢弃，认得且合法的键保留");
    }

    @Test
    void updateRejectsInvalidValuesWithHumanMessage() {
        AssistantConfigMapper mapper = mock(AssistantConfigMapper.class);
        when(mapper.selectById(TENANT)).thenReturn(null);
        AssistantConfigService service = serviceWith(mapper);

        ServiceException recall = ignoringTenant(() -> assertThrows(ServiceException.class,
            () -> service.update(body("{\"recall\":\"bogus\"}"))));
        assertEquals(400, recall.getCode());
        assertTrue(recall.getMessage().contains("memoryOptions 里 recall 的取值不合法（只认 catalog / digest）"),
            "人话文案: " + recall.getMessage());

        ServiceException consolidate = ignoringTenant(() -> assertThrows(ServiceException.class,
            () -> service.update(body("{\"consolidate\":\"bogus\"}"))));
        assertTrue(consolidate.getMessage().contains("memoryOptions 里 consolidate 的取值不合法（只认 preview / auto）"),
            "人话文案: " + consolidate.getMessage());

        ServiceException auto = ignoringTenant(() -> assertThrows(ServiceException.class,
            () -> service.update(body("{\"auto\":\"2\"}"))));
        assertTrue(auto.getMessage().contains("memoryOptions 里 auto 的取值不合法（只认 0 / 1）"),
            "人话文案: " + auto.getMessage());

        ServiceException nonObject = ignoringTenant(() -> assertThrows(ServiceException.class,
            () -> service.update(body("[]"))));
        assertEquals(400, nonObject.getCode());
        assertTrue(nonObject.getMessage().contains("memoryOptions 必须是 JSON 对象"),
            "人话文案: " + nonObject.getMessage());

        ServiceException badJson = ignoringTenant(() -> assertThrows(ServiceException.class,
            () -> service.update(body("not json"))));
        assertTrue(badJson.getMessage().contains("memoryOptions 必须是 JSON 对象"));

        verify(mapper, never()).upsert(any());
    }
}
