package com.smartdock.assistant.engine.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.vo.AssistantSkillLibraryVo;
import io.agentscope.core.tool.Tool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Q9（2026-12-17）：聊天里只读查询技能库工具 search_skill_library。
 *
 * <p>钉住：①工具名与方法名字固定、描述含「只查询，不能安装；安装必须由用户确认后调用服务端接口」；
 * ②JSON 结构与字段（ok/tenantId/items[]，字段缺失回空串/false）；③query 过滤与最多 20 条；
 * ④只读（未绑数据源只回空清单、不抛错）。</p>
 */
@Tag("local")
class SkillLibrarySearchToolQ9Test {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static ToolIdentity member(String tenantId) {
        return new ToolIdentity(7001L, tenantId, ToolIdentity.LEVEL_MEMBER, null);
    }

    private static AssistantSkillLibraryVo.SearchItemVo item(String skillId, String name, String desc,
                                                              boolean scripts, boolean mcp, String mode) {
        return new AssistantSkillLibraryVo.SearchItemVo(skillId, name, desc, "official",
            "1.0.0", "abc123", scripts, mcp, scripts || mcp, "111111", "测试租户", mode);
    }

    @AfterEach
    void resetBridge() {
        SkillLibrarySearchTool.bind(null);
    }

    @Test
    void 工具名与方法名固定且描述写明只读不能安装() throws Exception {
        Method m = SkillLibrarySearchTool.class.getMethod("searchSkillLibrary", String.class);
        Tool tool = m.getAnnotation(Tool.class);
        assertThat(tool).as("@Tool 注解必须存在").isNotNull();
        assertThat(tool.name()).isEqualTo("search_skill_library");
        assertThat(tool.readOnly()).isTrue();
        assertThat(tool.description()).contains("只查询，不能安装；安装必须由用户确认后调用服务端接口");
    }

    @Test
    void 返回结构与installMode三态及字段缺失兜底() throws Exception {
        SkillLibrarySearchTool.bind((tenantId, query) -> new AssistantSkillLibraryVo.SearchSnapshotVo(
            tenantId, "测试租户", List.of(
            item("weekly-report", "写周报", "三步问法成稿", false, false, "self_install"),
            item("docx", "文档（Word）", "生成 Word 文档", true, false, "approval_required"),
            item("mcp-connector", "连接器", "连接外部服务 mcp server", false, true, "reject_direct"),
            // 字段缺失时回空串 / false，不报错
            new AssistantSkillLibraryVo.SearchItemVo(null, null, null, null,
                null, null, false, false, false, null, null, null))));

        String json = new SkillLibrarySearchTool(member("111111")).searchSkillLibrary(null);
        JsonNode root = JSON.readTree(json);
        assertThat(root.get("ok").asBoolean()).isTrue();
        assertThat(root.get("tenantId").asText()).isEqualTo("111111");
        JsonNode items = root.get("items");
        assertThat(items.isArray()).isTrue();
        assertThat(items).hasSize(4);

        JsonNode plain = items.get(0);
        assertThat(plain.get("skillId").asText()).isEqualTo("weekly-report");
        assertThat(plain.get("name").asText()).isEqualTo("写周报");
        assertThat(plain.get("description").asText()).isEqualTo("三步问法成稿");
        assertThat(plain.get("source").asText()).isEqualTo("official");
        assertThat(plain.get("version").asText()).isEqualTo("1.0.0");
        assertThat(plain.get("sha256").asText()).isEqualTo("abc123");
        assertThat(plain.get("hasScripts").asBoolean()).isFalse();
        assertThat(plain.get("requiresMcp").asBoolean()).isFalse();
        assertThat(plain.get("needsApproval").asBoolean()).isFalse();
        assertThat(plain.get("tenantId").asText()).isEqualTo("111111");
        assertThat(plain.get("tenantName").asText()).isEqualTo("测试租户");
        assertThat(plain.get("installMode").asText()).isEqualTo("self_install");
        // 必需字段齐（工单固定字段）
        assertThat(plain.has("skillId")).isTrue();
        assertThat(plain.has("description")).isTrue();
        assertThat(plain.has("source")).isTrue();
        assertThat(plain.has("version")).isTrue();
        assertThat(plain.has("sha256")).isTrue();
        assertThat(plain.has("hasScripts")).isTrue();
        assertThat(plain.has("requiresMcp")).isTrue();
        assertThat(plain.has("needsApproval")).isTrue();
        assertThat(plain.has("tenantId")).isTrue();
        assertThat(plain.has("tenantName")).isTrue();
        assertThat(plain.has("installMode")).isTrue();

        assertThat(items.get(1).get("installMode").asText()).isEqualTo("approval_required");
        assertThat(items.get(1).get("hasScripts").asBoolean()).isTrue();
        assertThat(items.get(1).get("needsApproval").asBoolean()).isTrue();
        assertThat(items.get(2).get("installMode").asText()).isEqualTo("reject_direct");
        assertThat(items.get(2).get("requiresMcp").asBoolean()).isTrue();

        JsonNode missing = items.get(3);
        assertThat(missing.get("skillId").asText()).isEmpty();
        assertThat(missing.get("name").asText()).isEmpty();
        assertThat(missing.get("description").asText()).isEmpty();
        assertThat(missing.get("source").asText()).isEmpty();
        assertThat(missing.get("version").asText()).isEmpty();
        assertThat(missing.get("sha256").asText()).isEmpty();
        assertThat(missing.get("tenantId").asText()).as("字段缺失回空串").isEmpty();
        assertThat(missing.get("tenantName").asText()).isEmpty();
        assertThat(missing.get("installMode").asText()).isEmpty();
        assertThat(missing.get("hasScripts").asBoolean()).isFalse();
        assertThat(missing.get("requiresMcp").asBoolean()).isFalse();
        assertThat(missing.get("needsApproval").asBoolean()).isFalse();
    }

    @Test
    void 按query过滤按id名称描述且最多返回20条() throws Exception {
        List<AssistantSkillLibraryVo.SearchItemVo> many = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            many.add(item("skill-" + i, "技能" + i, i == 3 ? "special-needle" : "普通说明",
                false, false, "self_install"));
        }
        many.add(item("docx", "文档（Word）", "生成 Word", true, false, "approval_required"));
        SkillLibrarySearchTool.bind((tenantId, query) ->
            new AssistantSkillLibraryVo.SearchSnapshotVo(tenantId, "测试租户", many));

        SkillLibrarySearchTool tool = new SkillLibrarySearchTool(member("111111"));
        JsonNode all = JSON.readTree(tool.searchSkillLibrary(""));
        assertThat(all.get("items")).hasSize(SkillLibrarySearchTool.MAX_ITEMS);
        assertThat(SkillLibrarySearchTool.MAX_ITEMS).isEqualTo(20);
        assertThat(all.get("items").get(0).get("skillId").asText()).isEqualTo("skill-0");

        JsonNode byId = JSON.readTree(tool.searchSkillLibrary("DOCX"));
        assertThat(byId.get("items")).hasSize(1);
        assertThat(byId.get("items").get(0).get("skillId").asText()).isEqualTo("docx");

        JsonNode byDesc = JSON.readTree(tool.searchSkillLibrary("needle"));
        assertThat(byDesc.get("items")).hasSize(1);
        assertThat(byDesc.get("items").get(0).get("skillId").asText()).isEqualTo("skill-3");

        JsonNode byName = JSON.readTree(tool.searchSkillLibrary("技能 7"));
        assertThat(byName.get("items")).hasSize(0); // "技能7" 无空格，含空格不命中
        JsonNode byName2 = JSON.readTree(tool.searchSkillLibrary("技能7"));
        assertThat(byName2.get("items")).hasSize(1);
        assertThat(byName2.get("items").get(0).get("skillId").asText()).isEqualTo("skill-7");

        JsonNode none = JSON.readTree(tool.searchSkillLibrary("不存在的关键词"));
        assertThat(none.get("items")).hasSize(0);
        assertThat(none.get("ok").asBoolean()).isTrue();
    }

    @Test
    void 未绑定数据源或查询抛错时只回空清单不报错() throws Exception {
        // 默认 EMPTY 桥
        SkillLibrarySearchTool.bind(null);
        JsonNode empty = JSON.readTree(new SkillLibrarySearchTool(member("111111")).searchSkillLibrary("x"));
        assertThat(empty.get("ok").asBoolean()).isTrue();
        assertThat(empty.get("tenantId").asText()).isEqualTo("111111");
        assertThat(empty.get("items")).isEmpty();

        SkillLibrarySearchTool.bind((tenantId, query) -> {
            throw new RuntimeException("db down");
        });
        JsonNode failed = JSON.readTree(new SkillLibrarySearchTool(member("111111")).searchSkillLibrary(null));
        assertThat(failed.get("ok").asBoolean()).isTrue();
        assertThat(failed.get("items")).isEmpty();
    }
}
