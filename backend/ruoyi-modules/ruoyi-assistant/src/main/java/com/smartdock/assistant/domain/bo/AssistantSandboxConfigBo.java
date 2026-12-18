package com.smartdock.assistant.domain.bo;

/**
 * Q17 保存沙箱资源参数入参（FE 固定契约字段：cpu / memoryMiB / diskWatchdogMiB）。
 */
public record AssistantSandboxConfigBo(Integer cpu, Integer memoryMiB, Integer diskWatchdogMiB) {
}
