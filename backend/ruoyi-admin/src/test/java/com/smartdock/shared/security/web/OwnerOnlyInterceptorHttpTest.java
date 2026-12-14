package com.smartdock.shared.security.web;

import com.smartdock.shared.deployment.domain.DeploymentModes;
import com.smartdock.shared.deployment.domain.OwnerOnly;
import com.smartdock.shared.deployment.domain.SysDeployment;
import com.smartdock.shared.deployment.mapper.SysDeploymentMapper;
import com.smartdock.shared.deployment.service.DeploymentService;
import org.dromara.common.core.domain.R;
import org.dromara.common.satoken.utils.LoginHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * owner 专属接口硬闸在 HTTP 上的契约（B5 §5）：真的走一遍 Spring MVC（拦截器 → 异常渲染 → JSON）。
 *
 * <p>Solo / Shared 形态下，带 {@code @OwnerOnly} 的写接口只有 {@code sys_deployment.owner_user_id}
 * 能调（超管身份不豁免）；Org 形态不在这里拦（走角色权限）；形态读不出来（行缺失 / mode 不认识）
 * 一律拒绝（fail-closed）；没登录的请求直接放行，交给 Sa-Token 回 401。</p>
 *
 * <p>用真实的 {@link DeploymentService} + 替身 Mapper，形态判定与拦截路径一起走，不给判定逻辑留替身。</p>
 *
 * <p>变异验证（2026-12-14，逐条临时改坏后还原）：去掉未登录放行分支 → 「没登录」变红；
 * 把 fail-closed 改成放行 → 「行缺失 / 未知 mode」两条变红；owner 比对改恒 false →
 * 「单人 owner 放行」「小团队 owner 放行」两条变红；把 Org 分支改成拒绝 → 组织形态两条变红；
 * 去掉类级注解识别 → 「类上的注解」变红；跳过注解识别 → 「没打注解」变红。</p>
 *
 * @author smartdock
 */
@Tag("local")
class OwnerOnlyInterceptorHttpTest {

    private static final long OWNER = 7L;
    private static final long MEMBER = 9L;

    private final SysDeploymentMapper mapper = mock(SysDeploymentMapper.class);
    private final MockMvc mvc = MockMvcBuilders
        .standaloneSetup(new FixtureController(), new ClassLevelOwnerOnlyFixture())
        .setControllerAdvice(new OwnerOnlyExceptionHandler())
        .addInterceptors(new OwnerOnlyInterceptor(new DeploymentService(mapper)))
        .build();

    private static SysDeployment row(String mode, Long owner) {
        SysDeployment row = new SysDeployment();
        row.setId(1L);
        row.setMode(mode);
        row.setOwnerUserId(owner);
        row.setVersion(0L);
        return row;
    }

    @Test
    void 单人形态_owner放行() throws Exception {
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.SOLO, OWNER));
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::isLogin).thenReturn(true);
            login.when(LoginHelper::getUserId).thenReturn(OWNER);

            mvc.perform(post("/fixture/owner-write"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        }
    }

    @Test
    void 单人形态_非owner被拒_返回约定形状() throws Exception {
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.SOLO, OWNER));
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::isLogin).thenReturn(true);
            login.when(LoginHelper::getUserId).thenReturn(MEMBER);

            mvc.perform(post("/fixture/owner-write"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.msg").value("只有 owner 能修改这项配置"))
                .andExpect(jsonPath("$.data.errorCode").value("OWNER_ONLY"));
        }
    }

    @Test
    void 单人形态_超管身份也不豁免() throws Exception {
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.SOLO, OWNER));
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::isLogin).thenReturn(true);
            login.when(LoginHelper::getUserId).thenReturn(1L);

            mvc.perform(post("/fixture/owner-write"))
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.data.errorCode").value("OWNER_ONLY"));
        }
    }

    @Test
    void 小团队形态_owner放行() throws Exception {
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.SHARED, OWNER));
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::isLogin).thenReturn(true);
            login.when(LoginHelper::getUserId).thenReturn(OWNER);

            mvc.perform(post("/fixture/owner-write"))
                .andExpect(jsonPath("$.code").value(200));
        }
    }

    @Test
    void 小团队形态_非owner被拒() throws Exception {
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.SHARED, OWNER));
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::isLogin).thenReturn(true);
            login.when(LoginHelper::getUserId).thenReturn(MEMBER);

            mvc.perform(post("/fixture/owner-write"))
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.data.errorCode").value("OWNER_ONLY"));
        }
    }

    @Test
    void 组织形态_owner与超管都放行_走角色权限() throws Exception {
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.ORG, OWNER));
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::isLogin).thenReturn(true);
            login.when(LoginHelper::getUserId).thenReturn(OWNER);
            mvc.perform(post("/fixture/owner-write"))
                .andExpect(jsonPath("$.code").value(200));

            login.when(LoginHelper::getUserId).thenReturn(1L);
            mvc.perform(post("/fixture/owner-write"))
                .andExpect(jsonPath("$.code").value(200));
        }
    }

    @Test
    void 组织形态_不在这里拦_交给角色权限() throws Exception {
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.ORG, OWNER));
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::isLogin).thenReturn(true);
            login.when(LoginHelper::getUserId).thenReturn(MEMBER);

            mvc.perform(post("/fixture/owner-write"))
                .andExpect(jsonPath("$.code").value(200));
        }
    }

    @Test
    void 形态行缺失_拒绝_fail_closed() throws Exception {
        when(mapper.selectRow()).thenReturn(null);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::isLogin).thenReturn(true);
            login.when(LoginHelper::getUserId).thenReturn(OWNER);

            mvc.perform(post("/fixture/owner-write"))
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.data.errorCode").value("OWNER_ONLY"));
        }
    }

    @Test
    void 形态值不认识_拒绝_fail_closed() throws Exception {
        when(mapper.selectRow()).thenReturn(row("mystery", OWNER));
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::isLogin).thenReturn(true);
            login.when(LoginHelper::getUserId).thenReturn(OWNER);

            mvc.perform(post("/fixture/owner-write"))
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.data.errorCode").value("OWNER_ONLY"));
        }
    }

    @Test
    void 没登录_直接放行_交给登录校验回401() throws Exception {
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::isLogin).thenReturn(false);

            mvc.perform(post("/fixture/owner-write"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        }
        verifyNoInteractions(mapper);
    }

    @Test
    void 没打注解的接口_不读库直接放行() throws Exception {
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::isLogin).thenReturn(true);
            login.when(LoginHelper::getUserId).thenReturn(MEMBER);

            mvc.perform(post("/fixture/plain-write"))
                .andExpect(jsonPath("$.code").value(200));
        }
        verifyNoInteractions(mapper);
    }

    @Test
    void 类上的注解_同样生效() throws Exception {
        when(mapper.selectRow()).thenReturn(row(DeploymentModes.SOLO, OWNER));
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::isLogin).thenReturn(true);
            login.when(LoginHelper::getUserId).thenReturn(MEMBER);

            mvc.perform(post("/fixture/class-write"))
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.data.errorCode").value("OWNER_ONLY"));
        }
    }

    @Test
    void 非接口处理器直接放行() {
        boolean pass = new OwnerOnlyInterceptor(new DeploymentService(mapper)).preHandle(
            new org.springframework.mock.web.MockHttpServletRequest(),
            new org.springframework.mock.web.MockHttpServletResponse(),
            new Object());
        assertTrue(pass);
        verifyNoInteractions(mapper);
    }

    /** 只用来提供真实路径的样本；每个方法都回 200，断言只看拦截器有没有放行。 */
    @RestController
    static class FixtureController {

        @PostMapping("/fixture/owner-write")
        @OwnerOnly
        public R<Void> ownerWrite() {
            return R.ok();
        }

        @PostMapping("/fixture/plain-write")
        public R<Void> plainWrite() {
            return R.ok();
        }
    }

    /** 类级注解样本：类上标一次，类里的写接口都算 owner 专属。 */
    @RestController
    @OwnerOnly
    static class ClassLevelOwnerOnlyFixture {

        @PostMapping("/fixture/class-write")
        public R<Void> classWrite() {
            return R.ok();
        }
    }
}
