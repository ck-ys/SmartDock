package com.smartdock.shared.deployment.service;

import com.smartdock.shared.deployment.domain.DeploymentModes;
import com.smartdock.shared.deployment.domain.SysDeployment;
import com.smartdock.shared.deployment.domain.bo.DeploymentModeBo;
import com.smartdock.shared.deployment.domain.vo.DeploymentCheckVo;
import com.smartdock.shared.deployment.domain.vo.DeploymentDowngradeVo;
import com.smartdock.shared.deployment.domain.vo.DeploymentVo;
import com.smartdock.shared.deployment.mapper.SysDeploymentMapper;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 部署形态与平台 owner 的唯一判据（拍板 §3.7）。
 *
 * <p>owner 存 sys_deployment.owner_user_id，不从角色名或权限串推：Solo / Shared 只有 owner 能动平台配置；
 * Org 下平台超管（账号 1）或带 platform_admin 角色的人能动。每次调用都直读数据库，不做缓存——形态很少改，
 * 但改了必须下一次请求就生效。</p>
 *
 * <p>升级（Solo → Shared → Org）随时可做；回退只能一级一级来（Org → Shared → Solo），且要过降级检查。
 * 降级检查的三项在这里算好随 {@link DeploymentVo} 下发，页面照着画，不另算一套。</p>
 *
 * @author smartdock
 */
@Service
@RequiredArgsConstructor
public class DeploymentService {

    /** 降级检查三项的 key（前端 DowngradeCheck.key 一字不差） */
    private static final String CHECK_MEMBERS = "members";
    private static final String CHECK_TENANTS = "tenants";
    private static final String CHECK_ROLES = "roles";

    private final SysDeploymentMapper deploymentMapper;

    /**
     * 读单行。表空按最保守处理：org + 没有 owner（不隐藏任何管理页）。
     * 正常不会走到——SchemaGuard 在启动时要求这一行存在。
     */
    public SysDeployment row() {
        SysDeployment row = deploymentMapper.selectRow();
        if (row == null) {
            row = new SysDeployment();
            row.setId(1L);
            row.setMode(DeploymentModes.ORG);
            row.setVersion(0L);
        }
        return row;
    }

    public DeploymentVo current(Long userId) {
        SysDeployment row = row();
        boolean owner = userId != null && Objects.equals(userId, row.getOwnerUserId());
        long tenants = deploymentMapper.countTenants();
        long users = deploymentMapper.countActiveUsers();
        boolean canChange = owner || LoginHelper.isSuperAdmin(userId) || hasPlatformAdminRole(userId);
        DeploymentVo vo = new DeploymentVo();
        vo.setMode(row.getMode());
        vo.setModeLabel(DeploymentModes.label(row.getMode()));
        vo.setOwnerUserId(row.getOwnerUserId());
        vo.setOwner(owner);
        vo.setCanChange(canChange);
        vo.setVersion(row.getVersion());
        vo.setUpdatedAt(row.getUpdatedAt());
        vo.setSetupPending(row.getConfirmedAt() == null);
        if (canChange) {
            vo.setTenantCount(tenants);
            vo.setUserCount(users);
            vo.setSuggestedMode(DeploymentModes.suggest(tenants, users));
            vo.setDowngrade(downgradeOf(row, tenants, users));
        } else {
            // 登录即可读此接口：无权改形态的人只拿形态与自身标志，不下发全平台计数 / 降级角色名
            vo.setTenantCount(0L);
            vo.setUserCount(0L);
            DeploymentDowngradeVo empty = new DeploymentDowngradeVo();
            empty.setAllowed(false);
            empty.setChecks(List.of());
            vo.setDowngrade(empty);
        }
        return vo;
    }

    /** 当前登录者是不是平台 owner */
    public boolean isOwner(Long userId) {
        return userId != null && Objects.equals(userId, row().getOwnerUserId());
    }

    /** Solo / Shared = true：这个安装包只服务一个租户，配置权只在 owner 手里 */
    public boolean isOwnerOnlyMode() {
        return DeploymentModes.isOwnerOnly(row().getMode());
    }

    /**
     * B5 §5：owner 专属接口的放行判定。
     *
     * <p>Solo / Shared 下只认 {@code sys_deployment.owner_user_id}（超管身份不豁免）；
     * Org 形态不在这里拦，交给角色权限。形态读不出来（行缺失 / mode 不认识）一律拒绝——
     * fail-closed，不许退回 {@link #row()} 的 org 兜底。</p>
     *
     * @param userId 当前登录人；为空直接拒绝
     * @return true = 放行
     */
    public boolean passesOwnerOnlyGate(Long userId) {
        SysDeployment row = deploymentMapper.selectRow();
        if (row == null || !DeploymentModes.isKnown(row.getMode())) {
            return false;
        }
        if (!DeploymentModes.isOwnerOnly(row.getMode())) {
            return true;
        }
        return userId != null && userId.equals(row.getOwnerUserId());
    }

    /**
     * 部署 owner 判据（与形态无关）：Solo / Shared 下 owner 就是平台管理员，
     * 权限点与菜单按管理员下发（平台转向计划 §3.7：新 owner 自动获得平台配置权限，不靠手工补角色）。
     *
     * <p>空库 / 还没走首启向导时 owner 为 NULL → false；Org 不设 owner 时也 false，走角色权限。</p>
     */
    public boolean isDeploymentOwner(Long userId) {
        if (userId == null) {
            return false;
        }
        SysDeployment row = deploymentMapper.selectRow();
        return row != null && userId.equals(row.getOwnerUserId());
    }

    /**
     * Org 形态下是否带 platform_admin 角色。Solo / Shared 不认这个角色（只认 owner）。
     * 与 {@link #canManageModules} / 权限下发 / 助手平台闸共用同一判据，避免「能改模块却切不了租户」。
     */
    public boolean hasPlatformAdminRole(Long userId) {
        if (userId == null) {
            return false;
        }
        SysDeployment row = row();
        if (DeploymentModes.isOwnerOnly(row.getMode())) {
            return false;
        }
        return deploymentMapper.selectRoleKeys(userId).contains(DeploymentModes.PLATFORM_ADMIN_ROLE);
    }

    /**
     * 平台管理员统一判据：账号 1 / 部署 owner / Org 形态下的 platform_admin 角色持有人。
     *
     * <p>与 {@code SysPermissionServiceImpl#isPlatformAdmin} 同口径；放在这里是因为角色 / 用户服务
     * 不能反向注入 {@code PermissionService}（它依赖 {@code ISysRoleService}，会成构造环），
     * 两处新写闸（D17）需要直接复用这一句，避免各写各的判据漂移。</p>
     */
    public boolean isPlatformAdmin(Long userId) {
        if (userId == null) {
            return false;
        }
        return LoginHelper.isSuperAdmin(userId) || isDeploymentOwner(userId) || hasPlatformAdminRole(userId);
    }

    /**
     * 能不能改平台配置（业务模块开关等）。
     * Solo / Shared：只看是不是 owner；Org：平台超管或 platform_admin 角色。租户管理员在这里被挡住。
     */
    public boolean canManageModules(Long userId) {
        if (userId == null) {
            return false;
        }
        SysDeployment row = row();
        if (DeploymentModes.isOwnerOnly(row.getMode())) {
            return userId.equals(row.getOwnerUserId());
        }
        return isDeploymentOwner(userId) || LoginHelper.isSuperAdmin(userId) || hasPlatformAdminRole(userId);
    }

    /** 没权限就抛，消息给用户看 */
    public void assertCanManageModules(Long userId) {
        if (!canManageModules(userId)) {
            throw new ServiceException("只有平台负责人或平台管理员能修改业务模块开关");
        }
    }

    /**
     * 拿「形态锁」（事务级咨询锁，提交自动释放）。建租户 / 加成员 / 分配角色的事务开头先调它：
     * 改形态那边也先拿这把锁再数成员 / 租户 / 角色，两边排队执行，不会出现
     * 「数的时候只有 1 个人 → 别人同时加了成员 → 回退提交」。
     * 调用方必须已经在事务里，否则锁语句一结束就放开了，等于没锁。
     */
    public void lockMode() {
        deploymentMapper.lockMode();
    }

    /**
     * 改部署形态。先拿形态锁、再锁住这一行，然后数租户 / 账号 / 角色（拍板 §3.7：降级与加人 / 建租户要互斥）。
     * 升级随时可做；回退只能回上一级，且降级检查三项都满足才放行。只改配置，不迁数据、不删数据。
     * 成功（含「保持不变」）都记下「owner 已确认过形态」。
     */
    @Transactional(rollbackFor = Exception.class)
    public DeploymentVo changeMode(DeploymentModeBo bo, Long operatorId) {
        deploymentMapper.lockMode();
        SysDeployment row = deploymentMapper.selectRowForUpdate();
        if (row == null) {
            throw new ServiceException("部署形态还没初始化，请先完成首次设置");
        }
        boolean owner = operatorId != null && operatorId.equals(row.getOwnerUserId());
        if (!owner && !LoginHelper.isSuperAdmin(operatorId) && !hasPlatformAdminRole(operatorId)) {
            throw new ServiceException("只有平台负责人或平台超管能修改部署形态");
        }
        if (bo.getExpectedVersion() != null && !bo.getExpectedVersion().equals(row.getVersion())) {
            throw new ServiceException("部署形态刚被别人改过，请刷新页面后重试");
        }
        String target = bo.getMode();
        String current = row.getMode();
        if (target.equals(current)) {
            if (row.getConfirmedAt() == null
                && deploymentMapper.confirmMode(row.getVersion(), operatorId) != 1) {
                throw new ServiceException("部署形态被并发修改，请刷新页面后重试");
            }
            return current(operatorId);
        }
        if (DeploymentModes.isDowngrade(current, target)) {
            assertDowngradeAllowed(row, target);
        }
        // Solo / Shared 必须有 owner；Org 可以没有
        Long nextOwner = row.getOwnerUserId() != null ? row.getOwnerUserId() : operatorId;
        // Solo / Shared 的配置权只在这个账号手里：带过去的 owner 已停用/删除时不能切过去，否则权限锁死
        if (!DeploymentModes.ORG.equals(target) && (nextOwner == null || deploymentMapper.countActiveUser(nextOwner) == 0)) {
            throw new ServiceException("部署负责人账号已停用或不存在，请先恢复该账号，或先改为组织部署");
        }
        int updated = deploymentMapper.switchMode(target, nextOwner, row.getVersion(), operatorId);
        if (updated != 1) {
            throw new ServiceException("部署形态被并发修改，请刷新页面后重试");
        }
        return current(operatorId);
    }

    /**
     * 回退的两道关：只能回上一级；{@link #downgradeOf} 的条件有不满足的就拒绝，消息说清先处理什么。
     * 行已经锁住，这里的计数与别处的加人 / 建租户不会交错。
     */
    private void assertDowngradeAllowed(SysDeployment row, String target) {
        if (!target.equals(DeploymentModes.previous(row.getMode()))) {
            throw new ServiceException("回退只能一级一级来，请先改回「"
                + DeploymentModes.label(DeploymentModes.previous(row.getMode())) + "」");
        }
        List<DeploymentCheckVo> checks = downgradeOf(row, deploymentMapper.countTenants(),
            deploymentMapper.countActiveUsers()).getChecks();
        for (DeploymentCheckVo check : checks) {
            if (!check.isOk()) {
                throw new ServiceException(check.getHint());
            }
        }
    }

    /**
     * 回退检查。只列「回退到上一级」真正卡人的条件：
     * 组织 → 小团队不限人数，所以没有成员那一格；小团队 → 单人三项都要。
     * 已经是最低一级（solo）时没有目标，checks 为空。
     */
    private DeploymentDowngradeVo downgradeOf(SysDeployment row, long tenants, long users) {
        String target = DeploymentModes.previous(row.getMode());
        if (target == null) {
            return new DeploymentDowngradeVo(false, null, new ArrayList<>());
        }
        String targetLabel = DeploymentModes.label(target);
        List<DeploymentCheckVo> checks = new ArrayList<>();
        if (DeploymentModes.SOLO.equals(target)) {
            boolean membersOk = users <= 1;
            checks.add(new DeploymentCheckVo(CHECK_MEMBERS, "成员数 ≤ 1", users, membersOk,
                membersOk ? "" : "当前有 " + users + " 个启用账号。改回「" + targetLabel + "」前，请先停用其它成员"));
        }
        boolean tenantsOk = tenants <= 1;
        checks.add(new DeploymentCheckVo(CHECK_TENANTS, "租户数 = 1", tenants, tenantsOk,
            tenantsOk ? "" : "当前有 " + tenants + " 个租户。改回「" + targetLabel + "」前，请先处理其它租户"));
        List<String> roleNames = rolesBeyondOwner(row.getOwnerUserId());
        boolean rolesOk = roleNames.isEmpty();
        checks.add(new DeploymentCheckVo(CHECK_ROLES, "负责人之外的角色 = 0", (long) roleNames.size(), rolesOk,
            rolesOk ? "" : "还有账号挂着「" + String.join("」「", roleNames) + "」角色。改回「" + targetLabel
                + "」前，请先把他们改成普通成员"));
        boolean allowed = checks.stream().allMatch(DeploymentCheckVo::isOk);
        return new DeploymentDowngradeVo(allowed, target, checks);
    }

    private List<String> rolesBeyondOwner(Long ownerUserId) {
        return deploymentMapper.selectRolesBeyondOwner(ownerUserId == null ? -1L : ownerUserId);
    }

    /**
     * 首次启动建 owner 用：没有这一行就按 solo 建一行并把这个人设成 owner；有行但没 owner 就补上。
     * 补 owner 不等于 owner 确认过形态，所以这里不碰 confirmed_at——向导照样弹一次。
     */
    @Transactional(rollbackFor = Exception.class)
    public void ensureOwner(Long userId) {
        SysDeployment row = deploymentMapper.selectRowForUpdate();
        if (row == null) {
            SysDeployment created = new SysDeployment();
            created.setId(1L);
            created.setMode(DeploymentModes.SOLO);
            created.setOwnerUserId(userId);
            created.setVersion(0L);
            created.setUpdatedBy(userId);
            deploymentMapper.insert(created);
            return;
        }
        if (row.getOwnerUserId() == null && deploymentMapper.updateMode(row.getMode(), userId, row.getVersion(), userId) != 1) {
            throw new ServiceException("部署形态被并发修改，请重试");
        }
    }
}
