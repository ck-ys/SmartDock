package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.domain.bo.ExpertPackageImportConfirmBo;
import com.smartdock.assistant.domain.bo.ExpertPackageInstallBo;
import com.smartdock.assistant.domain.bo.ExpertPackageRollbackBo;
import com.smartdock.assistant.domain.bo.ExpertPackageUpdateConfirmBo;
import com.smartdock.assistant.domain.bo.ExpertPackageUpdatePreviewBo;
import com.smartdock.assistant.domain.vo.ExpertPackageActionVo;
import com.smartdock.assistant.domain.vo.ExpertPackageDetailVo;
import com.smartdock.assistant.domain.vo.ExpertPackageListVo;
import com.smartdock.assistant.domain.vo.ExpertPackageScanVo;
import com.smartdock.assistant.domain.vo.ExpertPackageUpdatePreviewVo;
import com.smartdock.assistant.service.ExpertPackageImportService;
import com.smartdock.assistant.service.ExpertPackageScanService;
import com.smartdock.assistant.service.ExpertPackageService;
import com.smartdock.assistant.support.ExpertPackageZipGuard;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.common.web.core.BaseController;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 专家包导入 / 推荐包安装 / 版本更新与回滚接口（二期之三 · WP2，板 Q1-1…Q8-1）。
 *
 * <p>复用现有权限串：成员只读查看走 {@code smartdock:assistant:use}；导入、安装、更新、
 * 回滚走 {@code smartdock:assistant:skill:edit}。控制器只做参数与权限门卫，
 * 扫描 / 令牌 / 事务 / 版本快照 / 租户归属全部在服务层；不写 {@code mcp_server}、
 * 不执行包内脚本 / hooks。</p>
 */
@Tag(name = "助手专家包", description = "专家包列表、详情、ZIP 扫描导入、内置推荐包安装、更新与回滚")
@RestController
@RequestMapping("/assistant/expert-package")
@RequiredArgsConstructor
public class AssistantExpertPackageController extends BaseController {

    private final ExpertPackageService packageService;
    private final ExpertPackageScanService scanService;
    private final ExpertPackageImportService importService;

    /** 租户：动态优先，兜底登录租户（protected 供单测覆写） */
    protected String currentTenantId() {
        String tenantId = null;
        try {
            tenantId = TenantHelper.getTenantId();
        } catch (Exception ignored) {
            tenantId = null;
        }
        if (tenantId == null || tenantId.isBlank()) {
            tenantId = LoginHelper.getTenantId();
        }
        if (tenantId == null || tenantId.isBlank()) {
            throw new ServiceException("当前登录租户无效", 403);
        }
        return tenantId;
    }

    /** 当前登录用户（protected 供单测覆写） */
    protected Long currentUserId() {
        Long userId = LoginHelper.getUserId();
        if (userId == null) {
            throw new ServiceException("未登录", 401);
        }
        return userId;
    }

    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/list")
    public R<ExpertPackageListVo> list() {
        return R.ok(packageService.list(currentTenantId()));
    }

    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/detail")
    public R<ExpertPackageDetailVo> detail(@RequestParam("packageId") String packageId) {
        if (packageId == null || packageId.isBlank()) {
            throw new ServiceException("专家包标识不能为空", 400);
        }
        return R.ok(packageService.detail(currentTenantId(), packageId));
    }

    @SaCheckPermission("smartdock:assistant:skill:edit")
    @Log(title = "专家包-导入扫描", businessType = BusinessType.OTHER)
    @PostMapping(value = "/import/scan", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public R<ExpertPackageScanVo> scan(@RequestParam("file") MultipartFile file) {
        if (file == null) {
            throw new ServiceException("请选择专家包 ZIP 文件", 400);
        }
        String tenantId = currentTenantId();
        Long userId = currentUserId();
        if (file.getSize() > ExpertPackageZipGuard.MAX_ARCHIVE_BYTES) {
            String sha256 = sha256Hex(file);
            return R.ok(scanService.rejectOversized(tenantId, userId, file.getOriginalFilename(),
                file.getSize(), sha256));
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new ServiceException("读取上传文件失败，请重试", 400);
        }
        return R.ok(scanService.scan(tenantId, userId, bytes, file.getOriginalFilename(),
            file.getSize()));
    }

    @SaCheckPermission("smartdock:assistant:skill:edit")
    @Log(title = "专家包-确认导入", businessType = BusinessType.INSERT)
    @PostMapping("/import/confirm")
    public R<ExpertPackageActionVo> confirmImport(@RequestBody ExpertPackageImportConfirmBo bo) {
        if (bo == null) {
            throw new ServiceException("请求内容不能为空", 400);
        }
        return R.ok(importService.confirmImport(currentTenantId(), currentUserId(), bo));
    }

    @SaCheckPermission("smartdock:assistant:skill:edit")
    @Log(title = "专家包-内置安装", businessType = BusinessType.INSERT)
    @PostMapping("/install")
    public R<ExpertPackageActionVo> install(@RequestBody ExpertPackageInstallBo bo) {
        if (bo == null) {
            throw new ServiceException("请求内容不能为空", 400);
        }
        return R.ok(importService.installBuiltin(currentTenantId(), currentUserId(), bo));
    }

    @SaCheckPermission("smartdock:assistant:skill:edit")
    @Log(title = "专家包-更新预览", businessType = BusinessType.UPDATE)
    @PostMapping(value = "/update/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public R<ExpertPackageUpdatePreviewVo> previewUpdateMultipart(
        @RequestParam("packageId") String packageId,
        @RequestPart(value = "file", required = false) MultipartFile file) {
        if (packageId == null || packageId.isBlank()) {
            throw new ServiceException("专家包标识不能为空", 400);
        }
        String tenantId = currentTenantId();
        Long userId = currentUserId();
        if (file == null) {
            return R.ok(importService.previewUpdate(tenantId, userId, packageId, null,
                null, 0));
        }
        if (file.getSize() > ExpertPackageZipGuard.MAX_ARCHIVE_BYTES) {
            String sha256 = sha256Hex(file);
            return R.ok(importService.rejectOversizedPreview(tenantId, userId, packageId,
                file.getOriginalFilename(), file.getSize(), sha256));
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new ServiceException("读取上传文件失败，请重试", 400);
        }
        return R.ok(importService.previewUpdate(tenantId, userId, packageId, bytes,
            file.getOriginalFilename(), file.getSize()));
    }

    @SaCheckPermission("smartdock:assistant:skill:edit")
    @Log(title = "专家包-更新预览", businessType = BusinessType.UPDATE)
    @PostMapping(value = "/update/preview", consumes = MediaType.APPLICATION_JSON_VALUE)
    public R<ExpertPackageUpdatePreviewVo> previewUpdateJson(
        @RequestBody ExpertPackageUpdatePreviewBo bo) {
        if (bo == null || bo.packageId() == null || bo.packageId().isBlank()) {
            throw new ServiceException("专家包标识不能为空", 400);
        }
        return R.ok(importService.previewUpdate(currentTenantId(), currentUserId(), bo.packageId(),
            null, null, 0));
    }

    @SaCheckPermission("smartdock:assistant:skill:edit")
    @Log(title = "专家包-确认更新", businessType = BusinessType.UPDATE)
    @PostMapping("/update/confirm")
    public R<ExpertPackageActionVo> confirmUpdate(@RequestBody ExpertPackageUpdateConfirmBo bo) {
        if (bo == null) {
            throw new ServiceException("请求内容不能为空", 400);
        }
        return R.ok(importService.confirmUpdate(currentTenantId(), currentUserId(), bo));
    }

    @SaCheckPermission("smartdock:assistant:skill:edit")
    @Log(title = "专家包-回滚", businessType = BusinessType.UPDATE)
    @PostMapping("/rollback")
    public R<ExpertPackageActionVo> rollback(@RequestBody ExpertPackageRollbackBo bo) {
        if (bo == null) {
            throw new ServiceException("请求内容不能为空", 400);
        }
        return R.ok(importService.rollback(currentTenantId(), currentUserId(), bo));
    }

    private static String sha256Hex(MultipartFile file) {
        try (InputStream in = file.getInputStream()) {
            if (in == null) {
                throw new IOException("上传文件流为空");
            }
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new ServiceException("读取上传文件失败，请重试", 400);
        }
    }
}
