package com.smartdock.shared.module.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * 「恢复点」：最近一次「全部关闭」之前开着的那组模块。
 *
 * @author smartdock
 */
@Data
public class ModuleRestorePointVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 那一次「全部关闭」的批次号，恢复时原样带回 */
    private String batchId;

    private Date closedAt;

    /** 关之前开着的模块 */
    private List<String> modules = new ArrayList<>();
}
