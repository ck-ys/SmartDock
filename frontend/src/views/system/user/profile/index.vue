<template>
  <div class="p-2">
    <el-row :gutter="20">
      <el-col :span="6" :xs="24">
        <el-card class="box-card">
          <template #header>
            <div class="clearfix">
              <span>个人信息</span>
            </div>
          </template>
          <div>
            <div class="text-center">
              <userAvatar />
            </div>
            <ul class="list-group">
              <li class="list-group-item">
                <svg-icon icon-class="user" />用户名称
                <div class="pull-right">{{ state.user.userName }}</div>
              </li>
              <li class="list-group-item">
                <svg-icon icon-class="phone" />手机号码
                <div class="pull-right">{{ state.user.phonenumber }}</div>
              </li>
              <li class="list-group-item">
                <svg-icon icon-class="email" />用户邮箱
                <div class="pull-right email-item">
                  <span :class="{ 'email-item--empty': !state.user.email }">{{ state.user.email || '未绑定' }}</span>
                  <el-button link type="primary" @click="emailDlgVisible = true">{{ state.user.email ? '更换' : '绑定' }}</el-button>
                </div>
              </li>
              <li class="list-group-item">
                <svg-icon icon-class="tree" />所属部门
                <div v-if="state.user.deptFullName || state.user.deptName" class="pull-right">
                  {{ [state.user.deptFullName || state.user.deptName, state.postGroup].filter(Boolean).join(' / ') }}
                </div>
              </li>
              <li class="list-group-item">
                <svg-icon icon-class="peoples" />所属角色
                <div class="pull-right">{{ state.roleGroup }}</div>
              </li>
              <li class="list-group-item">
                <svg-icon icon-class="date" />创建日期
                <div class="pull-right">{{ state.user.createTime }}</div>
              </li>
            </ul>
          </div>
        </el-card>
      </el-col>
      <el-col :span="18" :xs="24">
        <el-card>
          <template #header>
            <div class="clearfix">
              <span>基本资料</span>
            </div>
          </template>
          <el-tabs v-model="activeTab">
            <el-tab-pane label="基本资料" name="userinfo">
              <userInfo :user="userForm" />
            </el-tab-pane>
            <el-tab-pane label="修改密码" name="resetPwd">
              <resetPwd />
            </el-tab-pane>
            <el-tab-pane label="第三方应用" name="thirdParty">
              <thirdParty :auths="state.auths" />
            </el-tab-pane>
            <el-tab-pane label="在线设备" name="onlineDevice">
              <onlineDevice :devices="state.devices" />
            </el-tab-pane>
          </el-tabs>
        </el-card>
      </el-col>
    </el-row>
    <!-- 邮箱自助绑定（批B Q2-B）：验证邮箱所有权后回写，绑定后可走登录页忘记密码 -->
    <emailBindDialog v-model="emailDlgVisible" :current="state.user.email" @bound="getUser" />
  </div>
</template>

<script setup name="Profile" lang="ts">
import UserAvatar from './userAvatar.vue';
import UserInfo from './userInfo.vue';
import ResetPwd from './resetPwd.vue';
import ThirdParty from './thirdParty.vue';
import OnlineDevice from './onlineDevice.vue';
import EmailBindDialog from './emailBindDialog.vue';
import { getAuthList } from '@/api/system/social/auth';
import { getUserProfile } from '@/api/system/user';
import { getOnline } from '@/api/monitor/online';
import { UserVO } from '@/api/system/user/types';

/** 平台转向 B5（2026-12-14）：允许 /user/profile?tab=resetPwd 直达「修改密码」——
 *  默认密码软提示条的「去修改」走这里；别的值（或没带）一律回基本资料，不让地址栏乱点页签 */
const PROFILE_TABS: ReadonlyArray<string> = ['userinfo', 'resetPwd', 'thirdParty', 'onlineDevice'];
const requestedTab = useRoute().query.tab;
const activeTab = ref(typeof requestedTab === 'string' && PROFILE_TABS.includes(requestedTab) ? requestedTab : 'userinfo');
const emailDlgVisible = ref(false);
interface State {
  user: Partial<UserVO>;
  roleGroup: string;
  postGroup: string;
  auths: any;
  devices: any;
}
const state = ref<State>({
  user: {},
  roleGroup: '',
  postGroup: '',
  auths: [],
  devices: []
});

const userForm = ref({});

const getUser = async () => {
  const res = await getUserProfile();
  state.value.user = res.data.user;
  userForm.value = { ...res.data.user };
  state.value.roleGroup = res.data.roleGroup;
  state.value.postGroup = res.data.postGroup;
};

const getAuths = async () => {
  const res = await getAuthList();
  state.value.auths = res.data;
};
const getOnlines = async () => {
  const res = await getOnline();
  state.value.devices = res.rows;
};

onMounted(() => {
  getUser();
  getAuths();
  getOnlines();
});
</script>

<style lang="scss" scoped>
.email-item {
  display: flex;
  align-items: center;
  gap: 4px;
  max-width: 100%;
  span {
    word-break: break-all;
  }
  &--empty {
    color: var(--app-faint);
  }
}
</style>
