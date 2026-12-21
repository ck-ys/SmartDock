package com.smartdock.assistant.engine.workspace;

import com.smartdock.assistant.domain.model.AssistantFolder;
import com.smartdock.assistant.engine.persist.WorkspaceRetentionJob;
import com.smartdock.assistant.mapper.AssistantFolderMapper;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 30 天保留期保护项目工作区（契约 §4.3 / P0-1）：项目共享目录（含留底与孤儿留底）不被会话清理删掉；
 * 普通会话照常清理；workspace_key 特殊字符经 safeSegment 对齐；保护清单读取失败 fail-closed 跳过
 * sweepExpired 但回收站清理照常；保护判定在会话锁内复核（源码守卫）。
 */
@Tag("local")
class WorkspaceRetentionProtectionTest {

    private static final String TENANT = "000000";
    private static final Long USER = 9L;

    private static void ageTree(Path root, Duration ageAgo) throws Exception {
        FileTime t = FileTime.from(Instant.now().minus(ageAgo));
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.sorted(Comparator.comparingInt(Path::getNameCount).reversed()).toList()) {
                Files.setLastModifiedTime(p, t);
            }
        }
        Files.setLastModifiedTime(root, t);
    }

    private static void seedOldSession(Path base, WorkspaceStore store) throws Exception {
        store.write("a.md", "v1");
        store.write("a.md", "v2");
        ageTree(store.sessionDir(), Duration.ofDays(60));
        ageTree(store.backupDir(), Duration.ofDays(60));
    }

    private static WorkspaceStore projectStore(Path base, String workspaceKey, String threadId) {
        return new WorkspaceStore(base, TENANT, USER, workspaceKey, threadId, true);
    }

    private static WorkspaceStore normalStore(Path base, String threadId) {
        return new WorkspaceStore(base, TENANT, USER, threadId);
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    private static AssistantFolder protectionRow(String tenantId, Long userId, String workspaceKey) {
        AssistantFolder f = new AssistantFolder();
        f.setTenantId(tenantId);
        f.setUserId(userId);
        f.setWorkspaceKey(workspaceKey);
        // 归档项目同样在保护清单里（契约 §4.3：del_flag='0' 的全部项目含归档）
        f.setIsArchived("1");
        return f;
    }

    private static String protectionSql() throws Exception {
        return String.join("\n", AssistantFolderMapper.class.getDeclaredMethod("selectAllWorkspaceProtectionKeys")
            .getAnnotation(Select.class).value());
    }

    /** 保护清单 SQL 守卫：返回问题清单，空=通过；反向探针直接喂变异文本，防守卫自己静默失效 */
    static List<String> protectionSqlProblems(String sql) {
        List<String> problems = new ArrayList<>();
        if (!sql.contains("SELECT tenant_id, user_id, workspace_key FROM assistant_folder")) {
            problems.add("缺三列投影 SELECT tenant_id, user_id, workspace_key FROM assistant_folder");
        }
        if (!sql.contains("WHERE del_flag='0'")) {
            problems.add("缺 WHERE del_flag='0'");
        }
        if (!sql.contains("ORDER BY tenant_id, user_id, workspace_key")) {
            problems.add("缺稳定排序 ORDER BY tenant_id, user_id, workspace_key");
        }
        if (sql.toLowerCase(java.util.Locale.ROOT).contains("is_archived")) {
            problems.add("保护清单不得按 is_archived 过滤（归档项目同样受 30 天清理保护）");
        }
        if (sql.contains("*")) {
            problems.add("保护清单只允许取三列，不得 SELECT *");
        }
        if (sql.contains("${")) {
            problems.add("SQL 不得使用 ${} 拼接");
        }
        return problems;
    }

    @Test
    void 受保护项目共享目录与留底保留_普通过期会话照删(@TempDir Path base) throws Exception {
        WorkspaceStore project = projectStore(base, "proj-wk", "task-1");
        Path projectSession = project.sessionDir();
        Path projectBackup = project.backupDir();
        seedOldSession(base, project);
        WorkspaceStore normal = normalStore(base, "normal-th");
        Path normalSession = normal.sessionDir();
        Path normalBackup = normal.backupDir();
        seedOldSession(base, normal);

        WorkspaceJanitor janitor = new WorkspaceJanitor(base, null,
            List.of(new WorkspaceJanitor.ProtectedWorkspace(TENANT, USER, "proj-wk")));
        int deleted = janitor.sweepExpired(100);

        assertEquals(1, deleted, "只删了普通过期会话");
        assertTrue(Files.exists(projectSession.resolve("a.md")), "项目共享目录的文件不能删");
        assertTrue(Files.exists(projectBackup), "项目留底目录也不能删");
        assertFalse(Files.exists(normalSession), "普通过期会话照删");
        assertFalse(Files.exists(normalBackup), "普通过期会话留底照删");
        assertEquals("v2", Files.readString(projectSession.resolve("a.md"), StandardCharsets.UTF_8));
    }

    @Test
    void 特殊字符workspaceKey经safeSegment对齐后仍受保护(@TempDir Path base) throws Exception {
        String rawKey = "wk/特殊 key.一";
        WorkspaceStore project = projectStore(base, rawKey, "task-1");
        Path projectSession = project.sessionDir();
        seedOldSession(base, project);
        WorkspaceStore normal = normalStore(base, "normal-old");
        Path normalSession = normal.sessionDir();
        seedOldSession(base, normal);

        WorkspaceJanitor janitor = new WorkspaceJanitor(base, null,
            List.of(new WorkspaceJanitor.ProtectedWorkspace(TENANT, USER, rawKey)));
        int deleted = janitor.sweepExpired(100);

        assertEquals(1, deleted);
        assertTrue(Files.exists(projectSession.resolve("a.md")),
            "保护键必须用 safeSegment 对齐盘上目录名：" + projectSession);
        assertFalse(Files.exists(normalSession));
        // 未保护但路径同样含特殊字符的普通会话照删
        WorkspaceStore specialNormal = normalStore(base, "other/特殊 key.二");
        Path specialSession = specialNormal.sessionDir();
        seedOldSession(base, specialNormal);
        assertEquals(1, new WorkspaceJanitor(base, null,
            List.of(new WorkspaceJanitor.ProtectedWorkspace(TENANT, USER, rawKey))).sweepExpired(100));
        assertFalse(Files.exists(specialSession));
    }

    @Test
    void 项目孤儿留底也受保护_普通孤儿留底照删(@TempDir Path base) throws Exception {
        WorkspaceStore project = projectStore(base, "proj-wk", "task-1");
        seedOldSession(base, project);
        deleteRecursively(project.sessionDir()); // 只剩留底（模拟会话目录先被删）
        WorkspaceStore normal = normalStore(base, "normal-th");
        seedOldSession(base, normal);
        deleteRecursively(normal.sessionDir());

        int deleted = new WorkspaceJanitor(base, null,
            List.of(new WorkspaceJanitor.ProtectedWorkspace(TENANT, USER, "proj-wk"))).sweepExpired(100);

        assertEquals(1, deleted, "普通孤儿留底照删");
        assertTrue(Files.exists(project.backupDir()), "项目孤儿留底必须受保护");
        assertFalse(Files.exists(normal.backupDir()));
    }

    @Test
    void 保护清单读取异常或返回null_failClosed不删任何会话_回收站照清(@TempDir Path base) throws Exception {
        WorkspaceStore normal = normalStore(base, "normal-old");
        Path normalSession = normal.sessionDir();
        seedOldSession(base, normal);
        WorkspaceStore project = projectStore(base, "proj-wk", "task-1");
        Path projectSession = project.sessionDir();
        seedOldSession(base, project);

        WorkspaceManager wm = mock(WorkspaceManager.class);
        when(wm.getWorkspace()).thenReturn(base);
        WorkspaceTrashLedger trash = mock(WorkspaceTrashLedger.class);
        when(trash.listExpired(any(), anyInt())).thenReturn(List.of());
        AssistantFolderMapper folderMapper = mock(AssistantFolderMapper.class);
        when(folderMapper.selectAllWorkspaceProtectionKeys()).thenThrow(new IllegalStateException("db down"));

        WorkspaceRetentionJob job = new WorkspaceRetentionJob(wm, trash, folderMapper);
        int deleted = job.sweepNow();

        assertEquals(0, deleted, "保护清单读不到时整轮跳过 sweepExpired（不盲删）");
        assertTrue(Files.exists(normalSession), "普通会话本轮也不能删");
        assertTrue(Files.exists(projectSession));
        verify(trash, org.mockito.Mockito.atLeastOnce()).listExpired(any(), anyInt());

        // 返回 null 同样按 fail-closed 跳过
        org.mockito.Mockito.doReturn(null).when(folderMapper).selectAllWorkspaceProtectionKeys();
        assertEquals(0, job.sweepNow());
        assertTrue(Files.exists(normalSession));
    }

    @Test
    void 保护清单正常加载时传给清理器_项目保留普通删除_跳过空行(@TempDir Path base) throws Exception {
        WorkspaceStore project = projectStore(base, "proj-wk", "task-1");
        Path projectSession = project.sessionDir();
        seedOldSession(base, project);
        WorkspaceStore normal = normalStore(base, "normal-old");
        Path normalSession = normal.sessionDir();
        seedOldSession(base, normal);

        WorkspaceManager wm = mock(WorkspaceManager.class);
        when(wm.getWorkspace()).thenReturn(base);
        WorkspaceTrashLedger trash = mock(WorkspaceTrashLedger.class);
        when(trash.listExpired(any(), anyInt())).thenReturn(List.of());
        AssistantFolderMapper folderMapper = mock(AssistantFolderMapper.class);
        List<AssistantFolder> rows = new ArrayList<>();
        rows.add(protectionRow(TENANT, USER, "proj-wk"));
        rows.add(null);
        AssistantFolder noKey = new AssistantFolder();
        noKey.setTenantId(TENANT);
        noKey.setUserId(USER);
        noKey.setWorkspaceKey(null);
        rows.add(noKey);
        when(folderMapper.selectAllWorkspaceProtectionKeys()).thenReturn(rows);

        int deleted = new WorkspaceRetentionJob(wm, trash, folderMapper).sweepNow();

        assertEquals(1, deleted);
        assertTrue(Files.exists(projectSession.resolve("a.md")));
        assertFalse(Files.exists(normalSession));
        verify(trash, org.mockito.Mockito.atLeastOnce()).listExpired(any(), anyInt());
    }

    @Test
    void 保护清单SQL不过滤is_archived_归档项目同样受保护() throws Exception {
        String sql = protectionSql();
        assertThat(sql).as("保护清单是 30 天保留期保护真源，归档项目同样要保护").doesNotContain("is_archived");
        assertThat(protectionSqlProblems(sql))
            .as("保护清单 SQL 不满足守卫：%s", protectionSqlProblems(sql))
            .isEmpty();
    }

    @Test
    void 保护清单SQL守卫探针_加is_archived过滤会报错() throws Exception {
        String sql = protectionSql();
        List<String> mutations = List.of(
            sql + " AND is_archived='0'",
            sql.replace("WHERE del_flag='0'", "WHERE del_flag='0' AND is_archived='0'"),
            sql.replace("WHERE del_flag='0'", "WHERE del_flag='0' AND is_archived = '1'"),
            sql.replace("SELECT tenant_id, user_id, workspace_key FROM assistant_folder",
                "SELECT * FROM assistant_folder"),
            sql + " -- ${inject}");
        for (int i = 0; i < mutations.size(); i++) {
            assertThat(mutations.get(i)).as("探针第 %d 条没有改到 SQL 原文", i).isNotEqualTo(sql);
            assertThat(protectionSqlProblems(mutations.get(i)))
                .as("保护清单 SQL 守卫漏掉了第 %d 条变异：%s", i, mutations.get(i))
                .isNotEmpty();
        }
    }

    @Test
    void 快照之后才建的项目行_锁内实时复查仍保护(@TempDir Path base) throws Exception {
        // 轮初快照（selectAllWorkspaceProtectionKeys）为空；轮内才建好的项目行只在实时复查里出现
        WorkspaceStore late = projectStore(base, "late-proj", "task-1");
        Path lateSession = late.sessionDir();
        seedOldSession(base, late);
        WorkspaceStore normal = normalStore(base, "normal-old");
        Path normalSession = normal.sessionDir();
        seedOldSession(base, normal);

        WorkspaceManager wm = mock(WorkspaceManager.class);
        when(wm.getWorkspace()).thenReturn(base);
        WorkspaceTrashLedger trash = mock(WorkspaceTrashLedger.class);
        when(trash.listExpired(any(), anyInt())).thenReturn(List.of());
        AssistantFolderMapper folderMapper = mock(AssistantFolderMapper.class);
        when(folderMapper.selectAllWorkspaceProtectionKeys()).thenReturn(List.of());
        when(folderMapper.selectWorkspaceProtectionKeys(TENANT, USER))
            .thenReturn(List.of(protectionRow(TENANT, USER, "late-proj")));

        int deleted = new WorkspaceRetentionJob(wm, trash, folderMapper).sweepNow();

        assertEquals(1, deleted, "只删普通过期会话");
        assertTrue(Files.exists(lateSession.resolve("a.md")), "快照之后才出现的项目行，锁内复查必须挡住");
        assertFalse(Files.exists(normalSession));
    }

    @Test
    void 锁内实时复查读不到_按受保护处理不删任何会话(@TempDir Path base) throws Exception {
        WorkspaceStore project = projectStore(base, "late-proj", "task-1");
        Path projectSession = project.sessionDir();
        seedOldSession(base, project);
        WorkspaceStore normal = normalStore(base, "normal-old");
        Path normalSession = normal.sessionDir();
        seedOldSession(base, normal);

        WorkspaceManager wm = mock(WorkspaceManager.class);
        when(wm.getWorkspace()).thenReturn(base);
        WorkspaceTrashLedger trash = mock(WorkspaceTrashLedger.class);
        when(trash.listExpired(any(), anyInt())).thenReturn(List.of());
        AssistantFolderMapper folderMapper = mock(AssistantFolderMapper.class);
        when(folderMapper.selectAllWorkspaceProtectionKeys()).thenReturn(List.of());
        when(folderMapper.selectWorkspaceProtectionKeys(TENANT, USER))
            .thenThrow(new IllegalStateException("db down"));

        int deleted = new WorkspaceRetentionJob(wm, trash, folderMapper).sweepNow();

        assertEquals(0, deleted, "实时复查读不到 = 不知道是不是项目目录 → 该目录不删（fail-closed）");
        assertTrue(Files.exists(projectSession));
        assertTrue(Files.exists(normalSession));
    }

    @Test
    void 锁内实时复查SQL按租户用户查_不按is_archived过滤() throws Exception {
        String sql = String.join("\n", AssistantFolderMapper.class
            .getDeclaredMethod("selectWorkspaceProtectionKeys", String.class, Long.class)
            .getAnnotation(Select.class).value());
        assertThat(sql).contains("WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND del_flag='0'");
        assertThat(sql).doesNotContain("is_archived").doesNotContain("${").doesNotContain("*");
    }

    @Test
    void 保护判定在会话锁lambda内复核_sourceGuard() throws Exception {
        String src = readJanitorSource();
        int sweepAt = src.indexOf("public int sweepExpired(int batch)");
        assertThat(sweepAt).isGreaterThan(0);
        int lockAt = src.indexOf("WorkspaceStore.underSessionDirLock(ref.tenant(), ref.user(), ref.thread()", sweepAt);
        int protectAt = src.indexOf("if (isProtected(ref))", sweepAt);
        int liveAt = src.indexOf("if (liveProtected(ref))", sweepAt);
        int expireAt = src.indexOf("return expireIfIdle(ref);", sweepAt);
        assertThat(lockAt).isGreaterThan(sweepAt);
        assertThat(protectAt).as("保护判定必须在锁内（列目录到拿锁之间目录可能刚被项目任务认领）")
            .isGreaterThan(lockAt);
        assertThat(liveAt).as("锁内实时复查（快照之后才建的项目行）必须也在锁内、在删除之前")
            .isGreaterThan(protectAt).isLessThan(expireAt);
        assertThat(expireAt).isGreaterThan(liveAt);

        String isProtected = methodBody(src, "private boolean isProtected(SessionRef ref)");
        assertThat(isProtected).contains("protectedKeys.contains(ref.key())");
        String key = methodBody(src, "String key()");
        assertThat(key).contains("tenant + \"/\" + user + \"/\" + thread");
        assertThat(src).contains("WorkspacePaths.safeSegment(p.tenantId())")
            .contains("WorkspacePaths.safeSegment(p.workspaceKey())");
        String jobSrc = readJobSource();
        assertThat(jobSrc).contains("this::isLiveProtected");
        assertThat(jobSrc).contains("selectWorkspaceProtectionKeys(tenantId, userId)");
    }

    private static String readJobSource() throws IOException {
        String rel = "backend/ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/"
            + "engine/persist/WorkspaceRetentionJob.java";
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            Path candidate = p.resolve(rel);
            if (Files.isRegularFile(candidate)) {
                return Files.readString(candidate, StandardCharsets.UTF_8);
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到 WorkspaceRetentionJob.java");
    }

    private static String readJanitorSource() throws IOException {
        String rel = "backend/ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/"
            + "engine/workspace/WorkspaceJanitor.java";
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            Path candidate = p.resolve(rel);
            if (Files.isRegularFile(candidate)) {
                return Files.readString(candidate, StandardCharsets.UTF_8);
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到 WorkspaceJanitor.java");
    }

    private static String methodBody(String src, String signaturePrefix) {
        int at = src.indexOf(signaturePrefix);
        if (at < 0) {
            throw new AssertionError("找不到方法：" + signaturePrefix);
        }
        int brace = src.indexOf('{', at);
        int depth = 0;
        for (int i = brace; i < src.length(); i++) {
            char ch = src.charAt(i);
            if (ch == '{') {
                depth++;
            } else if (ch == '}') {
                depth--;
                if (depth == 0) {
                    return src.substring(brace, i + 1);
                }
            }
        }
        throw new AssertionError("方法体未闭合：" + signaturePrefix);
    }
}
