package com.smartdock.shared.module.domain;

import java.util.List;

/**
 * 一个业务模块的静态定义：开关状态在 sys_module，这里只放不随租户变化的描述。
 *
 * @param key                 模块 key，见 {@link ModuleKeys}
 * @param label               给人看的名字
 * @param description         一句话说明（给普通用户看，不用术语）
 * @param dependsOn           硬依赖：打开本模块前必须先打开的模块
 * @param optionalIntegrations 可选集成：缺了只是功能降级——只给目录页做提示，不参与开关校验、不写进 dependsOn、不触发自动补齐
 * @param entryPath           旧后台里的入口路由
 * @author smartdock
 */
public record ModuleDef(String key, String label, String description, List<String> dependsOn,
                        List<String> optionalIntegrations, String entryPath) {

    public ModuleDef {
        dependsOn = List.copyOf(dependsOn);
        optionalIntegrations = List.copyOf(optionalIntegrations);
    }
}
