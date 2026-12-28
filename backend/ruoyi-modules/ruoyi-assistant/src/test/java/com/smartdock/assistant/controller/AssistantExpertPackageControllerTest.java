package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.domain.bo.ExpertPackageImportConfirmBo;
import com.smartdock.assistant.domain.bo.ExpertPackageInstallBo;
import com.smartdock.assistant.domain.bo.ExpertPackageRollbackBo;
import com.smartdock.assistant.domain.bo.ExpertPackageUpdateConfirmBo;
import com.smartdock.assistant.domain.bo.ExpertPackageUpdatePreviewBo;
import com.smartdock.assistant.domain.model.AssistantExpertPackage;
import com.smartdock.assistant.domain.model.AssistantExpertPackageImport;
import com.smartdock.assistant.domain.vo.ExpertPackageActionVo;
import com.smartdock.assistant.domain.vo.ExpertPackageDetailVo;
import com.smartdock.assistant.domain.vo.ExpertPackageListVo;
import com.smartdock.assistant.domain.vo.ExpertPackageScanVo;
import com.smartdock.assistant.domain.vo.ExpertPackageUpdatePreviewVo;
import com.smartdock.assistant.mapper.AssistantExpertPackageImportMapper;
import com.smartdock.assistant.mapper.AssistantExpertPackageMapper;
import com.smartdock.assistant.mapper.AssistantExpertPackageVersionMapper;
import com.smartdock.assistant.mapper.AssistantSkillAuditMapper;
import com.smartdock.assistant.mapper.AssistantSkillMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.service.ExpertPackageContentService;
import com.smartdock.assistant.service.ExpertPackageImportService;
import com.smartdock.assistant.service.ExpertPackageScanService;
import com.smartdock.assistant.service.ExpertPackageScanTokenStore;
import com.smartdock.assistant.service.ExpertPackageService;
import com.smartdock.assistant.support.ExpertPackageFingerprint;
import com.smartdock.assistant.support.ExpertPackageZipGuard;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 专家包控制器契约测试（二期之三 WP2）：路径 / 方法 / 权限串（只用既有 use 与 skill:edit）/
 * multipart 与 JSON 双形态 / 参数校验 / 委托服务。不启动 Spring 容器。
 */
@Tag("local")
class AssistantExpertPackageControllerTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;

    private ExpertPackageService packageService;
    private ExpertPackageScanService scanService;
    private ExpertPackageImportService importService;
    private AssistantExpertPackageController controller;

    @BeforeEach
    void setUp() {
        packageService = mock(ExpertPackageService.class);
        scanService = mock(ExpertPackageScanService.class);
        importService = mock(ExpertPackageImportService.class);
        controller = new AssistantExpertPackageController(packageService, scanService, importService) {
            @Override
            protected String currentTenantId() {
                return TENANT;
            }

            @Override
            protected Long currentUserId() {
                return USER;
            }
        };
    }

    @Test
    void 注解契约_路径与既有权限串() throws Exception {
        assertThat(AssistantExpertPackageController.class.getAnnotation(RequestMapping.class).value())
            .containsExactly("/assistant/expert-package");

        Method list = AssistantExpertPackageController.class.getMethod("list");
        assertThat(list.getAnnotation(GetMapping.class).value()).containsExactly("/list");
        assertThat(list.getAnnotation(SaCheckPermission.class).value())
            .containsExactly("smartdock:assistant:use");

        Method detail = AssistantExpertPackageController.class.getMethod("detail", String.class);
        assertThat(detail.getAnnotation(GetMapping.class).value()).containsExactly("/detail");
        assertThat(detail.getAnnotation(SaCheckPermission.class).value())
            .containsExactly("smartdock:assistant:use");

        assertWrite(AssistantExpertPackageController.class.getMethod("scan", MultipartFile.class),
            "/import/scan", MediaType.MULTIPART_FORM_DATA_VALUE);
        assertWrite(AssistantExpertPackageController.class.getMethod("confirmImport",
            ExpertPackageImportConfirmBo.class), "/import/confirm", null);
        assertWrite(AssistantExpertPackageController.class.getMethod("install",
            ExpertPackageInstallBo.class), "/install", null);
        assertWrite(AssistantExpertPackageController.class.getMethod("previewUpdateMultipart",
            String.class, MultipartFile.class), "/update/preview",
            MediaType.MULTIPART_FORM_DATA_VALUE);
        assertWrite(AssistantExpertPackageController.class.getMethod("previewUpdateJson",
            ExpertPackageUpdatePreviewBo.class), "/update/preview",
            MediaType.APPLICATION_JSON_VALUE);
        assertWrite(AssistantExpertPackageController.class.getMethod("confirmUpdate",
            ExpertPackageUpdateConfirmBo.class), "/update/confirm", null);
        assertWrite(AssistantExpertPackageController.class.getMethod("rollback",
            ExpertPackageRollbackBo.class), "/rollback", null);
    }

    private static void assertWrite(Method method, String path, String consumes) {
        PostMapping post = method.getAnnotation(PostMapping.class);
        assertThat(post).as("%s 必须有 @PostMapping", method.getName()).isNotNull();
        assertThat(post.value()).containsExactly(path);
        if (consumes != null) {
            assertThat(post.consumes()).containsExactly(consumes);
        }
        assertThat(method.getAnnotation(SaCheckPermission.class).value())
            .containsExactly("smartdock:assistant:skill:edit");
    }

    @Test
    void 列表与详情_成员只读委托() {
        ExpertPackageListVo listVo = new ExpertPackageListVo(null, List.of(), List.of());
        when(packageService.list(TENANT)).thenReturn(listVo);
        R<ExpertPackageListVo> listRes = controller.list();
        assertThat(listRes.getData()).isSameAs(listVo);
        verify(packageService).list(TENANT);

        ExpertPackageDetailVo detailVo = new ExpertPackageDetailVo("demo", "demo", "demo", null,
            "zip", null, null, "1.0.0", "h", "MIT", USER, null, null, false, List.of(),
            1, 2, null, false, List.of(), List.of(), List.of(), List.of(),
            true, "self", null, null, null, null, null, false, "", List.of(), false);
        when(packageService.detail(TENANT, "demo")).thenReturn(detailVo);
        assertThat(controller.detail("demo").getData()).isSameAs(detailVo);
        assertThatThrownBy(() -> controller.detail(" "))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
    }

    @Test
    void 扫描上传_空文件走扫描拒收_正常与超限委托_读取失败400() throws Exception {
        MultipartFile empty = new MockMultipartFile("file", "a.zip", "application/zip", new byte[0]);
        ExpertPackageScanVo emptyVo = new ExpertPackageScanVo(true, null, null, null, null,
            null, null, null, "a.zip", 0, false, false, 0, 0, 0, 0, 0,
            false, false, false, "", ExpertPackageFingerprint.sha256Hex(new byte[0]),
            List.of(), "拒收");
        when(scanService.scan(eq(TENANT), eq(USER), any(byte[].class), eq("a.zip"), eq(0L)))
            .thenReturn(emptyVo);
        assertThat(controller.scan(empty).getData()).isSameAs(emptyVo);
        verify(scanService).scan(eq(TENANT), eq(USER), any(byte[].class), eq("a.zip"), eq(0L));
        assertThatThrownBy(() -> controller.scan(null))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));

        ExpertPackageScanVo scanVo = new ExpertPackageScanVo(false, "tok", null, "demo", "demo",
            "演示", "1.0.0", "MIT", "a.zip", 5, true, false, 1, 2, 0, 0, 0,
            false, false, false, "h", "z", List.of(), "扫描通过");
        when(scanService.scan(eq(TENANT), eq(USER), any(byte[].class), eq("a.zip"), eq(5L)))
            .thenReturn(scanVo);
        byte[] bytes = "hello".getBytes(StandardCharsets.UTF_8);
        MultipartFile file = new MockMultipartFile("file", "a.zip", "application/zip", bytes);
        assertThat(controller.scan(file).getData()).isSameAs(scanVo);
        verify(scanService).scan(TENANT, USER, bytes, "a.zip", 5L);

        // 超限：不把整包读进内存，流式算实际 sha256 并记 REJECTED 流水
        AssistantExpertPackageImportMapper importMapper =
            mock(AssistantExpertPackageImportMapper.class);
        when(importMapper.insertImport(any())).thenReturn(1);
        AssistantExpertPackageController realController =
            controllerWith(newScanService(importMapper), importService);
        byte[] bigBytes = "big-upload".getBytes(StandardCharsets.UTF_8);
        MultipartFile big = mock(MultipartFile.class);
        when(big.isEmpty()).thenReturn(false);
        when(big.getSize()).thenReturn(ExpertPackageZipGuard.MAX_ARCHIVE_BYTES + 1);
        when(big.getOriginalFilename()).thenReturn("C:\\Users\\x\\big.zip");
        when(big.getInputStream()).thenReturn(new ByteArrayInputStream(bigBytes));
        assertThat(realController.scan(big).getData().rejected()).isTrue();
        ArgumentCaptor<AssistantExpertPackageImport> ledger =
            ArgumentCaptor.forClass(AssistantExpertPackageImport.class);
        verify(importMapper).insertImport(ledger.capture());
        assertThat(ledger.getValue().getStatus()).isEqualTo("REJECTED");
        assertThat(ledger.getValue().getPackageId()).isNull();
        assertThat(ledger.getValue().getOriginalFilename()).isEqualTo("big.zip");
        assertThat(ledger.getValue().getZipSha256())
            .isEqualTo(ExpertPackageFingerprint.sha256Hex(bigBytes));
        assertThat(ledger.getValue().getFindingsJson()).contains("ARCHIVE_TOO_LARGE");

        MultipartFile ioFail = mock(MultipartFile.class);
        when(ioFail.isEmpty()).thenReturn(false);
        when(ioFail.getSize()).thenReturn(10L);
        when(ioFail.getBytes()).thenThrow(new IOException("boom"));
        assertThatThrownBy(() -> controller.scan(ioFail))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
    }

    private AssistantExpertPackageController controllerWith(ExpertPackageScanService realScan,
                                                             ExpertPackageImportService realImport) {
        return new AssistantExpertPackageController(packageService, realScan, realImport) {
            @Override
            protected String currentTenantId() {
                return TENANT;
            }

            @Override
            protected Long currentUserId() {
                return USER;
            }
        };
    }

    private static ExpertPackageScanService newScanService(AssistantExpertPackageImportMapper mapper) {
        try {
            return (ExpertPackageScanService) ExpertPackageScanService.class
                .getConstructor(ExpertPackageScanTokenStore.class,
                    AssistantExpertPackageImportMapper.class)
                .newInstance(new ExpertPackageScanTokenStore(), mapper);
        } catch (NoSuchMethodException e) {
            try {
                return (ExpertPackageScanService) ExpertPackageScanService.class
                    .getConstructor(ExpertPackageScanTokenStore.class)
                    .newInstance(new ExpertPackageScanTokenStore());
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException(ex);
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void 写入接口_确认导入与安装与更新与回滚委托() {
        ExpertPackageActionVo action = new ExpertPackageActionVo("demo", "1.0.0", "IMPORTED",
            "ok", "1.0.0", "h", true, true, false, 2, 1, 0, 2, 1, null);
        ExpertPackageImportConfirmBo confirmBo = new ExpertPackageImportConfirmBo("tok", true, null);
        when(importService.confirmImport(TENANT, USER, confirmBo)).thenReturn(action);
        assertThat(controller.confirmImport(confirmBo).getData()).isSameAs(action);
        assertThatThrownBy(() -> controller.confirmImport(null)).isInstanceOf(ServiceException.class);

        ExpertPackageInstallBo installBo = new ExpertPackageInstallBo("demo");
        when(importService.installBuiltin(TENANT, USER, installBo)).thenReturn(action);
        assertThat(controller.install(installBo).getData()).isSameAs(action);
        assertThatThrownBy(() -> controller.install(null)).isInstanceOf(ServiceException.class);

        ExpertPackageUpdateConfirmBo updateBo = new ExpertPackageUpdateConfirmBo("demo", "tok",
            true, null, true, null);
        when(importService.confirmUpdate(TENANT, USER, updateBo)).thenReturn(action);
        assertThat(controller.confirmUpdate(updateBo).getData()).isSameAs(action);
        assertThatThrownBy(() -> controller.confirmUpdate(null)).isInstanceOf(ServiceException.class);

        ExpertPackageRollbackBo rollbackBo = new ExpertPackageRollbackBo("demo", "1.0.0", null,
            null, true);
        when(importService.rollback(TENANT, USER, rollbackBo)).thenReturn(action);
        assertThat(controller.rollback(rollbackBo).getData()).isSameAs(action);
        assertThatThrownBy(() -> controller.rollback(null)).isInstanceOf(ServiceException.class);
    }

    @Test
    void 更新预览_JSON与multipart双形态_空文件走内置_超限拒收() throws Exception {
        ExpertPackageUpdatePreviewVo preview = new ExpertPackageUpdatePreviewVo(false, false,
            false, "demo", "1.0.0", "2.0.0", "h1", "h2", "tok", null, null, List.of(), "ok");
        when(importService.previewUpdate(TENANT, USER, "demo", null, null, 0)).thenReturn(preview);
        assertThat(controller.previewUpdateJson(new ExpertPackageUpdatePreviewBo("demo")).getData())
            .isSameAs(preview);
        verify(importService).previewUpdate(TENANT, USER, "demo", null, null, 0);
        assertThatThrownBy(() -> controller.previewUpdateJson(null))
            .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> controller.previewUpdateJson(new ExpertPackageUpdatePreviewBo(" ")))
            .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> controller.previewUpdateMultipart(" ", null))
            .isInstanceOf(ServiceException.class);

        // multipart 无 file：走内置模式
        when(importService.previewUpdate(TENANT, USER, "demo", null, null, 0))
            .thenReturn(preview);
        assertThat(controller.previewUpdateMultipart("demo", null).getData()).isSameAs(preview);

        // 空文件按 0 字节 ZIP 走上传路径（由服务层扫描拒收并记流水），不再当内置包预览
        MultipartFile empty = new MockMultipartFile("file", "a.zip", "application/zip", new byte[0]);
        ExpertPackageUpdatePreviewVo emptyPreview = new ExpertPackageUpdatePreviewVo(true, false,
            false, "demo", "1.0.0", "2.0.0", "h1", "h2", null, null, null, List.of(), "压缩包为空");
        when(importService.previewUpdate(eq(TENANT), eq(USER), eq("demo"), any(byte[].class),
            eq("a.zip"), eq(0L))).thenReturn(emptyPreview);
        assertThat(controller.previewUpdateMultipart("demo", empty).getData()).isSameAs(emptyPreview);
        verify(importService).previewUpdate(eq(TENANT), eq(USER), eq("demo"), any(byte[].class),
            eq("a.zip"), eq(0L));

        // 有文件：读取字节并透传文件名与大小
        byte[] zip = "zipbytes".getBytes(StandardCharsets.UTF_8);
        MultipartFile file = new MockMultipartFile("file", "v2.zip", "application/zip", zip);
        ExpertPackageUpdatePreviewVo uploaded = new ExpertPackageUpdatePreviewVo(false, false,
            false, "demo", "1.0.0", "2.0.0", "h1", "h2", "tok2", null, null, List.of(), "ok");
        when(importService.previewUpdate(TENANT, USER, "demo", zip, "v2.zip", (long) zip.length))
            .thenReturn(uploaded);
        assertThat(controller.previewUpdateMultipart("demo", file).getData()).isSameAs(uploaded);

        // 超限文件不读入内存，流式算 sha256 并记 REJECTED 流水
        AssistantExpertPackageMapper pkgMapper = mock(AssistantExpertPackageMapper.class);
        AssistantExpertPackageImportMapper importMapper =
            mock(AssistantExpertPackageImportMapper.class);
        when(importMapper.insertImport(any())).thenReturn(1);
        ExpertPackageImportService realImport = new ExpertPackageImportService(pkgMapper,
            mock(AssistantExpertPackageVersionMapper.class), importMapper,
            mock(AssistantSkillMapper.class), mock(AssistantSubagentDefMapper.class),
            mock(AssistantSkillAuditMapper.class), new ExpertPackageScanTokenStore(),
            mock(ExpertPackageContentService.class));
        AssistantExpertPackage existing = new AssistantExpertPackage();
        existing.setTenantId(TENANT);
        existing.setPackageId("demo");
        existing.setCurrentVersion("1.0.0");
        existing.setContentHash("h1");
        when(pkgMapper.selectByTenantAndPackage(TENANT, "demo")).thenReturn(existing);
        AssistantExpertPackageController realController =
            controllerWith(scanService, realImport);
        byte[] bigBytes = "big-update-bytes".getBytes(StandardCharsets.UTF_8);
        MultipartFile big = mock(MultipartFile.class);
        when(big.isEmpty()).thenReturn(false);
        when(big.getSize()).thenReturn(ExpertPackageZipGuard.MAX_ARCHIVE_BYTES + 1);
        when(big.getOriginalFilename()).thenReturn("C:\\Users\\x\\big-v2.zip");
        when(big.getInputStream()).thenReturn(new ByteArrayInputStream(bigBytes));
        ExpertPackageUpdatePreviewVo realRejected =
            realController.previewUpdateMultipart("demo", big).getData();
        assertThat(realRejected.rejected()).isTrue();
        ArgumentCaptor<AssistantExpertPackageImport> ledger =
            ArgumentCaptor.forClass(AssistantExpertPackageImport.class);
        verify(importMapper).insertImport(ledger.capture());
        assertThat(ledger.getValue().getStatus()).isEqualTo("REJECTED");
        assertThat(ledger.getValue().getPackageId()).isEqualTo("demo");
        assertThat(ledger.getValue().getOriginalFilename()).isEqualTo("big-v2.zip");
        assertThat(ledger.getValue().getZipSha256())
            .isEqualTo(ExpertPackageFingerprint.sha256Hex(bigBytes));
        assertThat(ledger.getValue().getFindingsJson()).contains("ARCHIVE_TOO_LARGE");
    }
}
