package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.spi.BizToolProvider;
import com.smartdock.assistant.spi.BizToolSpec;
import com.smartdock.shared.module.domain.ModuleGate;
import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionRule;
import io.agentscope.core.tool.Toolkit;
import lombok.extern.slf4j.Slf4j;
import com.smartdock.assistant.engine.tools.ToolIdentity;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * BizToolProvider 注册器(批2 SPI 化): 收集全部 provider Bean, 按会话身份注册工具。
 *
 * <p>注册与权限规则同循环生成(沿袭 ToolRegistry S-3 单点化纪律——规则键=工具名
 * 精确匹配, 禁通配)。门控三道: 角色档 / 权限串 / 撞名让位(内置优先, provider
 * 名字撞车只 warn 不炸)。平台转向（2026-12-14）再加一道模块闸: provider 声明的
 * 业务模块关闭时整组工具不注册, 并对关闭模块的工具名登记最高优先级 DENY
 * （防止旧会话残留权限上下文让模型硬调）。</p>
 *
 * <p>无任何 provider Bean 时构造成立(空列表)——助手无业务模块也能起。</p>
 *
 * @author smartdock
 */
@Slf4j
@Component
public class ProviderToolRegistry {

    private final List<BizToolProvider> providers;
    /** 模块闸; null=仅测试/旧路径（永远放行, 不登记 DENY）。生产由 Spring 注入真实闸 */
    private final ModuleGate moduleGate;

    public ProviderToolRegistry(ObjectProvider<BizToolProvider> providerProvider) {
        this(providerProvider, null);
    }

    /**
     * 生产构造器：模块状态按请求直读库。多构造器必须显式标 {@link Autowired}，
     * 否则 Spring 无法在「真实闸」与「测试用无闸」之间选择。
     */
    @Autowired
    public ProviderToolRegistry(ObjectProvider<BizToolProvider> providerProvider, ModuleGate moduleGate) {
        // ObjectProvider.stream(): 零 provider Bean 时得空流——"无业务模块也能起"的启动语义
        this.providers = List.copyOf(providerProvider.stream().toList());
        this.moduleGate = moduleGate;
    }

    public List<BizToolProvider> providers() {
        return providers;
    }

    /**
     * 三批③（2026-11-01）：写操作审计口径快照（建 agent 时算一次，hook 据此判 release_mode）。
     *
     * <ul>
     *   <li>writeTools：本会话按过滤链真实可注册的<b>写类</b>业务工具名全集（与
     *       {@link #registerProviders} 同一条过滤链共用，见 {@link #eligibleSpecs}）；</li>
     *   <li>autonomyAllowed：writeTools 中建时按档位直接放行（autoAllow.test==true）的子集
     *       ——autoAllow 由 AgentFactory 传与 registerProviders 完全同款的谓词实例，
     *       快照口径=与实际装进引擎的权限规则一致。</li>
     * </ul>
     */
    public record AuditScope(Set<String> writeTools, Set<String> autonomyAllowed) {
    }

    /**
     * 审计口径快照计算：只读工具不进集合（它们无放行语义）；autoAllow=null=全集空
     * （等价 always 档——写类全走确认卡，release_mode 恒 confirm）。
     */
    public AuditScope auditScope(ToolIdentity identity, String threadId, Predicate<String> autoAllow) {
        Set<String> write = new LinkedHashSet<>();
        for (Eligible e : eligibleSpecs(identity)) {
            if (!e.spec().isReadOnly()) {
                write.add(e.spec().getName());
            }
        }
        Set<String> auto = new LinkedHashSet<>();
        if (autoAllow != null) {
            for (String name : write) {
                if (autoAllow.test(name)) {
                    auto.add(name);
                }
            }
        }
        return new AuditScope(Set.copyOf(write), Set.copyOf(auto));
    }

    /**
     * 只读业务工具名集合（2026-11-05 自动化批·题2 甲）：无人值守运行只允许只读面，
     * 工厂建完 agent 后按此白名单裁掉写类/交互类工具。与注册链共用同一 eligibleSpecs。
     */
    public Set<String> readOnlyToolNames(ToolIdentity identity) {
        Set<String> out = new LinkedHashSet<>();
        for (Eligible e : eligibleSpecs(identity)) {
            if (e.spec().isReadOnly()) {
                out.add(e.spec().getName());
            }
        }
        return out;
    }

    /**
     * 按会话身份注册全部达标工具(在 ToolRegistry.registerAll 之后调用, 内置优先)。
     *
     * @return 实际注册的工具名集合(守卫断言用)
     */
    public Set<String> registerProviders(Toolkit toolkit, ToolIdentity identity, String threadId,
                                         PermissionContextState.Builder pb) {
        return registerProviders(toolkit, identity, threadId, pb, null);
    }

    /**
     * 题9 案1（2026-10-31）：带自主权判定的注册入口。
     *
     * @param autoAllow 写类工具是否可按用户档位（全自动 / 同类已确认）直接放行；
     *                  null=老口径（写类一律弹确认卡）
     */
    public Set<String> registerProviders(Toolkit toolkit, ToolIdentity identity, String threadId,
                                         PermissionContextState.Builder pb,
                                         Predicate<String> autoAllow) {
        return registerProviders(toolkit, identity, threadId, pb, autoAllow, null);
    }

    /**
     * 三批③：带自主权判定+写操作审计挂钩的注册入口（AgentFactory 主链用）。
     *
     * @param actionLedger 写操作账本挂钩（null=不挂账本——测试/旧路径，行为与题9 完全一致）
     */
    public Set<String> registerProviders(Toolkit toolkit, ToolIdentity identity, String threadId,
                                         PermissionContextState.Builder pb,
                                         Predicate<String> autoAllow,
                                         AssistantActionLedgerHook actionLedger) {
        Set<String> registered = new LinkedHashSet<>();
        Scan scan = scanProviders(identity);
        for (Eligible e : scan.eligible()) {
            BizToolProvider provider = e.provider();
            BizToolSpec spec = e.spec();
            String name = spec.getName();
            try {
                toolkit.registerAgentTool(new BizToolAgentAdapter(provider, spec, identity, threadId, actionLedger,
                    moduleGate));
                // 题9 案1：只读恒放行；写类按自主权档位决定放行/弹卡（审计在 run 记录与日志留痕）
                boolean auto = !spec.isReadOnly() && autoAllow != null && autoAllow.test(name);
                PermissionBehavior behavior = spec.isReadOnly() || auto
                    ? PermissionBehavior.ALLOW : PermissionBehavior.ASK;
                PermissionRule rule = new PermissionRule(name, "", behavior,
                    "biz-provider:" + provider.namespace());
                if (behavior == PermissionBehavior.ALLOW) {
                    pb.addAllowRule(name, rule);
                } else {
                    pb.addAskRule(name, rule);
                }
                if (auto) {
                    log.info("[Autonomy] 写类工具按用户档位自动放行 tenant={} user={} thread={} tool={}",
                        identity.getTenantId(), identity.getUserId(), threadId, name);
                }
                registered.add(name);
            } catch (Exception ex) {
                log.warn("[Assistant] provider tool {} register failed: {}", name, ex.getMessage());
            }
        }
        // 平台转向（2026-12-14 · 计划 §3.4.3 第一层）：关闭模块的工具名登记最高优先级 DENY。
        // 关闭模块不注册工具只能约束「新建装配」；旧会话持久化的权限上下文仍可能放行模型硬调，
        // DENY 规则会随重建装回旧 state（AssistantAutonomyHolder.markRuleInstallPending 链）。
        if (pb != null) {
            for (ClosedTool closed : scan.closed()) {
                if (registered.contains(closed.name())) {
                    continue;
                }
                PermissionRule deny = new PermissionRule(closed.name(), "", PermissionBehavior.DENY,
                    "module-closed:" + closed.moduleKey());
                pb.addDenyRule(closed.name(), deny);
                log.info("[Assistant] 模块关闭，登记 DENY 规则 tenant={} tool={} module={}",
                    identity.getTenantId(), closed.name(), closed.moduleKey());
            }
        }
        return registered;
    }

    /** provider 与其 spec 的配对（eligibleSpecs 产出——注册与审计快照共用） */
    private record Eligible(BizToolProvider provider, BizToolSpec spec) {
    }

    /** 关闭模块的工具名（只用于登记 DENY；不进入注册面与审计快照） */
    private record ClosedTool(String name, String moduleKey) {
    }

    /** 一次扫描的结果：可注册工具 + 关闭模块的工具 */
    private record Scan(List<Eligible> eligible, List<ClosedTool> closed) {
    }

    /**
     * 达标工具全集（注册与 auditScope 共用的同一条过滤链）：
     * 非 blank / 不撞内置名 / provider 间撞名先到先得 / 模块闸 / minRole / 权限串。
     *
     * <p>模块闸口径（平台转向 2026-12-14）：provider 的 {@code moduleKey()} 非空且该租户
     * 对应模块没开 → 整个 provider 跳过；租户为空按「关」；状态读不出来按「关」（fail-closed）。
     * 工具面只覆盖画像 / 任务——计费 / 风控 / 文件安全没有 BizToolProvider，靠执行闸与监听器。</p>
     */
    private List<Eligible> eligibleSpecs(ToolIdentity identity) {
        return scanProviders(identity).eligible();
    }

    private Scan scanProviders(ToolIdentity identity) {
        List<Eligible> eligible = new ArrayList<>();
        List<ClosedTool> closed = new ArrayList<>();
        Set<String> builtinNames = com.smartdock.assistant.engine.core.ToolRegistry.allToolNames();
        Set<String> seen = new LinkedHashSet<>();
        for (BizToolProvider provider : providers) {
            String moduleKey = provider.moduleKey() == null ? "" : provider.moduleKey().trim();
            boolean moduleOpen = moduleOpen(identity.getTenantId(), moduleKey);
            List<BizToolSpec> specs;
            try {
                specs = provider.tools();
            } catch (Exception e) {
                log.warn("[Assistant] provider {} tools() failed, skipped: {}",
                    provider.namespace(), e.getMessage());
                continue;
            }
            if (specs == null) {
                continue;
            }
            for (BizToolSpec spec : specs) {
                String name = spec == null ? null : spec.getName();
                if (name == null || name.isBlank()) {
                    continue;
                }
                if (builtinNames.contains(name)) {
                    log.warn("[Assistant] provider tool {} conflicts with builtin, provider yields", name);
                    continue;
                }
                if (!seen.add(name)) {
                    // provider 间撞名: 先到先得, 后来者让位(避免静默覆盖)
                    log.warn("[Assistant] provider tool {} duplicated across providers, first wins", name);
                    continue;
                }
                if (!moduleOpen) {
                    closed.add(new ClosedTool(name, moduleKey));
                    continue;
                }
                if (identity.getRoleLevel() < spec.getMinRoleLevel()) {
                    continue;
                }
                if (!permissionSatisfied(spec.getRequiredPermission(), identity)) {
                    continue;
                }
                eligible.add(new Eligible(provider, spec));
            }
        }
        return new Scan(eligible, closed);
    }

    /**
     * provider 所属模块是否打开（空 key=核心，恒开）。
     * 工具面 fail-closed：读不出来 = 当作关闭，不注册、不执行；租户为空也按关。
     */
    private boolean moduleOpen(String tenantId, String moduleKey) {
        if (moduleKey.isEmpty()) {
            return true;
        }
        if (moduleGate == null) {
            // 仅测试/旧路径：无闸=放行（生产构造器恒注入真实闸）
            return true;
        }
        if (tenantId == null || tenantId.isBlank()) {
            log.info("[Assistant] 租户为空，模块工具按关闭处理 module={}", moduleKey);
            return false;
        }
        try {
            boolean open = moduleGate.isEnabled(tenantId, moduleKey);
            if (!open) {
                log.info("[Assistant] 模块关闭，provider 工具整组跳过 tenant={} module={}", tenantId, moduleKey);
            }
            return open;
        } catch (Exception e) {
            log.warn("[Assistant] 模块状态读取失败，按关闭处理 tenant={} module={}: {}",
                tenantId, moduleKey, e.getMessage());
            return false;
        }
    }

    /**
     * 权限串门: null/空=直通; 否则 menuPermissions 含 * / *:*:* / 精确串之一才过。
     * 口径与 ToolRegistry.wildcardOrContains 同源(超管通配三态并认)。
     */
    static boolean permissionSatisfied(String requiredPermission, ToolIdentity identity) {
        if (requiredPermission == null || requiredPermission.isBlank()) {
            return true;
        }
        Set<String> menuPermissions = identity.getLoginUser() == null ? null
            : identity.getLoginUser().getMenuPermission();
        // glm53 P2-8: 通配三态口径收敛到 ToolRegistry 单点(canCreateMission 已随批3 退役)
        return ToolRegistry.wildcardOrContains(menuPermissions, requiredPermission);
    }
}
