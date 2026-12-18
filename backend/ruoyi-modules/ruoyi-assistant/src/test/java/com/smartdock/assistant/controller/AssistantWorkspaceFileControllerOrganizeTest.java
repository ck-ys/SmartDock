package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.domain.bo.WorkspaceFileDeleteBo;
import com.smartdock.assistant.domain.bo.WorkspaceFileMkdirBo;
import com.smartdock.assistant.domain.bo.WorkspaceFileMoveBo;
import com.smartdock.assistant.domain.bo.WorkspaceFileRenameBo;
import com.smartdock.assistant.domain.bo.WorkspaceFileTrashRestoreBo;
import com.smartdock.assistant.domain.vo.WorkspaceFileListVo;
import com.smartdock.assistant.domain.vo.WorkspaceTrashItemVo;
import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.service.WorkspaceFileService;
import org.dromara.common.core.domain.R;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 会话文件整理六个控制器接口（三张板并行 Q1，2026-12-17）：路径 / 权限串存在、委托服务参数、
 * ResponseEntity 状态与安全头（{@code X-Content-Type-Options: nosniff}、{@code Cache-Control: private, no-store}）、
 * 文件异常处理器翻真实状态码。
 */
@Tag("local")
class AssistantWorkspaceFileControllerOrganizeTest {

    private static final String TENANT = "000000";
    private static final Long USER = 7L;
    private static final String THREAD = "th-file-ctl";

    private final WorkspaceFileService service = mock(WorkspaceFileService.class);

    private class TestController extends AssistantWorkspaceFileController {
        TestController() {
            super(service);
        }

        @Override
        protected String tenantId() {
            return TENANT;
        }

        @Override
        protected Long userId() {
            return USER;
        }
    }

    @Test
    void 六个接口路径与权限串存在() throws Exception {
        Class<?> clazz = AssistantWorkspaceFileController.class;
        assertThatPermissionAndMapping(clazz.getMethod("mkdir", WorkspaceFileMkdirBo.class),
            PostMapping.class, "/mkdir");
        assertThatPermissionAndMapping(clazz.getMethod("rename", WorkspaceFileRenameBo.class),
            PostMapping.class, "/rename");
        assertThatPermissionAndMapping(clazz.getMethod("move", WorkspaceFileMoveBo.class),
            PostMapping.class, "/move");
        assertThatPermissionAndMapping(clazz.getMethod("delete", WorkspaceFileDeleteBo.class),
            PostMapping.class, "/delete");
        assertThatPermissionAndMapping(clazz.getMethod("trash", String.class),
            GetMapping.class, "/trash");
        assertThatPermissionAndMapping(clazz.getMethod("restoreTrash", WorkspaceFileTrashRestoreBo.class),
            PostMapping.class, "/trash/restore");
    }

    private static void assertThatPermissionAndMapping(Method method, Class<? extends java.lang.annotation.Annotation> mappingType, String path)
        throws Exception {
        SaCheckPermission perm = method.getAnnotation(SaCheckPermission.class);
        assertEquals(1, perm.value().length);
        assertEquals("smartdock:assistant:use", perm.value()[0]);
        java.lang.annotation.Annotation mapping = method.getAnnotation(mappingType);
        String[] values = (String[]) mappingType.getMethod("value").invoke(mapping);
        assertEquals(1, values.length);
        assertEquals(path, values[0]);
    }

    @Test
    void 六个接口委托服务并带安全头() {
        TestController c = new TestController();
        WorkspaceFileListVo list = new WorkspaceFileListVo();
        WorkspaceTrashItemVo item = new WorkspaceTrashItemVo();
        item.setTrashId("k-1");
        item.setOriginalPath("notes/a.md");
        item.setName("a.md");
        item.setIsDir(false);

        when(service.mkdir(TENANT, USER, THREAD, "归档/2026")).thenReturn(list);
        WorkspaceFileMkdirBo mkdir = new WorkspaceFileMkdirBo();
        mkdir.setThreadId(THREAD);
        mkdir.setPath("归档/2026");
        ResponseEntity<R<WorkspaceFileListVo>> r1 = c.mkdir(mkdir);
        assertOkSecured(r1.getHeaders());
        assertSame(list, r1.getBody().getData());

        when(service.rename(TENANT, USER, THREAD, "notes/a.md", "b.md")).thenReturn(list);
        WorkspaceFileRenameBo rename = new WorkspaceFileRenameBo();
        rename.setThreadId(THREAD);
        rename.setPath("notes/a.md");
        rename.setNewName("b.md");
        ResponseEntity<R<WorkspaceFileListVo>> r2 = c.rename(rename);
        assertOkSecured(r2.getHeaders());
        assertSame(list, r2.getBody().getData());

        when(service.move(TENANT, USER, THREAD, "notes/b.md", "归档")).thenReturn(list);
        WorkspaceFileMoveBo move = new WorkspaceFileMoveBo();
        move.setThreadId(THREAD);
        move.setPath("notes/b.md");
        move.setTargetDir("归档");
        ResponseEntity<R<WorkspaceFileListVo>> r3 = c.move(move);
        assertOkSecured(r3.getHeaders());
        assertSame(list, r3.getBody().getData());

        when(service.delete(TENANT, USER, THREAD, "归档/b.md")).thenReturn(item);
        WorkspaceFileDeleteBo delete = new WorkspaceFileDeleteBo();
        delete.setThreadId(THREAD);
        delete.setPath("归档/b.md");
        ResponseEntity<R<WorkspaceTrashItemVo>> r4 = c.delete(delete);
        assertOkSecured(r4.getHeaders());
        assertSame(item, r4.getBody().getData());
        assertEquals(Boolean.FALSE, r4.getBody().getData().getIsDir());

        when(service.listTrash(TENANT, USER, THREAD)).thenReturn(List.of(item));
        ResponseEntity<R<List<WorkspaceTrashItemVo>>> r5 = c.trash(THREAD);
        assertOkSecured(r5.getHeaders());
        assertEquals(1, r5.getBody().getData().size());
        assertEquals("k-1", r5.getBody().getData().get(0).getTrashId());

        when(service.restoreTrash(TENANT, USER, THREAD, "k-1")).thenReturn(list);
        WorkspaceFileTrashRestoreBo restore = new WorkspaceFileTrashRestoreBo();
        restore.setThreadId(THREAD);
        restore.setTrashId("k-1");
        ResponseEntity<R<WorkspaceFileListVo>> r6 = c.restoreTrash(restore);
        assertOkSecured(r6.getHeaders());
        assertSame(list, r6.getBody().getData());

        verify(service).mkdir(TENANT, USER, THREAD, "归档/2026");
        verify(service).rename(TENANT, USER, THREAD, "notes/a.md", "b.md");
        verify(service).move(TENANT, USER, THREAD, "notes/b.md", "归档");
        verify(service).delete(TENANT, USER, THREAD, "归档/b.md");
        verify(service).listTrash(TENANT, USER, THREAD);
        verify(service).restoreTrash(TENANT, USER, THREAD, "k-1");
    }

    @Test
    void 文件异常翻成真实状态码与人话并带安全头() {
        ResponseEntity<R<Void>> resp = new TestController()
            .onFileError(new WorkspaceFileException(400, "原位置已有同名文件，先改名或移走后再恢复"));
        assertEquals(400, resp.getStatusCode().value());
        assertOkSecured(resp.getHeaders());
        assertTrue(resp.getBody().getMsg().contains("原位置已有同名文件"));

        ResponseEntity<R<Void>> notFound = new TestController()
            .onFileError(WorkspaceFileException.notFound("会话不存在或无权访问"));
        assertEquals(404, notFound.getStatusCode().value());
    }

    private static void assertOkSecured(HttpHeaders headers) {
        assertEquals("nosniff", headers.getFirst("X-Content-Type-Options"));
        assertEquals("private, no-store", headers.getFirst(HttpHeaders.CACHE_CONTROL));
    }
}
