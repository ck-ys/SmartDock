package com.smartdock.market.domain.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 新增自定义来源入参（平台转向 B6）：超管粘贴一份清单 JSON，服务端不做 URL 抓取（零 SSRF 面）。
 *
 * @author smartdock
 */
@Data
public class ExtensionSourceAddBo {

    @NotBlank(message = "来源名称不能为空")
    @Size(max = 64, message = "来源名称最长 64 字")
    private String name;

    /** 清单 JSON 字符串（≤200KB，结构同官方清单的 extensions 段） */
    @NotBlank(message = "清单内容不能为空")
    private String manifest;
}
