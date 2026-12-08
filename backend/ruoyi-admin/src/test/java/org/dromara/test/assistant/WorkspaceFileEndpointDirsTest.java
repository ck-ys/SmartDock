package org.dromara.test.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.controller.AssistantWorkspaceFileController;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.service.WorkspaceFileService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * 清单端点加 {@code dirs}（运行环境与文档工具链板 R6-1，2026-12-08）：
 * <ul>
 *   <li>GET /assistant/workspace/file/list 回 {@code data.files}（老形状的数组挪进 files 字段）
 *       ＋ {@code data.dirs}（目录清单：path / files / dirs / createdByAssistant / createdAt）；</li>
 *   <li><b>老字段一个不少</b>：files 数组每一行仍是 path / name / ext / bytes / lines / version /
 *       modifiedAt / original——老前端消费的字段一个都不掉（回归断言）；</li>
 *   <li>归属与老接口同口径：不是本人的会话照样 404。</li>
 * </ul>
 */
@Tag("local")
class WorkspaceFileEndpointDirsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ROOT = "/assistant/workspace/file";
    private static final String TENANT = "000000";
    private static final Long OWNER = 1L;
    private static final String THREAD = "th-dirs";

    private static MockMvc mvc(Path base) {
        AssistantConversationMapper mapper = Mockito.mock(AssistantConversationMapper.class);
        AssistantConversation own = new AssistantConversation();
        own.setUserId(OWNER);
        Mockito.when(mapper.selectByThread(TENANT, THREAD)).thenReturn(own);
        WorkspaceFileService service = new WorkspaceFileService(mapper, base);
        AssistantWorkspaceFileController controller = new AssistantWorkspaceFileController(service) {
            @Override
            protected String tenantId() {
                return TENANT;
            }

            @Override
            protected Long userId() {
                return OWNER;
            }
        };
        return MockMvcBuilders.standaloneSetup(controller).build();
    }

    private static JsonNode body(MvcResult r) throws Exception {
        return JSON.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    void listReturnsDirsAndKeepsEveryOldFileField(@TempDir Path base) throws Exception {
        WorkspaceStore store = new WorkspaceStore(base, TENANT, OWNER, THREAD);
        // 助手写 scripts/a.py：write_file 自动建 scripts 目录并记录「谁建的」
        store.write("scripts/a.py", "print('x')\n");
        Files.createDirectories(store.sessionDir().resolve("empty"));    // 用户手工建的空目录

        MvcResult r = mvc(base).perform(get(ROOT + "/list").param("threadId", THREAD)).andReturn();

        assertEquals(200, r.getResponse().getStatus());
        JsonNode data = body(r).path("data");
        JsonNode files = data.path("files");
        assertTrue(files.isArray(), "老形状的文件数组挪到 data.files");
        assertEquals(1, files.size());
        JsonNode row = files.get(0);
        // 老字段一个不少（回归）
        assertEquals("scripts/a.py", row.path("path").asText());
        assertEquals("a.py", row.path("name").asText());
        assertEquals("py", row.path("ext").asText());
        assertTrue(row.has("bytes"));
        assertTrue(row.has("lines"));
        assertTrue(row.has("version"));
        assertTrue(row.has("modifiedAt"));
        assertTrue(row.has("original"));

        JsonNode dirs = data.path("dirs");
        assertTrue(dirs.isArray(), "清单端点返回 dirs 数组");
        assertEquals(2, dirs.size(), "空目录也要在（empty）＋ 助手建的（scripts）");
        JsonNode scripts = null;
        JsonNode empty = null;
        for (JsonNode d : dirs) {
            if ("scripts".equals(d.path("path").asText())) {
                scripts = d;
            }
            if ("empty".equals(d.path("path").asText())) {
                empty = d;
            }
        }
        assertTrue(scripts != null && empty != null, "dirs 里要有 scripts 与 empty");
        assertEquals(1, scripts.path("files").asInt());
        assertTrue(scripts.path("createdByAssistant").asBoolean(), "write_file 建的目录带「谁建的」记录");
        assertFalse(scripts.path("createdAt").asText().isBlank());
        assertTrue(scripts.has("dirs"));
        assertEquals(0, empty.path("files").asInt());
        assertFalse(empty.path("createdByAssistant").asBoolean());
    }

    @Test
    void listOwnershipCheckIsUnchanged(@TempDir Path base) throws Exception {
        WorkspaceStore store = new WorkspaceStore(base, TENANT, OWNER, THREAD);
        store.write("a.md", "x\n");

        // 归属防线不在本批改动面：接口层照旧对「不是本人的会话」回 404（回归）
        AssistantConversationMapper mapper = Mockito.mock(AssistantConversationMapper.class);
        Mockito.when(mapper.selectByThread(TENANT, THREAD)).thenReturn(null);
        WorkspaceFileService service = new WorkspaceFileService(mapper, base);
        AssistantWorkspaceFileController controller = new AssistantWorkspaceFileController(service) {
            @Override
            protected String tenantId() {
                return TENANT;
            }

            @Override
            protected Long userId() {
                return OWNER;
            }
        };
        MockMvc stranger = MockMvcBuilders.standaloneSetup(controller).build();
        assertEquals(404, stranger.perform(get(ROOT + "/list").param("threadId", THREAD))
            .andReturn().getResponse().getStatus());
    }
}
