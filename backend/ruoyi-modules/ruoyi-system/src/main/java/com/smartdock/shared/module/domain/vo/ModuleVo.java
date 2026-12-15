package com.smartdock.shared.module.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * 一个业务模块在当前租户下的状态（给模块目录、设置页、前端判断用）。
 *
 * @author smartdock
 */
@Data
public class ModuleVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String moduleKey;

    /** 画像 / 计费 / 风控 / 任务 / 文件安全 */
    private String label;

    /** 一句话说明，不用术语 */
    private String description;

    /** 是否打开 */
    private Boolean enabled;

    /** 硬依赖：打开它之前必须打开的模块 */
    private List<String> dependsOn = new ArrayList<>();

    /** 依赖它的模块 */
    private List<String> dependents = new ArrayList<>();

    /** 可选集成到的模块：这些关着时本模块照样能开，只是对应功能降级（只给目录页做提示） */
    private List<String> optionalIntegrations = new ArrayList<>();

    /** 旧后台里的入口路由 */
    private String entryPath;

    /** 现在能不能直接关（没有开着的模块依赖它） */
    private Boolean canDisable;

    /** 开着的、依赖它的模块——这些没关之前它关不了 */
    private List<String> disableBlockedBy = new ArrayList<>();

    /** 部署级熔断项（运维开关）；有项关着时目录页要显示「部署级熔断」，不假装这个模块开着 */
    private List<ModuleBreakerVo> breakers = new ArrayList<>();

    private Long version;

    private Date updatedAt;
}
