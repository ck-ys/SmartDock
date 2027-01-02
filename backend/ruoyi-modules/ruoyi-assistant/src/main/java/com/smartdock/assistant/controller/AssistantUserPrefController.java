package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.satoken.utils.LoginHelper;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.smartdock.assistant.domain.bo.AssistantUserPrefBo;
import com.smartdock.assistant.domain.vo.AssistantUserPrefVo;
import com.smartdock.assistant.service.AssistantUserPrefService;

/**
 * 助手常规偏好接口（批C Q8 案1，2026-11-15）。
 *
 * <p>只操作本人的数据（租户+用户双谓词在 Mapper 里），所以权限沿用
 * {@code smartdock:assistant:use}——不新增权限串、不新增菜单。</p>
 */
@Tag(name = "助手常规偏好", description = "本人常规设置与回答偏好（换设备仍在）")
@RestController
@RequestMapping("/assistant/user-pref")
@RequiredArgsConstructor
public class AssistantUserPrefController {

    private final AssistantUserPrefService prefService;

    /** 读本人偏好；没存过返回默认值 + saved=false */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping
    public R<AssistantUserPrefVo> get() {
        return R.ok(prefService.load(LoginHelper.getTenantId(), LoginHelper.getUserId()));
    }

    /** 八项常规偏好保存；回答偏好不传时沿用原值，显式空串清空 */
    @SaCheckPermission("smartdock:assistant:use")
    @Log(title = "助手-常规偏好", businessType = BusinessType.UPDATE, excludeParamNames = "answerPreference")
    // 老客户端沿用原路径。新客户端的局部写和首次回填遇到旧服务时应被拒绝，避免被当作全量保存。
    @PutMapping({"", "/changes"})
    public R<Void> save(@RequestBody AssistantUserPrefBo bo) {
        // 枚举外的值：抛业务异常走全局处理（人话回前端，操作日志记 FAIL——不再吃掉异常记成 SUCCESS）
        prefService.save(LoginHelper.getTenantId(), LoginHelper.getUserId(), bo);
        return R.ok();
    }
}
