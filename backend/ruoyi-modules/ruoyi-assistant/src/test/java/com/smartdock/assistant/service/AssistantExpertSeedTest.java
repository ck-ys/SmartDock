package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.domain.vo.AssistantExpertListVo;
import com.smartdock.assistant.domain.vo.AssistantExpertVo;
import com.smartdock.assistant.mapper.AssistantExpertReviewMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.support.ExpertSnapshotCodec;
import org.apache.ibatis.annotations.Insert;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 3 个预置专家幂等种子（专家模式一期）：重复启动不重复插入、不覆盖已有行；
 * snapshot_sha256 与 published_snapshot 规范 JSON 重算一致；字段口径固定。
 */
@Tag("local")
class AssistantExpertSeedTest {

    private static final String TENANT = "t1";

    private final AssistantSubagentDefMapper defMapper = mock(AssistantSubagentDefMapper.class);
    private final AssistantExpertService service =
        new AssistantExpertService(defMapper, mock(AssistantExpertReviewMapper.class));
    private final Map<String, AssistantSubagentDef> db = new LinkedHashMap<>();

    private void wireInMemoryMapper() {
        when(defMapper.selectBySlug(eq(TENANT), anyString()))
            .thenAnswer(inv -> db.get(inv.getArgument(1)));
        when(defMapper.insertExpertSeed(any())).thenAnswer(inv -> {
            AssistantSubagentDef d = inv.getArgument(0);
            if (db.containsKey(d.getSlug())) {
                return 0;
            }
            db.put(d.getSlug(), d);
            return 1;
        });
    }

    @Test
    void 跑两遍只有三份_字段与快照哈希符合口径() {
        wireInMemoryMapper();

        service.seedBuiltinExperts(TENANT);
        service.seedBuiltinExperts(TENANT);

        assertThat(db).containsOnlyKeys("contract-review", "weekly-report", "policy-qa");
        verify(defMapper, times(3)).insertExpertSeed(any());

        ArgumentCaptor<AssistantSubagentDef> cap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper, times(3)).insertExpertSeed(cap.capture());
        List<AssistantSubagentDef> inserted = new ArrayList<>(cap.getAllValues());

        for (AssistantSubagentDef d : inserted) {
            assertThat(d.getTenantId()).isEqualTo(TENANT);
            assertThat(d.getBuiltin()).isEqualTo("1");
            assertThat(d.getPublishStatus()).isEqualTo("shared");
            assertThat(d.getOwnerId()).isEqualTo(0L);
            assertThat(d.getSourceKind()).isEqualTo("builtin");
            assertThat(d.getEnabled()).isEqualTo("1");
            assertThat(d.getVersion()).isEqualTo(1);
            assertThat(d.getDelFlag()).isEqualTo("0");
            assertThat(d.getModelConfigId()).isNull();
            assertThat(d.getThinkTier()).isNull();
            assertThat(d.getToolsMode()).isEqualTo("custom");
            assertThat(d.getAllowedTools())
                .isEqualTo("[\"read_file\",\"grep_files\",\"glob_files\",\"list_files\",\"doc_toolbox\"]");
            assertThat(d.getQuickPrompts()).isNotBlank();
            assertThat(d.getPublishedSnapshot()).isNotBlank();
            assertThat(d.getSnapshotSha256()).hasSize(64)
                .isEqualTo(ExpertSnapshotCodec.sha256(ExpertSnapshotCodec.canonicalize(d.getPublishedSnapshot())));
            assertThat(d.getPublishedAt()).isNotNull();

            int promptLen = d.getSystemPrompt().codePointCount(0, d.getSystemPrompt().length());
            assertThat(promptLen).as("%s 人设字数须 150–300", d.getSlug()).isBetween(150, 300);
        }
        assertThat(inserted).extracting(AssistantSubagentDef::getSlug)
            .containsExactlyInAnyOrder("contract-review", "weekly-report", "policy-qa");
        assertThat(inserted).extracting(AssistantSubagentDef::getCategory)
            .containsExactlyInAnyOrder("法务合规", "办公效率", "行政人事");
    }

    @Test
    void 已存在或被租户改过的行不覆盖() {
        wireInMemoryMapper();
        AssistantSubagentDef modified = new AssistantSubagentDef();
        modified.setId(1L);
        modified.setTenantId(TENANT);
        modified.setSlug("contract-review");
        modified.setName("租户改过的名字");
        modified.setPublishStatus("shared");
        modified.setDelFlag("0");
        db.put("contract-review", modified);

        service.seedBuiltinExperts(TENANT);

        assertThat(db.get("contract-review").getName()).isEqualTo("租户改过的名字");
        assertThat(db).containsOnlyKeys("contract-review", "weekly-report", "policy-qa");
        verify(defMapper, times(2)).insertExpertSeed(any());
    }

    @Test
    void 新租户首次读列表懒补3个预置_第二次不重复插入() {
        String fresh = "t-new";
        when(defMapper.selectBySlug(eq(fresh), anyString()))
            .thenAnswer(inv -> db.get(inv.getArgument(1)));
        when(defMapper.insertExpertSeed(any())).thenAnswer(inv -> {
            AssistantSubagentDef d = inv.getArgument(0);
            if (db.containsKey(d.getSlug())) {
                return 0;
            }
            db.put(d.getSlug(), d);
            return 1;
        });
        when(defMapper.selectByTenant(fresh)).thenAnswer(inv -> new ArrayList<>(db.values()));

        AssistantExpertListVo first = service.listExperts(fresh, false, null, null, null);
        assertThat(first.items()).extracting(AssistantExpertVo::slug)
            .containsExactlyInAnyOrder("contract-review", "weekly-report", "policy-qa");
        verify(defMapper, times(3)).insertExpertSeed(any());

        AssistantExpertListVo second = service.listExperts(fresh, false, null, null, null);
        assertThat(second.items()).hasSize(3);
        verify(defMapper, times(3)).insertExpertSeed(any());
    }

    @Test
    void 懒补失败不拖垮列表_已有共享专家照常返回() {
        when(defMapper.selectBySlug(eq(TENANT), anyString()))
            .thenThrow(new RuntimeException("seed boom"));
        AssistantSubagentDef existing = new AssistantSubagentDef();
        existing.setId(100L);
        existing.setTenantId(TENANT);
        existing.setSlug("existing-expert");
        existing.setName("已有专家");
        existing.setColor("#2f5fd0");
        existing.setPublishStatus("shared");
        existing.setBuiltin("0");
        existing.setEnabled("1");
        existing.setDelFlag("0");
        when(defMapper.selectByTenant(TENANT)).thenReturn(List.of(existing));

        AssistantExpertListVo out = service.listExperts(TENANT, false, null, null, null);

        assertThat(out.items()).extracting(AssistantExpertVo::slug).containsExactly("existing-expert");
        verify(defMapper, times(0)).insertExpertSeed(any());
    }

    @Test
    void 种子插入SQL含专家新列与jsonb强转() throws Exception {
        Insert insert = AssistantSubagentDefMapper.class
            .getMethod("insertExpertSeed", AssistantSubagentDef.class)
            .getAnnotation(Insert.class);
        String sql = String.join(" ", insert.value());
        assertThat(sql).contains("category", "tags", "quick_prompts", "publish_status", "owner_id",
                "source_kind", "version", "published_snapshot", "snapshot_sha256", "lock_version",
                "published_at")
            .contains("tags}::jsonb", "quickPrompts}::jsonb", "publishedSnapshot}::jsonb")
            .contains("ON CONFLICT DO NOTHING");
    }

    @Test
    void 预置专家仅用约定工具白名单() {
        wireInMemoryMapper();
        service.seedBuiltinExperts(TENANT);
        for (AssistantSubagentDef d : db.values()) {
            var snap = ExpertSnapshotCodec.verify(d.getPublishedSnapshot(), d.getSnapshotSha256());
            assertThat(snap.allowedTools()).containsExactly(
                "read_file", "grep_files", "glob_files", "list_files", "doc_toolbox");
            assertThat(snap.tags()).hasSizeBetween(2, 3);
            assertThat(snap.quickPrompts()).hasSize(3);
            assertThat(snap.slug()).isEqualTo(d.getSlug());
            assertThat(snap.systemPrompt()).isEqualTo(d.getSystemPrompt());
        }
    }

    @Test
    void 预置工具白名单能过专家写入口校验_不靠种子绕过() {
        // 2026-12-22 复核：写入口曾按子体安全带清单校验（不含 doc_toolbox），种子绕过校验直插 → 预置专家 API 保存 400
        wireInMemoryMapper();
        service.seedBuiltinExperts(TENANT);
        for (AssistantSubagentDef d : db.values()) {
            List<String> tools = AssistantSubagentDefService.parseAllowedTools(d.getAllowedTools());
            assertThat(tools).contains("doc_toolbox");
            assertThat(AssistantSubagentDefService.normalizeExpertAllowedTools(tools)).containsExactlyElementsOf(tools);
        }
    }

    // ---- 2026-12-22 补：ON CONFLICT 路径 / 空租户 / 排序与口径 ----

    @Test
    void 先查为空但插入冲突返回0_ON_CONFLICT吸收并发不报错() {
        when(defMapper.selectBySlug(eq(TENANT), anyString())).thenReturn(null);
        when(defMapper.insertExpertSeed(any())).thenReturn(0);

        service.seedBuiltinExperts(TENANT);
        service.seedBuiltinExperts(TENANT);

        // 每次都尝试插入（3×2），冲突由 DB 的 ON CONFLICT DO NOTHING 吸收；不抛异常、不覆盖
        verify(defMapper, times(6)).insertExpertSeed(any());
    }

    @Test
    void 空租户不写种子且不查库() {
        service.seedBuiltinExperts(null);
        service.seedBuiltinExperts("");
        service.seedBuiltinExperts("   ");
        service.ensureBuiltinExperts(" ");

        org.mockito.Mockito.verifyNoInteractions(defMapper);
    }

    @Test
    void 预置专家排序值与工具口径固定() {
        wireInMemoryMapper();
        service.seedBuiltinExperts(TENANT);
        Map<String, AssistantSubagentDef> bySlug = new LinkedHashMap<>();
        for (AssistantSubagentDef d : db.values()) {
            bySlug.put(d.getSlug(), d);
        }

        assertThat(bySlug.get("contract-review").getSort()).isEqualTo(10);
        assertThat(bySlug.get("weekly-report").getSort()).isEqualTo(11);
        assertThat(bySlug.get("policy-qa").getSort()).isEqualTo(12);
        assertThat(bySlug.get("contract-review").getColor()).isEqualTo("#d97706");
        assertThat(bySlug.get("weekly-report").getColor()).isEqualTo("#1f8a5b");
        assertThat(bySlug.get("policy-qa").getColor()).isEqualTo("#7c3aed");
        for (AssistantSubagentDef d : bySlug.values()) {
            assertThat(d.getInjectConventions()).isEqualTo("0");
            assertThat(d.getToolsMode()).isEqualTo("custom");
            assertThat(ExpertSnapshotCodec.parseStringList(d.getQuickPrompts())).hasSize(3);
            assertThat(ExpertSnapshotCodec.parseStringList(d.getTags())).hasSize(3);
        }
    }
}
