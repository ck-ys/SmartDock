package org.dromara.system.controller.system;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.stp.StpUtil;
import cn.hutool.core.lang.tree.Tree;
import cn.hutool.core.util.ArrayUtil;
import cn.hutool.core.util.ObjectUtil;
import cn.hutool.crypto.digest.BCrypt;
import com.smartdock.shared.security.domain.DefaultPasswordDetector;
import com.smartdock.shared.security.domain.PwdChangeFlags;
import com.smartdock.shared.security.service.PwdChangeFlagService;
import com.smartdock.shared.deployment.domain.OwnerOnly;
import com.smartdock.shared.deployment.domain.bo.TransferOwnerBo;
import com.smartdock.shared.deployment.domain.vo.TransferOwnerVo;
import com.smartdock.shared.deployment.service.OwnerTransferService;
import com.smartdock.shared.demo.service.DemoAccountService;
import org.dromara.system.domain.vo.SysUserVo;
import java.util.Set;
import com.smartdock.shared.invite.domain.vo.InviteCreateVo;
import com.smartdock.shared.invite.domain.vo.InviteListItemVo;
import com.smartdock.shared.invite.service.UserInviteService;
import com.smartdock.shared.ui.service.ThemePaletteService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.constant.SystemConstants;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.domain.model.LoginUser;
import org.dromara.common.core.utils.StreamUtils;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.encrypt.annotation.ApiEncrypt;
import org.dromara.common.excel.core.ExcelResult;
import org.dromara.common.excel.utils.ExcelUtil;
import org.dromara.common.idempotent.annotation.RepeatSubmit;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mail.utils.MailUtils;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.common.mybatis.helper.DataPermissionHelper;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.common.web.core.BaseController;
import org.dromara.system.domain.bo.SysDeptBo;
import org.dromara.system.domain.bo.SysPostBo;
import org.dromara.system.domain.bo.SysRoleBo;
import org.dromara.system.domain.bo.SysUserBo;
import org.dromara.system.domain.vo.*;
import org.dromara.system.listener.SysUserImportListener;
import org.dromara.system.service.*;
import org.springframework.http.MediaType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.List;

/**
 * 用户信息
 *
 * @author Lion Li
 */
@Validated
@Slf4j
@RequiredArgsConstructor
@RestController
@RequestMapping("/system/user")
public class SysUserController extends BaseController {

    private final ISysUserService userService;
    private final ISysRoleService roleService;
    private final ISysPostService postService;
    private final ISysDeptService deptService;
    private final ISysTenantService tenantService;
    private final ThemePaletteService themePaletteService;
    private final PwdChangeFlagService pwdChangeFlagService;
    private final DefaultPasswordDetector defaultPasswordDetector;
    private final UserInviteService userInviteService;
    private final OwnerTransferService ownerTransferService;
    private final DemoAccountService demoAccountService;

    /**
     * 获取用户列表
     */
    @SaCheckPermission("system:user:list")
    @GetMapping("/list")
    public TableDataInfo<SysUserVo> list(SysUserBo user, PageQuery pageQuery) {
        return userService.selectPageUserList(user, pageQuery);
    }

    /**
     * 导出用户列表
     */
    @Log(title = "用户管理", businessType = BusinessType.EXPORT)
    @SaCheckPermission("system:user:export")
    @PostMapping("/export")
    public void export(SysUserBo user, HttpServletResponse response) {
        List<SysUserExportVo> list = userService.selectUserExportList(user);
        ExcelUtil.exportExcel(list, "用户数据", SysUserExportVo.class, response);
    }

    /**
     * 导入数据
     *
     * @param file          导入文件
     * @param updateSupport 是否更新已存在数据
     */
    @OwnerOnly
    @Log(title = "用户管理", businessType = BusinessType.IMPORT)
    @SaCheckPermission("system:user:import")
    @PostMapping(value = "/importData", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public R<Void> importData(@RequestPart("file") MultipartFile file, boolean updateSupport) throws Exception {
        ExcelResult<SysUserImportVo> result = ExcelUtil.importExcel(file.getInputStream(), SysUserImportVo.class, new SysUserImportListener(updateSupport));
        return R.ok(result.getAnalysis());
    }

    /**
     * 获取导入模板
     */
    @PostMapping("/importTemplate")
    public void importTemplate(HttpServletResponse response) {
        ExcelUtil.exportExcel(new ArrayList<>(), "用户数据", SysUserImportVo.class, response);
    }

    /**
     * 获取用户信息
     *
     * @return 用户信息
     */
    @GetMapping("/getInfo")
    public R<UserInfoVo> getInfo() {
        UserInfoVo userInfoVo = new UserInfoVo();
        LoginUser loginUser = LoginHelper.getLoginUser();
        if (TenantHelper.isEnable() && LoginHelper.isSuperAdmin()) {
            // 超级管理员 如果重新加载用户信息需清除动态租户
            TenantHelper.clearDynamic();
        }

        SysUserVo user = DataPermissionHelper.ignore(() -> userService.selectUserById(loginUser.getUserId()));
        if (ObjectUtil.isNull(user)) {
            return R.fail("没有权限访问用户数据!");
        }
        userInfoVo.setUser(user);
        // 平台转向 B5：强制改密（硬闸）与出厂默认密码（软提示）两个布尔只随登录人信息下发
        userInfoVo.setPwdChangeRequired(PwdChangeFlags.isRequired(user.getPwdChangeRequired()));
        userInfoVo.setDefaultPwdPrompt(defaultPasswordDetector.isDefault(user.getPassword()));
        // 平台转向 Q4：本人色板偏好只随登录人信息下发，管理侧用户 VO 不再携带他人偏好（多审回修 2026-12-14）
        userInfoVo.setThemePalette(DataPermissionHelper.ignore(() -> userService.selectUserThemePalette(loginUser.getUserId())));
        userInfoVo.setAvatarOssId(user.getAvatar());
        userInfoVo.setPermissions(loginUser.getMenuPermission());
        userInfoVo.setRoles(loginUser.getRolePermission());
        // 平台转向 Q4：前端按「用户选择 → 租户默认 → 包默认暖纸」算出生效色板
        userInfoVo.setThemePaletteDefault(themePaletteService.tenantDefault());
        // 演示模式板 Q7（2026-12-24）：顶部演示细条按账号判断，这个标志同样只随登录人信息下发
        userInfoVo.setDemoAccount(demoAccountService.isDemoAccount(user.getTenantId(), user.getUserName(), user.getUserId(), loginUser.getRolePermission()));
        return R.ok(userInfoVo);
    }

    /**
     * 根据用户编号获取详细信息
     *
     * @param userId 用户ID
     */
    @SaCheckPermission("system:user:query")
    @GetMapping(value = {"/", "/{userId}"})
    public R<SysUserInfoVo> getInfo(@PathVariable(value = "userId", required = false) Long userId) {
        SysUserInfoVo userInfoVo = new SysUserInfoVo();
        if (ObjectUtil.isNotNull(userId)) {
            userService.checkUserDataScope(userId);
            SysUserVo sysUser = userService.selectUserById(userId);
            userInfoVo.setUser(sysUser);
            userInfoVo.setRoleIds(roleService.selectRoleListByUserId(userId));
            Long deptId = sysUser.getDeptId();
            if (ObjectUtil.isNotNull(deptId)) {
                SysPostBo postBo = new SysPostBo();
                postBo.setDeptId(deptId);
                userInfoVo.setPosts(postService.selectPostList(postBo));
                userInfoVo.setPostIds(postService.selectPostListByUserId(userId));
            }
        }
        SysRoleBo roleBo = new SysRoleBo();
        roleBo.setStatus(SystemConstants.NORMAL);
        List<SysRoleVo> roles = roleService.selectRoleList(roleBo);
        userInfoVo.setRoles(LoginHelper.isSuperAdmin(userId) ? roles : StreamUtils.filter(roles, r -> !r.isSuperAdmin()));
        return R.ok(userInfoVo);
    }

    /**
     * 新增用户
     */
    @OwnerOnly
    @SaCheckPermission("system:user:add")
    @Log(title = "用户管理", businessType = BusinessType.INSERT)
    @RepeatSubmit()
    @PostMapping
    public R<Void> add(@Validated @RequestBody SysUserBo user) {
        deptService.checkDeptDataScope(user.getDeptId());
        if (!userService.checkUserNameUnique(user)) {
            return R.fail("新增用户'" + user.getUserName() + "'失败，登录账号已存在");
        } else if (StringUtils.isNotEmpty(user.getPhonenumber()) && !userService.checkPhoneUnique(user)) {
            return R.fail("新增用户'" + user.getUserName() + "'失败，手机号码已存在");
        } else if (StringUtils.isNotEmpty(user.getEmail()) && !userService.checkEmailUnique(user)) {
            return R.fail("新增用户'" + user.getUserName() + "'失败，邮箱账号已存在");
        }
        if (TenantHelper.isEnable()) {
            if (!tenantService.checkAccountBalance(TenantHelper.getTenantId())) {
                return R.fail("当前租户下用户名额不足，请联系管理员");
            }
        }
        user.setPassword(BCrypt.hashpw(user.getPassword()));
        return toAjax(userService.insertUser(user));
    }

    /**
     * 修改用户
     */
    @OwnerOnly
    @SaCheckPermission("system:user:edit")
    @Log(title = "用户管理", businessType = BusinessType.UPDATE)
    @RepeatSubmit()
    @PutMapping
    public R<Void> edit(@Validated @RequestBody SysUserBo user) {
        userService.checkUserAllowed(user.getUserId());
        userService.checkUserDataScope(user.getUserId());
        deptService.checkDeptDataScope(user.getDeptId());
        if (!userService.checkUserNameUnique(user)) {
            return R.fail("修改用户'" + user.getUserName() + "'失败，登录账号已存在");
        } else if (StringUtils.isNotEmpty(user.getPhonenumber()) && !userService.checkPhoneUnique(user)) {
            return R.fail("修改用户'" + user.getUserName() + "'失败，手机号码已存在");
        } else if (StringUtils.isNotEmpty(user.getEmail()) && !userService.checkEmailUnique(user)) {
            return R.fail("修改用户'" + user.getUserName() + "'失败，邮箱账号已存在");
        }
        // 深挖审核 Q10-C2（2026-09-27 拍板）：管理员直改邮箱是"免收件验证"的特权通道（代填场景
        // 好用，予以保留），但旧邮箱主人需要知情——被盗号的管理员可借直改悄悄劫持"忘记密码"
        // 找回通道。成功变更后给旧邮箱尽力发一封通知（发信失败不阻断主流程），对齐绑定通道口径
        SysUserVo before = userService.selectUserById(user.getUserId());
        int rows = userService.updateUser(user);
        // 三审 P2-2（glm53）：user.getEmail()==null 是"部分体更新没带邮箱"（updateById 跳过
        // null 列、库实际未变），equalsIgnoreCase(null) 恒 false 会误发"已被更换"通知——补 null
        // 守卫；''（显式清空）仍算变更照常通知
        if (rows > 0 && before != null && StringUtils.isNotBlank(before.getEmail())
            && user.getEmail() != null
            && !before.getEmail().equalsIgnoreCase(user.getEmail())) {
            try {
                MailUtils.sendText(before.getEmail(), "SmartDock 绑定邮箱已被管理员更换通知",
                    "您的 SmartDock 账号「" + before.getUserName() + "」绑定邮箱已由管理员变更。若非本人知情，请立即联系管理员处理。");
            } catch (Exception mailEx) {
                log.warn("管理员直改邮箱的旧邮箱通知发送失败（不阻断主流程）: {}", mailEx.getMessage());
            }
        }
        return toAjax(rows);
    }

    /**
     * 删除用户
     *
     * @param userIds 角色ID串
     */
    @OwnerOnly
    @SaCheckPermission("system:user:remove")
    @Log(title = "用户管理", businessType = BusinessType.DELETE)
    @DeleteMapping("/{userIds}")
    public R<Void> remove(@PathVariable Long[] userIds,
                          @RequestParam(value = "transferToUserId", required = false) Long transferToUserId) {
        if (ArrayUtil.contains(userIds, LoginHelper.getUserId())) {
            return R.fail("当前用户不能删除");
        }
        return toAjax(userService.deleteUserByIds(userIds, transferToUserId));
    }

    /**
     * 根据用户ID串批量获取用户基础信息
     *
     * @param userIds 用户ID串
     * @param deptId  部门ID
     */
    @SaCheckPermission("system:user:query")
    @GetMapping("/optionselect")
    public R<List<SysUserVo>> optionselect(@RequestParam(required = false) Long[] userIds,
                                           @RequestParam(required = false) Long deptId) {
        return R.ok(userService.selectUserByIds(ArrayUtil.isEmpty(userIds) ? null : List.of(userIds), deptId));
    }

    /**
     * 重置密码
     */
    @OwnerOnly
    @ApiEncrypt
    @SaCheckPermission("system:user:resetPwd")
    @Log(title = "用户管理", businessType = BusinessType.UPDATE)
    @RepeatSubmit()
    @PutMapping("/resetPwd")
    public R<Void> resetPwd(@RequestBody SysUserBo user) {
        userService.checkUserAllowed(user.getUserId());
        userService.checkUserDataScope(user.getUserId());
        user.setPassword(BCrypt.hashpw(user.getPassword()));
        int rows = userService.resetUserPwd(user.getUserId(), user.getPassword());
        if (rows > 0) {
            // 平台转向 B5：管理员重置后强制下次登录改密（旧会话本来就要踢，标记对重新登录同样生效）
            // 演示账号防盗锁（Q6-1）不允许它自助改密码：若给演示账号打「下次登录强制改密」标记，
            // 它下次一键进演示后所有接口都会被强制改密拦截器拦死（死锁）。演示账号改走清标记：
            // 只更新密码哈希（游客入口本就不查密码），保持一键进入可用。
            SysUserVo resetTarget = userService.selectUserById(user.getUserId());
            Set<String> resetRoles = resetTarget == null ? Set.of() : roleService.selectRolePermissionByUserId(user.getUserId());
            if (resetTarget != null && demoAccountService.isDemoAccount(resetTarget.getTenantId(), resetTarget.getUserName(), resetTarget.getUserId(), resetRoles)) {
                pwdChangeFlagService.clear(user.getUserId());
            } else {
                pwdChangeFlagService.mark(user.getUserId());
            }
            // 深挖审核登记项补修（2026-09-29 用户拍板）：管理员重置是盗号处置动作，旧会话不踢
            // 则攻击者凭旧 token 最长续到过期（sa-token 默认 30 天）——与「忘记密码」「自己改密」
            // 两扇门同口径（SysPwdResetService P1-2 / SysProfileController.updatePwd Q8②）
            SysUserVo target = userService.selectUserById(user.getUserId());
            if (target != null) {
                StpUtil.kickout(target.getUserType() + ":" + target.getUserId());
            }
            return R.ok("密码已重置，该账号的全部登录已下线");
        }
        return toAjax(rows);
    }

    /**
     * 状态修改
     */
    @OwnerOnly
    @SaCheckPermission("system:user:edit")
    @Log(title = "用户管理", businessType = BusinessType.UPDATE)
    @RepeatSubmit()
    @PutMapping("/changeStatus")
    public R<Void> changeStatus(@RequestBody SysUserBo user) {
        userService.checkUserAllowed(user.getUserId());
        userService.checkUserDataScope(user.getUserId());
        return toAjax(userService.updateUserStatus(user.getUserId(), user.getStatus()));
    }

    /**
     * 根据用户编号获取授权角色
     *
     * @param userId 用户ID
     */
    @SaCheckPermission("system:user:query")
    @GetMapping("/authRole/{userId}")
    public R<SysUserInfoVo> authRole(@PathVariable Long userId) {
        userService.checkUserDataScope(userId);
        SysUserVo user = userService.selectUserById(userId);
        List<SysRoleVo> roles = roleService.selectRolesAuthByUserId(userId);
        SysUserInfoVo userInfoVo = new SysUserInfoVo();
        userInfoVo.setUser(user);
        userInfoVo.setRoles(LoginHelper.isSuperAdmin(userId) ? roles : StreamUtils.filter(roles, r -> !r.isSuperAdmin()));
        return R.ok(userInfoVo);
    }

    /**
     * 用户授权角色
     *
     * @param userId  用户Id
     * @param roleIds 角色ID串
     */
    @OwnerOnly
    @SaCheckPermission("system:user:edit")
    @Log(title = "用户管理", businessType = BusinessType.GRANT)
    @RepeatSubmit()
    @PutMapping("/authRole")
    public R<Void> insertAuthRole(Long userId, Long[] roleIds) {
        userService.checkUserDataScope(userId);
        userService.insertUserAuth(userId, roleIds);
        return R.ok();
    }

    /**
     * 获取部门树列表(数据权限裁剪后补齐祖先链, 祖先置灰仅展示, 详见 SysDeptServiceImpl)
     */
    @SaCheckPermission("system:user:list")
    @GetMapping("/deptTree")
    public R<List<Tree<Long>>> deptTree(SysDeptBo dept) {
        return R.ok(deptService.selectUserDeptTreeList(dept));
    }

    /**
     * 获取部门下的所有用户信息
     */
    @SaCheckPermission("system:user:list")
    @GetMapping("/list/dept/{deptId}")
    public R<List<SysUserVo>> listByDept(@PathVariable @NotNull Long deptId) {
        return R.ok(userService.selectUserListByDept(deptId));
    }

    /**
     * 创建成员邀请（Q5-1）：明文 token 只在本次响应出现一次，库里只存哈希；
     * 审计不保存请求/响应体，避免明文 token 进入 sys_oper_log。
     */
    @OwnerOnly
    @SaCheckPermission("system:user:add")
    @Log(title = "用户管理", businessType = BusinessType.INSERT,
        isSaveRequestData = false, isSaveResponseData = false)
    @RepeatSubmit()
    @PostMapping("/invite")
    public R<InviteCreateVo> createInvite() {
        return R.ok(userInviteService.createInvite(LoginHelper.getUserId(), TenantHelper.getTenantId()));
    }

    /**
     * 当前单位邀请记录列表（Q5-1）：响应不含 token/hash，状态按 DB 时钟推导。
     */
    @SaCheckPermission("system:user:list")
    @GetMapping("/invite/list")
    public TableDataInfo<InviteListItemVo> inviteList(PageQuery pageQuery) {
        return userInviteService.listInvites(TenantHelper.getTenantId(), pageQuery);
    }

    /**
     * 撤销邀请（Q5-1）：只允许撤销当前租户待使用（未使用、未撤销、未过期）的邀请。
     */
    @OwnerOnly
    @SaCheckPermission("system:user:remove")
    @Log(title = "用户管理", businessType = BusinessType.DELETE)
    @DeleteMapping("/invite/{id}")
    public R<Void> revokeInvite(@PathVariable Long id) {
        userInviteService.revokeInvite(id, TenantHelper.getTenantId(), LoginHelper.getUserId());
        return R.ok();
    }

    /**
     * 转交负责人（Q5-1）：锁部署行 + 版本 CAS + 二次确认；成功后旧/新负责人会话在提交后踢下线。
     */
    @OwnerOnly
    @SaCheckPermission("system:user:edit")
    @Log(title = "转交负责人", businessType = BusinessType.GRANT)
    @RepeatSubmit()
    @PostMapping("/transferOwner")
    public R<TransferOwnerVo> transferOwner(@Validated @RequestBody TransferOwnerBo bo) {
        return R.ok(ownerTransferService.transferOwner(bo, LoginHelper.getUserId(), TenantHelper.getTenantId()));
    }

}
