package com.smartdock.assistant.domain.vo;

/**
 * 专家包扫描结论条目（脱敏：只给路径与原因，不回显疑似密钥原文）。
 */
public record ExpertPackageFindingVo(String code, String severity, String path, String message) {
}
