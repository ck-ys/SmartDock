package com.smartdock.shared.module.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 一次开关操作的结果。
 *
 * @author smartdock
 */
@Data
public class ModuleSwitchResultVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 这次实际动了的模块（按执行顺序）；状态本来就这样时是空列表 */
    private List<ModuleChangeVo> changed = new ArrayList<>();

    /** 同一次操作里所有变更共用的批次号 */
    private String batchId;

    /** 改完之后五个模块的状态：key = 模块，value = 是否打开 */
    private Map<String, Boolean> after;

    /** 现在能不能「恢复上次关闭前的那组」 */
    private Boolean restoreAvailable;

    /** 能恢复时，指向那一次「全部关闭」 */
    private ModuleRestorePointVo restorePoint;
}
