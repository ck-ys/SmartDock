package com.smartdock.market;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.market.support.ExtensionManifestValidator;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * OfficialCatalogSchemaTest（平台转向 B6）：官方清单逐项校验。
 *
 * <p>清单里的每一项都必须过得了对应处理器的校验（技能标识正则 / 说明非空 ≤1024 /
 * 正文非空 ≤20000 / 连接器服务名正则与 URL 形态 / 色板取值），且守住市场范围口径：
 * 条目 ≥6、三类都要有、kind 全在三值内、name/summary/tags 不含五个业务模块名——
 * 搜「画像 / 计费 / 风控 / 任务中心 / 文件安全」在市场里必然为空，清单里就不能埋这些词。</p>
 *
 * @author smartdock
 */
@Tag("local")
class OfficialCatalogSchemaTest {

    private static final List<String> BUSINESS_MODULE_NAMES =
        List.of("画像", "计费", "风控", "任务中心", "文件安全");

    @Test
    void 官方清单_每一项都过得了处理器同款校验() throws Exception {
        String text = readCatalog();
        JsonNode root = new ObjectMapper().readTree(text);
        assertTrue(root.path("source").path("key").asText().equals("official"), "官方源 key 固定 official");
        List<com.smartdock.market.domain.SysExtension> items = ExtensionManifestValidator.parseManifest(text);
        assertEquals(root.withArray("extensions").size(), items.size(), "校验不该丢条目");
        assertTrue(items.size() >= 6, "官方策展至少 6 项，当前只有 " + items.size());
    }

    @Test
    void 官方清单_三类扩展都要有() throws Exception {
        List<com.smartdock.market.domain.SysExtension> items =
            ExtensionManifestValidator.parseManifest(readCatalog());
        Set<String> kinds = new HashSet<>();
        items.forEach(i -> kinds.add(i.getKind()));
        assertTrue(kinds.contains(com.smartdock.market.domain.SysExtension.KIND_SKILL_PACK), "缺技能包");
        assertTrue(kinds.contains(com.smartdock.market.domain.SysExtension.KIND_CONNECTOR), "缺连接器");
        assertTrue(kinds.contains(com.smartdock.market.domain.SysExtension.KIND_THEME), "缺主题");
    }

    @Test
    void 官方清单_任何条目都不沾业务模块名() throws Exception {
        List<com.smartdock.market.domain.SysExtension> items =
            ExtensionManifestValidator.parseManifest(readCatalog());
        for (var item : items) {
            String hay = String.join("|", item.getName(), item.getSummary() == null ? "" : item.getSummary(),
                item.getTags() == null ? "" : item.getTags());
            for (String module : BUSINESS_MODULE_NAMES) {
                assertTrue(!hay.contains(module),
                    "「" + item.getExtKey() + "」的名称/摘要/标签里出现业务模块名「" + module + "」——"
                        + "业务模块只走「业务模块」页开关，市场搜索口径是不出现它们");
            }
        }
    }

    @Test
    void 官方清单_连接器模板都是只读且禁用语义_技能包说明与正文齐全() throws Exception {
        JsonNode items = new ObjectMapper().readTree(readCatalog()).withArray("extensions");
        for (JsonNode item : items) {
            String extKey = item.path("extKey").asText();
            JsonNode payload = item.get("payload");
            if ("CONNECTOR".equals(item.path("kind").asText())) {
                assertTrue(payload.path("readOnly").asBoolean(false), "「" + extKey + "」连接器模板必须只读");
                String url = payload.path("url").asText();
                assertTrue(url.startsWith("https://") || url.startsWith("http://"), "「" + extKey + "」地址形态不对");
            }
            if ("SKILL_PACK".equals(item.path("kind").asText())) {
                for (JsonNode skill : payload.withArray("skills")) {
                    assertTrue(!skill.path("description").asText().isBlank(), "「" + extKey + "」包内技能缺一句话说明");
                    assertTrue(skill.path("body").asText().length() >= 200,
                        "「" + extKey + "」包内 " + skill.path("skillId").asText()
                            + " 的正文太短，当不成可执行指令（≥200 字）");
                }
            }
        }
    }

    @Test
    void 官方清单_连接器地址都是回环占位_开箱能装() throws Exception {
        JsonNode items = new ObjectMapper().readTree(readCatalog()).withArray("extensions");
        for (JsonNode item : items) {
            if (!"CONNECTOR".equals(item.path("kind").asText())) {
                continue;
            }
            String extKey = item.path("extKey").asText();
            String url = item.path("payload").path("url").asText();
            String host = java.net.URI.create(url).getHost();
            assertTrue("127.0.0.1".equals(host) || "localhost".equals(host),
                "「" + extKey + "」的示例地址主机是 " + host
                    + "：官方模板必须开箱能装（默认 host 白名单只放行本机）");
        }
    }

    private static String readCatalog() throws Exception {
        try (var in = OfficialCatalogSchemaTest.class.getResourceAsStream("/market/official-catalog.json")) {
            assertTrue(in != null, "classpath 上找不到 market/official-catalog.json");
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }
}
