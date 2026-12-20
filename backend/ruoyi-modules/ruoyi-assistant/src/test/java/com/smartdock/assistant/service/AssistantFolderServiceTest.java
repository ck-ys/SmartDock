package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.assistant.domain.gateway.RunStatusGateway;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantFolder;
import com.smartdock.assistant.domain.vo.AssistantFolderInfoVo;
import com.smartdock.assistant.domain.vo.AssistantFolderTaskCountVo;
import com.smartdock.assistant.domain.vo.AssistantFolderTaskVo;
import com.smartdock.assistant.domain.vo.AssistantFolderVo;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver.WorkspaceScope;
import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantFolderMapper;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 项目域（契约 §3.1–§3.6 / §4.5）纯单测：id / 名称 / 图标校验、73 个 Lucide 白名单、emoji 语法、
 * 项目列表 / 信息卡 / 任务列表 / 改名 / 置顶 / 归档 / 改图标 / ensureForWorkspace，以及
 * AssistantFolderMapper SQL 静态守卫（租户+用户谓词、无 ${}、保护清单只取三列、任务数不筛 status）。
 */
@Tag("local")
class AssistantFolderServiceTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final Long OTHER = 8L;
    private static final Long FOLDER_ID = 88L;

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
            AssistantConversation.class);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
            AssistantFolder.class);
    }

    // ── 纯函数：id / 名称 ─────────────────────────────────────────────

    @Test
    void requireFolderId_非正或空一律400() {
        for (Long bad : Arrays.asList(null, 0L, -1L, Long.MIN_VALUE)) {
            assertThatThrownBy(() -> AssistantFolderService.requireFolderId(bad))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> {
                    assertThat(((ServiceException) e).getCode()).isEqualTo(400);
                    assertThat(e.getMessage()).isEqualTo("项目编号不正确");
                });
        }
        assertThat(AssistantFolderService.requireFolderId(1L)).isEqualTo(1L);
        assertThat(AssistantFolderService.requireFolderId(Long.MAX_VALUE)).isEqualTo(Long.MAX_VALUE);
    }

    @Test
    void normalizeName_按码点计1到60_trim后返回() {
        assertThat(AssistantFolderService.normalizeName("  项目 A  ")).isEqualTo("项目 A");
        assertThat(AssistantFolderService.normalizeName("名")).isEqualTo("名");
        String sixty = "😀".repeat(60);
        assertThat(AssistantFolderService.normalizeName("  " + sixty + "  ")).isEqualTo(sixty);

        for (String bad : Arrays.asList(null, "", "   ", "名".repeat(61), "😀".repeat(61))) {
            assertThatThrownBy(() -> AssistantFolderService.normalizeName(bad))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> {
                    assertThat(((ServiceException) e).getCode()).isEqualTo(400);
                    assertThat(e.getMessage()).isEqualTo("项目名称须为 1-60 个字");
                });
        }
    }

    // ── 纯函数：图标白名单与 emoji ────────────────────────────────────

    @Test
    void lucide白名单73个含hammer且全部原样通过() {
        assertThat(AssistantFolderService.LUCIDE_WHITELIST).hasSize(73).contains("hammer", "folder", "zap");
        for (String key : AssistantFolderService.LUCIDE_WHITELIST) {
            String raw = "lucide:" + key;
            assertThat(AssistantFolderService.normalizeIcon(raw)).isEqualTo(raw);
        }
    }

    /**
     * 白名单逐个对账（契约 §3.6 冻结的 canonical 73 key）：只查「73 个 + 3 个 key」挡不住
     * 「换掉一个 key」；这里把整份清单钉死，改任何一个 key 都必须同时改这里和前端同步测试。
     */
    @Test
    void lucide白名单_与契约冻结的73个key逐个相等() {
        java.util.Set<String> expected = java.util.Set.of(
            "activity", "alarm-clock", "archive", "award", "bell", "book", "book-open", "bookmark", "box",
            "briefcase", "building", "calculator", "calendar", "camera", "check", "clipboard", "clock", "cloud",
            "code", "coffee", "compass", "database", "download", "file", "file-text", "filter", "flag", "folder",
            "gift", "globe", "graduation-cap", "hammer", "heart", "home", "image", "inbox", "key", "layers",
            "lightbulb", "link", "list", "lock", "mail", "map", "message-circle", "music", "package", "palette",
            "pen", "phone", "play", "puzzle", "refresh-cw", "rocket", "search", "server", "settings", "shield",
            "shopping-cart", "sparkles", "star", "tag", "target", "terminal", "trash-2", "trending-up", "upload",
            "user", "users", "video", "wallet", "wrench", "zap");
        assertThat(expected).hasSize(73);
        assertThat(AssistantFolderService.LUCIDE_WHITELIST)
            .as("后端白名单与契约冻结清单不一致：多了=%s 少了=%s",
                AssistantFolderService.LUCIDE_WHITELIST.stream().filter(k -> !expected.contains(k)).toList(),
                expected.stream().filter(k -> !AssistantFolderService.LUCIDE_WHITELIST.contains(k)).toList())
            .isEqualTo(expected);
    }

    @Test
    void normalizeIcon_空值与空白边界() {
        assertThat(AssistantFolderService.normalizeIcon(null)).isNull();
        assertThat(AssistantFolderService.normalizeIcon("")).isNull();
        // 非空空白不是「恢复默认」；也不是合法 emoji → 400
        assertThatThrownBy(() -> AssistantFolderService.normalizeIcon("  "))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
    }

    @Test
    void normalizeIcon_lucide非法向量一律400且文案区分() {
        assertThatThrownBy(() -> AssistantFolderService.normalizeIcon("lucide:"))
            .hasMessageContaining("图标名称格式不正确");
        assertThatThrownBy(() -> AssistantFolderService.normalizeIcon("lucide:UPPER"))
            .hasMessageContaining("图标名称格式不正确");
        assertThatThrownBy(() -> AssistantFolderService.normalizeIcon("lucide:a_b"))
            .hasMessageContaining("图标名称格式不正确");
        assertThatThrownBy(() -> AssistantFolderService.normalizeIcon("lucide:not-in-list"))
            .hasMessageContaining("图标名称不在可选范围内");
        assertThatThrownBy(() -> AssistantFolderService.normalizeIcon("lucide:hammer-not-listed"))
            .hasMessageContaining("图标名称不在可选范围内");
        assertThatThrownBy(() -> AssistantFolderService.normalizeIcon("lucide:" + "a".repeat(58)))
            .hasMessageContaining("图标值太长");
        // 73 白名单大小写敏感
        assertThatThrownBy(() -> AssistantFolderService.normalizeIcon("lucide:Hammer"))
            .hasMessageContaining("图标名称格式不正确");
    }

    @Test
    void normalizeIcon_合法emoji原样返回() {
        for (String ok : List.of("📁", "🚀", "❤️", "1️⃣", "#️⃣", "🇨🇳", "👨‍👩‍👧", "👍🏽",
            "🏴󠁧󠁢󠁥󠁮󠁧󠁿", "☺️")) {
            assertThat(AssistantFolderService.isValidEmoji(ok)).as("合法 emoji: " + ok).isTrue();
            assertThat(AssistantFolderService.normalizeIcon(ok)).isEqualTo(ok);
        }
    }

    @Test
    void normalizeIcon_非法emoji与危险串一律400() {
        for (String bad : List.of("abc", "<svg>", "javascript:alert(1)", "\u0001", "😀\u200D",
            "\u200D😀", "\uFE0F", "😀\u200D\u200D😀", "😀\u200D", "😀😀", " 📁 ", "📁 ", "😀".repeat(17),
            "a".repeat(65))) {
            assertThat(AssistantFolderService.isValidEmoji(bad)).as("非法 emoji: " + bad).isFalse();
            assertThatThrownBy(() -> AssistantFolderService.normalizeIcon(bad))
                .as("非法图标: " + bad)
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> {
                    assertThat(((ServiceException) e).getCode()).isEqualTo(400);
                    assertThat(e.getMessage()).isIn("图标太长：最多 16 个字符", "图标格式不正确：请选择表情或内置图标");
                });
        }
        // 肤色只能跟在 modifier base 后：孤立肤色已覆盖；非 base 后跟肤色不吞（被当第二元素 → 非法）
        assertThat(AssistantFolderService.isValidEmoji("📁🏽")).isFalse();
        // 控制字符 / 长串长度边界
        assertThatThrownBy(() -> AssistantFolderService.normalizeIcon("a".repeat(70)))
            .hasMessageContaining("图标太长");
    }

    // ── 服务：列表 / 信息卡 / 任务 / 写操作 ────────────────────────────

    private final AssistantFolderMapper folderMapper = mock(AssistantFolderMapper.class);
    private final AssistantConversationMapper conversationMapper = mock(AssistantConversationMapper.class);
    private final AssistantWorkspaceScopeResolver scopeResolver = mock(AssistantWorkspaceScopeResolver.class);
    private final RunStatusGateway runStatusGateway = mock(RunStatusGateway.class);
    private final WorkspaceManager workspaceManager = mock(WorkspaceManager.class);

    private AssistantFolderService svc() {
        return new AssistantFolderService(folderMapper, conversationMapper, scopeResolver,
            runStatusGateway, workspaceManager);
    }

    private static AssistantFolder folder(Long id, String name, String workspaceKey, String pinned,
                                         String archived, String icon, Date createTime, Date updateTime) {
        AssistantFolder f = new AssistantFolder();
        f.setId(id);
        f.setTenantId(TENANT);
        f.setUserId(USER);
        f.setName(name);
        f.setWorkspaceKey(workspaceKey);
        f.setIsPinned(pinned);
        f.setIsArchived(archived);
        f.setIcon(icon);
        f.setCreateTime(createTime);
        f.setUpdateTime(updateTime);
        f.setDelFlag("0");
        return f;
    }

    private static WorkspaceScope scope(AssistantFolder folder) {
        return new WorkspaceScope(folder.getWorkspaceKey(), null, folder.getId(),
            "1".equals(folder.getIsArchived()), folder);
    }

    private static AssistantFolderTaskCountVo count(Long folderId, long n) {
        AssistantFolderTaskCountVo vo = new AssistantFolderTaskCountVo();
        vo.setFolderId(folderId);
        vo.setTaskCount(n);
        return vo;
    }

    @Test
    void listFolders_填任务数与updatedAt且不回传workspaceKey() {
        Date t1 = new Date(1000L);
        Date t2 = new Date(2000L);
        AssistantFolder a = folder(1L, "A", "wk-a", "1", "0", "📁", t1, t2);
        AssistantFolder b = folder(2L, "B", "wk-b", "0", "0", null, t1, null);
        when(folderMapper.selectListForUser(TENANT, USER, false)).thenReturn(List.of(a, b));
        when(folderMapper.countTasksByFolderIds(TENANT, USER, List.of(1L, 2L)))
            .thenReturn(List.of(count(1L, 3L), count(2L, 1L)));

        List<AssistantFolderVo> out = svc().listFolders(TENANT, USER, false);

        assertThat(out).hasSize(2);
        AssistantFolderVo va = out.get(0);
        assertThat(va.getId()).isEqualTo(1L);
        assertThat(va.getName()).isEqualTo("A");
        assertThat(va.getIcon()).isEqualTo("📁");
        assertThat(va.isPinned()).isTrue();
        assertThat(va.isArchived()).isFalse();
        assertThat(va.getTaskCount()).isEqualTo(3L);
        assertThat(va.getUpdatedAt()).isEqualTo(t2);
        assertThat(out.get(1).getUpdatedAt()).isEqualTo(t1);
        assertThat(out.get(1).getTaskCount()).isEqualTo(1L);
        // VO 不暴露 workspace_key / 磁盘路径（字段名检查）
        assertThat(Arrays.stream(AssistantFolderVo.class.getDeclaredFields())
            .map(java.lang.reflect.Field::getName).toList())
            .doesNotContain("workspaceKey", "workspace_key", "path", "dir");
    }

    @Test
    void listFolders_空列表不查任务数_includeArchived透传() {
        when(folderMapper.selectListForUser(TENANT, USER, true)).thenReturn(List.of());
        assertThat(svc().listFolders(TENANT, USER, true)).isEmpty();
        verify(folderMapper, never()).countTasksByFolderIds(anyString(), anyLong(), any());
        verify(folderMapper).selectListForUser(TENANT, USER, true);
    }

    @Test
    void folderInfo_真实扫描项目共享目录统计文件数与字节(@TempDir Path base) throws Exception {
        Date t = new Date(5000L);
        AssistantFolder f = folder(FOLDER_ID, "项目 A", "wk-shared", "0", "0", "lucide:folder", t, null);
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID)).thenReturn(scope(f));
        when(workspaceManager.getWorkspace()).thenReturn(base);
        Path dir = WorkspacePaths.sessionDir(base, TENANT, USER, "wk-shared");
        Files.createDirectories(dir.resolve("sub"));
        Files.writeString(dir.resolve("a.txt"), "hello\n", StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("sub/b.md"), "世界", StandardCharsets.UTF_8);

        AssistantFolderInfoVo vo = svc().folderInfo(TENANT, USER, FOLDER_ID);

        assertThat(vo.getId()).isEqualTo(FOLDER_ID);
        assertThat(vo.getName()).isEqualTo("项目 A");
        assertThat(vo.getIcon()).isEqualTo("lucide:folder");
        assertThat(vo.getLocationLabel()).isEqualTo("项目文件夹");
        assertThat(vo.getFileCount()).isEqualTo(2);
        assertThat(vo.getTotalBytes()).isEqualTo(6L + 6L);
        assertThat(vo.getUpdatedAt()).isEqualTo(t);
    }

    @Test
    void folderInfo_项目目录尚未创建返回真实空清单_读盘失败500不返回假0(@TempDir Path base) {
        AssistantFolder f = folder(FOLDER_ID, "空项目", "wk-missing", "0", "0", null, new Date(1L), null);
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID)).thenReturn(scope(f));
        when(workspaceManager.getWorkspace()).thenReturn(base);

        AssistantFolderInfoVo empty = svc().folderInfo(TENANT, USER, FOLDER_ID);
        assertThat(empty.getFileCount()).isZero();
        assertThat(empty.getTotalBytes()).isZero();

        when(workspaceManager.getWorkspace()).thenThrow(new IllegalStateException("disk boom"));
        assertThatThrownBy(() -> svc().folderInfo(TENANT, USER, FOLDER_ID))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getCode()).isEqualTo(500);
                assertThat(e.getMessage()).isEqualTo("读取项目文件统计失败，请稍后重试");
            });
    }

    @Test
    void folderInfo_项目不存在或异主404_id非法400不查库() {
        when(scopeResolver.resolveByFolder(TENANT, USER, FOLDER_ID))
            .thenThrow(WorkspaceFileException.notFound("项目不存在或无权访问"));
        assertThatThrownBy(() -> svc().folderInfo(TENANT, USER, FOLDER_ID))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getCode()).isEqualTo(404);
                assertThat(e.getMessage()).isEqualTo("项目不存在或无权访问");
            });
        assertThatThrownBy(() -> svc().folderInfo(TENANT, USER, 0L))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        verify(scopeResolver, never()).resolveByFolder(anyString(), anyLong(), eq(0L));
        verifyNoInteractions(folderMapper);
    }

    @Test
    void listTasks_排序含NULLS_LAST_limit封顶100_offset非负_归档与运行态正确() {
        AssistantFolder f = folder(FOLDER_ID, "项目 A", "wk-a", "0", "0", null, null, null);
        when(folderMapper.selectOwned(TENANT, USER, FOLDER_ID)).thenReturn(f);
        AssistantConversation running = new AssistantConversation();
        running.setId(1L);
        running.setThreadId("th-1");
        running.setTitle("任务1");
        running.setStatus("ACTIVE");
        running.setFolderId(FOLDER_ID);
        AssistantConversation archived = new AssistantConversation();
        archived.setId(2L);
        archived.setThreadId("th-2");
        archived.setTitle("任务2");
        archived.setStatus("ARCHIVED");
        archived.setFolderId(FOLDER_ID);
        when(conversationMapper.selectList(any())).thenReturn(List.of(running, archived));
        when(runStatusGateway.latestRunStatusByThreads(eq(TENANT), eq(USER), any()))
            .thenReturn(Map.of("th-1", "RUNNING", "th-2", "SUCCESS"));

        List<AssistantFolderTaskVo> out = svc().listTasks(TENANT, USER, FOLDER_ID, 0, -5);

        ArgumentCaptor<LambdaQueryWrapper> cap = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(conversationMapper).selectList(cap.capture());
        String sql = cap.getValue().getSqlSegment();
        assertThat(sql).contains("tenant_id").contains("user_id").contains("del_flag").contains("is_draft")
            .contains("folder_id").contains("ORDER BY last_message_time DESC NULLS LAST, id DESC LIMIT 5 OFFSET 0");

        assertThat(out).hasSize(2);
        AssistantFolderTaskVo v1 = out.get(0);
        assertThat(v1.isRunning()).isTrue();
        assertThat(v1.getLastRunStatus()).isEqualTo("RUNNING");
        assertThat(v1.isArchived()).isFalse();
        assertThat(v1.getFolderId()).isEqualTo(FOLDER_ID);
        AssistantFolderTaskVo v2 = out.get(1);
        assertThat(v2.isRunning()).isFalse();
        assertThat(v2.getLastRunStatus()).isEqualTo("SUCCESS");
        assertThat(v2.isArchived()).isTrue();
        verify(runStatusGateway, times(1)).latestRunStatusByThreads(eq(TENANT), eq(USER), any());

        // limit 超过 100 封顶 100
        svc().listTasks(TENANT, USER, FOLDER_ID, 500, 10);
        ArgumentCaptor<LambdaQueryWrapper> cap2 = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(conversationMapper, times(2)).selectList(cap2.capture());
        assertThat(cap2.getValue().getSqlSegment()).contains("LIMIT 100 OFFSET 10");
    }

    @Test
    void listTasks_会话号带首尾空格_查库与回填都按去空格后的键_行上原值不改写() {
        AssistantFolder f = folder(FOLDER_ID, "项目 A", "wk-a", "0", "0", null, null, null);
        when(folderMapper.selectOwned(TENANT, USER, FOLDER_ID)).thenReturn(f);
        AssistantConversation padded = new AssistantConversation();
        padded.setId(1L);
        padded.setThreadId(" th-pad ");
        padded.setTitle("带空格的任务");
        padded.setStatus("ACTIVE");
        padded.setFolderId(FOLDER_ID);
        when(conversationMapper.selectList(any())).thenReturn(List.of(padded));
        when(runStatusGateway.latestRunStatusByThreads(eq(TENANT), eq(USER), any()))
            .thenReturn(Map.of("th-pad", "FAILED"));

        List<AssistantFolderTaskVo> out = svc().listTasks(TENANT, USER, FOLDER_ID, 5, 0);

        // 查库下发的是去空格后的键；回填也按同一个键取；VO 的 threadId 仍是行上的原值
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> ids = ArgumentCaptor.forClass(List.class);
        verify(runStatusGateway).latestRunStatusByThreads(eq(TENANT), eq(USER), ids.capture());
        assertThat(ids.getValue()).containsExactly("th-pad");
        assertThat(out).hasSize(1);
        assertThat(out.get(0).getThreadId()).isEqualTo(" th-pad ");
        assertThat(out.get(0).getLastRunStatus()).isEqualTo("FAILED");
        assertThat(out.get(0).isRunning()).isFalse();
    }

    @Test
    void listTasks_空结果不查run网关_异主404_id非法400() {
        AssistantFolder f = folder(FOLDER_ID, "项目 A", "wk-a", "0", "0", null, null, null);
        when(folderMapper.selectOwned(TENANT, USER, FOLDER_ID)).thenReturn(f);
        when(conversationMapper.selectList(any())).thenReturn(List.of());
        assertThat(svc().listTasks(TENANT, USER, FOLDER_ID, 5, 0)).isEmpty();
        verifyNoInteractions(runStatusGateway);

        when(folderMapper.selectOwned(TENANT, USER, 99L)).thenReturn(null);
        assertThatThrownBy(() -> svc().listTasks(TENANT, USER, 99L, 5, 0))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(404));
        assertThatThrownBy(() -> svc().listTasks(TENANT, USER, 0L, 5, 0))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
    }

    @Test
    void rename_成功返回最新含taskCount_缺失或0行404_名称非法400不写库() {
        AssistantFolder before = folder(FOLDER_ID, "旧名", "wk-a", "0", "0", null, null, null);
        AssistantFolder after = folder(FOLDER_ID, "新名", "wk-a", "0", "0", null, null, new Date(9000L));
        when(folderMapper.selectOwned(TENANT, USER, FOLDER_ID)).thenReturn(before, after);
        when(folderMapper.rename(TENANT, USER, FOLDER_ID, "新名")).thenReturn(1);
        when(folderMapper.countTasksByFolderIds(TENANT, USER, List.of(FOLDER_ID)))
            .thenReturn(List.of(count(FOLDER_ID, 2L)));

        AssistantFolderVo vo = svc().rename(TENANT, USER, FOLDER_ID, "  新名  ");
        assertThat(vo.getName()).isEqualTo("新名");
        assertThat(vo.getTaskCount()).isEqualTo(2L);
        assertThat(vo.getUpdatedAt()).isEqualTo(new Date(9000L));
        verify(folderMapper).rename(TENANT, USER, FOLDER_ID, "新名");

        when(folderMapper.rename(TENANT, USER, FOLDER_ID, "再改")).thenReturn(0);
        assertThatThrownBy(() -> svc().rename(TENANT, USER, FOLDER_ID, "再改"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(404));
        // 名称非法：400 且不查库不写库
        assertThatThrownBy(() -> svc().rename(TENANT, USER, FOLDER_ID, "   "))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        // id 非法 400
        assertThatThrownBy(() -> svc().rename(TENANT, USER, -1L, "名"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
    }

    @Test
    void setPinned_缺少状态400_写1或0_0行404() {
        when(folderMapper.selectOwned(TENANT, USER, FOLDER_ID))
            .thenReturn(folder(FOLDER_ID, "A", "wk", "0", "0", null, null, null));
        when(folderMapper.updatePinned(TENANT, USER, FOLDER_ID, "1")).thenReturn(1);
        when(folderMapper.updatePinned(TENANT, USER, FOLDER_ID, "0")).thenReturn(1);

        svc().setPinned(TENANT, USER, FOLDER_ID, true);
        svc().setPinned(TENANT, USER, FOLDER_ID, false);
        verify(folderMapper).updatePinned(TENANT, USER, FOLDER_ID, "1");
        verify(folderMapper).updatePinned(TENANT, USER, FOLDER_ID, "0");

        assertThatThrownBy(() -> svc().setPinned(TENANT, USER, FOLDER_ID, null))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getCode()).isEqualTo(400);
                assertThat(e.getMessage()).isEqualTo("缺少置顶状态");
            });

        when(folderMapper.updatePinned(TENANT, USER, FOLDER_ID, "1")).thenReturn(0);
        assertThatThrownBy(() -> svc().setPinned(TENANT, USER, FOLDER_ID, true))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(404));
    }

    @Test
    void setArchived_缺少状态400_写1或0_0行404() {
        when(folderMapper.selectOwned(TENANT, USER, FOLDER_ID))
            .thenReturn(folder(FOLDER_ID, "A", "wk", "0", "0", null, null, null));
        when(folderMapper.updateArchived(TENANT, USER, FOLDER_ID, "1")).thenReturn(1);
        when(folderMapper.updateArchived(TENANT, USER, FOLDER_ID, "0")).thenReturn(1);

        svc().setArchived(TENANT, USER, FOLDER_ID, true);
        svc().setArchived(TENANT, USER, FOLDER_ID, false);
        verify(folderMapper).updateArchived(TENANT, USER, FOLDER_ID, "1");
        verify(folderMapper).updateArchived(TENANT, USER, FOLDER_ID, "0");

        assertThatThrownBy(() -> svc().setArchived(TENANT, USER, FOLDER_ID, null))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getCode()).isEqualTo(400);
                assertThat(e.getMessage()).isEqualTo("缺少归档状态");
            });

        when(folderMapper.updateArchived(TENANT, USER, FOLDER_ID, "1")).thenReturn(0);
        assertThatThrownBy(() -> svc().setArchived(TENANT, USER, FOLDER_ID, true))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(404));
    }

    @Test
    void updateIcon_空恢复默认且原样存库_非法400不写库_0行404() {
        AssistantFolder updated = folder(FOLDER_ID, "A", "wk", "0", "0", null, null, new Date(8000L));
        when(folderMapper.selectOwned(TENANT, USER, FOLDER_ID))
            .thenReturn(folder(FOLDER_ID, "A", "wk", "0", "0", "📁", null, null), updated);
        when(folderMapper.updateIcon(TENANT, USER, FOLDER_ID, null)).thenReturn(1);
        when(folderMapper.updateIcon(TENANT, USER, FOLDER_ID, "lucide:hammer")).thenReturn(1);
        when(folderMapper.countTasksByFolderIds(TENANT, USER, List.of(FOLDER_ID)))
            .thenReturn(List.of(count(FOLDER_ID, 4L)));

        AssistantFolderVo cleared = svc().updateIcon(TENANT, USER, FOLDER_ID, "");
        assertThat(cleared.getIcon()).isNull();
        assertThat(cleared.getTaskCount()).isEqualTo(4L);
        verify(folderMapper).updateIcon(TENANT, USER, FOLDER_ID, null);

        when(folderMapper.selectOwned(TENANT, USER, FOLDER_ID))
            .thenReturn(folder(FOLDER_ID, "A", "wk", "0", "0", "lucide:hammer", null, new Date(1L)));
        svc().updateIcon(TENANT, USER, FOLDER_ID, "lucide:hammer");
        verify(folderMapper).updateIcon(TENANT, USER, FOLDER_ID, "lucide:hammer");

        assertThatThrownBy(() -> svc().updateIcon(TENANT, USER, FOLDER_ID, "lucide:evil"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        verify(folderMapper, never()).updateIcon(TENANT, USER, FOLDER_ID, "lucide:evil");

        when(folderMapper.updateIcon(TENANT, USER, FOLDER_ID, "📁")).thenReturn(0);
        assertThatThrownBy(() -> svc().updateIcon(TENANT, USER, FOLDER_ID, "📁"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(404));
    }

    @Test
    void ensureForWorkspace_幂等复用_新建落字段_冲突回查空500_入参非法400() {
        AssistantFolder existing = folder(FOLDER_ID, "已有", "wk-1", "0", "0", null, null, null);
        when(folderMapper.selectByWorkspace(TENANT, USER, "wk-1")).thenReturn(existing);
        assertThat(svc().ensureForWorkspace(TENANT, USER, "wk-1", "名字")).isSameAs(existing);
        verify(folderMapper, never()).insertIgnore(any());

        // 新建：insert 后回查返回创建行
        AssistantFolder created = folder(99L, "新项目", "wk-2", "0", "0", null, null, null);
        when(folderMapper.selectByWorkspace(TENANT, USER, "wk-2")).thenReturn(null, created);
        AssistantFolder out = svc().ensureForWorkspace(TENANT, USER, "wk-2", "  新项目  ");
        assertThat(out).isSameAs(created);
        ArgumentCaptor<AssistantFolder> cap = ArgumentCaptor.forClass(AssistantFolder.class);
        verify(folderMapper).insertIgnore(cap.capture());
        AssistantFolder ins = cap.getValue();
        assertThat(ins.getId()).isNotNull();
        assertThat(ins.getTenantId()).isEqualTo(TENANT);
        assertThat(ins.getUserId()).isEqualTo(USER);
        assertThat(ins.getName()).isEqualTo("新项目");
        assertThat(ins.getWorkspaceKey()).isEqualTo("wk-2");
        assertThat(ins.getIsPinned()).isEqualTo("0");
        assertThat(ins.getIsArchived()).isEqualTo("0");
        assertThat(ins.getIcon()).isNull();
        assertThat(ins.getDelFlag()).isEqualTo("0");

        // insert 未生效且回查为空 → 500
        when(folderMapper.selectByWorkspace(TENANT, USER, "wk-3")).thenReturn(null, (AssistantFolder) null);
        assertThatThrownBy(() -> svc().ensureForWorkspace(TENANT, USER, "wk-3", "X"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getCode()).isEqualTo(500);
                assertThat(e.getMessage()).isEqualTo("项目创建失败");
            });

        for (String badKey : Arrays.asList(null, "  ", "k".repeat(129))) {
            assertThatThrownBy(() -> svc().ensureForWorkspace(TENANT, USER, badKey, "X"))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> {
                    assertThat(((ServiceException) e).getCode()).isEqualTo(400);
                    assertThat(e.getMessage()).isEqualTo("会话标识不正确");
                });
        }
        assertThatThrownBy(() -> svc().ensureForWorkspace(TENANT, USER, "wk-4", " "))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        // 128 字符合法边界
        String key128 = "k".repeat(128);
        AssistantFolder boundary = folder(100L, "边界", key128, "0", "0", null, null, null);
        when(folderMapper.selectByWorkspace(TENANT, USER, key128)).thenReturn(boundary);
        assertThat(svc().ensureForWorkspace(TENANT, USER, key128, "边界")).isSameAs(boundary);
    }

    @Test
    void ensureForWorkspace_带事务与rollbackFor() throws Exception {
        Method m = AssistantFolderService.class.getMethod("ensureForWorkspace",
            String.class, Long.class, String.class, String.class);
        Transactional tx = m.getAnnotation(Transactional.class);
        assertThat(tx).isNotNull();
        assertThat(Arrays.asList(tx.rollbackFor())).contains(Exception.class);
    }

    @Test
    void requireOwned_不存在或异主404_id非法400() {
        when(folderMapper.selectOwned(TENANT, USER, FOLDER_ID))
            .thenReturn(folder(FOLDER_ID, "A", "wk", "0", "0", null, null, null));
        assertThat(svc().requireOwned(TENANT, USER, FOLDER_ID).getId()).isEqualTo(FOLDER_ID);

        when(folderMapper.selectOwned(TENANT, USER, 99L)).thenReturn(null);
        assertThatThrownBy(() -> svc().requireOwned(TENANT, USER, 99L))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getCode()).isEqualTo(404);
                assertThat(e.getMessage()).isEqualTo("项目不存在或无权访问");
            });
        assertThatThrownBy(() -> svc().requireOwned(TENANT, USER, 0L))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        verify(folderMapper, never()).selectOwned(anyString(), anyLong(), eq(0L));
    }

    // ── Mapper SQL 静态守卫 ───────────────────────────────────────────

    private static String selectSql(String method) throws Exception {
        return String.join("\n", AssistantFolderMapper.class.getDeclaredMethod(method, methodParams(method))
            .getAnnotation(Select.class).value());
    }

    private static Class<?>[] methodParams(String method) throws Exception {
        return switch (method) {
            case "selectOwned" -> new Class<?>[]{String.class, Long.class, Long.class};
            case "selectByWorkspace" -> new Class<?>[]{String.class, Long.class, String.class};
            case "selectAllWorkspaceProtectionKeys" -> new Class<?>[0];
            case "existsByWorkspace" -> new Class<?>[]{String.class, Long.class, String.class};
            case "countTasksByFolderIds" -> new Class<?>[]{String.class, Long.class, List.class};
            case "selectListForUser" -> new Class<?>[]{String.class, Long.class, boolean.class};
            default -> throw new IllegalArgumentException(method);
        };
    }

    @Test
    void mapper所有自定义方法均禁用租户注入且SQL只用井号绑定() throws Exception {
        Set<String> sqlMethods = Set.of("insertIgnore", "selectOwned", "selectByWorkspace", "selectListForUser",
            "rename", "updatePinned", "updateArchived", "updateIcon", "countTasksByFolderIds",
            "selectAllWorkspaceProtectionKeys", "existsByWorkspace");
        int seen = 0;
        for (Method m : AssistantFolderMapper.class.getDeclaredMethods()) {
            if (Modifier.isAbstract(m.getModifiers()) && sqlMethods.contains(m.getName())) {
                seen++;
                assertThat(m.getAnnotation(com.baomidou.mybatisplus.annotation.InterceptorIgnore.class))
                    .as(m.getName() + " 必须逐方法禁用租户注入（SQL 自带租户谓词）")
                    .isNotNull();
                String sql;
                Select sel = m.getAnnotation(Select.class);
                Insert ins = m.getAnnotation(Insert.class);
                Update upd = m.getAnnotation(Update.class);
                if (sel != null) {
                    sql = String.join("\n", sel.value());
                } else if (ins != null) {
                    sql = String.join("\n", ins.value());
                } else {
                    sql = String.join("\n", upd.value());
                }
                assertThat(sql).as(m.getName() + " 不得使用 ${} 拼接").doesNotContain("${");
            }
        }
        assertThat(seen).isEqualTo(sqlMethods.size());
    }

    @Test
    void mapper手写SQL带租户与用户谓词_保护清单仅三列_任务数不筛status() throws Exception {
        Set<String> scoped = Set.of("insertIgnore", "selectOwned", "selectByWorkspace", "selectListForUser",
            "rename", "updatePinned", "updateArchived", "updateIcon", "countTasksByFolderIds", "existsByWorkspace");
        // 逐个按注解读取，确保每条 SQL 都带 tenant_id + user_id
        for (Method m : AssistantFolderMapper.class.getDeclaredMethods()) {
            if (!scoped.contains(m.getName())) {
                continue;
            }
            String sql;
            Select sel = m.getAnnotation(Select.class);
            Insert ins = m.getAnnotation(Insert.class);
            Update upd = m.getAnnotation(Update.class);
            if (sel != null) {
                sql = String.join("\n", sel.value());
            } else if (ins != null) {
                sql = String.join("\n", ins.value());
            } else {
                sql = String.join("\n", upd.value());
            }
            assertThat(sql).as(m.getName() + " 必须带 tenant_id").contains("tenant_id");
            assertThat(sql).as(m.getName() + " 必须带 user_id").contains("user_id");
            if (!"insertIgnore".equals(m.getName())) {
                assertThat(sql).as(m.getName() + " 必须带 del_flag='0' 过滤").contains("del_flag='0'");
            } else {
                assertThat(sql).contains("'0'").contains("ON CONFLICT (tenant_id, user_id, workspace_key) DO NOTHING");
            }
        }

        String protection = selectSql("selectAllWorkspaceProtectionKeys");
        assertThat(protection).contains("SELECT tenant_id, user_id, workspace_key FROM assistant_folder")
            .contains("WHERE del_flag='0'").contains("ORDER BY tenant_id, user_id, workspace_key")
            .doesNotContain("*");

        String exists = selectSql("existsByWorkspace");
        assertThat(exists).contains("SELECT EXISTS(SELECT 1 FROM assistant_folder")
            .contains("tenant_id=#{tenantId}").contains("user_id=#{userId}")
            .contains("workspace_key=#{workspaceKey}").contains("del_flag='0'");

        String counts = selectSql("countTasksByFolderIds");
        assertThat(counts).contains("SELECT folder_id AS \"folderId\", COUNT(*) AS \"taskCount\"")
            .contains("del_flag='0'").contains("is_draft='0'").contains("GROUP BY folder_id")
            .doesNotContainIgnoringCase("status");

        String list = selectSql("selectListForUser");
        assertThat(list).contains("ORDER BY is_pinned DESC, update_time DESC NULLS LAST, id DESC")
            .contains("<if test='!includeArchived'> AND is_archived='0'</if>");
    }
}
