package com.smartdock.mission.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.mission.domain.Changelog;
import com.smartdock.mission.domain.ChangelogItem;
import com.smartdock.mission.domain.bo.ChangelogBo;
import com.smartdock.mission.mapper.ChangelogMapper;
import com.smartdock.mission.mapper.UserLookupMapper;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.PermissionService;
import org.dromara.common.core.utils.SpringUtils;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.common.satoken.utils.LoginHelper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.context.ConfigurableApplicationContext;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 更新日志的写权限与草稿可见性必须与平台管理员判据一致（2026-12-15 活体终审 F5）。
 *
 * <p>部署 owner（Solo / Shared 的老板，雪花 ID 不是账号 1）在 SysPermissionServiceImpl 里按平台管理员
 * 下发 {@code *:*:*}，前端因此显示「新建版本 / 编辑 / 草稿筛选」；但 ChangelogService 仍只认
 * {@code LoginHelper.isSuperAdmin()}（用户 ID = 1）→ owner 点新建 / 看草稿被后端拒绝。
 * 修复：统一走 {@code PermissionService.isPlatformAdmin(userId)}（账号 1 或部署 owner）。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ChangelogOwnerAdminTest {

    private static final long OWNER = 7L;
    private static final long MEMBER = 9L;
    private static final long LOG_ID = 2142000000000000001L;

    private final ChangelogMapper changelogMapper = mock(ChangelogMapper.class);
    private final UserLookupMapper userLookupMapper = mock(UserLookupMapper.class);
    private final NoticeService noticeService = mock(NoticeService.class);
    private final PermissionService permissionService = mock(PermissionService.class);
    private final ChangelogService service = new ChangelogService(changelogMapper, userLookupMapper, noticeService, permissionService);

    @BeforeAll
    static void seedJsonUtilsContext() {
        // JsonUtils 静态初始化从 SpringUtils 取 ObjectMapper；纯单测没有容器，按 AnalyticsBackfillServiceGateTest 同款注入
        ConfigurableApplicationContext ctx = mock(ConfigurableApplicationContext.class);
        when(ctx.getBean(ObjectMapper.class)).thenReturn(new ObjectMapper());
        new SpringUtils().setApplicationContext(ctx);
    }

    private Changelog draft() {
        Changelog c = new Changelog();
        c.setLogId(LOG_ID);
        c.setVersion("v1.12.0");
        c.setTitle("草稿");
        c.setItems("[{\"type\":\"fix\",\"text\":\"测试\"}]");
        c.setTargetTenants("[\"000000\"]");
        c.setStatus("0");
        c.setDelFlag("0");
        return c;
    }

    private ChangelogBo newBo() {
        ChangelogBo bo = new ChangelogBo();
        bo.setVersion("v1.12.0");
        bo.setTitle("草稿");
        bo.setItemList(List.of(new ChangelogItem(ChangelogItem.TYPE_FIX, "测试")));
        bo.setTargetTenantList(List.of("000000"));
        return bo;
    }

    @Test
    void 部署owner_能看草稿也能新建版本() {
        when(changelogMapper.selectOne(any())).thenReturn(draft());
        when(changelogMapper.insert(any(Changelog.class))).thenReturn(1);
        when(permissionService.isPlatformAdmin(OWNER)).thenReturn(true);
        try (MockedStatic<LoginHelper> login = org.mockito.Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(OWNER);
            login.when(LoginHelper::isSuperAdmin).thenReturn(false);
            login.when(LoginHelper::getTenantId).thenReturn("000000");

            assertEquals("0", service.getById(LOG_ID).getStatus(), "owner 应能读到草稿（与前端权限一致）");
            assertNotNull(service.add(newBo()), "owner 应能新建更新日志草稿");
        }
    }

    @Test
    void 列表_owner与普通成员的过滤条件必须分开走() {
        when(permissionService.isPlatformAdmin(OWNER)).thenReturn(true);
        when(permissionService.isPlatformAdmin(MEMBER)).thenReturn(false);
        Page<Changelog> page = new Page<>(1, 10);
        page.setRecords(List.of(draft()));
        when(changelogMapper.selectPage(any(), any())).thenReturn(page);

        try (MockedStatic<LoginHelper> login = org.mockito.Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(OWNER);
            login.when(LoginHelper::getTenantId).thenReturn("000000");
            login.when(LoginHelper::isSuperAdmin).thenReturn(false);

            ChangelogBo ownerQuery = new ChangelogBo();
            TableDataInfo<Changelog> ownerRes = service.list(ownerQuery, new PageQuery(10, 1));
            assertEquals(1, ownerRes.getRows().size(), "owner 应能看到草稿与已发布全部日志");
            ArgumentCaptor<QueryWrapper<Changelog>> ownerCap = ArgumentCaptor.forClass(QueryWrapper.class);
            verify(changelogMapper).selectPage(any(), ownerCap.capture());
            String ownerSql = ownerCap.getValue().getSqlSegment();
            assertFalse(ownerSql.contains("status"), "owner 列表不应被强制过滤成已发布（status）：" + ownerSql);
            assertFalse(ownerSql.contains("target_tenants"), "owner 列表不应被租户名单过滤：" + ownerSql);

            clearInvocations(changelogMapper);
            login.when(LoginHelper::getUserId).thenReturn(MEMBER);
            ChangelogBo memberQuery = new ChangelogBo();
            memberQuery.setStatus("0");
            service.list(memberQuery, new PageQuery(10, 1));
            ArgumentCaptor<QueryWrapper<Changelog>> memberCap = ArgumentCaptor.forClass(QueryWrapper.class);
            verify(changelogMapper).selectPage(any(), memberCap.capture());
            String memberSql = memberCap.getValue().getSqlSegment();
            assertTrue(memberSql.contains("status"), "普通成员列表必须强制只看已发布（status）：" + memberSql);
            assertTrue(memberSql.contains("target_tenants"), "普通成员列表必须按租户名单过滤：" + memberSql);
        }
    }

    @Test
    void 普通成员_仍然看不到草稿也不能写() {
        when(changelogMapper.selectOne(any())).thenReturn(draft());
        when(permissionService.isPlatformAdmin(MEMBER)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = org.mockito.Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(MEMBER);
            login.when(LoginHelper::isSuperAdmin).thenReturn(false);
            login.when(LoginHelper::getTenantId).thenReturn("000000");

            assertThrows(ServiceException.class, () -> service.getById(LOG_ID));
            assertThrows(ServiceException.class, () -> service.add(newBo()));
        }
    }
}
