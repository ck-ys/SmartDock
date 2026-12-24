package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import com.smartdock.assistant.domain.bo.AssistantSubagentBehaviorBo;
import com.smartdock.assistant.domain.bo.AssistantSubagentDefBo;
import com.smartdock.assistant.domain.bo.AssistantSubagentOverrideBo;
import com.smartdock.assistant.domain.bo.AssistantSubagentToggleBo;
import com.smartdock.assistant.domain.vo.AssistantSubagentBehaviorVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentDefListVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentDefVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentDirectoryVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentEventsVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentOptionsVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentRunVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentStopVo;
import com.smartdock.assistant.service.AssistantConfigService;
import com.smartdock.assistant.service.AssistantSubagentDefService;
import com.smartdock.assistant.service.AssistantSubagentQueryService;
import com.smartdock.assistant.service.AssistantSubagentRunService;
import com.smartdock.assistant.support.PlatformAdminResolver;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.idempotent.annotation.RepeatSubmit;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 子智能体控制器纯单测（WP-A，2026-12-19）：路径/权限注解（写=subagent:edit、读/用/停=use、
 * behavior PUT 为 edit/config OR）、@RepeatSubmit 防重、租户/用户取值与各服务委托、默认分页参数。
 */
@Tag("local")
class AssistantSubagentControllerTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;

    private final AssistantSubagentDefService defService = mock(AssistantSubagentDefService.class);
    private final AssistantSubagentQueryService queryService = mock(AssistantSubagentQueryService.class);
    private final AssistantSubagentRunService runService = mock(AssistantSubagentRunService.class);
    private final AssistantConfigService configService = mock(AssistantConfigService.class);
    private final PlatformAdminResolver platformAdminResolver = mock(PlatformAdminResolver.class);

    private AssistantSubagentController ctrl(boolean canEdit) {
        return new AssistantSubagentController(defService, queryService, runService,
            configService, platformAdminResolver) {
            @Override
            protected String currentTenantId() {
                return TENANT;
            }

            @Override
            protected Long currentUserId() {
                return USER;
            }

            @Override
            protected boolean canEdit(Long userId) {
                return canEdit;
            }
        };
    }

    private static SaCheckPermission perm(String method, Class<?>... params) throws Exception {
        return AssistantSubagentController.class.getMethod(method, params)
            .getAnnotation(SaCheckPermission.class);
    }

    @Test
    void 注解契约_路径权限OR模式与防重() throws Exception {
        RequestMapping root = AssistantSubagentController.class.getAnnotation(RequestMapping.class);
        assertThat(root.value()).containsExactly("/assistant/subagent");

        assertThat(AssistantSubagentController.class.getMethod("defs")
            .getAnnotation(GetMapping.class).value()).containsExactly("/defs");
        assertThat(AssistantSubagentController.class.getMethod("options")
            .getAnnotation(GetMapping.class).value()).containsExactly("/defs/options");
        assertThat(AssistantSubagentController.class.getMethod("create", AssistantSubagentDefBo.class)
            .getAnnotation(PostMapping.class).value()).containsExactly("/defs");
        assertThat(AssistantSubagentController.class.getMethod("update", Long.class, AssistantSubagentDefBo.class)
            .getAnnotation(PutMapping.class).value()).containsExactly("/defs/{id}");
        assertThat(AssistantSubagentController.class.getMethod("toggle", Long.class,
                AssistantSubagentToggleBo.class).getAnnotation(PostMapping.class).value())
            .containsExactly("/defs/{id}/toggle");
        assertThat(AssistantSubagentController.class.getMethod("override", Long.class,
                AssistantSubagentOverrideBo.class).getAnnotation(PutMapping.class).value())
            .containsExactly("/defs/{id}/override");
        assertThat(AssistantSubagentController.class.getMethod("delete", Long.class)
            .getAnnotation(DeleteMapping.class).value()).containsExactly("/defs/{id}");
        assertThat(AssistantSubagentController.class.getMethod("behavior")
            .getAnnotation(GetMapping.class).value()).containsExactly("/behavior");
        assertThat(AssistantSubagentController.class.getMethod("saveBehavior",
            AssistantSubagentBehaviorBo.class).getAnnotation(PutMapping.class).value())
            .containsExactly("/behavior");
        assertThat(AssistantSubagentController.class.getMethod("runs", String.class, String.class,
                Integer.class, Integer.class, String.class, Long.class).getAnnotation(GetMapping.class).value())
            .containsExactly("/runs");
        assertThat(AssistantSubagentController.class.getMethod("runDetail", String.class, String.class)
            .getAnnotation(GetMapping.class).value()).containsExactly("/runs/{runId}");
        assertThat(AssistantSubagentController.class.getMethod("runEvents", String.class, String.class,
                Long.class, Integer.class).getAnnotation(GetMapping.class).value())
            .containsExactly("/runs/{runId}/events");
        assertThat(AssistantSubagentController.class.getMethod("stopRun", String.class, String.class)
            .getAnnotation(PostMapping.class).value()).containsExactly("/runs/{runId}/stop");

        String use = "smartdock:assistant:use";
        String edit = "smartdock:assistant:subagent:edit";
        assertThat(perm("defs").value()).containsExactly(use);
        assertThat(perm("options").value()).containsExactly(use);
        assertThat(perm("create", AssistantSubagentDefBo.class).value()).containsExactly(edit);
        assertThat(perm("update", Long.class, AssistantSubagentDefBo.class).value()).containsExactly(edit);
        assertThat(perm("toggle", Long.class, AssistantSubagentToggleBo.class).value()).containsExactly(edit);
        assertThat(perm("override", Long.class, AssistantSubagentOverrideBo.class).value()).containsExactly(edit);
        assertThat(perm("delete", Long.class).value()).containsExactly(edit);
        assertThat(perm("behavior").value()).containsExactly(use);
        SaCheckPermission behaviorPut = perm("saveBehavior", AssistantSubagentBehaviorBo.class);
        assertThat(behaviorPut.value()).containsExactlyInAnyOrder(edit, "smartdock:assistant:config");
        assertThat(behaviorPut.mode()).isEqualTo(SaMode.OR);
        assertThat(perm("runs", String.class, String.class, Integer.class, Integer.class, String.class, Long.class)
            .value()).containsExactly(use);
        assertThat(perm("runDetail", String.class, String.class).value()).containsExactly(use);
        assertThat(perm("runEvents", String.class, String.class, Long.class, Integer.class)
            .value()).containsExactly(use);
        assertThat(perm("stopRun", String.class, String.class).value()).containsExactly(use);

        assertThat(AssistantSubagentController.class.getMethod("create", AssistantSubagentDefBo.class)
            .getAnnotation(Log.class).businessType()).isEqualTo(BusinessType.INSERT);
        assertThat(AssistantSubagentController.class.getMethod("update", Long.class, AssistantSubagentDefBo.class)
            .getAnnotation(Log.class).businessType()).isEqualTo(BusinessType.UPDATE);
        assertThat(AssistantSubagentController.class.getMethod("delete", Long.class)
            .getAnnotation(Log.class).businessType()).isEqualTo(BusinessType.DELETE);
        assertThat(AssistantSubagentController.class.getMethod("stopRun", String.class, String.class)
            .getAnnotation(RepeatSubmit.class)).isNotNull();
        assertThat(AssistantSubagentController.class.getMethod("stopRun", String.class, String.class)
            .getAnnotation(Log.class).businessType()).isEqualTo(BusinessType.OTHER);
        assertThat(AssistantSubagentController.class.getMethod("saveBehavior", AssistantSubagentBehaviorBo.class)
            .getAnnotation(Log.class).businessType()).isEqualTo(BusinessType.UPDATE);
    }

    @Test
    void 定义接口_委托服务并透传canEdit与用户() {
        AssistantSubagentDefVo vo = new AssistantSubagentDefVo(1L, "weekly", "周报", "#2f5fd0", 99L,
            "deepseek · 深度", "deep", "desc", "custom", List.of("read_file"), "prompt", true, true, false, 0, true);
        AssistantSubagentDefListVo list = new AssistantSubagentDefListVo(List.of(vo), List.of());
        when(defService.list(TENANT, true)).thenReturn(list);
        R<AssistantSubagentDefListVo> defs = ctrl(true).defs();
        assertThat(defs.getData()).isSameAs(list);
        verify(defService).list(TENANT, true);

        AssistantSubagentOptionsVo opt = new AssistantSubagentOptionsVo(List.of(), List.of());
        when(defService.options(TENANT)).thenReturn(opt);
        assertThat(ctrl(false).options().getData()).isSameAs(opt);

        AssistantSubagentDefBo bo = new AssistantSubagentDefBo("weekly", "周报", "#2f5fd0", 99L, "deep",
            "desc", "custom", List.of("read_file"), "prompt", true, true);
        when(defService.create(TENANT, USER, bo)).thenReturn(vo);
        assertThat(ctrl(true).create(bo).getData()).isSameAs(vo);
        verify(defService).create(TENANT, USER, bo);

        when(defService.update(TENANT, USER, 5L, bo)).thenReturn(vo);
        assertThat(ctrl(true).update(5L, bo).getData()).isSameAs(vo);

        AssistantSubagentToggleBo toggleBo = new AssistantSubagentToggleBo(false);
        when(defService.toggle(TENANT, USER, 5L, toggleBo)).thenReturn(vo);
        assertThat(ctrl(true).toggle(5L, toggleBo).getData()).isSameAs(vo);

        AssistantSubagentOverrideBo overrideBo = new AssistantSubagentOverrideBo(99L, "deep");
        when(defService.override(TENANT, USER, 5L, overrideBo)).thenReturn(vo);
        assertThat(ctrl(true).override(5L, overrideBo).getData()).isSameAs(vo);

        R<Void> del = ctrl(true).delete(5L);
        assertThat(del.getData()).isNull();
        verify(defService).delete(TENANT, USER, 5L);
    }

    @Test
    void 行为接口_读生效配置与限额_写开关校验空体() {
        AssistantConfigService.EffectiveConfig ec = new AssistantConfigService.EffectiveConfig(
            true, true, 50, BigDecimal.ZERO, "0", 60000, 120, "0", "助手",
            Map.of(), null, false);
        when(configService.effective(TENANT)).thenReturn(ec);
        R<AssistantSubagentBehaviorVo> got = ctrl(true).behavior();
        AssistantSubagentBehaviorVo vo = got.getData();
        assertThat(vo.alwaysBackground()).isFalse();
        assertThat(vo.canEdit()).isTrue();
        assertThat(vo.limits()).isEqualTo(new AssistantSubagentBehaviorVo.Limits(8, 40, 10, 120));

        when(configService.effective(TENANT)).thenReturn(ec);
        AssistantSubagentBehaviorVo readOnly = ctrl(false).behavior().getData();
        assertThat(readOnly.canEdit()).isFalse();

        assertThatThrownBy(() -> ctrl(true).saveBehavior(null))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        assertThatThrownBy(() -> ctrl(true).saveBehavior(new AssistantSubagentBehaviorBo(null)))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        verifyNoInteractions(defService, queryService, runService);
    }

    @Test
    void 行为视图canEdit与定义canEdit分口径_仅config可写行为不可写定义() {
        AssistantConfigService.EffectiveConfig ec = new AssistantConfigService.EffectiveConfig(
            true, true, 50, BigDecimal.ZERO, "0", 60000, 120, "0", "助手",
            Map.of(), null, false);
        when(configService.effective(TENANT)).thenReturn(ec);
        AssistantSubagentController behaviorOnly = new AssistantSubagentController(defService, queryService,
            runService, configService, platformAdminResolver) {
            @Override
            protected String currentTenantId() {
                return TENANT;
            }

            @Override
            protected Long currentUserId() {
                return USER;
            }

            @Override
            protected boolean canEdit(Long userId) {
                return false;
            }

            @Override
            protected boolean canEditBehavior(Long userId) {
                return true;
            }
        };
        assertThat(behaviorOnly.behavior().getData().canEdit()).isTrue();
        AssistantSubagentDefListVo empty = new AssistantSubagentDefListVo(List.of(), List.of());
        when(defService.list(TENANT, false)).thenReturn(empty);
        assertThat(behaviorOnly.defs().getData()).isSameAs(empty);
        verify(defService).list(TENANT, false);
    }

    @Test
    void 行为写接口_委托configService并返回新行为视图() {
        AssistantConfigService.EffectiveConfig ec = new AssistantConfigService.EffectiveConfig(
            true, true, 50, BigDecimal.ZERO, "0", 60000, 120, "0", "助手",
            Map.of(), null, false);
        when(configService.effective(TENANT)).thenReturn(ec);
        R<AssistantSubagentBehaviorVo> res = ctrl(true).saveBehavior(new AssistantSubagentBehaviorBo(false));
        verify(configService).updateSubagentAlwaysBackground(TENANT, false);
        assertThat(res.getData().alwaysBackground()).isFalse();
        assertThat(res.getData().limits().perDay()).isEqualTo(120);
    }

    @Test
    void 运行接口_默认分页与增量参数_委托查询与停止服务() {
        AssistantSubagentDirectoryVo dir = new AssistantSubagentDirectoryVo(List.of(), List.of(),
            0L, false, 1, 20, null);
        when(queryService.directory(TENANT, USER, "th-1", null, 1, 20, null)).thenReturn(dir);
        R<AssistantSubagentDirectoryVo> runs = ctrl(true).runs("th-1", null, null, null, null, null);
        assertThat(runs.getData()).isSameAs(dir);
        verify(queryService).directory(TENANT, USER, "th-1", null, 1, 20, null);

        AssistantSubagentDirectoryVo single = new AssistantSubagentDirectoryVo(List.of(), List.of(),
            0L, false, 1, 0, null);
        when(queryService.directory(TENANT, USER, "th-1", null, 1, 20, "r1")).thenReturn(single);
        assertThat(ctrl(true).runs("th-1", null, null, null, "r1", null).getData()).isSameAs(single);
        when(queryService.directory(TENANT, USER, "th-1", "ended", 2, 100, null)).thenReturn(dir);
        assertThat(ctrl(true).runs("th-1", "ended", 2, 100, null, null).getData()).isSameAs(dir);
        when(queryService.directory(TENANT, USER, "th-1", "ended", 2, 100, null, 77L)).thenReturn(dir);
        assertThat(ctrl(true).runs("th-1", "ended", 2, 100, null, 77L).getData()).isSameAs(dir);

        AssistantSubagentRunVo runVo = new AssistantSubagentRunVo("r1", 1L, "weekly", "周报", "#2f5fd0",
            "th-1", null, null, "running", "任务", "一步", null, null, List.of(), List.of(),
            LocalDateTime.now(), null, null, LocalDateTime.now());
        when(queryService.detail(TENANT, USER, "th-1", "r1")).thenReturn(runVo);
        assertThat(ctrl(true).runDetail("r1", "th-1").getData()).isSameAs(runVo);
        verify(queryService).detail(TENANT, USER, "th-1", "r1");

        AssistantSubagentEventsVo events = new AssistantSubagentEventsVo(List.of(), 0L, "running", false);
        when(queryService.events(TENANT, USER, "th-1", "r1", 0L, 500)).thenReturn(events);
        assertThat(ctrl(true).runEvents("r1", "th-1", null, null).getData()).isSameAs(events);
        when(queryService.events(TENANT, USER, "th-1", "r1", 7L, 100)).thenReturn(events);
        assertThat(ctrl(true).runEvents("r1", "th-1", 7L, 100).getData()).isSameAs(events);

        AssistantSubagentStopVo stopVo = new AssistantSubagentStopVo("r1", "waiting", "已请求停止，子智能体稍后结束");
        when(runService.stop(TENANT, USER, "th-1", "r1")).thenReturn(stopVo);
        R<AssistantSubagentStopVo> stopped = ctrl(true).stopRun("r1", "th-1");
        assertThat(stopped.getData()).isSameAs(stopVo);
        verify(runService).stop(TENANT, USER, "th-1", "r1");
    }
}
