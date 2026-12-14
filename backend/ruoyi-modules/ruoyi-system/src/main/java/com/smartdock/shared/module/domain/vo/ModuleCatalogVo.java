package com.smartdock.shared.module.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 模块目录：五个模块的状态 + 当前登录者能不能改 + 可用的恢复点。所有登录用户都能看。
 *
 * @author smartdock
 */
@Data
public class ModuleCatalogVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private List<ModuleVo> modules = new ArrayList<>();

    /** 当前登录者能不能改开关（owner / 平台管理员，且带 smartdock:module:edit 权限点） */
    private Boolean canEdit;

    /** 当前登录者有没有 smartdock:module:edit 权限点（能不能进设置页操作） */
    private Boolean hasEditPermission;

    /** solo / shared / org */
    private String deploymentMode;

    /** 没权限时给人看的一句话：该找谁开 */
    private String editHint;

    /** 可用的恢复点；没有就为空 */
    private ModuleRestorePointVo restorePoint;
}
