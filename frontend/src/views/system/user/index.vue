<template>
  <div class="dcs-ops-page">
    <OperationsPageHeader title="用户管理" subtitle="账号、部门与角色维护">
      <template #actions>
        <el-button v-has-permi="['system:user:add']" type="primary" icon="Plus" @click="handleAdd()">新增用户</el-button>
      </template>
    </OperationsPageHeader>
    <el-row :gutter="20">
      <!-- 部门树 -->
      <el-col :lg="4" :xs="24" class="user-dept-col">
        <el-card shadow="hover">
          <!-- P3(2026-10-27 拍板A)：6 字提示在 90px 可用宽被切半截，改 4 字短文案零布局风险 -->
          <el-input v-model="deptName" placeholder="搜索部门" prefix-icon="Search" clearable />
          <el-tree
            ref="deptTreeRef"
            class="mt-2"
            node-key="id"
            :data="deptOptions"
            :props="{ label: 'label', children: 'children', disabled: 'disabled' } as any"
            :expand-on-click-node="false"
            :filter-node-method="filterNode"
            highlight-current
            default-expand-all
            @node-click="handleNodeClick"
          >
            <template #default="{ data }">
              <span class="dept-tree-node" :class="{ 'is-ancestor-only': data.ancestorOnly }">{{ data.label }}</span>
            </template>
          </el-tree>
        </el-card>
      </el-col>
      <el-col :lg="20" :xs="24">
        <transition :enter-active-class="proxy?.animate.searchAnimate.enter" :leave-active-class="proxy?.animate.searchAnimate.leave">
          <div v-show="showSearch" class="mb-[10px]">
            <el-card shadow="hover">
              <!-- 2026-12-26 Q6-1：筛选一条——主条只留登录账号/状态，其余条件收进「更多筛选」 -->
              <el-form ref="queryFormRef" :model="queryParams" :inline="true" class="ops-filter-form">
                <!-- 业务批9 Q5(2026-10-14): 搜索区叫法与表单字段统一为"登录账号"(原"用户名称"三处叫法不一) -->
                <el-form-item label="登录账号" prop="userName">
                  <el-input v-model="queryParams.userName" placeholder="请输入登录账号" clearable @keyup.enter="handleQuery" />
                </el-form-item>
                <el-form-item label="状态" prop="status">
                  <el-select v-model="queryParams.status" placeholder="用户状态" clearable>
                    <el-option v-for="dict in sys_normal_disable" :key="dict.value" :label="dict.label" :value="dict.value" />
                  </el-select>
                </el-form-item>
                <span class="more-filter-trigger-wrap">
                  <el-popover ref="moreFilterPopoverRef" placement="bottom-start" :width="320" trigger="click">
                    <template #reference>
                      <el-button plain :type="moreFilterCount ? 'primary' : ''">
                        更多筛选<span v-if="moreFilterCount" class="more-filter-badge">{{ moreFilterCount }}</span>
                      </el-button>
                    </template>
                    <div class="more-filter-panel">
                      <div class="more-filter-grid">
                        <el-form-item label="用户昵称" prop="nickName" label-position="top">
                          <el-input v-model="queryParams.nickName" placeholder="请输入用户昵称" clearable @keyup.enter="handleQuery" />
                        </el-form-item>
                        <el-form-item label="手机号码" prop="phonenumber" label-position="top">
                          <el-input v-model="queryParams.phonenumber" placeholder="请输入手机号码" clearable @keyup.enter="handleQuery" />
                        </el-form-item>
                        <el-form-item label="创建时间" class="more-filter-date" label-position="top">
                          <el-date-picker
                            v-model="dateRange"
                            value-format="YYYY-MM-DD HH:mm:ss"
                            type="daterange"
                            range-separator="-"
                            start-placeholder="开始日期"
                            end-placeholder="结束日期"
                            :default-time="[new Date(2000, 1, 1, 0, 0, 0), new Date(2000, 1, 1, 23, 59, 59)]"
                          ></el-date-picker>
                        </el-form-item>
                      </div>
                      <div class="more-filter-actions">
                        <el-button @click="resetMoreFilters">重置</el-button>
                        <el-button type="primary" @click="applyMoreFilters">搜索</el-button>
                      </div>
                    </div>
                  </el-popover>
                </span>
                <el-form-item>
                  <el-button type="primary" icon="Search" @click="handleQuery">搜索</el-button>
                  <el-button icon="Refresh" @click="resetQuery">重置</el-button>
                </el-form-item>
              </el-form>
            </el-card>
          </div>
        </transition>

        <el-card shadow="hover">
          <template #header>
            <el-row :gutter="10" class="user-toolbar" :class="{ 'is-mobile-selecting': mobileSelectMode }">
              <el-col :span="1.5" class="user-toolbar-main">
                <el-button v-has-permi="['system:user:add']" type="primary" plain icon="UserFilled" @click="openInviteDialog">邀请成员</el-button>
              </el-col>
              <el-col :span="1.5" class="user-toolbar-main">
                <el-button v-has-permi="['system:user:edit']" type="success" plain :disabled="single" icon="Edit" @click="handleUpdate()">
                  修改
                </el-button>
              </el-col>
              <el-col :span="1.5" class="user-toolbar-main">
                <el-button v-has-permi="['system:user:remove']" type="danger" plain :disabled="multiple" icon="Delete" @click="handleDelete()">
                  删除
                </el-button>
              </el-col>
              <el-col :span="1.5" class="user-toolbar-main">
                <el-dropdown class="mt-[1px]">
                  <el-button plain type="info">
                    更多
                    <el-icon class="el-icon--right"><arrow-down /></el-icon
                  ></el-button>
                  <template #dropdown>
                    <el-dropdown-menu>
                      <el-dropdown-item icon="Download" @click="importTemplate">下载模板</el-dropdown-item>
                      <!-- 注意 由于el-dropdown-item标签是延迟加载的 所以v-has-permi自定义标签不生效 需要使用v-if调用方法执行 -->
                      <el-dropdown-item v-if="checkPermi(['system:user:import'])" icon="Top" @click="handleImport">导入数据</el-dropdown-item>
                      <el-dropdown-item v-if="checkPermi(['system:user:export'])" icon="Download" @click="handleExport">导出数据</el-dropdown-item>
                    </el-dropdown-menu>
                  </template>
                </el-dropdown>
              </el-col>
              <!-- Q7 手机档选择模式入口：桌面已有勾选列，只在 ≤992 显示；权限与删除按钮同口径 -->
              <el-col v-if="!mobileSelectMode" :span="1.5" class="user-mobile-only user-mobile-select-entry">
                <el-button v-has-permi="['system:user:remove']" plain icon="Select" @click="enterMobileSelectMode">选择</el-button>
              </el-col>
              <el-col v-if="mobileSelectMode" :span="1.5" class="user-mobile-only">
                <el-button plain @click="exitMobileSelectMode">取消</el-button>
              </el-col>
              <el-col v-if="mobileSelectMode" :span="1.5" class="user-mobile-only">
                <el-button plain :disabled="!mobileSelectableCount" @click="toggleMobileSelectAll">{{ mobileAllSelected ? '取消全选' : '全选' }}</el-button>
              </el-col>
              <right-toolbar v-model:show-search="showSearch" :columns="columns" :search="true" @query-table="getList"></right-toolbar>
            </el-row>
          </template>

          <!-- 空态交给表格/移动列表自己的「暂无用户」（含筛选条件说明），与批 1 前一致；
               ListState 只负责骨架与错误重试，empty 置 false 防止通用空态把原插槽永久遮蔽 -->
          <ListState :loading="loading && !userList.length" :error="listError" :empty="false" @retry="getList">
          <div class="dcs-ops-table-wrap">
            <el-table v-loading="loading" class="ui-table dcs-table-only" :data="userList" @selection-change="handleSelectionChange">
              <el-table-column type="selection" width="46" align="center" :selectable="(row: UserVO) => !isProtectedUser(row)" />
              <el-table-column v-if="columns[0].visible" key="userId" label="用户编号" align="center" prop="userId" />
              <el-table-column
                v-if="columns[1].visible"
                key="userName"
                label="登录账号"
                align="center"
                prop="userName"
                min-width="96"
                :show-overflow-tooltip="true"
              />
              <el-table-column
                v-if="columns[2].visible"
                key="nickName"
                label="用户昵称"
                align="center"
                prop="nickName"
                min-width="96"
                :show-overflow-tooltip="true"
              />
              <!-- UI八条Q6(2026-09-17): 只显示末级(如"26级")看不出部门归属, 用左侧部门树拼"父级 / 本级"; 树里找不到(数据权限裁剪)回退末级名。
                 min-width=170 防两段名被 ellipsis 压成"信息工程学…"(视觉复核K3+glm53双席实抓), 完整可见优先于省宽度 -->
              <el-table-column v-if="columns[3].visible" key="deptName" label="部门" align="center" min-width="170" :show-overflow-tooltip="true">
                <template #default="scope">{{ deptDisplay(scope.row) }}</template>
              </el-table-column>
              <!-- 业务批9 Q6(2026-10-14 拍板A): 角色列(部门后)——多角色小标签排开, 只读展示, 改角色仍走编辑/分配角色 -->
              <el-table-column v-if="columns[8].visible" key="roleNames" label="角色" align="center" min-width="110">
                <template #default="scope">
                  <div v-if="scope.row.roles && scope.row.roles.length" class="role-tags">
                    <el-tag v-for="role in scope.row.roles" :key="role.roleId" effect="plain">{{ role.roleName }}</el-tag>
                  </div>
                  <span v-else>—</span>
                </template>
              </el-table-column>
              <!-- 2026-11-01 视觉评审 ⑤：空值显示「—」，别让整列看着像坏了 -->
              <el-table-column v-if="columns[4].visible" key="phonenumber" label="手机号码" align="center" prop="phonenumber" width="112">
                <template #default="scope">{{ scope.row.phonenumber || '—' }}</template>
              </el-table-column>
              <el-table-column v-if="columns[5].visible" key="userLevel" label="级别" align="center" prop="userLevel" width="80">
                <template #default="scope">
                  <dict-tag v-if="scope.row.userLevel" :options="sys_user_level" :value="scope.row.userLevel" />
                  <span v-else>—</span>
                </template>
              </el-table-column>
              <el-table-column v-if="columns[6].visible" key="status" label="状态" align="center" min-width="110">
                <template #default="scope">
                  <div class="user-status-cell">
                    <el-switch
                      v-model="scope.row.status"
                      active-value="0"
                      inactive-value="1"
                      :disabled="isProtectedUser(scope.row)"
                      @change="handleStatusChange(scope.row)"
                    ></el-switch>
                    <span class="status-text" :class="`status-text--${userStatusMeta(scope.row.status).tone}`">
                      <span class="status-dot" aria-hidden="true" />{{ userStatusMeta(scope.row.status).label }}
                    </span>
                  </div>
                </template>
              </el-table-column>

              <el-table-column v-if="columns[7].visible" label="创建时间" align="center" prop="createTime" width="160">
                <template #default="scope">
                  <span>{{ scope.row.createTime }}</span>
                </template>
              </el-table-column>

              <!-- 176 = 单元格内边距 24 + 编辑 34 + 删除 34 + 更多 53 + 两个间距 16 = 161 再留 15：160 时差 1px，「更多」会折到第二行（2026-12-26 真机量的） -->
              <el-table-column label="操作" width="176" class-name="small-padding fixed-width">
                <template #default="scope">
                  <div class="user-row-actions">
                    <template v-if="!isProtectedUser(scope.row)">
                      <el-button v-hasPermi="['system:user:edit']" link type="primary" @click="handleUpdate(scope.row)">编辑</el-button>
                      <el-button v-hasPermi="['system:user:remove']" link type="danger" @click="handleDelete(scope.row)">删除</el-button>
                    </template>
                    <el-dropdown v-if="hasUserRowMoreActions(scope.row)" trigger="click">
                      <el-button link type="primary">
                        更多
                        <el-icon class="el-icon--right"><arrow-down /></el-icon>
                      </el-button>
                      <template #dropdown>
                        <el-dropdown-menu>
                          <el-dropdown-item
                            v-if="!isProtectedUser(scope.row) && checkPermi(['system:user:edit'])"
                            @click="handleAuthRole(scope.row)"
                            >分配角色</el-dropdown-item
                          >
                          <el-dropdown-item
                            v-if="!isProtectedUser(scope.row) && checkPermi(['system:user:resetPwd'])"
                            @click="handleResetPwd(scope.row)"
                            >重置密码</el-dropdown-item
                          >
                          <el-dropdown-item
                            v-if="canTransferRow(scope.row) && checkPermi(['system:user:edit'])"
                            @click="openTransferDialog()"
                            >转交负责人</el-dropdown-item
                          >
                          <el-dropdown-item
                            v-if="!isProtectedUser(scope.row) && checkPermi(['smartdock:assistant:session:manage'])"
                            @click="openCleanupDialog(scope.row)"
                            >离场清理</el-dropdown-item
                          >
                        </el-dropdown-menu>
                      </template>
                    </el-dropdown>
                  </div>
                </template>
              </el-table-column>
              <template #empty>
                <div class="ui-empty">暂无用户</div>
              </template>
            </el-table>

            <!-- 2026-11-01 Q3=乙：手机档两行列表，替代 560px 宽表的横滑 -->
            <div class="user-mobile-list-wrap" :class="{ 'is-selecting': mobileSelectMode }">
              <mobile-row-list :rows="userList" row-key="userId" :loading="loading" empty-text="暂无用户">
                <template #title="{ row }">
                  <span class="user-mobile-title">
                    <el-checkbox
                      v-if="mobileSelectMode"
                      class="user-mobile-check"
                      :model-value="isMobileUserSelected(mobileSelectedIds, row)"
                      :disabled="isMobileSelectProtected(row)"
                      :title="isMobileSelectProtected(row) ? '受保护账号不可选择' : ''"
                      :aria-label="`选择 ${row.nickName || row.userName}`"
                      @change="handleMobileRowCheck(row, $event === true)"
                    />
                    <span class="user-mobile-name">{{ row.nickName || row.userName }}</span>
                    <span v-if="mobileRoleTags(row).length" class="role-tags mobile-role-tags">
                      <el-tag v-for="role in mobileRoleTags(row)" :key="role.roleId" effect="plain">{{ role.roleName }}</el-tag>
                    </span>
                    <span v-if="mobileSelectMode && isMobileSelectProtected(row)" class="user-mobile-protected-tip">不可选</span>
                  </span>
                </template>
                <template #badge="{ row }">
                  <span class="mobile-status">
                    <span class="status-text" :class="`status-text--${userStatusMeta(row.status).tone}`">
                      <span class="status-dot" aria-hidden="true" />{{ userStatusMeta(row.status).label }}
                    </span>
                    <el-switch
                      v-model="row.status"
                      active-value="0"
                      inactive-value="1"
                      :disabled="isProtectedUser(row)"
                      @change="handleStatusChange(row)"
                    />
                  </span>
                </template>
                <template #meta="{ row }">
                  <span>{{ row.userName }}</span>
                  <span v-if="row.phonenumber">{{ row.phonenumber }}</span>
                  <span v-if="row.deptName">{{ deptDisplay(row) }}</span>
                </template>
                <template #foot="{ row }">{{ row.createTime }}</template>
                <template #actions="{ row }">
                  <template v-if="!mobileSelectMode">
                    <el-button v-if="!isProtectedUser(row)" v-hasPermi="['system:user:edit']" size="small" @click="handleUpdate(row)">编辑</el-button>
                    <el-button v-if="!isProtectedUser(row)" v-hasPermi="['system:user:remove']" size="small" type="danger" plain @click="handleDelete(row)">删除</el-button>
                    <el-button v-if="canTransferRow(row)" v-hasPermi="['system:user:edit']" size="small" type="warning" plain @click="openTransferDialog()"
                      >转交负责人</el-button
                    >
                    <el-button
                      v-if="!isProtectedUser(row)"
                      v-hasPermi="['smartdock:assistant:session:manage']"
                      size="small"
                      type="warning"
                      plain
                      @click="openCleanupDialog(row)"
                      >离场清理</el-button
                    >
                  </template>
                </template>
              </mobile-row-list>
            </div>
          </div>
          </ListState>

          <pagination
            v-show="total > 0"
            v-model:page="queryParams.pageNum"
            v-model:limit="queryParams.pageSize"
            :total="total"
            @pagination="getList"
          />

          <!-- Q7 手机档底部固定条：已选 N 人 + 批量删除；桌面 1440 不显示 -->
          <div v-if="mobileSelectMode" class="user-mobile-select-bar">
            <span class="user-mobile-select-count">已选 {{ mobileSelectedCount }} 人</span>
            <el-button v-has-permi="['system:user:remove']" type="danger" plain :disabled="mobileSelectedCount === 0" @click="handleMobileBatchDelete">
              批量删除
            </el-button>
          </div>
        </el-card>
      </el-col>
    </el-row>

    <!-- 添加或修改用户配置对话框 -->
    <el-dialog ref="formDialogRef" v-model="dialog.visible" :title="dialog.title" width="760px" append-to-body @close="closeDialog">
      <el-form ref="userFormRef" :model="form" :rules="rules" label-width="80px" class="dcs-form-narrow">
        <el-row>
          <el-col :span="12">
            <el-form-item label="用户昵称" prop="nickName">
              <el-input v-model="form.nickName" placeholder="请输入用户昵称" maxlength="30" />
            </el-form-item>
          </el-col>
          <el-col :span="12" v-if="form.userId == null || form.userId != useUserStore().userId">
            <el-form-item label="归属部门" prop="deptId">
              <el-tree-select
                v-model="form.deptId"
                :data="enabledDeptOptions"
                :props="{ value: 'id', label: 'label', children: 'children' } as any"
                value-key="id"
                placeholder="请选择归属部门"
                check-strictly
                @change="handleDeptChange"
              />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row>
          <el-col :span="12">
            <el-form-item label="手机号码" prop="phonenumber">
              <el-input v-model="form.phonenumber" placeholder="请输入手机号码" maxlength="11" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="邮箱" prop="email">
              <el-input v-model="form.email" placeholder="请输入邮箱" maxlength="50" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row>
          <el-col :span="12">
            <el-form-item label="登录账号" prop="userName">
              <el-input v-model="form.userName" placeholder="请输入登录账号" maxlength="30" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item v-if="form.userId == undefined" label="用户密码" prop="password">
              <el-input v-model="form.password" placeholder="请输入用户密码" type="password" maxlength="20" show-password />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row>
          <el-col :span="12">
            <el-form-item label="用户性别">
              <el-select v-model="form.sex" placeholder="请选择">
                <el-option v-for="dict in sys_user_sex" :key="dict.value" :label="dict.label" :value="dict.value"></el-option>
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="级别">
              <el-select v-model="form.userLevel" placeholder="请选择">
                <el-option v-for="dict in sys_user_level" :key="dict.value" :label="dict.label" :value="dict.value"></el-option>
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-row>
          <el-col :span="12">
            <el-form-item label="状态">
              <el-radio-group v-model="form.status">
                <el-radio v-for="dict in sys_normal_disable" :key="dict.value" :value="dict.value">{{ dict.label }}</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
        </el-row>
        <el-row>
          <el-col :span="12" v-if="form.userId == null || form.userId != useUserStore().userId">
            <el-form-item label="岗位">
              <el-select v-model="form.postIds" multiple placeholder="请选择">
                <el-option
                  v-for="item in postOptions"
                  :key="item.postId"
                  :label="item.postName"
                  :value="item.postId"
                  :disabled="item.status == '1'"
                ></el-option>
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12" v-if="form.userId == null || form.userId != useUserStore().userId">
            <el-form-item label="角色" prop="roleIds">
              <el-select v-model="form.roleIds" filterable multiple placeholder="请选择">
                <el-option
                  v-for="item in roleOptions"
                  :key="item.roleId"
                  :label="item.roleName"
                  :value="item.roleId"
                  :disabled="item.status == '1'"
                ></el-option>
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-row>
          <el-col :span="24">
            <el-form-item label="备注">
              <el-input v-model="form.remark" type="textarea" placeholder="请输入内容"></el-input>
            </el-form-item>
          </el-col>
        </el-row>
      </el-form>
      <template #footer>
        <div class="dialog-footer">
          <el-button type="primary" @click="submitForm">确 定</el-button>
          <el-button @click="cancel()">取 消</el-button>
        </div>
      </template>
    </el-dialog>

    <!-- 邀请成员对话框（业务走向板 Q5-1）：24 小时一次性链接 + 当前租户邀请记录 -->
    <el-dialog v-model="inviteDialog.visible" title="邀请成员" width="min(760px, 92vw)" append-to-body @close="resetInviteDialog">
      <div class="invite-dialog">
        <p class="invite-dialog__notice">邀请链接 24 小时有效、仅可使用一次、注册后自动成为普通成员。</p>
        <div class="invite-dialog__create">
          <el-button v-hasPermi="['system:user:add']" type="primary" :loading="inviteDialog.creating" @click="handleCreateInvite">
            生成邀请链接
          </el-button>
          <span class="invite-dialog__hint">链接只展示一次，请生成后及时复制发送给成员。</span>
        </div>
        <div v-if="inviteDialog.link" class="invite-dialog__link">
          <el-input ref="inviteLinkInputRef" :model-value="inviteDialog.link" readonly @focus="selectInviteLink" />
          <el-button type="primary" plain @click="copyInviteLink">复制链接</el-button>
          <div v-if="inviteDialog.copyFailed" class="invite-dialog__copy-fallback">自动复制失败，请手动选中上方链接后复制。</div>
        </div>
        <p v-if="inviteDialog.linkExpireAt" class="invite-dialog__expire">有效期至：{{ inviteDialog.linkExpireAt }}</p>

        <div class="invite-dialog__records">
          <div class="invite-dialog__records-head">
            <span>邀请记录</span>
            <el-button link type="primary" :loading="inviteDialog.loading" @click="loadInviteList">刷新</el-button>
          </div>
          <ListState
            :loading="inviteDialog.loading && !inviteDialog.records.length"
            :error="inviteDialog.listError"
            :empty="false"
            @retry="loadInviteList"
          >
            <el-table v-loading="inviteDialog.loading" class="ui-table" :data="inviteDialog.records" size="small">
              <el-table-column label="状态" width="90" align="center">
                <template #default="scope">
                  <el-tag :type="inviteStatusMeta(scope.row.status).tagType" effect="plain">{{ inviteStatusMeta(scope.row.status).label }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="inviterName" label="邀请人" min-width="100" align="center" :show-overflow-tooltip="true" />
              <el-table-column prop="roleName" label="角色" min-width="90" align="center" :show-overflow-tooltip="true" />
              <el-table-column prop="expireAt" label="过期时间" min-width="150" align="center" :show-overflow-tooltip="true">
                <template #default="scope">{{ scope.row.expireAt || '—' }}</template>
              </el-table-column>
              <el-table-column prop="usedAt" label="使用时间" min-width="150" align="center" :show-overflow-tooltip="true">
                <template #default="scope">{{ scope.row.usedAt || '—' }}</template>
              </el-table-column>
              <el-table-column label="操作" width="80" align="center" fixed="right">
                <template #default="scope">
                  <el-button
                    v-if="isInviteRevocable(scope.row.status)"
                    v-hasPermi="['system:user:remove']"
                    link
                    type="danger"
                    @click="handleRevokeInvite(scope.row)"
                    >撤销</el-button
                  >
                  <span v-else>—</span>
                </template>
              </el-table-column>
              <template #empty>
                <div class="ui-empty">暂无邀请记录</div>
              </template>
            </el-table>
          </ListState>
          <pagination
            v-show="inviteDialog.total > 0"
            v-model:page="inviteDialog.pageNum"
            v-model:limit="inviteDialog.pageSize"
            :total="inviteDialog.total"
            @pagination="loadInviteList"
          />
        </div>
      </div>
      <template #footer>
        <div class="dialog-footer">
          <el-button @click="inviteDialog.visible = false">关闭</el-button>
        </div>
      </template>
    </el-dialog>

    <!-- 转交负责人对话框（业务走向板 Q5-1） -->
    <el-dialog v-model="transferDialog.visible" title="转交负责人" width="min(560px, 92vw)" append-to-body @close="resetTransferDialog">
      <div class="transfer-dialog">
        <div class="transfer-dialog__notice">
          <div class="transfer-dialog__notice-title">转交后会发生什么</div>
          <ul>
            <li>旧负责人立即失去负责人配置权限，当前会话会被下线；</li>
            <li>组织部署形态下同时移除旧负责人的平台管理员角色；</li>
            <li>新负责人需要重新登录才能拿到权限。</li>
          </ul>
        </div>
        <el-form label-width="90px" class="dcs-form-narrow">
          <el-form-item label="新负责人">
            <el-select
              v-model="transferDialog.targetUserId"
              filterable
              :loading="transferDialog.candidatesLoading"
              placeholder="请选择启用成员"
            >
              <el-option
                v-for="item in transferDialog.candidates"
                :key="item.userId"
                :label="`${item.nickName || item.userName}（${item.userName}）`"
                :value="String(item.userId)"
              />
            </el-select>
            <div class="transfer-dialog__hint">
              仅列出当前租户已启用成员（不含本人与当前负责人）；候选来自用户列表，最多加载前 200 条{{
                transferDialog.candidatesFallback ? '（本次加载失败，已回退为当前页列表）' : ''
              }}。
            </div>
          </el-form-item>
          <el-form-item label="确认账号">
            <el-input
              v-model="transferDialog.confirmUserName"
              :disabled="!selectedTransferTarget"
              :placeholder="selectedTransferTarget ? `请输入目标登录账号 ${selectedTransferTarget.userName}` : '请先选择新负责人'"
            />
            <div v-if="selectedTransferTarget && !transferConfirmMatched" class="transfer-dialog__hint">
              请输入目标登录账号 {{ selectedTransferTarget.userName }} 以确认转交。
            </div>
          </el-form-item>
        </el-form>
      </div>
      <template #footer>
        <div class="dialog-footer">
          <el-button type="danger" :loading="transferDialog.submitting" :disabled="!transferConfirmMatched" @click="handleTransferOwner">
            确认转交
          </el-button>
          <el-button @click="transferDialog.visible = false">取消</el-button>
        </div>
      </template>
    </el-dialog>

    <!-- 用户导入对话框 -->
    <el-dialog v-model="upload.open" :title="upload.title" width="480px" append-to-body>
      <el-upload
        ref="uploadRef"
        :limit="1"
        accept=".xlsx, .xls"
        :headers="upload.headers"
        :action="upload.url + '?updateSupport=' + upload.updateSupport"
        :disabled="upload.isUploading"
        :on-progress="handleFileUploadProgress"
        :on-success="handleFileSuccess"
        :auto-upload="false"
        drag
      >
        <el-icon class="el-icon--upload">
          <i-ep-upload-filled />
        </el-icon>
        <div class="el-upload__text">将文件拖到此处，或<em>点击上传</em></div>
        <template #tip>
          <div class="text-center el-upload__tip">
            <div class="el-upload__tip"><el-checkbox v-model="upload.updateSupport" />是否更新已经存在的用户数据</div>
            <span>仅允许导入xls、xlsx格式文件。</span>
            <el-link type="primary" :underline="false" style="font-size: 12px; vertical-align: baseline" @click="importTemplate">下载模板</el-link>
          </div>
        </template>
      </el-upload>
      <template #footer>
        <div class="dialog-footer">
          <el-button type="primary" @click="submitFileForm">确 定</el-button>
          <el-button @click="upload.open = false">取 消</el-button>
        </div>
      </template>
    </el-dialog>

    <!-- Q20-1：成员离场清理（保留只读 / 导出 / 清除）+ 二次确认 + 审计提示 -->
    <el-dialog v-model="cleanupDialog.visible" title="成员离场清理" width="min(580px, 92vw)" append-to-body @close="resetCleanupDialog">
      <div class="cleanup-dialog">
        <p class="cleanup-dialog__notice">
          对成员「{{ cleanupDialog.userName || cleanupDialog.userId }}」选择离场处理方式。无论选择哪一项都会记入审计；清除后个人内容不可恢复，财务与审计记录匿名保留。
        </p>
        <el-radio-group v-model="cleanupDialog.choice" class="cleanup-dialog__choices">
          <el-radio value="retain">
            保留（只读）：保留会话、记忆与文件，不清理数据；停用账号即暂停自动化，重新启用需本人确认恢复
          </el-radio>
          <el-radio value="export">导出：导出该成员的清理报告与保留口径摘要（不含私聊正文），不删除数据</el-radio>
          <el-radio value="clear">清除：按清理清单清除个人内容，不可恢复；财务与审计匿名保留</el-radio>
        </el-radio-group>
        <p class="cleanup-dialog__tip">确认前会再次弹出二次确认；导出仅负责人或平台管理员可执行，需输入确认词「确认导出」，导出与清除由后端校验权限并写入审计。</p>
      </div>
      <template #footer>
        <div class="dialog-footer">
          <el-button @click="cleanupDialog.visible = false">取消</el-button>
          <el-button type="primary" :loading="cleanupDialog.submitting" @click="confirmCleanup">确认执行</el-button>
        </div>
      </template>
    </el-dialog>
  </div>
</template>

<script setup name="User" lang="ts">
import api from '@/api/system/user';
import { UserForm, UserQuery, UserVO, UserInviteRecordVO } from '@/api/system/user/types';
import { DeptTreeVO, DeptVO } from '@/api/system/dept/types';
import { RoleVO } from '@/api/system/role/types';
import { PostVO } from '@/api/system/post/types';
import { globalHeaders } from '@/utils/request';
import { to } from 'await-to-js';
import { optionselect } from '@/api/system/post';
import { checkPermi } from '@/utils/permission';
import { getDeployment } from '@/api/smartdock/deployment';
import type { DeploymentVo } from '@/api/smartdock/deployment';
import { useUserStore } from '@/store/modules/user';
import { exportAssistantMemberData, purgeAssistantMemberData } from '@/api/smartdock/assistant/retention';
import MobileRowList from '@/components/MobileRowList/index.vue';
import OperationsPageHeader from '@/components/OperationsPageHeader/index.vue';
import ListState from '@/components/ListState/index.vue';
import { buildLoginNameChangeConfirmMessage, shouldConfirmLoginNameChange } from './utils/userNameChangePolicy';
import { countUserMoreFilters } from './filterBar';
import { buildDeleteConfirmMessage } from '../deleteConfirm';
import { defaultUserColumnVisibility, hasUserRowMoreActions as hasUserRowMoreActionsPolicy, userStatusMeta } from './utils/tablePolicy';
import {
  buildMobileBatchDeletePayload,
  countMobileSelection,
  isAllMobileSelectableSelected,
  isMobileUserSelected,
  mobileRoleTags,
  selectableMobileUserIds,
  toggleMobileUserSelection
} from './utils/mobileSelect';
import {
  buildInviteLink,
  canShowTransferOwner,
  filterTransferCandidates,
  inviteStatusMeta,
  isInviteRevocable,
  isTransferConfirmed
} from './utils/invitePolicy';

const router = useRouter();
const { proxy } = getCurrentInstance() as ComponentInternalInstance;
const { sys_normal_disable, sys_user_sex, sys_user_level } = toRefs<any>(proxy?.useDict('sys_normal_disable', 'sys_user_sex', 'sys_user_level'));
const userList = ref<UserVO[]>([]);
/** 平台转向：部署 owner（与账号 1 一样不可停用/删除/重置/改角色，后端同样拦） */
const ownerUserId = ref<number | string | null>(null);
/** 部署形态完整返回（owner 转交入口条件与 expectedVersion 来源，业务走向板 Q5-1） */
const deployment = ref<DeploymentVo | null>(null);
const isProtectedUser = (row: { userId?: string | number | null }) =>
  row.userId === 1 || (ownerUserId.value != null && String(row.userId) === String(ownerUserId.value));
/** Q7 手机批量选择额外排除当前登录人：后端删自己会拒绝整批，勾上只会白点一次 */
const isMobileSelectProtected = (row: { userId?: string | number | null }) =>
  isProtectedUser(row) || (row.userId != null && String(row.userId) === String(useUserStore().userId ?? ''));
/** 仅当前部署 owner 在 owner 行看到「转交负责人」入口 */
const canTransferRow = (row: { userId?: string | number | null }) => {
  return canShowTransferOwner(row, deployment.value, useUserStore().userId);
};
/**
 * 操作列「更多」是否有可见项：四个下拉项的条件与模板逐条对齐。
 * 「分配角色」只看编辑权限——漏算它，只有编辑权限的自定义角色会整个丢掉这个入口（旧版是独立按钮）。
 */
const hasUserRowMoreActions = (row: UserVO) => {
  const protectedUser = isProtectedUser(row);
  const canEdit = checkPermi(['system:user:edit']);
  return hasUserRowMoreActionsPolicy({
    protectedUser,
    canAuthRole: !protectedUser && canEdit,
    canTransfer: canTransferRow(row) && canEdit,
    canResetPwd: !protectedUser && checkPermi(['system:user:resetPwd']),
    canCleanup: !protectedUser && checkPermi(['smartdock:assistant:session:manage'])
  });
};
const loading = ref(true);
// 2026-11-01 Q3=乙：手机档默认收起筛选区（否则表格/行卡要滚过一整屏表单才看得到）
const showSearch = ref(!window.matchMedia('(max-width: 992px)').matches);
const ids = ref<Array<number | string>>([]);
const selectedRows = ref<UserVO[]>([]);
const single = ref(true);
const multiple = ref(true);
/** Q7 手机档选择模式：与桌面勾选列分开维护，进入后隐藏卡片单条按钮、底部批量删除 */
const mobileSelectMode = ref(false);
const mobileSelectedIds = ref<Array<number | string>>([]);
const total = ref(0);
const dateRange = ref<[string, string]>(['', '']);
const deptName = ref('');
const deptOptions = ref<DeptTreeVO[]>([]);
const enabledDeptOptions = ref<DeptTreeVO[]>([]);
const initPassword = ref<string>('');
const originalUserName = shallowRef('');
const postOptions = ref<PostVO[]>([]);
const roleOptions = ref<RoleVO[]>([]);
/*** 用户导入参数 */
const upload = reactive<ImportOption>({
  // 是否显示弹出层（用户导入）
  open: false,
  // 弹出层标题（用户导入）
  title: '',
  // 是否禁用上传
  isUploading: false,
  // 是否更新已经存在的用户数据
  updateSupport: 0,
  // 设置上传的请求头部
  headers: globalHeaders(),
  // 上传的地址
  url: import.meta.env.VITE_APP_BASE_API + '/system/user/importData'
});
// 列显隐信息
// U-04(2026-10-26 拍板A)：表格可用宽 ≈ (视口-侧栏-页边距)×20/24，全列最小合计约 920px，1440 才勉强放下；
// 更窄档手机号码列会被固定操作列的 sticky 浮层盖成 ~51px 窄条，故 <1440 默认收起 部门/角色/级别 三个低优先列（列设置里可随时开回）
// 样板页列宽预算：编号/创建时间/级别默认收起，状态列加宽到 110、操作列只留编辑/删除 + 更多，默认列宽合计 900px
const columnVisibility = defaultUserColumnVisibility(window.innerWidth);
const columns = ref<FieldOption[]>([
  { key: 0, label: `用户编号`, visible: columnVisibility.userId, children: [] },
  { key: 1, label: `登录账号`, visible: columnVisibility.userName, children: [] },
  { key: 2, label: `用户昵称`, visible: columnVisibility.nickName, children: [] },
  { key: 3, label: `部门`, visible: columnVisibility.deptName, children: [] },
  { key: 4, label: `手机号码`, visible: columnVisibility.phonenumber, children: [] },
  { key: 5, label: `级别`, visible: columnVisibility.userLevel, children: [] },
  { key: 6, label: `状态`, visible: columnVisibility.status, children: [] },
  // 默认收起：1440 下内容区只有 920px，这一列会把操作列挤出卡片（列设置里可随时打开）
  { key: 7, label: `创建时间`, visible: columnVisibility.createTime, children: [] },
  // 业务批9 Q6(2026-10-14 拍板A): 角色列——列表直判谁是管理员/发布人/成员(原只能点编辑弹窗看);
  // 后端分页已按 userIds 聚合 roles; 追加在数组尾部避免重排既有下标绑定
  { key: 8, label: `角色`, visible: columnVisibility.roleNames, children: [] }
]);

const deptTreeRef = ref<ElTreeInstance>();
const queryFormRef = ref<ElFormInstance>();
const moreFilterPopoverRef = ref();
const userFormRef = ref<ElFormInstance>();
const uploadRef = ref<ElUploadInstance>();
const formDialogRef = ref<ElDialogInstance>();
const inviteLinkInputRef = ref<ElInputInstance>();

interface InviteDialogState {
  visible: boolean;
  creating: boolean;
  loading: boolean;
  listError: boolean;
  records: UserInviteRecordVO[];
  total: number;
  pageNum: number;
  pageSize: number;
  link: string;
  linkExpireAt: string;
  copyFailed: boolean;
}
const inviteDialog = reactive<InviteDialogState>({
  visible: false,
  creating: false,
  loading: false,
  listError: false,
  records: [],
  total: 0,
  pageNum: 1,
  pageSize: 10,
  link: '',
  linkExpireAt: '',
  copyFailed: false
});

interface TransferDialogState {
  visible: boolean;
  submitting: boolean;
  candidatesLoading: boolean;
  candidatesFallback: boolean;
  candidates: UserVO[];
  targetUserId: string;
  confirmUserName: string;
}
const transferDialog = reactive<TransferDialogState>({
  visible: false,
  submitting: false,
  candidatesLoading: false,
  candidatesFallback: false,
  candidates: [],
  targetUserId: '',
  confirmUserName: ''
});
const selectedTransferTarget = computed(
  () => transferDialog.candidates.find((item) => String(item.userId) === String(transferDialog.targetUserId)) ?? null
);
const transferConfirmMatched = computed(
  () => !!selectedTransferTarget.value && isTransferConfirmed(transferDialog.confirmUserName, selectedTransferTarget.value.userName)
);

interface CleanupDialogState {
  visible: boolean;
  userId: string | number;
  userName: string;
  choice: 'retain' | 'export' | 'clear';
  submitting: boolean;
}
const cleanupDialog = reactive<CleanupDialogState>({
  visible: false,
  userId: '',
  userName: '',
  choice: 'retain',
  submitting: false
});

const dialog = reactive<DialogOption>({
  visible: false,
  title: ''
});

const initFormData: UserForm = {
  userId: undefined,
  deptId: undefined,
  userName: '',
  nickName: undefined,
  password: '',
  phonenumber: undefined,
  email: undefined,
  sex: undefined,
  userLevel: undefined,
  status: '0',
  remark: '',
  postIds: [],
  roleIds: []
};

const initData: PageData<UserForm, UserQuery> = {
  form: { ...initFormData },
  queryParams: {
    pageNum: 1,
    pageSize: 10,
    userName: '',
    phonenumber: '',
    status: '',
    deptId: '',
    roleId: ''
  },
  rules: {
    userName: [
      // 业务批9 Q5(2026-10-14): 字段 label 已是"登录账号"(f7bc84d1 改 label 漏改提示语), 提示语同步
      { required: true, message: '登录账号不能为空', trigger: 'blur' },
      {
        min: 2,
        max: 20,
        message: '登录账号长度必须介于 2 和 20 之间',
        trigger: 'blur'
      }
    ],
    nickName: [{ required: true, message: '用户昵称不能为空', trigger: 'blur' }],
    password: [
      { required: true, message: '用户密码不能为空', trigger: 'blur' },
      {
        min: 5,
        max: 20,
        message: '用户密码长度必须介于 5 和 20 之间',
        trigger: 'blur'
      },
      { pattern: /^[^<>"'|\\]+$/, message: '不能包含非法字符：< > " \' \\ |', trigger: 'blur' }
    ],
    email: [
      {
        type: 'email',
        message: '请输入正确的邮箱地址',
        trigger: ['blur', 'change']
      }
    ],
    phonenumber: [
      {
        pattern: /^1[3456789][0-9]\d{8}$/,
        message: '请输入正确的手机号码',
        trigger: 'blur'
      }
    ],
    roleIds: [{ required: true, message: '用户角色不能为空', trigger: 'blur' }]
  }
};
const data = reactive<PageData<UserForm, UserQuery>>(initData);

const { queryParams, form, rules } = toRefs<PageData<UserForm, UserQuery>>(data);

/** 已收起的生效条件数量：用户昵称 / 手机号码 / 创建时间（主条已有登录账号+状态） */
const moreFilterCount = computed(() =>
  countUserMoreFilters({
    nickName: queryParams.value.nickName,
    phonenumber: queryParams.value.phonenumber,
    dateRange: dateRange.value
  })
);

/** Q7 手机档：当前页可勾选 / 已选 / 全选判定，只认当前页仍存在的非受保护用户 */
const mobileSelectableCount = computed(() => selectableMobileUserIds(userList.value, isMobileSelectProtected).length);
const mobileSelectedCount = computed(() => countMobileSelection(userList.value, mobileSelectedIds.value, isMobileSelectProtected));
const mobileAllSelected = computed(() => isAllMobileSelectableSelected(userList.value, mobileSelectedIds.value, isMobileSelectProtected));

/** 通过条件过滤节点  */
const filterNode = (value: string, data: any) => {
  if (!value) return true;
  return data.label.indexOf(value) !== -1;
};
/** 根据名称筛选部门树 */
watchEffect(
  () => {
    deptTreeRef.value?.filter(deptName.value);
  },
  {
    flush: 'post' // watchEffect会在DOM挂载或者更新之前就会触发，此属性控制在DOM元素更新后运行
  }
);

/** 查询用户列表 */
const listError = ref(false);
/** Q7 手机档：退出选择模式并清空已选，切换分页 / 刷新后不残留旧 ids（同时清掉桌面勾选态，防取消确认后误删） */
const resetMobileSelect = () => {
  mobileSelectMode.value = false;
  mobileSelectedIds.value = [];
  ids.value = [];
  selectedRows.value = [];
  single.value = true;
  multiple.value = true;
};
/** 清空勾选：表格被空态/错误态卸载时 EP 不会发 selection-change，ids 会留着旧用户导致误删 */
const clearSelection = () => {
  ids.value = [];
  selectedRows.value = [];
  single.value = true;
  multiple.value = true;
  resetMobileSelect();
};
const getList = async () => {
  loading.value = true;
  listError.value = false;
  clearSelection();
  try {
    const res = await api.listUser(proxy?.addDateRange(queryParams.value, dateRange.value));
    userList.value = res.rows;
    total.value = res.total;
  } catch (e) {
    // 失败必须落到可见的「加载失败 + 重试」，且 loading 一定复位（2026-12-10 UI 批 1）
    console.warn('[system/user] 列表加载失败:', e);
    listError.value = true;
    userList.value = [];
    total.value = 0;
  } finally {
    loading.value = false;
  }
};

/** UI八条Q6: 部门树扁平映射(key 统一 String 归一, 防雪花ID string/number 混型 miss) */
const deptFlatMap = ref(new Map<string, { label: string; parentKey?: string }>());
const buildDeptFlatMap = (nodes: DeptTreeVO[], parentKey?: string) => {
  for (const n of nodes) {
    const key = String(n.id);
    deptFlatMap.value.set(key, { label: n.label, parentKey });
    if (n.children?.length) buildDeptFlatMap(n.children, key);
  }
};
/** 部门列文案: "父级 / 本级"(如 信息工程部门 / 26级); 树里找不到回退翻译末级名 */
const deptDisplay = (row: UserVO): string => {
  if (row.deptId == null) return row.deptName || '—';
  const self = deptFlatMap.value.get(String(row.deptId));
  if (!self) return row.deptName || '—';
  const parent = self.parentKey != null ? deptFlatMap.value.get(self.parentKey) : undefined;
  return parent ? `${parent.label} / ${self.label}` : self.label;
};

/** 查询部门下拉树结构 */
const getDeptTree = async () => {
  try {
    const res = await api.deptTreeSelect();
    deptOptions.value = res.data ?? [];
    buildDeptFlatMap(deptOptions.value);
    enabledDeptOptions.value = filterDisabledDept(deptOptions.value);
  } catch (e) {
    console.warn('[system/user] 部门树加载失败:', e);
    deptOptions.value = [];
    enabledDeptOptions.value = [];
  }
};

/**
 * 归属部门选择器数据: 停用部门(disabled 且非补齐祖先)整支剔除;
 * 数据权限补齐的祖先(ancestorOnly, 左侧树仅展示置灰)自身不可选, 但保留其可见子部门(提升层级)。
 * 构建新节点, 不改写左侧展示树共享的数据。
 */
const filterDisabledDept = (deptList: DeptTreeVO[]): DeptTreeVO[] => {
  const out: DeptTreeVO[] = [];
  for (const dept of deptList) {
    const children = dept.children?.length ? filterDisabledDept(dept.children) : [];
    if (dept.ancestorOnly) {
      out.push(...children);
    } else if (!dept.disabled) {
      out.push({ ...dept, children });
    }
  }
  return out;
};

/** 节点单击事件 */
const handleNodeClick = (data: DeptVO) => {
  queryParams.value.deptId = data.id;
  handleQuery();
};

/** 搜索按钮操作 */
const handleQuery = () => {
  queryParams.value.pageNum = 1;
  getList();
};
/** 重置按钮操作 */
const resetQuery = () => {
  dateRange.value = ['', ''];
  queryFormRef.value?.resetFields();
  // 弹层首次打开前收起项尚未挂载，resetFields 不一定覆盖到，显式清空保证重置完整
  queryParams.value.nickName = '';
  queryParams.value.phonenumber = '';
  queryParams.value.pageNum = 1;
  queryParams.value.deptId = undefined;
  deptTreeRef.value?.setCurrentKey(undefined);
  handleQuery();
};

/** 更多筛选弹层：查询复用主条 handleQuery 并收起弹层 */
const applyMoreFilters = () => {
  handleQuery();
  moreFilterPopoverRef.value?.hide?.();
};

/** 更多筛选弹层：重置清空全部条件并回到第一页 */
const resetMoreFilters = () => {
  resetQuery();
  moreFilterPopoverRef.value?.hide?.();
};

/** 删除按钮操作 */
const handleDelete = async (row?: UserVO) => {
  const userIds = row?.userId || ids.value;
  const targets = (row ? [row] : selectedRows.value).map((item) => ({
    id: item.userId,
    name: item.userName || item.nickName
  }));
  const confirmMessage = buildDeleteConfirmMessage('用户', targets);
  // Q7：批量删除（桌面勾选 / 手机选择模式）确认文案写清人数
  const confirmWithCount = !row && targets.length ? `${confirmMessage}（共 ${targets.length} 人）` : confirmMessage;
  const [err] = await to(proxy?.$modal.confirm(confirmWithCount) as any);
  if (!err) {
    await api.delUser(userIds);
    await getList();
    proxy?.$modal.msgSuccess('删除成功');
  }
};

/** Q7 手机档：进入选择模式（清空上次残留，工具栏切「取消 / 全选」） */
const enterMobileSelectMode = () => {
  mobileSelectedIds.value = [];
  mobileSelectMode.value = true;
};
/** Q7 手机档：退出选择模式，恢复原工具栏与卡片单条按钮 */
const exitMobileSelectMode = () => {
  resetMobileSelect();
};
/** Q7 手机档：单个勾选（受保护账号由纯函数拦截） */
const handleMobileRowCheck = (row: UserVO, checked: boolean) => {
  mobileSelectedIds.value = toggleMobileUserSelection(mobileSelectedIds.value, row, isMobileSelectProtected, checked);
};
/** Q7 手机档：全选 / 取消全选（只选当前页可勾选的非受保护用户） */
const toggleMobileSelectAll = () => {
  if (mobileAllSelected.value) {
    mobileSelectedIds.value = [];
    return;
  }
  mobileSelectedIds.value = selectableMobileUserIds(userList.value, isMobileSelectProtected);
};
/** Q7 手机档批量删除：写入 ids / selectedRows 后调用无参 handleDelete（沿用同一套确认与请求） */
const handleMobileBatchDelete = async () => {
  const payload = buildMobileBatchDeletePayload<UserVO>(userList.value, mobileSelectedIds.value, isMobileSelectProtected);
  if (!payload.rows.length) return;
  ids.value = payload.ids;
  selectedRows.value = payload.rows;
  single.value = payload.rows.length !== 1;
  multiple.value = payload.rows.length === 0;
  await handleDelete();
  // 取消确认时 handleDelete 不会刷新列表：立刻清掉临时写入的桌面勾选态，避免退出选择模式后残留 ids 误删
  ids.value = [];
  selectedRows.value = [];
  single.value = true;
  multiple.value = true;
};

/** 用户状态修改  */
const handleStatusChange = async (row: UserVO) => {
  const text = row.status === '0' ? '启用' : '停用';
  try {
    await proxy?.$modal.confirm('确认要"' + text + '""' + row.userName + '"用户吗?');
    await api.changeUserStatus(row.userId, row.status);
    proxy?.$modal.msgSuccess(text + '成功');
  } catch (err) {
    row.status = row.status === '0' ? '1' : '0';
  }
};

/** Q20-1：成员离场清理入口（保留只读 / 导出 / 清除） */
const openCleanupDialog = (row: UserVO) => {
  cleanupDialog.userId = row.userId ?? '';
  cleanupDialog.userName = row.nickName || row.userName || '';
  cleanupDialog.choice = 'retain';
  cleanupDialog.submitting = false;
  cleanupDialog.visible = true;
};

const resetCleanupDialog = () => {
  cleanupDialog.submitting = false;
};

const confirmCleanup = async () => {
  const userId = cleanupDialog.userId;
  if (userId === '' || userId === null || userId === undefined) return;
  const choice = cleanupDialog.choice;
  const actionText =
    choice === 'retain' ? '保留（只读）并停用账号' : choice === 'export' ? '导出该成员数据' : '按清理清单清除该成员个人内容（不可恢复）';
  try {
    await ElMessageBox.confirm(
      `确认对成员「${cleanupDialog.userName || userId}」执行「${actionText}」？操作会记入审计。${
        choice === 'clear' ? '清除后个人内容不可恢复，财务与审计记录匿名保留。' : ''
      }`,
      '二次确认',
      { confirmButtonText: '确认执行', cancelButtonText: '取消', type: choice === 'clear' ? 'warning' : 'info' }
    );
  } catch {
    return;
  }
  cleanupDialog.submitting = true;
  try {
    if (choice === 'retain') {
      await api.changeUserStatus(userId, '1');
      ElMessage.success('已保留数据并停用账号（只读），操作已记入审计');
    } else if (choice === 'export') {
      try {
        await ElMessageBox.prompt(
          `成员离场导出仅负责人或平台管理员可执行，且导出的是清理报告与保留口径摘要（不含私聊正文）。请输入「确认导出」继续。`,
          '负责人二次确认',
          {
            confirmButtonText: '确认导出',
            cancelButtonText: '取消',
            inputPlaceholder: '确认导出',
            inputValidator: (v: string) => v === '确认导出' || '请输入「确认导出」'
          }
        );
      } catch {
        cleanupDialog.submitting = false;
        return;
      }
      await exportAssistantMemberData(userId, true);
      // 下载结果由 download() 自带提示（失败会显示错误），这里不抢先报成功
    } else {
      await purgeAssistantMemberData(userId);
      ElMessage.success('已按清理清单清除成员个人内容，操作已记入审计');
    }
    cleanupDialog.visible = false;
    await getList();
  } catch {
    ElMessage.error('离场清理失败，请稍后再试');
  } finally {
    cleanupDialog.submitting = false;
  }
};
/** 跳转角色分配 */
const handleAuthRole = (row: UserVO) => {
  const userId = row.userId;
  router.push('/system/user-auth/role/' + userId);
};

/** 重置密码按钮操作 */
const handleResetPwd = async (row: UserVO) => {
  const [err, res] = await to(
    ElMessageBox.prompt('请输入"' + row.userName + '"的新密码', '提示', {
      confirmButtonText: '确定',
      cancelButtonText: '取消',
      closeOnClickModal: false,
      inputPattern: /^.{5,20}$/,
      inputErrorMessage: '用户密码长度必须介于 5 和 20 之间',
      inputValidator: (value) => {
        if (/<|>|"|'|\||\\/.test(value)) {
          return '不能包含非法字符：< > " \' \\ |';
        }
      }
    })
  );
  if (!err && res) {
    await api.resetUserPwd(row.userId, res.value);
    proxy?.$modal.msgSuccess('密码已重置，该账号已全部下线，新密码是：' + res.value);
  }
};

/** 选择条数  */
const handleSelectionChange = (selection: UserVO[]) => {
  ids.value = selection.map((item) => item.userId);
  selectedRows.value = selection;
  single.value = selection.length != 1;
  multiple.value = !selection.length;
};

/** 导入按钮操作 */
const handleImport = () => {
  upload.title = '用户导入';
  upload.open = true;
};
/** 导出按钮操作 */
const handleExport = () => {
  proxy?.download(
    'system/user/export',
    {
      ...queryParams.value
    },
    `user_${new Date().getTime()}.xlsx`
  );
};
/** 下载模板操作 */
const importTemplate = () => {
  proxy?.download('system/user/importTemplate', {}, `user_template_${new Date().getTime()}.xlsx`);
};

/**文件上传中处理 */
const handleFileUploadProgress = () => {
  upload.isUploading = true;
};
/** 文件上传成功处理 */
const handleFileSuccess = (response: any, file: UploadFile) => {
  upload.open = false;
  upload.isUploading = false;
  uploadRef.value?.handleRemove(file);
  ElMessageBox.alert("<div style='overflow: auto;overflow-x: hidden;max-height: 70vh;padding: 10px 20px 0;'>" + response.msg + '</div>', '导入结果', {
    dangerouslyUseHTMLString: true
  });
  getList();
};

/** 提交上传文件 */
function submitFileForm() {
  uploadRef.value?.submit();
}

/** 重置操作表单 */
const reset = () => {
  form.value = { ...initFormData };
  originalUserName.value = '';
  userFormRef.value?.resetFields();
};
/** 取消按钮 */
const cancel = () => {
  dialog.visible = false;
  reset();
};

/** 新增按钮操作 */
const handleAdd = async () => {
  reset();
  const { data } = await api.getUser();
  dialog.visible = true;
  dialog.title = '新增用户';
  postOptions.value = data.posts;
  roleOptions.value = data.roles;
  form.value.password = initPassword.value.toString();
  form.value.pwdChangeRequired = true;
};

/** 修改按钮操作 */
const handleUpdate = async (row?: UserForm) => {
  reset();
  const userId = row?.userId || ids.value[0];
  const { data } = await api.getUser(userId);
  dialog.visible = true;
  dialog.title = '修改用户';
  Object.assign(form.value, data.user);
  postOptions.value = data.posts;
  roleOptions.value = Array.from(new Map([...data.roles, ...data.user.roles].map((role) => [role.roleId, role])).values());
  form.value.postIds = data.postIds;
  form.value.roleIds = data.roleIds;
  form.value.password = '';
  originalUserName.value = data.user.userName ?? '';
};

/** 提交按钮 */
const submitForm = () => {
  userFormRef.value?.validate(async (valid: boolean) => {
    if (valid) {
      if (form.value.userId) {
        if (shouldConfirmLoginNameChange(form.value.userId, originalUserName.value, form.value.userName)) {
          const [confirmError] = await to(
            proxy?.$modal.confirm(buildLoginNameChangeConfirmMessage(originalUserName.value, form.value.userName)) as any
          );
          if (confirmError) return;
        }
        // 自己编辑自己的情况下 不允许编辑角色部门岗位
        if (form.value.userId == useUserStore().userId) {
          form.value.roleIds = null;
          form.value.deptId = null;
          form.value.postIds = null;
        }
        await api.updateUser(form.value);
      } else {
        await api.addUser(form.value);
      }
      proxy?.$modal.msgSuccess('操作成功');
      dialog.visible = false;
      await getList();
    }
  });
};

/**
 * 关闭用户弹窗
 */
const closeDialog = () => {
  dialog.visible = false;
  resetForm();
};

/**
 * 重置表单
 */
const resetForm = () => {
  userFormRef.value?.resetFields();
  userFormRef.value?.clearValidate();

  form.value.id = undefined;
  form.value.status = '1';
};
const loadDeployment = () => {
  return getDeployment().then(({ data }) => {
    ownerUserId.value = data?.ownerUserId ?? null;
    deployment.value = data ?? null;
  }).catch(() => {});
};

/** 邀请成员弹窗：打开即拉当前租户邀请记录，链接只在生成后展示一次 */
const openInviteDialog = () => {
  inviteDialog.pageNum = 1;
  inviteDialog.link = '';
  inviteDialog.linkExpireAt = '';
  inviteDialog.copyFailed = false;
  inviteDialog.visible = true;
  void loadInviteList();
};

const resetInviteDialog = () => {
  inviteDialog.link = '';
  inviteDialog.linkExpireAt = '';
  inviteDialog.copyFailed = false;
};

const loadInviteList = async () => {
  inviteDialog.loading = true;
  inviteDialog.listError = false;
  try {
    const res = await api.listUserInvites({ pageNum: inviteDialog.pageNum, pageSize: inviteDialog.pageSize });
    inviteDialog.records = res.rows ?? [];
    inviteDialog.total = res.total ?? 0;
  } catch (e) {
    console.warn('[system/user] 邀请记录加载失败:', e);
    inviteDialog.listError = true;
    inviteDialog.records = [];
    inviteDialog.total = 0;
  } finally {
    inviteDialog.loading = false;
  }
};

const handleCreateInvite = async () => {
  if (inviteDialog.creating) return;
  inviteDialog.creating = true;
  inviteDialog.copyFailed = false;
  try {
    const res = await api.createUserInvite();
    const data = res.data;
    inviteDialog.link = buildInviteLink(window.location.origin, data);
    inviteDialog.linkExpireAt = data?.expireAt ?? '';
    if (!inviteDialog.link) {
      ElMessage.error('邀请链接生成失败，请重试');
    } else {
      ElMessage.success('邀请链接已生成，请复制后发送给成员');
    }
    await loadInviteList();
  } catch {
    // 请求封装已提示后端错误
  } finally {
    inviteDialog.creating = false;
  }
};

const selectInviteLink = () => {
  inviteLinkInputRef.value?.select?.();
};

const copyInviteLink = async () => {
  const link = inviteDialog.link;
  if (!link) return;
  inviteDialog.copyFailed = false;
  try {
    if (!navigator.clipboard?.writeText) throw new Error('clipboard unavailable');
    await navigator.clipboard.writeText(link);
    ElMessage.success('邀请链接已复制');
  } catch {
    inviteDialog.copyFailed = true;
    ElMessage.warning('复制失败，请手动选中链接后复制');
    await nextTick();
    selectInviteLink();
  }
};

const handleRevokeInvite = async (row: UserInviteRecordVO) => {
  try {
    await ElMessageBox.confirm('撤销后该邀请链接立即失效，确认撤销吗？', '撤销邀请', {
      confirmButtonText: '撤销',
      cancelButtonText: '取消',
      type: 'warning'
    });
  } catch {
    return;
  }
  try {
    await api.revokeUserInvite(row.id);
    ElMessage.success('邀请已撤销');
    await loadInviteList();
  } catch {
    // 请求封装已提示后端错误
  }
};

/** 转交负责人：候选仅当前租户用户列表里的启用成员，排除本人与当前 owner */
const openTransferDialog = async () => {
  transferDialog.visible = true;
  transferDialog.targetUserId = '';
  transferDialog.confirmUserName = '';
  transferDialog.candidates = [];
  transferDialog.candidatesFallback = false;
  transferDialog.candidatesLoading = true;
  const ownerId = deployment.value?.ownerUserId ?? ownerUserId.value;
  const currentUserId = useUserStore().userId;
  try {
    const res = await api.listUser({ pageNum: 1, pageSize: 200, status: '0' });
    transferDialog.candidates = filterTransferCandidates(res.rows ?? [], ownerId, currentUserId);
  } catch (e) {
    console.warn('[system/user] 转交候选成员加载失败，回退当前页列表:', e);
    transferDialog.candidatesFallback = true;
    transferDialog.candidates = filterTransferCandidates(userList.value, ownerId, currentUserId);
  } finally {
    transferDialog.candidatesLoading = false;
  }
};

const resetTransferDialog = () => {
  transferDialog.targetUserId = '';
  transferDialog.confirmUserName = '';
};

const handleTransferOwner = async () => {
  const target = selectedTransferTarget.value;
  const version = deployment.value?.version;
  if (!target || version == null) {
    ElMessage.warning('请选择要转交的新负责人');
    return;
  }
  if (!isTransferConfirmed(transferDialog.confirmUserName, target.userName)) {
    ElMessage.warning(`请输入目标登录账号 ${target.userName} 以确认转交`);
    return;
  }
  transferDialog.submitting = true;
  try {
    await api.transferOwner({
      targetUserId: target.userId,
      expectedVersion: version,
      confirmUserName: transferDialog.confirmUserName.trim()
    });
    transferDialog.visible = false;
    useUserStore().clearSession();
    ElMessage.success('负责人已转交，请重新登录');
    await router.push('/login');
  } catch (e: any) {
    ElMessage.error(e?.message || '转交失败，请稍后再试');
    await Promise.all([loadDeployment(), getList()]);
  } finally {
    transferDialog.submitting = false;
  }
};

onMounted(() => {
  loadDeployment();
  getDeptTree(); // 初始化部门数据
  getList(); // 初始化列表数据
  proxy?.getConfigKey('sys.user.initPassword').then((response) => {
    initPassword.value = response.data;
  });
});

async function handleDeptChange(value: number | string) {
  const response = await optionselect(value);
  postOptions.value = response.data;
  form.value.postIds = [];
}
</script>

<style lang="scss" scoped>
/* 页头一行：标题/副标题与主操作同排，窄屏自动换行 */
.dcs-ops-page :deep(.dcs-ops-header) {
  margin-bottom: 12px;
}
.dcs-ops-page :deep(.dcs-ops-header__title-row) {
  flex-direction: row;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

/* 数据权限裁剪后补齐的祖先部门仅作层级展示(disabled): 置灰且不可点(点击行为由 el-tree disabled 拦截) */
/* 2026-11-01 Q3=乙：手机档部门树占满整屏，先让位给行卡片 */
@media (max-width: 992px) {
  .user-dept-col {
    display: none;
  }
}

.dept-tree-node.is-ancestor-only {
  color: var(--el-text-color-placeholder);
  cursor: not-allowed;
}

/* 状态用「文字 + 小圆点」，操作列文字按钮 + 更多 */
.user-status-cell,
.mobile-status {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  white-space: nowrap;
}
.status-text {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 13px;
  line-height: 1.4;
  color: var(--app-faint);
  white-space: nowrap;
}
.status-text--success {
  color: var(--app-success-text, var(--el-color-success));
}
.status-text--muted {
  color: var(--app-faint);
}
.status-dot {
  flex: 0 0 auto;
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: currentColor;
}
.user-row-actions {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-wrap: wrap;
  gap: 8px;
}
.user-row-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}
/* 业务批9 Q6: 角色列多标签排开(一人多角色时不撑爆行高) */
.role-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  justify-content: center;
}

/* Q7 手机档用户管理：角色标签 / 选择模式 / 底部批量删除（桌面 1440 保持原样） */
.user-mobile-only {
  display: none;
}
.user-mobile-list-wrap {
  min-width: 0;
}
.user-mobile-title {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--dcs-space-xs) var(--dcs-space-sm);
  min-width: 0;
}
.user-mobile-check {
  flex: 0 0 auto;
  height: 22px;
  margin-right: 0;
}
.user-mobile-name {
  flex: 0 1 auto;
  min-width: 0;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.mobile-role-tags {
  justify-content: flex-start;
}
.user-mobile-protected-tip {
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  white-space: nowrap;
}
.user-mobile-select-bar {
  display: none;
}

@media (max-width: 992px) {
  .user-mobile-only {
    display: block;
  }
  /* 选择模式下工具栏由「邀请成员 / 修改 / 删除 / 更多」切为「取消 / 全选」，右侧搜索 / 刷新 / 列设置保留 */
  .user-toolbar.is-mobile-selecting .user-toolbar-main {
    display: none;
  }
  .user-mobile-list-wrap :deep(.dcs-card-title) {
    overflow: visible;
    white-space: normal;
    text-overflow: clip;
  }
  .user-mobile-list-wrap.is-selecting {
    padding-bottom: calc(72px + env(safe-area-inset-bottom, 0px));
  }
  .user-mobile-select-bar {
    position: fixed;
    left: 0;
    right: 0;
    bottom: 0;
    z-index: 900;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: var(--dcs-space-md);
    /* 右侧给悬浮助手球留位，避免 390 下遮住「批量删除」 */
    padding: var(--dcs-space-md) calc(var(--dcs-space-lg) + 80px) calc(var(--dcs-space-md) + env(safe-area-inset-bottom, 0px)) var(--dcs-space-lg);
    border-top: 1px solid var(--dcs-border-color-lighter);
    background: var(--dcs-bg-card);
  }
  .user-mobile-select-count {
    color: var(--dcs-text-primary);
    font-size: var(--dcs-font-base);
    font-weight: 600;
    white-space: nowrap;
  }
}

/* 字典状态标签统一成药丸形（共用 DictTag 渲染的 el-tag 只调形状，不换组件） */
:deep(.el-tag) {
  height: 22px;
  padding: 0 10px;
  border-radius: var(--dcs-pill-radius);
  font-size: var(--dcs-font-xs);
  font-weight: 500;
}

:deep(.el-tag:not(.el-tag--plain)) {
  border-color: transparent;
}

.invite-dialog__notice {
  margin: 0 0 var(--dcs-space-md);
  color: var(--dcs-text-regular);
  font-size: var(--dcs-font-base);
  line-height: 1.6;
}
.invite-dialog__create {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--dcs-space-sm);
}
.invite-dialog__hint {
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
}
.invite-dialog__link {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--dcs-space-sm);
  margin-top: var(--dcs-space-md);
}
.invite-dialog__link :deep(.el-input) {
  flex: 1;
  min-width: 0;
}
.invite-dialog__copy-fallback {
  width: 100%;
  color: var(--dcs-color-warning);
  font-size: var(--dcs-font-xs);
}
.invite-dialog__expire {
  margin: var(--dcs-space-sm) 0 0;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
}
.invite-dialog__records {
  margin-top: var(--dcs-space-lg);
}
.invite-dialog__records-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: var(--dcs-space-sm);
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-lg);
  font-weight: 600;
}

.transfer-dialog__notice {
  margin-bottom: var(--dcs-space-lg);
  padding: var(--dcs-space-md);
  border-radius: var(--dcs-radius-md);
  background: var(--dcs-color-warning-light-9);
  color: var(--dcs-text-regular);
  font-size: var(--dcs-font-base);
  line-height: 1.6;
}
.transfer-dialog__notice-title {
  color: var(--dcs-text-primary);
  font-weight: 600;
}
.transfer-dialog__notice ul {
  margin: var(--dcs-space-sm) 0 0;
  padding-left: 18px;
}
.transfer-dialog__hint {
  width: 100%;
  margin-top: var(--dcs-space-xs);
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
}

.cleanup-dialog__notice {
  margin: 0 0 var(--dcs-space-md);
  color: var(--dcs-text-regular);
  font-size: var(--dcs-font-base);
  line-height: 1.6;
}
.cleanup-dialog__choices {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: var(--dcs-space-sm);
}
.cleanup-dialog__choices :deep(.el-radio) {
  height: auto;
  margin-right: 0;
  white-space: normal;
  line-height: 1.6;
}
.cleanup-dialog__tip {
  margin: var(--dcs-space-md) 0 0;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
}

/* 2026-12-26 Q6-1：筛选一条 + 更多筛选弹层（沿用 --app-* / --dcs-* 令牌） */
.more-filter-trigger-wrap {
  display: inline-flex;
  align-items: center;
  vertical-align: middle;
  margin: 0 12px 18px 0;
}
.more-filter-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 16px;
  height: 16px;
  margin-left: 4px;
  padding: 0 4px;
  border-radius: var(--dcs-pill-radius);
  background: var(--el-color-primary);
  color: var(--el-color-white);
  font-size: var(--dcs-font-xs);
  line-height: 1;
}
.more-filter-panel {
  display: flex;
  flex-direction: column;
  gap: var(--dcs-space-md);
}
.more-filter-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--dcs-space-md);
}
.more-filter-grid :deep(.el-form-item) {
  margin-bottom: 0;
  margin-right: 0;
  min-width: 0;
}
.more-filter-grid :deep(.el-select),
.more-filter-grid :deep(.el-input),
.more-filter-grid :deep(.el-date-editor) {
  width: 100%;
}
.more-filter-date {
  grid-column: 1 / -1;
}
.more-filter-actions {
  display: flex;
  justify-content: flex-end;
  gap: var(--dcs-space-sm);
}
@media (max-width: 640px) {
  .more-filter-grid {
    grid-template-columns: 1fr;
  }
}
@media (max-width: 576px) {
  .ops-filter-form :deep(.el-form-item) {
    display: flex;
    width: 100%;
    margin-right: 0;
  }
  .ops-filter-form :deep(.el-form-item__content) {
    flex: 1;
    min-width: 0;
  }
  .ops-filter-form :deep(.el-input),
  .ops-filter-form :deep(.el-select),
  .ops-filter-form :deep(.el-date-editor) {
    width: 100%;
  }
  .more-filter-trigger-wrap {
    width: 100%;
    margin-right: 0;
  }
}
</style>
