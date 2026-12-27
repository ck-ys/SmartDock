import { computed } from 'vue';
import { useRouter } from 'vue-router';
import { useI18n } from 'vue-i18n';
import { ElMessageBox } from 'element-plus';
import type { ElMessageBoxOptions } from 'element-plus/es/components/message-box/src/message-box.type';
import { useSettingsStore } from '@/store/modules/settings';
import { useUserStore } from '@/store/modules/user';
import { usePermissionStore } from '@/store/modules/permission';
import { useWorkspace } from '@/composables/useWorkspace';
import { useTenantSwitch } from '@/composables/useTenantSwitch';
import { showDefaultPwdNotice } from '@/components/PwdChangeGate/pwdChangeFlag';
import { hasMenuRoutePath } from '@/layout/components/Sidebar/sidebarMenu';

/**
 * 账号菜单动作（2026-10-25 从 UserMenu 抽出）：顶栏头像下拉使用。
 * 个人中心 / 退出 / 部署形态 / 默认密码修改在这里自处理；布局设置和反馈交给宿主。
 */
export const useAccountMenu = (options: { hideProfile?: boolean } = {}) => {
  const router = useRouter();
  const { t } = useI18n();
  const settingsStore = useSettingsStore();
  const userStore = useUserStore();
  const permissionStore = usePermissionStore();

  const { tenantSwitched } = useWorkspace();
  const { forget } = useTenantSwitch();
  const showLayout = computed(() => settingsStore.showSettings);
  // 切到非默认租户后不再给「个人中心」入口（与旧顶栏同口径：那里看到的是默认租户的人）
  const showProfile = computed(() => !options.hideProfile && !tenantSwitched.value);

  // 「部署形态」只在后端确实下发了 /system/settings 菜单路由时显示（12075 已授给管理角色/owner，成员收回）。
  // 不能仅凭 agentws:workspace:use 判断——有工作台权限的普通成员也会误看到它。
  const canDeploy = computed(() => hasMenuRoutePath(permissionStore.getSidebarRoutes(), '/system/settings'));
  const showDefaultPwd = computed(() => showDefaultPwdNotice(userStore));

  const goProfile = () => {
    router.push('/user/profile');
  };
  const goDeployment = () => {
    router.push('/system/settings');
  };
  const goResetPwd = () => {
    router.push('/user/profile?tab=resetPwd');
  };

  const logout = async () => {
    try {
      await ElMessageBox.confirm('确定注销并退出系统吗？', '提示', {
        confirmButtonText: '确定',
        cancelButtonText: '取消',
        type: 'warning'
      } as ElMessageBoxOptions);
    } catch {
      return; // 点了取消：EP 以 'cancel' 拒绝，不吞成未处理异常
    }
    userStore.logout().then(() => {
      forget();
      sessionStorage.removeItem('login-redirect-owner');
      location.href = import.meta.env.VITE_APP_CONTEXT_PATH + 'login';
    });
  };

  return { showLayout, showProfile, goProfile, logout, canDeploy, goDeployment, showDefaultPwd, goResetPwd, t };
};
