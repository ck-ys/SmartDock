package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.stp.StpUtil;
import com.smartdock.assistant.domain.bo.ConversationBatchIdsBo;
import com.smartdock.assistant.domain.bo.ConversationPinBo;
import com.smartdock.assistant.domain.bo.ConversationRewindBo;
import com.smartdock.assistant.domain.bo.ShareCreateBo;
import com.smartdock.assistant.domain.vo.AssistantConversationShareVo;
import com.smartdock.assistant.domain.vo.PublicShareVo;
import com.smartdock.assistant.domain.vo.RewindPreflightVo;
import com.smartdock.assistant.domain.vo.RewindResultVo;
import com.smartdock.assistant.domain.vo.ShareCreateVo;
import com.smartdock.assistant.domain.vo.ShareImportVo;
import com.smartdock.assistant.domain.vo.ShareTurnOptionVo;
import com.smartdock.assistant.service.ConversationMetaService;
import com.smartdock.assistant.service.ConversationRewindService;
import com.smartdock.assistant.service.ConversationShareService;
import com.smartdock.assistant.service.PublicShareService;
import com.smartdock.assistant.support.ActiveScopeResolver;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BE 工作包（Q6 / Q8-E / Q8-S / Q10）新端点契约与接线钉：
 * 路径 / 动词 / 权限串（smartdock:assistant:use）逐字固定；Q6 六个写端点审计标题固定；
 * 公开 GET 无权限注解且始终带 Cache-Control: no-store + X-Robots-Tag: noindex（失败也带头）；
 * 公开 import 手动 StpUtil 登录+权限校验；共享 scopeResolver 输出 tenant/user。
 */
@Tag("local")
@SuppressWarnings({"unchecked", "rawtypes"})
class AssistantConversationManageEndpointContractTest {

    private static final String T = "t1";
    private static final Long U = 7L;
    private static final String USE = "smartdock:assistant:use";
    private static final String TOKEN = "A".repeat(32);

    private static final ActiveScopeResolver.Context CTX = new ActiveScopeResolver.Context(
        ActiveScopeResolver.Scope.PERSONAL, T, U, false, false);

    private static void assertClassMapping(Class<?> c, String expected) {
        RequestMapping rm = c.getAnnotation(RequestMapping.class);
        assertThat(rm).as(c.getSimpleName() + " 缺 @RequestMapping").isNotNull();
        assertThat(Arrays.asList(rm.value())).as(c.getSimpleName() + " 类路径").containsExactly(expected);
    }

    private static Method methodByName(Class<?> c, String name) {
        return Arrays.stream(c.getDeclaredMethods()).filter(x -> x.getName().equals(name)).findFirst()
            .orElseThrow(() -> new AssertionError(c.getSimpleName() + " 缺方法 " + name));
    }

    private static void assertEndpoint(Class<?> c, String methodName, Class<? extends Annotation> mapping,
                                       String path, boolean requiresPermission) throws Exception {
        Method m = methodByName(c, methodName);
        Annotation anno = m.getAnnotation(mapping);
        assertThat(anno).as(methodName + " 缺 " + mapping.getSimpleName()).isNotNull();
        String[] value = (String[]) mapping.getMethod("value").invoke(anno);
        if (path.isEmpty()) {
            assertThat(value).as(methodName + " 路径（类根）应为空").isEmpty();
        } else {
            assertThat(Arrays.asList(value)).as(methodName + " 路径").containsExactly(path);
        }
        SaCheckPermission perm = m.getAnnotation(SaCheckPermission.class);
        if (requiresPermission) {
            assertThat(perm).as(methodName + " 缺 @SaCheckPermission").isNotNull();
            assertThat(perm.value()).as(methodName + " 权限串").containsExactly(USE);
        } else {
            assertThat(perm).as(methodName + " 应匿名可访问（白名单路径），不得挂权限注解").isNull();
        }
    }

    private static void assertLog(Class<?> c, String methodName, String title, BusinessType type) {
        Log log = methodByName(c, methodName).getAnnotation(Log.class);
        assertThat(log).as(c.getSimpleName() + "." + methodName + " 缺 @Log").isNotNull();
        assertThat(log.title()).isEqualTo(title);
        assertThat(log.businessType()).isEqualTo(type);
    }

    @Test
    void Q6会话管理端点路径动词权限与审计钉死() throws Exception {
        Class<?> c = AssistantConversationManageController.class;
        assertClassMapping(c, "/assistant");
        assertEndpoint(c, "delete", PostMapping.class, "/conversation/{id}/delete", true);
        assertEndpoint(c, "batchRestore", PostMapping.class, "/conversation/batch-restore", true);
        assertEndpoint(c, "batchDelete", PostMapping.class, "/conversation/batch-delete", true);
        assertEndpoint(c, "deleteAllArchived", PostMapping.class, "/conversation/delete-all-archived", true);
        assertEndpoint(c, "pin", PostMapping.class, "/conversation/{id}/pin", true);
        assertEndpoint(c, "read", PostMapping.class, "/conversation/{id}/read", true);

        assertLog(c, "delete", "AI助手-删除会话", BusinessType.DELETE);
        assertLog(c, "batchRestore", "AI助手-批量恢复会话", BusinessType.UPDATE);
        assertLog(c, "batchDelete", "AI助手-批量删除会话", BusinessType.DELETE);
        assertLog(c, "deleteAllArchived", "AI助手-删除全部已归档会话", BusinessType.DELETE);
        assertLog(c, "pin", "AI助手-置顶会话", BusinessType.UPDATE);
    }

    @Test
    void Q8E回退端点路径动词权限钉死_预检与执行分离() throws Exception {
        Class<?> c = AssistantConversationRewindController.class;
        assertClassMapping(c, "/assistant");
        assertEndpoint(c, "preflight", PostMapping.class, "/conversation/{id}/rewind/preflight", true);
        assertEndpoint(c, "rewind", PostMapping.class, "/conversation/{id}/rewind", true);
    }

    @Test
    void Q8S分享管理端点路径动词权限钉死() throws Exception {
        Class<?> c = AssistantShareController.class;
        assertClassMapping(c, "/assistant/share");
        assertEndpoint(c, "create", PostMapping.class, "", true);
        assertEndpoint(c, "mine", GetMapping.class, "/mine", true);
        assertEndpoint(c, "turns", GetMapping.class, "/turns", true);
        assertEndpoint(c, "revoke", PostMapping.class, "/{id}/revoke", true);
        assertEndpoint(c, "restore", PostMapping.class, "/{id}/restore", true);
        assertEndpoint(c, "delete", DeleteMapping.class, "/{id}", true);
    }

    @Test
    void Q8S公开端点_读匿名_导入需登录权限注解() throws Exception {
        Class<?> c = AssistantPublicShareController.class;
        assertClassMapping(c, "/assistant/public/share");
        assertEndpoint(c, "get", GetMapping.class, "/{token}", false);
        assertEndpoint(c, "importShare", PostMapping.class, "/{token}/import", true);
    }

    @Test
    void Q6控制器接线_scope上送与空pinned400() {
        ActiveScopeResolver resolver = mock(ActiveScopeResolver.class);
        ConversationMetaService meta = mock(ConversationMetaService.class);
        when(resolver.resolve()).thenReturn(CTX);
        AssistantConversationManageController ctrl = new AssistantConversationManageController(resolver, meta);

        ctrl.delete(100L);
        verify(meta).deleteConversation(T, U, 100L);

        ConversationBatchIdsBo ids = new ConversationBatchIdsBo();
        ids.setIds(List.of(1L, 2L));
        when(meta.batchRestoreConversations(T, U, ids.getIds())).thenReturn(2);
        assertThat(ctrl.batchRestore(ids).getData()).isEqualTo(2);

        when(meta.batchDeleteConversations(T, U, ids.getIds())).thenReturn(1);
        assertThat(ctrl.batchDelete(ids).getData()).isEqualTo(1);

        when(meta.deleteAllArchivedConversations(T, U)).thenReturn(5);
        assertThat(ctrl.deleteAllArchived().getData()).isEqualTo(5);

        ConversationPinBo pin = new ConversationPinBo();
        pin.setPinned(Boolean.TRUE);
        ctrl.pin(100L, pin);
        verify(meta).pinConversation(T, U, 100L, true);
        ConversationPinBo unpin = new ConversationPinBo();
        unpin.setPinned(Boolean.FALSE);
        ctrl.pin(100L, unpin);
        verify(meta).pinConversation(T, U, 100L, false);

        assertThatThrownBy(() -> ctrl.pin(100L, new ConversationPinBo()))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        assertThatThrownBy(() -> ctrl.pin(100L, null))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));

        ctrl.read(100L);
        verify(meta).markConversationRead(T, U, 100L);
    }

    @Test
    void Q8E控制器接线_messageId与workspaceMode原样下传() {
        ActiveScopeResolver resolver = mock(ActiveScopeResolver.class);
        ConversationRewindService rewind = mock(ConversationRewindService.class);
        when(resolver.resolve()).thenReturn(CTX);
        AssistantConversationRewindController ctrl = new AssistantConversationRewindController(resolver, rewind);

        RewindPreflightVo pre = new RewindPreflightVo();
        pre.setSupported(false);
        pre.setBlocked(true);
        pre.setReason("不支持");
        ConversationRewindBo bo = new ConversationRewindBo();
        bo.setMessageId(200L);
        when(rewind.preflight(T, U, 100L, 200L)).thenReturn(pre);
        assertThat(ctrl.preflight(100L, bo).getData()).isSameAs(pre);

        RewindResultVo res = new RewindResultVo();
        res.setOk(true);
        res.setCutCount(3);
        bo.setWorkspaceMode("rewind");
        when(rewind.rewind(T, U, 100L, 200L, "rewind")).thenReturn(res);
        assertThat(ctrl.rewind(100L, bo).getData()).isSameAs(res);
        verify(rewind).rewind(T, U, 100L, 200L, "rewind");
    }

    @Test
    void Q8S分享控制器接线_分页夹紧与前缀地址与scope() {
        ActiveScopeResolver resolver = mock(ActiveScopeResolver.class);
        ConversationShareService shareService = mock(ConversationShareService.class);
        when(resolver.resolve()).thenReturn(CTX);
        AssistantShareController ctrl = new AssistantShareController(resolver, shareService);

        ShareCreateVo created = new ShareCreateVo();
        created.setId(1L);
        created.setToken(TOKEN);
        created.setUrl("http://localhost:8090/s/" + TOKEN);
        ShareCreateBo bo = new ShareCreateBo();
        bo.setConversationId(100L);
        bo.setPermission("view");
        bo.setConfirmedNoSensitive(true);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setScheme("http");
        req.setServerName("localhost");
        req.setServerPort(8090);
        when(shareService.createShare(T, U, bo, "http://localhost:8090")).thenReturn(created);
        assertThat(ctrl.create(bo, req).getData()).isSameAs(created);

        AssistantConversationShareVo row = new AssistantConversationShareVo();
        row.setId(9L);
        row.setRevoked(false);
        row.setExpired(false);
        when(shareService.listMine(T, U, "kw", 100, 200)).thenReturn(List.of(row));
        when(shareService.countMine(T, U, "kw")).thenReturn(1L);
        TableDataInfo<AssistantConversationShareVo> page = ctrl.mine("kw", 3, 500);
        assertThat(page.getRows()).containsExactly(row);
        assertThat(page.getTotal()).isEqualTo(1L);
        verify(shareService).listMine(T, U, "kw", 100, 200);

        // D-04：pageNum 极大值时夹到上界 100_000，offset 不溢出成负数
        when(shareService.listMine(T, U, "kw", 20, 1_999_980)).thenReturn(List.of());
        ctrl.mine("kw", Integer.MAX_VALUE, 20);
        verify(shareService).listMine(T, U, "kw", 20, 1_999_980);

        ctrl.revoke(9L);
        verify(shareService).revoke(T, U, 9L);
        ctrl.restore(9L);
        verify(shareService).restore(T, U, 9L);
        ctrl.delete(9L);
        verify(shareService).delete(T, U, 9L);

        // 契约 P1：分享可选回合走服务端权威列表（index=数据库活跃回合序号）
        ShareTurnOptionVo option = new ShareTurnOptionVo();
        option.setIndex(0);
        option.setMessageId(11L);
        option.setPrompt("q1");
        option.setSummary("a1");
        option.setCompleted(true);
        when(shareService.listShareTurns(T, U, 100L)).thenReturn(List.of(option));
        assertThat(ctrl.turns(100L).getData()).containsExactly(option);
        verify(shareService).listShareTurns(T, U, 100L);
    }

    @Test
    void 公开GET_成功与失败都带noStore与noindex头() {
        ActiveScopeResolver resolver = mock(ActiveScopeResolver.class);
        PublicShareService service = mock(PublicShareService.class);
        AssistantPublicShareController ctrl = new AssistantPublicShareController(resolver, service);

        PublicShareVo vo = new PublicShareVo();
        vo.setTitle("标题");
        when(service.getPublic(eq(TOKEN), any())).thenReturn(vo);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("192.0.2.5");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        assertThat(ctrl.get(TOKEN, req, resp).getData()).isSameAs(vo);
        assertThat(resp.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(resp.getHeader("X-Robots-Tag")).isEqualTo("noindex");

        when(service.getPublic(eq(TOKEN), any()))
            .thenThrow(new ServiceException("分享链接不存在或已失效", 404));
        MockHttpServletResponse failResp = new MockHttpServletResponse();
        assertThatThrownBy(() -> ctrl.get(TOKEN, req, failResp))
            .isInstanceOf(ServiceException.class);
        assertThat(failResp.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(failResp.getHeader("X-Robots-Tag")).isEqualTo("noindex");
    }

    @Test
    void 公开导入_手动StpUtil登录与use权限校验后按当前作用域导入() {
        ActiveScopeResolver resolver = mock(ActiveScopeResolver.class);
        PublicShareService service = mock(PublicShareService.class);
        when(resolver.resolve()).thenReturn(CTX);
        AssistantPublicShareController ctrl = new AssistantPublicShareController(resolver, service);

        ShareImportVo imported = new ShareImportVo();
        imported.setConversationId(9001L);
        when(service.importShare(eq(TOKEN), eq(T), eq(U), any())).thenReturn(imported);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("192.0.2.5");

        try (MockedStatic<StpUtil> stp = Mockito.mockStatic(StpUtil.class)) {
            assertThat(ctrl.importShare(TOKEN, req).getData()).isSameAs(imported);
            stp.verify(StpUtil::checkLogin);
            stp.verify(() -> StpUtil.checkPermission(USE));
        }
        verify(resolver).resolve();
        verify(service).importShare(eq(TOKEN), eq(T), eq(U), any());
        verify(service, never()).getPublic(any(), any());
    }
}
