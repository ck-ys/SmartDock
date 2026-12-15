package org.dromara.test.assistant;

import com.smartdock.assistant.controller.AssistantStatusController;
import com.smartdock.assistant.domain.vo.WorkspaceAdminInfoVo;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 写文件拍板板（2026-12-04）多审回修 · 第 2 席 S2-02：管理页「会话文件」页签的数据接口。
 *
 * <p>这个页签租户管理员也能看。原来它给所有人的都是「整台服务器所有租户」的占用和服务器绝对路径，
 * 而同一页的 {@code /admin/stats} 是按登录租户收窄的。这里钉：租户管理员只看得到本租户的数字、
 * 拿不到服务器路径；超级管理员才看全量与路径。</p>
 *
 * <p>不开 Spring：控制器 14 个依赖里只有「工作区」一个是真的（其余传 null），身份两个钩子由子类覆写。</p>
 */
@Tag("local")
class WorkspaceAdminInfoTest {

    /** seed() 造出来的一个会话在盘上占多少：当前那份 ＋ 一份留底 */
    private static long seed(Path base, String tenant, long user, String thread, String body) throws Exception {
        WorkspaceStore s = new WorkspaceStore(base, tenant, user, thread);
        long before = s.write("a.md", body).bytes();
        long current = s.write("a.md", body + "x\n").bytes();
        return before + current;
    }

    private static WorkspaceManager manager(Path base) throws Exception {
        WorkspaceManager m = Mockito.mock(WorkspaceManager.class);
        Mockito.when(m.getWorkspace()).thenReturn(base);
        return m;
    }

    private static AssistantStatusController controller(Path base, boolean superAdmin, String tenant) throws Exception {
        WorkspaceManager m = manager(base);
        return new AssistantStatusController(null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, m, null) {
            @Override
            protected boolean superAdmin() {
                return superAdmin;
            }

            @Override
            protected String tenantId() {
                return tenant;
            }
        };
    }

    private static WorkspaceAdminInfoVo info(Path base, boolean superAdmin, String tenant) throws Exception {
        return (WorkspaceAdminInfoVo) controller(base, superAdmin, tenant).workspaceInfo().getData();
    }

    @Test
    void tenantAdminsSeeOnlyTheirOwnTenantAndNoServerPath(@TempDir Path base) throws Exception {
        long mine = seed(base, "000000", 1L, "th-mine", "12345\n");
        long theirs = seed(base, "000002", 9L, "th-theirs", "123456789\n");

        WorkspaceAdminInfoVo vo = info(base, false, "000000");

        assertEquals(14, mine, "前提：本租户这个会话占 14 字节（当前 8 ＋ 留底 6）");
        assertEquals(mine, vo.getUsedBytes(), "只算本租户，别的租户的 " + theirs + " 字节不许漏过来");
        assertEquals(1, vo.getSessionDirs(), "会话文件夹也只数本租户的");
        assertNull(vo.getBasePath(), "服务器路径不是租户管理员该看的");
        assertEquals(30, vo.getRetentionDays());
        assertEquals(50, vo.getSessionQuotaMb());
        assertEquals(500, vo.getUserQuotaMb());
        assertEquals(5, vo.getBackupVersions());
        assertTrue(vo.getOldestAccessedAt() > 0, "本租户会话的访问时间照常给");
    }

    @Test
    void superAdminsSeeEveryTenantAndTheServerPath(@TempDir Path base) throws Exception {
        long mine = seed(base, "000000", 1L, "th-mine", "12345\n");
        long theirs = seed(base, "000002", 9L, "th-theirs", "123456789\n");

        WorkspaceAdminInfoVo vo = info(base, true, "000000");

        assertEquals(mine + theirs, vo.getUsedBytes(), "超级管理员看全量");
        assertEquals(2, vo.getSessionDirs());
        assertEquals(base.toAbsolutePath().normalize().toString(), vo.getBasePath(), "路径只给超级管理员");
    }

    @Test
    void aTenantWithNoFilesSeesZeros(@TempDir Path base) throws Exception {
        seed(base, "000002", 9L, "th-theirs", "123456789\n");

        WorkspaceAdminInfoVo vo = info(base, false, "000000");

        assertEquals(0, vo.getUsedBytes());
        assertEquals(0, vo.getSessionDirs());
        assertEquals(0, vo.getOldestAccessedAt());
        assertTrue(Files.notExists(base.resolve("s").resolve("000000")), "统计不许顺手把别的租户目录建出来");
    }

    /**
     * 第二轮多审 glm54 P2-10（J9）：上面三条把 {@code tenantId()} 整个覆写掉了，所以「控制器自己取哪个租户」
     * 从来没被钉住——改回登录快照也照绿。这条只把「当前切到的租户」这个外部事实替掉，{@code tenantId()} 用真的。
     */
    @Test
    void usageFollowsTheTenantTheAdminSwitchedToNotTheLoginOne(@TempDir Path base) throws Exception {
        long login = seed(base, "000000", 1L, "th-login", "12345\n");
        long switched = seed(base, "000002", 9L, "th-switched", "123456789\n");
        try (MockedStatic<TenantHelper> tenantHelper = Mockito.mockStatic(TenantHelper.class)) {
            tenantHelper.when(TenantHelper::getTenantId).thenReturn("000002");
            AssistantStatusController real = new AssistantStatusController(null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, manager(base), null) {
                @Override
                protected boolean superAdmin() {
                    return false;
                }
            };

            WorkspaceAdminInfoVo vo = real.workspaceInfo().getData();

            assertEquals(switched, vo.getUsedBytes(), "占用按「当前切到的租户」算，不是登录租户的 " + login);
            assertEquals(1, vo.getSessionDirs());
            assertNull(vo.getBasePath(), "不是超级管理员就不给服务器路径");
        }
    }
}
