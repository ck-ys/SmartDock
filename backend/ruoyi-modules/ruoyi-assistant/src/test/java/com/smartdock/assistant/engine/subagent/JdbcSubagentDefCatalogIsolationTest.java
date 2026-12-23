package com.smartdock.assistant.engine.subagent;

import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.service.AssistantSubagentDefService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 派活目录严格隔离（专家模式一期修订）：只列 enabled='1' 且 publish_status IS NULL 的纯派活定义；
 * 任何非 NULL 发布态（draft / pending / shared / rejected / disabled）都是专家，不进派活目录、
 * 不可派活；既有 2 个内置子智能体（publish_status NULL）照常可派活。
 */
@Tag("local")
class JdbcSubagentDefCatalogIsolationTest {

    private static final String TENANT = "t1";

    private static AssistantSubagentDef row(String slug, String builtin, String enabled,
                                            String publishStatus) {
        AssistantSubagentDef d = new AssistantSubagentDef();
        d.setId((long) Math.abs(slug.hashCode()));
        d.setTenantId(TENANT);
        d.setSlug(slug);
        d.setName(slug);
        d.setColor("#2f5fd0");
        d.setToolsMode("all");
        d.setAllowedTools("[]");
        d.setSystemPrompt("提示");
        d.setInjectConventions("0");
        d.setEnabled(enabled);
        d.setBuiltin(builtin);
        d.setPublishStatus(publishStatus);
        d.setDelFlag("0");
        return d;
    }

    private JdbcSubagentDefCatalog catalog(List<AssistantSubagentDef> rows) {
        AssistantSubagentDefMapper mapper = mock(AssistantSubagentDefMapper.class);
        AssistantSubagentDefService service = mock(AssistantSubagentDefService.class);
        when(mapper.selectByTenant(TENANT)).thenReturn(rows);
        return new JdbcSubagentDefCatalog(mapper, service);
    }

    @Test
    void 任何非null发布态都不进目录_只有纯派活定义可派活() {
        JdbcSubagentDefCatalog catalog = catalog(List.of(
            row("general-purpose", "1", "1", null),
            row("explore", "1", "1", null),
            row("draft-one", "0", "1", "draft"),
            row("pending-one", "0", "1", "pending"),
            row("rejected-one", "0", "1", "rejected"),
            row("disabled-one", "0", "1", "disabled"),
            row("shared-one", "0", "1", "shared"),
            row("shared-off", "0", "0", "shared"),
            row("null-off", "0", "0", null)));

        List<SubagentDefSnapshot> out = catalog.listEnabled(TENANT);

        assertThat(out).extracting(SubagentDefSnapshot::slug)
            .containsExactly("general-purpose", "explore");
        // 既有 2 个内置派活定义仍是 publish_status NULL 且可派活
        assertThat(out).filteredOn(SubagentDefSnapshot::builtin)
            .extracting(SubagentDefSnapshot::slug)
            .containsExactly("general-purpose", "explore");
    }

    @Test
    void 派活查找与可用名单只出现目录内定义() {
        JdbcSubagentDefCatalog catalog = catalog(List.of(
            row("general-purpose", "1", "1", null),
            row("explore", "1", "1", null),
            row("draft-one", "0", "1", "draft"),
            row("shared-one", "0", "1", "shared")));
        List<SubagentDefSnapshot> defs = catalog.listEnabled(TENANT);

        assertThat(DispatchSubagentTools.findDef(defs, "general-purpose")).isNotNull();
        assertThat(DispatchSubagentTools.findDef(defs, "explore")).isNotNull();
        assertThat(DispatchSubagentTools.findDef(defs, "shared-one")).isNull();
        assertThat(DispatchSubagentTools.findDef(defs, "draft-one")).isNull();
        String available = DispatchSubagentTools.availableText(defs);
        assertThat(available).contains("general-purpose").contains("explore");
        assertThat(available).doesNotContain("shared-one").doesNotContain("draft-one");
    }
}
