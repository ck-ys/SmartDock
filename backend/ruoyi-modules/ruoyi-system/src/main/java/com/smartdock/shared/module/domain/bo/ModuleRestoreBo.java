package com.smartdock.shared.module.domain.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 「恢复上次关闭前的那组」的入参：带上「全部关闭」时返回的批次号。
 *
 * @author smartdock
 */
@Data
public class ModuleRestoreBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @NotBlank(message = "批次号不能为空")
    @Size(max = 64, message = "批次号最长 64 个字符")
    private String batchId;
}
