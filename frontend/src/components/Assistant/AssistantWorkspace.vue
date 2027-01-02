<template>
  <div
    class="dcs-as-session"
    :class="{ 'ws-in-agent': variant === 'agent', 'motion-reduced': motionReduced(prefs) }"
    :style="{ '--dcs-answer-size': prefs.answerSize === 'large' ? '15.5px' : '14px' }"
  >
    <!-- 左：会话列表（搜索/新会话/置顶/时间分组/归档折叠）；≤992 变历史会话抽屉 -->
    <div v-if="sideOpen" class="side-mask" @click="sideOpen = false"></div>
    <aside
      v-show="variant !== 'agent' || isMobile || !sideCollapsed"
      ref="sideEl"
      class="side"
      :class="{ 'mobile-open': sideOpen }"
      :style="sideStyle"
      aria-label="会话列表"
      :role="isMobile && sideOpen ? 'dialog' : undefined"
      :aria-modal="isMobile && sideOpen ? 'true' : undefined"
      :aria-hidden="isMobile && !sideOpen ? 'true' : undefined"
      :inert="(isMobile && !sideOpen) || undefined"
      @keydown="onSideFocusKeydown"
    >
      <!-- 批3.6：agent 壳左栏 = 新任务 + 导航 + 搜索；会话页走下面旧分支，一行不变。
           2026-12-15 左栏按 ZCode 极简重做：业务与后台管理入口回企业后台，左栏只留智能体自己的导航。 -->
      <template v-if="variant === 'agent'">
        <!-- Q7-1（ZCode 同构）：品牌在侧栏顶部 48px；header 收进右侧会话面板内 -->
        <div class="ag-brand">
          <!-- Q10-07：收起入口（桌面；手机档左栏已是抽屉，用侧栏里的关闭按钮） -->
          <button class="side-collapse" type="button" title="收起侧栏" aria-label="收起侧栏" aria-expanded="true" @click="collapseSide">
            <IconSpan name="panel-left" :size="16" />
          </button>
          <BrandMark :size="22" />
          <span class="ag-brand-tx">智能体工作台</span>
        </div>
        <div class="ag-side-hd">
          <button class="ag-new" :class="{ on: !subView }" type="button" @click="onNewSession()"><IconSpan name="message-circle-plus" :size="16" /> 新任务</button>
          <button class="side-close" type="button" aria-label="关闭会话列表" @click="sideOpen = false"><IconSpan name="x" /></button>
        </div>
        <!-- Q7（ZCode 同序）：新任务 → 搜索 → 专家 / 自动化 / 能力中心 / 扩展市场 -->
        <button class="ag-search" type="button" :title="`搜索会话或命令（${paletteKeyLabel}）`" @click="openPalette">
          <IconSpan name="search" :size="16" />
          <span class="ag-search-tx">搜索</span>
          <span class="ag-search-key">{{ paletteKeyLabel }}</span>
        </button>
        <AgentSideNav @navigate="sideOpen = false" />
        <!-- Q6-1：任务列表头（14px/500 + 搜索/筛选图标）；任务计数并入这里，不再叠第二个「任务」折叠条 -->
        <div class="ag-list-hd">
          <span class="ag-list-title">任务列表</span>
          <span class="ag-list-count">{{ agentTaskCount }}</span>
          <span class="sp" />
          <button
            type="button"
            class="ag-list-ic"
            :class="{ on: taskSearchOpen }"
            title="搜索任务"
            aria-label="搜索任务"
            :aria-expanded="taskSearchOpen"
            @click="toggleTaskSearch"
          >
            <IconSpan name="search" :size="14" />
          </button>
          <div ref="filterWrapEl" class="ag-filter-wrap">
            <button
              type="button"
              class="ag-list-ic"
              :class="{ on: taskFilterOpen || taskFilter !== 'recent' }"
              title="筛选视图"
              aria-label="筛选视图"
              aria-haspopup="menu"
              :aria-expanded="taskFilterOpen"
              @click.stop="taskFilterOpen = !taskFilterOpen"
            >
              <IconSpan name="filter" :size="14" />
            </button>
            <div v-if="taskFilterOpen" class="ag-filter-menu" role="menu" aria-label="任务视图" @click.stop>
              <button
                v-for="v in TASK_VIEWS"
                :key="v.key"
                type="button"
                class="ag-filter-it"
                :class="{ on: taskFilter === v.key }"
                role="menuitemradio"
                :aria-checked="taskFilter === v.key"
                @click="pickTaskView(v.key)"
              >
                <span>{{ v.label }}</span>
                <IconSpan v-if="taskFilter === v.key" name="check" :size="12" />
              </button>
              <div class="ag-filter-sep" role="separator" />
              <span class="ag-filter-hd">排序</span>
              <button
                v-for="s in CONVERSATION_SORT_OPTIONS"
                :key="s.key"
                type="button"
                class="ag-filter-it"
                :class="{ on: convSort === s.key }"
                role="menuitemradio"
                :aria-checked="convSort === s.key"
                @click="pickSort(s.key)"
              >
                <span>{{ s.label }}</span>
                <IconSpan v-if="convSort === s.key" name="check" :size="12" />
              </button>
            </div>
          </div>
        </div>
        <div v-if="taskSearchOpen" class="ag-search-row">
          <el-input
            v-model="kw"
            class="ag-side-search"
            placeholder="在已加载的任务中查找"
            aria-label="在已加载的任务中查找"
            clearable
            :prefix-icon="SearchIcon"
          />
        </div>
      </template>

      <template v-else>
        <div class="side-hd">
          <span class="side-t">我的助手会话</span>
          <div class="side-ops">
            <el-button link type="primary" :loading="loading" title="刷新" @click="loadConversations()"><IconSpan name="refresh" /></el-button>
            <el-button link type="primary" title="新会话" @click="onNewSession()"><IconSpan name="plus" /> 新会话</el-button>
          </div>
          <button class="side-close" type="button" aria-label="关闭会话列表" @click="sideOpen = false"><IconSpan name="x" /></button>
        </div>
        <el-input v-model="kw" class="side-search" placeholder="搜索会话标题" clearable :prefix-icon="SearchIcon" />
      </template>

      <div class="side-body">
        <!-- Q6：归档区入口——归档管理页（/agent/archive），搜索 / 按项目筛选 / 批量恢复或删除 */
        <div v-if="variant === 'agent' && taskFilter === 'archived'" class="ag-archive-entry">
          <button type="button" class="ag-archive-link" @click="openArchivePage">
            <IconSpan name="folder" :size="14" />
            <span>归档管理</span>
            <IconSpan class="ag-archive-go" name="arrow-right" :size="12" />
          </button>
        </div>
        <!-- 项目工作区 F3：左栏项目树（项目分组标题 → 项目行 → 展开任务 → 草稿行 → 已归档项目折叠区）；
             只在 agent 壳「最近更新」视图出现，筛选视图（已置顶 / 进行中 / 已归档）沿用原平铺列表 -->
        <folder-project-tree
          v-if="variant === 'agent' && taskFilter === 'recent'"
          ref="folderTreeRef"
          :search="kw"
          :active-thread-id="state.threadId || ''"
          :now="nowTick"
          :conversation-rows="conversations"
          :info-avoid="composerRect"
          @open-task="onOpenFolderTask"
          @view-task-files="onViewTaskFiles"
          @archive-task="onArchiveFolderTask"
          @rename-task="onRenameFolderTask"
          @new-task="onNewTaskInFolder"
          @view-files="onProjectViewFiles"
          @upload-folder="openFolderUpload"
          @change-icon="openProjectIconPicker"
          @rename="onRenameFolder"
          @set-pin="onSetFolderPinned"
          @set-archived="onSetFolderArchived"
          @focus-draft="focusComposer"
        />
        <!-- 工作台空态（ZCode 口径）：一枚线性图标 + 一句说明，不用 Element 默认 3D 纸盒；
             会话页（variant=session）仍走原 el-empty，双宿主互不影响 -->
        <div
          v-if="variant === 'agent' && !loading && emptyList"
          class="ag-side-empty"
        >
          <IconSpan name="message" :size="18" />
          <p>{{ kw.trim() ? `没有匹配「${kw.trim()}」的会话` : taskFilter === 'archived' ? '还没有已归档的任务' : taskFilter === 'pinned' ? '还没有置顶任务' : taskFilter === 'unread' ? '没有未读任务' : taskFilter === 'running' ? '当前没有进行中的任务' : '还没有会话——点上面「新任务」开始' }}</p>
        </div>
        <el-empty
          v-else-if="!loading && emptyList"
          :description="kw.trim() ? `没有匹配「${kw.trim()}」的会话` : '还没有会话——点「新会话」开始'"
          :image-size="64"
        />
        <!-- R4 二改(2026-10-10)：分组头带计数徽标（置顶组配 pin 图标）；2026-12-15 对齐 ZCode 时间线：
             置顶 / 今天 / 昨天 / 更早全部直接列出，不再把「更早」藏进折叠条（真实库里旧会话会被整批藏掉） -->
        <template v-for="g in displayGroups" :key="g.key">
          <div :class="{ 'grp-block': variant === 'agent' && g.key }">
            <div v-if="g.key" class="grp">
              <template v-if="variant === 'agent'">
                <!-- 对齐 ZCode 时间线日期标题：纯文字 h3（无胶囊/边框/阴影/箭头/计数） -->
                <span class="grp-name">{{ g.key }}</span>
              </template>
              <template v-else>
                <IconSpan v-if="g.key === '已置顶'" name="map-pin" :size="12" />
                <span>{{ g.key }}</span>
              </template>
            </div>
            <div :class="{ 'grp-items': variant === 'agent' && g.key }">
              <div
                v-for="c in g.items"
                :key="c.id"
                class="conv-item"
                :class="{ on: c.id === selectedId, 'has-ops': renamingId !== c.id && c.id !== 'tmp' }"
                :aria-current="c.id === selectedId ? 'true' : undefined"
                :tabindex="0"
                @keydown.enter.prevent="openFromList(c)"
                @keydown.space.prevent="openFromList(c)"
                @click="onConvItemClick(c)"
                @contextmenu.prevent="openConvMenu($event, c)"
                @pointerdown="onConvPointerDown($event, c)"
                @pointerup="cancelConvLongPress"
                @pointercancel="cancelConvLongPress"
                @pointerleave="cancelConvLongPress"
              >
                <!-- Q9-A：左侧 16px 槽只放「置顶 / 运行 / 出错」；图标接线板 Q1补-1：筛选视图平铺的文件夹任务行首保留文件夹图标 -->
                <span v-if="c.folderTask === '1'" class="s-folder" aria-hidden="true"><IconSpan name="folder" :size="16" /></span>
                <span v-else-if="pins.includes(String(c.id))" class="s-pin" title="已置顶"><IconSpan name="map-pin" :size="14" /></span>
                <span v-else-if="rowStatus(c) === 'error'" class="sdot sdot-err" title="最近一轮出错，可点重试" />
                <span v-else-if="rowStatus(c) === 'answering'" class="sspin" title="正在回答…"><IconSpan name="loader-circle" :size="14" /></span>
                <span v-else class="sslot" aria-hidden="true" />
                <div class="c-main">
                  <div class="c-title" :title="displayTitle(c)" @dblclick.stop="startRename(c)">
                    <template v-if="renamingId === c.id">
                      <input
                        ref="renameRef"
                        v-model="renameVal"
                        class="c-rename"
                        maxlength="60"
                        @keydown.enter.stop.prevent="saveRename(c)"
                        @keydown.esc.stop.prevent="renamingId = ''"
                        @blur="saveRename(c)"
                      />
                    </template>
                    <template v-else>{{ displayTitle(c) }}</template>
                  </div>
                </div>
                <span v-if="rowIsUnread(c) && String(c.id) !== String(selectedId)" class="c-unread" role="img" aria-label="未读" title="未读" />
                <span class="c-time">{{ dayTime(c.lastMessageTime) }}</span>
                <span v-if="renamingId !== c.id && c.id !== 'tmp'" class="c-ops">
                  <button title="重命名" aria-label="重命名" @click.stop="startRename(c)"><IconSpan name="pencil" :size="14" /></button>
                  <button
                    :title="pins.includes(String(c.id)) ? '取消置顶' : '置顶'"
                    :aria-label="pins.includes(String(c.id)) ? '取消置顶' : '置顶'"
                    @click.stop="togglePin(c)"
                  >
                    <IconSpan name="map-pin" :size="14" />
                  </button>
                  <button title="归档" aria-label="归档" @click.stop="archiveConv(c)"><IconSpan name="database" :size="14" /></button>
                </span>
              </div>
            </div>
          </div>
        </template>

        <!-- 已归档：工作台走「已归档」筛选视图；会话页保留折叠条 -->
        <div
          v-if="variant !== 'agent' && archived.length > 0"
          class="arch-fold"
          role="button"
          :tabindex="0"
          :aria-expanded="archOpen ? 'true' : 'false'"
          @click="archOpen = !archOpen"
          @keydown.enter.prevent="archOpen = !archOpen"
          @keydown.space.prevent="archOpen = !archOpen"
        >
          <IconSpan name="database" /> 已归档 ({{ archived.length }})
          <IconSpan :name="archOpen ? 'chevron-up' : 'chevron-down'" :size="12" />
        </div>
        <template v-if="displayArchived.length > 0">
          <div
            v-for="c in displayArchived"
            :key="c.id"
            class="conv-item archived has-ops"
            :class="{ on: c.id === selectedId }"
            :aria-current="c.id === selectedId ? 'true' : undefined"
            :tabindex="0"
            @keydown.enter.prevent="openFromList(c)"
            @keydown.space.prevent="openFromList(c)"
            @click="openFromList(c)"
          >
            <span v-if="c.folderTask === '1'" class="s-folder" aria-hidden="true"><IconSpan name="folder" :size="16" /></span>
            <div class="c-main">
              <div class="c-title" :title="displayTitle(c)">{{ displayTitle(c) }}</div>
            </div>
            <span class="c-time">{{ dayTime(c.lastMessageTime) }}</span>
            <span class="c-ops">
              <button title="恢复会话" @click.stop="restoreConv(c)">↩</button>
            </span>
          </div>
        </template>

        <!-- AU-19：超 50 条的旧会话靠这里继续翻页（后端单页 clamp 100） -->
        <div
          v-if="realCount < convTotal"
          class="load-more"
          :class="{ loading: loadingMore }"
          role="button"
          :tabindex="loadingMore ? -1 : 0"
          @click="loadMoreConversations"
          @keydown.enter="loadMoreConversations"
        >
          {{ loadingMore ? '加载中…' : `加载更多（已显示 ${realCount}/${convTotal}）` }}
        </div>

      </div>

      <!-- 批3.6：agent 壳左栏底部=当前用户（首字圆标 + 昵称 + 身份）；会话页不加这一块 -->
      <div v-if="variant === 'agent'" ref="userMenuEl" class="ag-user">
        <!-- Q10-08：左下个人菜单（主题 / 语言 / 用量与成本 / 设置 / 退出登录） -->
        <button
          ref="userMenuBtnEl"
          class="ag-user-btn"
          type="button"
          title="个人菜单"
          aria-label="个人菜单"
          aria-haspopup="menu"
          :aria-expanded="userMenuOpen"
          @click.stop="toggleUserMenu"
        >
          <span class="ag-uav" aria-hidden="true">{{ userInitial }}</span>
          <span class="ag-umeta">
            <b>{{ userStore.nickname || userStore.name || '当前用户' }}</b>
          </span>
        </button>
        <button class="ag-uset" type="button" title="设置" aria-label="设置" @click="openSettings">
          <IconSpan name="settings" :size="16" />
        </button>
        <div v-if="userMenuOpen" class="ag-user-menu" role="menu" aria-label="个人菜单" @click.stop>
          <button
            type="button"
            class="ag-um-row"
            role="menuitem"
            aria-haspopup="menu"
            :aria-expanded="userMenuSub === 'theme'"
            @click="toggleUserMenuSub('theme')"
          >
            <span>主题</span>
            <span class="ag-um-val">{{ currentThemeLabel }}</span>
          </button>
          <div v-if="userMenuSub === 'theme'" class="ag-um-sub" role="group" aria-label="主题">
            <button
              v-for="t in WORKBENCH_THEME_OPTIONS"
              :key="t.value"
              type="button"
              class="ag-um-opt"
              :class="{ on: settingsStore.workbenchTheme === t.value }"
              role="menuitemradio"
              :aria-checked="settingsStore.workbenchTheme === t.value"
              @click="pickWorkbenchTheme(t.value)"
            >
              <span>{{ t.label }}</span>
              <IconSpan v-if="settingsStore.workbenchTheme === t.value" name="check" :size="12" />
            </button>
          </div>
          <button
            type="button"
            class="ag-um-row"
            role="menuitem"
            aria-haspopup="menu"
            :aria-expanded="userMenuSub === 'lang'"
            @click="toggleUserMenuSub('lang')"
          >
            <span>语言</span>
            <span class="ag-um-val">{{ appStore.language === 'en_US' ? 'English' : '简体中文' }}</span>
          </button>
          <div v-if="userMenuSub === 'lang'" class="ag-um-sub" role="group" aria-label="语言">
            <button
              type="button"
              class="ag-um-opt"
              :class="{ on: appStore.language === 'zh_CN' }"
              role="menuitemradio"
              :aria-checked="appStore.language === 'zh_CN'"
              @click="pickLanguage('zh_CN')"
            >
              <span>简体中文</span>
              <IconSpan v-if="appStore.language === 'zh_CN'" name="check" :size="12" />
            </button>
            <button
              type="button"
              class="ag-um-opt"
              :class="{ on: appStore.language === 'en_US' }"
              role="menuitemradio"
              :aria-checked="appStore.language === 'en_US'"
              @click="pickLanguage('en_US')"
            >
              <span>English</span>
              <IconSpan v-if="appStore.language === 'en_US'" name="check" :size="12" />
            </button>
          </div>
          <div class="ag-um-sep" role="separator"></div>
          <button type="button" class="ag-um-row" role="menuitem" @click="openUsageFromMenu">用量与成本</button>
          <button type="button" class="ag-um-row" role="menuitem" @click="openSettingsFromMenu">设置</button>
          <div class="ag-um-sep" role="separator"></div>
          <button type="button" class="ag-um-row ag-um-danger" role="menuitem" @click="logoutFromMenu">退出登录</button>
        </div>
      </div>
      <!-- Q10-07：桌面左栏收起后左上角保留展开 + 新任务入口（不把恢复入口一起藏掉） -->
      <div
        v-if="!isMobile && !sideCollapsed"
        class="side-resizer"
        role="separator"
        aria-orientation="vertical"
        aria-label="调整侧栏宽度"
        :aria-valuemin="SIDE_MIN_WIDTH"
        :aria-valuemax="SIDE_MAX_WIDTH"
        :aria-valuenow="sideWidth"
        :tabindex="0"
        @pointerdown="startSideResize"
        @keydown="onSideResizeKey"
      />
    </aside>
    <div v-if="variant === 'agent' && !isMobile && sideCollapsed" class="side-reopen" role="group" aria-label="侧栏已收起">
      <button type="button" class="side-reopen-btn" title="展开侧栏" aria-label="展开侧栏" :aria-expanded="false" @click="expandSide">
        <IconSpan name="panel-left" :size="16" />
      </button>
      <button type="button" class="side-reopen-btn" title="新任务" aria-label="新任务" @click="onNewSession()">
        <IconSpan name="message-circle-plus" :size="16" />
      </button>
    </div>

    <!-- 右：对话区（单例 store 接管——与抽屉/全屏同一状态机，可继续对话） -->
    <!-- Q8/Q9/三反馈②：廊位由 StatPanel 解算写 --sp-strip 变量（面板贴内容列右缘），
         本层只消费变量——消息列与输入框同让同回，浮层面板不吃 padding -->
    <!-- 批 A Q3：自动化视图 = 主区就地换（不跳转）——会话状态单例不动，回来接着聊。
         平台转向 Q12：业务模块 / 部署形态 / 能力中心也是同一块主区（/agent/<子路由> 都走这里） -->
    <section v-if="subView" class="main auto-host" :aria-label="subViewLabel" :inert="(isMobile && sideOpen) || undefined">
      <div v-if="variant === 'agent'" class="main-hd ag-main-hd is-sub">
        <button class="side-toggle" type="button" @click="sideOpen = true"><IconSpan name="history" :size="16" /> 历史会话</button>
        <img class="main-hd-ico" :src="folderIconUrl()" alt="" aria-hidden="true" />
        <span class="main-hd-title">{{ subViewLabel }}</span>
        <span class="sp" />
        <button v-if="props.canEnterBackend" class="hd-back" type="button" title="进入企业后台" aria-label="进入企业后台" @click="emit('enterBackend')">
          <IconSpan name="arrow-up-right" :size="16" /><span class="hd-back-tx">进入企业后台</span><span class="hd-back-m">企业后台</span>
        </button>
      </div>
      <!-- Q10-04：子页期间聊天区 v-show 保活（不再整块卸载），有会话/运行中时给一条返回当前对话的入口 -->
      <div v-if="subViewHasChat" class="sub-return-bar" role="status">
        <span class="srb-tx">
          <IconSpan :name="state.sending ? 'loader-circle' : 'message-circle'" :size="14" />
          {{ state.sending ? '当前会话运行中' : '当前会话已保留' }}
        </span>
        <button type="button" class="srb-go" @click="backToChat">返回当前对话</button>
      </div>
      <router-view />
      <!-- 已关闭模块的内联空态（接口回 MODULE_DISABLED 时淡入）：铺满主区，不遮顶栏与左栏 -->
      <ModuleDisabledHost variant="agent" />
    </section>
    <section v-show="!subView" ref="mainRef" class="main" :style="fpVars" :inert="(isMobile && sideOpen) || undefined" :class="{ 'ag-empty': agEmpty, 'ag-has-turns': variant === 'agent' && state.turns.length > 0, 'has-fp': filePanel.state.open && fpWide, 'fp-resizing': filePanel.state.resizing }">
      <!-- Q7-1（ZCode 同构）：工作台 header 在会话面板内：文件夹图标 + 标题 + ⋯ 更多菜单 + 右侧动作；
           draft/空态保留 48px 行放右侧动作，不渲染标题、无下边框 -->
      <div v-if="variant === 'agent'" class="main-hd ag-main-hd" :class="{ 'is-draft': agEmpty }">
        <button class="side-toggle" type="button" @click="sideOpen = true"><IconSpan name="history" :size="16" /> 历史会话</button>
        <template v-if="!agEmpty">
          <img class="main-hd-ico" :src="folderIconUrl()" alt="" aria-hidden="true" />
          <span v-if="teamHeader" class="main-hd-team">
            <b class="main-hd-team-name" :title="teamHeader.name">{{ teamHeader.name }}</b>
            <span class="main-hd-team-sub" :title="teamHeader.sub">{{ teamHeader.sub }}</span>
          </span>
          <span v-else class="main-hd-title">{{ selected ? displayTitle(selected) : '新会话' }}</span>
          <span v-if="!teamHeader && headerExpertLabel" class="main-hd-expert" :title="selectedExpert.name">
            <IconSpan name="sparkles" :size="12" /><span class="main-hd-expert-tx">{{ selectedExpert.name }}</span>
          </span>
          <div class="main-more-wrap">
            <button
              ref="moreBtnEl"
              class="main-hd-more"
              type="button"
              title="更多"
              aria-label="更多任务操作"
              aria-haspopup="menu"
              :aria-expanded="moreOpen"
              @click.stop="moreOpen = !moreOpen"
            >
              <IconSpan name="ellipsis" :size="16" />
            </button>
            <div v-if="moreOpen" ref="moreMenuEl" class="main-more-menu" role="menu" @click.stop>
              <button v-if="selected" type="button" role="menuitem" @click="moreRename">重命名</button>
              <button v-if="selected" type="button" role="menuitem" @click="morePin">{{ pins.includes(String(selected.id)) ? '取消置顶' : '置顶' }}</button>
              <button v-if="selected" type="button" role="menuitem" @click="moreArchive">归档</button>
              <button v-if="selected" type="button" role="menuitem" @click="moreDelete">删除</button>
              <button type="button" role="menuitem" @click="moreNew">新任务</button>
              <button type="button" role="menuitem" data-action="my-actions" @click="openMyActions">我的动作</button>
            </div>
          </div>
        </template>
        <span class="sp" />
        <span v-if="teamHeader" class="ag-team-tag">专家团</span>
        <el-tag v-if="selected?.status === 'ARCHIVED' && !agEmpty" size="small" type="warning">已归档（只读回放，发消息前先恢复）</el-tag>
        <!-- Q8 会话分享（板 2026-12-27 Q8 ★ 方案 1，照 ZCode）：有真实会话且有回合才出入口；点开浮层
             （分享标题 / 内容 / 权限 / 有效期 / 敏感信息确认 → 链接），挑回合时浮层左侧出勾选面板 -->
        <div v-if="shareEnabled" ref="shareWrapEl" class="share-wrap" @click.stop>
          <button
            class="main-hd-more share-btn"
            type="button"
            title="分享对话"
            aria-label="分享对话"
            aria-haspopup="dialog"
            :aria-expanded="shareOpen"
            @click="shareOpen = !shareOpen"
          >
            <IconSpan name="share" :size="16" />
          </button>
          <share-popover
            v-if="shareOpen"
            :conversation-id="shareConvId"
            :conversation-title="shareTitle"
            :turns="state.turns"
            @close="closeShare"
            @locate="onShareLocate"
          />
        </div>
        <button v-if="props.canEnterBackend" class="hd-back" type="button" title="进入企业后台" aria-label="进入企业后台" @click="emit('enterBackend')">
          <IconSpan name="arrow-up-right" :size="16" /><span class="hd-back-tx">进入企业后台</span><span class="hd-back-m">企业后台</span>
        </button>
        <!-- 右栏开关照 ZCode WorkspaceSidePaneToggleButton（预览页重做，2026-12-07）：
             开=PanelRightClose / 关=PanelRightOpen；开时带选中底，aria-pressed 跟着翻 -->
        <button
          v-if="state.threadId"
          type="button"
          class="fp-toggle"
          :class="{ on: filePanel.state.open }"
          :aria-pressed="filePanel.state.open ? 'true' : 'false'"
          :aria-label="filePanel.state.open ? '收起右侧面板' : '展开右侧面板'"
          :title="filePanel.state.open ? '收起右侧面板' : '展开右侧面板'"
          @click="onToggleFiles"
        >
          <IconSpan :name="filePanel.state.open ? 'panel-right-close' : 'panel-right-open'" :size="16" />
        </button>
      </div>
      <!-- 批3.5·题1/题5：agent 壳进门内容（hero + 能做什么）——空态渲染在会话区顶部，会话开始即让位。
           条件与 agEmpty 同一份（原来内联写了一遍，两处改一处忘一处就会「标题在、技能条不在」） -->
      <slot v-if="agEmpty" name="intro" />
      <div v-if="variant !== 'agent'" class="main-hd">
        <button class="side-toggle" type="button" @click="sideOpen = true"><IconSpan name="history" /> 历史会话</button>
        <span v-if="teamHeader" class="main-hd-team">
          <b class="main-hd-team-name" :title="teamHeader.name">{{ teamHeader.name }}</b>
          <span class="main-hd-team-sub" :title="teamHeader.sub">{{ teamHeader.sub }}</span>
        </span>
        <span v-else class="main-hd-title">{{ selected ? displayTitle(selected) : '新会话' }}</span>
        <span v-if="teamHeader" class="ag-team-tag">专家团</span>
        <!-- 右栏开关照 ZCode WorkspaceSidePaneToggleButton（预览页重做，2026-12-07）：
             开=PanelRightClose / 关=PanelRightOpen；开时带选中底，aria-pressed 跟着翻 -->
        <button
          v-if="state.threadId"
          type="button"
          class="fp-toggle"
          :class="{ on: filePanel.state.open }"
          :aria-pressed="filePanel.state.open ? 'true' : 'false'"
          :aria-label="filePanel.state.open ? '收起右侧面板' : '展开右侧面板'"
          :title="filePanel.state.open ? '收起右侧面板' : '展开右侧面板'"
          @click="onToggleFiles"
        >
          <IconSpan :name="filePanel.state.open ? 'panel-right-close' : 'panel-right-open'" :size="16" />
        </button>
        <el-tag v-if="selected?.status === 'ARCHIVED'" size="small" type="warning">已归档（只读回放，发消息前先恢复）</el-tag>
      </div>

      <!-- Q6-B（拍板 2026-10-10）：补 :full 统一口径（900 居中 24padding，与全屏一致；此前满宽 14padding 两套口径） -->
      <msg-flow
        ref="msgFlowRef"
        :state="state"
        :cur="cur"
        :follow="follow"
        full
        :hide-welcome="agEmpty || variant === 'agent'"
        @scroll-lock="onScrollLock"
        @resolve-hitl="resolveHitl"
        @pick="(p) => onSend(p, '')"
        @resend="onResend"
        @resend-run="(q) => onSend(q, '')"
        @resume="onResume"
        @recover-interrupt="recoverInterrupt"
        @fill="onFillDraft"
        @new-session="onNewSession($event)"
        @tour="startTour"
        :has-earlier="hasEarlier"
        :earlier-busy="earlierBusy"
        @load-earlier="loadEarlier"
        @open-help="help.show()"
        @branch="onBranch"
        @ask="(t) => onSend(t, '')"
        @pgoto="onPageGoto"
        @mdnav="(u) => router.push(u)"
        @draft-set="onDraftSet"
        @elicit-done="removeElicitationCard"
        :active-plan-id="planCardActionable ? (activePlan?.planId ?? '') : ''"
        :hide-last-error="!!dockSource"
        :subagent-mode="variant === 'agent'"
        :edit-enabled="editEnabled"
        :can-use-default-model="composerModelState.canUseDefault"
        :current-is-default="composerModelState.currentIsDefault"
        @open-model-picker="onOpenModelPickerFromCard"
        @retry-with-default="onRetryWithDefault"
        @edit-begin="onEditBegin"
        @open-subagent="onOpenSubagent"
        @plan-confirm="onPlanConfirm"
        @plan-adjust="onPlanAdjust"
        @plan-cancel="onPlanCancel"
        @plan-collapse="collapsePlanCard"
      />

      <!-- ZCode 参考模仿 Q2-1：会话状态胶囊行（待办 / 待你确认 / 正在处理；目标模式暂未做，不显示目标）。
           放在消息流与停靠区之间，HITL/反问出现时输入框收起、这一行仍保留待确认提示。 -->
      <div v-if="capsuleItems.length" class="ws-caps">
        <status-capsule-row
          ref="capsuleRef"
          :items="capsuleItems"
          @open-subagent="onOpenSubagent"
          @stop-subagent="onStopSubagent"
          @open-directory="openSubagentDirectory"
          @open-file-diff="onOpenFileDiff"
        />
      </div>

      <!-- Q7-B：错误/限流横幅停在输入框上方（中性表面 + 0.5px 边框；等待态才用琥珀色信息图标；
           不盖住 HITL/反问卡——它们按正常文档流排在横幅之后） -->
      <div v-if="dockError" class="ws-dock-banner" :class="{ rate: dockError.isRate }" role="alert">
        <span class="wb-ic"><IconSpan :name="dockError.isRate ? 'info' : 'circle-x'" :size="16" /></span>
        <span class="wb-txt">{{ dockError.text }}</span>
        <span v-if="dockError.isRate && dockRetryLeft > 0" class="wb-wait">{{ dockRetryLeft }} 秒后可重试</span>
        <button
          v-for="a in dockError.actions"
          :key="a.key"
          type="button"
          class="wb-retry"
          :disabled="(a.key === 'retry' && dockRetryLeft > 0) || state.sending"
          @click="runDockAction(a.key)"
        >
          {{ a.label }}
        </button>
        <button type="button" class="wb-x" aria-label="关闭提示" @click="dismissDockError"><IconSpan name="x" :size="14" /></button>
      </div>

      <!-- 计划待确认（题四甲）：主体是消息流里的表单卡；确认期间输入框收起。
           用户「忽略」或输入框里有草稿时，才露出细条 + 输入框（草稿不能丢） -->
      <plan-tip v-if="planTipShown && activePlan" :plan="activePlan" full @open="expandPlanCard" />

      <!-- 题10 乙：反问卡贴输入框上方（不随消息流滚走；一次一题、可空答） -->
      <!-- 三审 P2：key 绑卡 id——同一会话可能连出两张卡，复用实例会带上一张的倒计时/选项 -->
      <ask-user-card v-if="askCard" :key="askCard.id" :card="askCard" :thread-id="state.threadId" :auto-continue="prefs.askAutoContinue" @done="onAskUserDone" />

      <!-- HITL 待确认停靠区——占输入框位置，输入框由 blocked 收起（草稿保留） -->
      <hitl-dock :ask="pendingAsk" :thread-id="state.threadId" full @resolve="resolveHitl" @revise="onDockRevise" />

      <!-- 专家团（第三期，2026-12-24 W4）：派工计划卡 / 成员运行卡 + 用量卡，停在输入框上方 -->
      <div v-if="teamPlanCard || teamRunCard" class="ws-team-dock">
        <div class="ws-team-inner">
          <team-plan-card
            v-if="teamPlanCard"
            :key="teamPlanCard.teamRunId"
            :team-run-id="teamPlanCard.teamRunId"
            :team-id="teamPlanCard.teamId"
            :team-name="teamPlanCard.teamName"
            :lead-name="teamPlanCard.leadName"
            :members="teamPlanCard.members"
            :status="teamPlanCard.cardStatus"
            :adjust-requested="teamPlanCard.adjustRequested"
            @plan-status="onTeamPlanStatus"
            @adjust="onTeamPlanAdjust"
          />
          <team-run-card
            v-else-if="teamRunCard"
            :key="teamRunCard.id"
            :run="teamRunCard"
            :lead-name="teamRunLeadName"
            @open-subagent="onOpenSubagent"
          />
        </div>
      </div>

      <!-- Q6-1（2026-12-31 拍板）：审慎专家首次提醒卡——非模态、不遮罩、不抢焦点、不挡输入；
           原顶部橙色审慎横幅不再挂载，顶部占位高度 0 -->
      <CautiousExpertReminder
        ref="cautiousReminderRef"
        :expert="selectedExpert"
        :identity="identity"
        :scope="activeScope"
      />

      <!-- v-show 而不是 v-if：草稿/队列/附件/--dcs-col-max 都要保活（宽度不跳、状态不丢） -->
      <!-- 题8 甲（2026-11-06 对齐线）：反问/确认卡出现时输入框 display:none 但保留挂载
           （ZCode ConversationComposer.tsx:2708-2723 同款）；草稿与编辑器状态不丢，作答完原地回来 -->
      <!-- 平台转向 STEP 3（2026-12-14）：没接入模型时收起输入框——进门页换成引导，不留一个发不出去的空框 -->
      <composer
        v-show="!props.noModel && !askCard && !pendingAsk && (!planCardShown || planCollapsed || draftText.trim() !== '')"
        ref="composerRef"
        full
        active
        :state="state"
        :sending="state.sending"
        :blocked="!!pendingAsk"
        :hide-caps="variant === 'agent'"
        :agent-workspace="variant === 'agent'"
        :draft-scope="draftScope"
        :col-max="variant === 'agent' ? agentColMax : undefined"
        :cautious-expert="selectedExpert"
        @draft-change="draftText = $event"
        @send="onSend"
        @edit-submit="onEditSubmit"
        @edit-cancel="onEditCancel"
        @stop="onStop"
        @queue-edit="onQueueEdit"
        @queue-edit-submit="onQueueEditSubmit"
        @queue-edit-cancel="onQueueEditCancel"
        @queue-move="onQueueMove"
        @queue-go="onQueueGo"
        @queue-drop="onQueueDrop"
        @queue-resume="onQueueResume"
        @auto-level="setAutoLevel"
        @open-help="help.show()"
        @new-session="onNewSession($event)"
        @open-conversation="onOpenConversationFromAddMenu"
        @folder-upload="openFolderUpload($event)"
        @view-files="onViewFiles"
        @compacted="onCompacted"
        @cautious-detail="openCautiousReminder"
        @model-state="onComposerModelState"
      />

      <!-- 平台转向 STEP 3（2026-12-14）：会话页没接入模型——输入框已收起，这里由宿主在原位放一条说明
           （空态走 intro 槽、换整块引导）；不传该槽位的宿主什么都不渲染 -->
      <div v-if="props.noModel && !agEmpty" class="no-model-host"><slot name="no-model" /></div>

      <!-- 批3.6：agent 空态第二段进门内容（技能条）——必须落在输入框之后，
           与原型 D3 同序（标题 → 输入框 → 技能卡）；会话页不传该槽位，什么都不渲染 -->
      <slot v-if="agEmpty" name="intro-foot" />

      <gate-card v-if="showGate" :message="state.gatePendQ" @ok="onGateOk" @cancel="onGateCancel" />

      <!-- 统计面板（DP-3：会话页=全屏形态，对齐原型 statdock 挂 fp-main 右上）
           2026-12-22 视觉改版后工作台列宽以 agentColMax 为准（会话 856 / 输入与正文 840；
           旧 Q10-1 的 1152 / 1136 / 1104 口径已作废）。
           ZCode 没有右侧常驻统计条；工作台的待办/文件/活跃已由胶囊行承接，
           这里在 agent 变体不挂统计面板，避免它写 --sp-strip 把列宽挤窄。 -->
      <stat-panel
        v-if="state.turns.length > 0 && variant !== 'agent'"
        :turn="cur()"
        :todo="state.todoItems"
        :todo-jump-id="todoJumpId"
        :force-mini="filePanel.state.open"
        @step-jump="(id) => msgFlowRef?.jumpToStep(id)"
        @jump-confirm="msgFlowRef?.jumpToConfirm()"
      />

      <!-- Q18（2026-12-15 拍板 Q18-1）：底部动作账本整块移除；审计留在助手后台审计页，
           回合过程明细仍在本页 TurnBlock 内，listActions API 保留给 AssistantDrawer 恢复在途轮用 -->

      <!-- 右侧文件栏（Q11：≥1280 常驻 400px；更窄退成 88vw 抽屉）。点开才出现；
           写入完成只刷新清单、不自动再开（Q12）。
           WP-E：右栏宿主统一包 WorkspaceSidePane（顶层页签：文件 / 审查 / 子智能体目录 / 打开的子会话）；
           FilePanel 仍负责文件+审查两页内容，通过 #file 插槽嵌入。 -->
      <div v-if="fpWide && filePanel.state.open" class="fp-host">
        <workspace-side-pane
          :turns="state.turns"
          :plans="planDirectory"
          :show-directory="variant === 'agent' ? undefined : false"
          :sandbox="sandboxBadge"
          @close="filePanel.close()"
          @sandbox-settings="onSandboxSettings"
          @retry="subagentPolling.retryDirectory()"
          @load-more="onDirectoryLoadMore"
        >
          <template #file="{ tab }">
            <file-panel
              :content="fpContent"
              :versions="fpVersions"
              :loading="fpLoading"
              :error="fpError"
              :max-width="fpMaxWidth"
              :turns="state.turns"
              :busy="state.sending"
              embedded
              :tab="tab"
              @update:tab="onSideTab"
              @upload="onFpUpload"
              @quote="onFpQuote"
              @close="filePanel.close()"
              @back="onFpBack"
              @restore="onFpRestore"
              @download="onFpDownload"
              @version-download="onFpVersionDownload"
              @version="onFpVersion"
              @pick="onFpPick"
              @retry="onFpRetry"
            />
          </template>
        </workspace-side-pane>
      </div>
      <!-- close-on-click-modal 必须显式写：main.ts 把 ElDialog 的遮罩点击默认关了，el-drawer 共用那份 props 定义。
           自带的标题栏关掉（2026-12-06）：面板自己有「▤ 文件 · 文件名 · 收起」，抽屉再顶一个「文件 ＋ ×」就是同一屏
           两个标题、两个关闭入口；title 留着——抽屉的读屏标签（aria-label）取它，不靠标题栏 -->
      <el-drawer
        v-else-if="!fpWide"
        v-model="fpDrawer"
        direction="rtl"
        size="88%"
        title="文件"
        :with-header="false"
        class="fp-drawer"
        append-to-body
        close-on-click-modal
      >
        <workspace-side-pane
          v-if="filePanel.state.open"
          :turns="state.turns"
          :plans="planDirectory"
          :show-directory="variant === 'agent' ? undefined : false"
          :sandbox="sandboxBadge"
          @close="filePanel.close()"
          @sandbox-settings="onSandboxSettings"
          @retry="subagentPolling.retryDirectory()"
          @load-more="onDirectoryLoadMore"
        >
          <template #file="{ tab }">
            <file-panel
              :content="fpContent"
              :versions="fpVersions"
              :loading="fpLoading"
              :error="fpError"
              :resizable="false"
              :turns="state.turns"
              :busy="state.sending"
              embedded
              :tab="tab"
              @update:tab="onSideTab"
              @upload="onFpUpload"
              @quote="onFpQuote"
              @close="filePanel.close()"
              @back="onFpBack"
              @restore="onFpRestore"
              @download="onFpDownload"
              @version-download="onFpVersionDownload"
              @version="onFpVersion"
              @pick="onFpPick"
              @retry="onFpRetry"
            />
          </template>
        </workspace-side-pane>
      </el-drawer>

      <!-- 专家团（第三期，2026-12-24 W4）：390（<768px）成员过程全屏抽屉；桌面并排右栏不渲染（走 onOpenSubagent 窄屏分支） -->
      <team-member-drawer v-if="memberDrawerRunId" :key="memberDrawerRunId" :run-id="memberDrawerRunId" @close="closeMemberDrawer" />
    </section>

    <!-- 使用说明弹层（与抽屉共享 helpModal 单例开关） -->
    <el-dialog :model-value="help.open.value" :title="`${assistantName} 使用说明`" width="480px" append-to-body @update:model-value="help.hide()">
      <div class="dcs-help-body">
        <h4>三步上手</h4>
        <ol class="help-steps">
          <li>选择左侧会话，或点「{{ variant === 'agent' ? '新任务' : '新会话' }}」开始提问</li>
          <li>需要查数据时它会自己查；默认「先问」档弹确认卡，其它档按运行模式档位放行</li>
          <li>回答尾部有费用与「AI 生成」标识，重要数字以系统页面为准</li>
        </ol>
        <h4>会话管理</h4>
        <ul class="help-ul">
          <li>悬停会话行：<IconSpan name="pencil" /> 重命名 / <IconSpan name="map-pin" /> 置顶 / <IconSpan name="database" /> 归档</li>
          <li>归档的会话收进「已归档」折叠条，↩ 可恢复</li>
          <li>本页与悬浮球抽屉共用同一会话状态——在哪儿聊都连续</li>
        </ul>
      </div>
      <template #footer>
        <el-button type="primary" @click="help.hide()">开始使用</el-button>
      </template>
    </el-dialog>

    <!-- Q18-2：成员「我的动作」只读列表（本人范围；导出权限归管理员审计页，不恢复底部账本） -->
    <el-dialog v-model="myActionsOpen" title="我的动作" width="min(680px, 92vw)" append-to-body>
      <p class="my-actions-note" data-action-retention-note>
        写操作记录按保留期自动清理（默认 180 天）；导出仅限管理员在助手后台审计页操作，此处成员只读。
      </p>
      <div v-if="myActionsLoading" class="my-actions-state" role="status">正在加载我的写操作记录…</div>
      <div v-else-if="myActionsError" class="my-actions-state my-actions-error" role="alert">
        <span>{{ myActionsError }}</span>
        <button type="button" class="my-actions-retry" @click="loadMyActions">重试</button>
      </div>
      <div v-else-if="myActionsRows.length === 0" class="my-actions-state">还没有写操作记录</div>
      <ul v-else class="my-actions-list">
        <li v-for="a in myActionsRows" :key="String(a.id)" class="my-actions-row">
          <span class="my-actions-time">{{ fmtIsoTime(a.createTime) }}</span>
          <b class="my-actions-tool">{{ a.toolName || '操作' }}</b>
          <span class="my-actions-status">{{ myActionStatusText(a.status) }}</span>
          <span class="my-actions-summary" :title="a.resultSummary || ''">{{ a.resultSummary || '—' }}</span>
        </li>
      </ul>
      <template #footer>
        <el-button @click="myActionsOpen = false">关闭</el-button>
      </template>
    </el-dialog>

    <!-- 项目上传弹框（FE-2 的 FolderUploadDialog，契约 §4：props / emits 逐字对齐） -->
    <folder-upload-dialog
      :visible="upload.visible"
      :mode="upload.mode"
      :phase="upload.phase"
      :plan="upload.plan"
      :default-name="upload.defaultName"
      :name-truncated="upload.nameTruncated"
      :target-name="upload.targetName"
      :used-bytes="upload.usedBytes"
      :existing-names="uploadExistingNames"
      :minimized="uploadDialogMinimized"
      @update:visible="onUploadVisible"
      @confirm="onUploadConfirm"
      @minimize="onUploadMinimize"
      @restore="onUploadRestore"
      @retry-failed="onUploadRetryFailed"
      @cancel="onUploadCancel"
    />
    <!-- 项目图标弹框（FE-4）：项目行「… → 更改项目图标」打开；apply-icon 走 folderWorkspace.setIcon -->
    <project-icon-picker
      :visible="iconPickerVisible"
      :folder="iconPickerFolder"
      :apply-icon="applyProjectIcon"
      @update:visible="onIconPickerVisible"
      @applied="onProjectIconApplied"
    />
    <input ref="folderDirInputRef" type="file" hidden webkitdirectory multiple :accept="folderAccept" @change="onFolderDirChange" />
    <!-- Q7：工作台命令面板（Cmd/Ctrl+K / 左栏「搜索」入口） -->
    <AgentCommandPalette
      v-if="variant === 'agent'"
      v-model="paletteOpen"
      @new-task="onPaletteNewTask"
      @open-conversation="onPaletteOpenConversation"
    />
    <!-- Q10-26：Ctrl/Cmd+F 查找条（居中顶部；当前会话 / 全部会话标题） -->
    <div v-if="findOpen" class="ws-find" role="search" aria-label="会话内查找">
      <input
        v-if="findScope === 'current'"
        ref="findInputEl"
        v-model="findQuery"
        class="ws-find-in"
        type="text"
        aria-label="查找内容"
        placeholder="在当前会话中查找"
        @keydown.enter.prevent="stepFind($event.shiftKey ? -1 : 1)"
        @keydown.esc.stop.prevent="closeFindBar"
      />
      <input
        v-else
        ref="findInputEl"
        v-model="findQuery"
        class="ws-find-in"
        type="text"
        aria-label="查找内容"
        placeholder="在全部会话标题中查找"
        @keydown.enter.prevent="stepFind($event.shiftKey ? -1 : 1)"
        @keydown.esc.stop.prevent="closeFindBar"
      />
      <span class="ws-find-cnt" aria-live="polite">{{ findCountText(findIndex, findTotal) }}</span>
      <div class="ws-find-nav">
        <button type="button" class="ws-find-btn" aria-label="上一个匹配" title="上一个" @click="stepFind(-1)">↑</button>
        <button type="button" class="ws-find-btn" aria-label="下一个匹配" title="下一个" @click="stepFind(1)">↓</button>
      </div>
      <div class="ws-find-scope" role="group" aria-label="查找范围">
        <button
          type="button"
          class="ws-find-scope-btn"
          :class="{ on: findScope === 'current' }"
          :aria-pressed="findScope === 'current'"
          @click="pickFindScope('current')"
        >
          当前会话
        </button>
        <button
          type="button"
          class="ws-find-scope-btn"
          :class="{ on: findScope === 'all' }"
          :aria-pressed="findScope === 'all'"
          @click="pickFindScope('all')"
        >
          全部会话
        </button>
      </div>
      <button type="button" class="ws-find-btn ws-find-x" aria-label="关闭查找" title="关闭" @click="closeFindBar">×</button>
    </div>
    <!-- Q10-18：会话行右键 / 长按菜单（Teleport 到 body、fixed 定位，不被左栏滚动容器裁掉） -->
    <Teleport to="body">
      <div
        v-if="convMenu"
        ref="convMenuEl"
        class="conv-ctx"
        role="menu"
        aria-label="会话操作"
        :style="{ left: convMenu.left + 'px', top: convMenu.top + 'px' }"
        @click.stop
        @keydown.stop
      >
        <button
          v-for="it in convMenuItemsFor(convMenu.c)"
          :key="it.key"
          type="button"
          role="menuitem"
          class="conv-ctx-it"
          @click="onConvMenuAction(it.key)"
        >
          {{ it.label }}
        </button>
      </div>
    </Teleport>
  </div>
</template>

<script setup lang="ts">
/**
 * 会话工作区公共积木（批3.5·题2 ★案甲，2026-11-03）：由「AI 助手独立会话页（批E→批D）」整页搬来，
 * 会话页(/ai/assistant)与智能体工作台(/agent)两个壳共用——改这里，两边同时生效，不存在第二套会话代码。
 * 搬运时只做三处手术：/agent 跨页交接退役（工作台改为本页对话）、新增 variant 开关 + intro 槽位、
 * defineExpose 遥控口。其余行为与批D 会话页逐项一致（老功能零倒退）。原视角说明：
 * 左栏=会话管理（搜索/新会话/置顶 localStorage/重命名 PATCH/归档二次确认+恢复/活动绿点/
 * 相对时间分组/已归档折叠）；右栏=单例 store 接管的可继续对话区（批A0 架构兑现——
 * 与抽屉/全屏同一状态机，MsgFlow/Composer/GATE 全量复用）。Q18：底部动作账本已移除（审计在助手后台审计页）。
 * 权限=smartdock:assistant:use（菜单 11920 perms 同源）。
 */
import { ElMessage, ElMessageBox } from 'element-plus';
import { Search as SearchIcon } from '@element-plus/icons-vue';
import { useRoute, useRouter } from 'vue-router';
import { ASSISTANT_ADMIN_PATH } from '@/router';
import {
  archiveConversation,
  createFolderTask,
  deleteConversation,
  getConversationByThread,
  getConversationByThreadSilent,
  listActions,
  listConversationIssues,
  listConversations,
  listMessages,
  markConversationRead,
  pinConversation,
  renameConversation,
  restoreConversation,
  type AssistantAction,
  type AssistantConversation,
  type AssistantForwardedProps,
  type AssistantRunIssue
} from '@/api/smartdock/assistant';
import { useUserStore } from '@/store/modules/user';
import { useSettingsStore } from '@/store/modules/settings';
import { useAppStore } from '@/store/modules/app';
import { useI18n } from 'vue-i18n';
import { useAccountMenu } from '@/composables/useAccountMenu';
import { WORKBENCH_THEME_OPTIONS, workbenchThemeOptionOf } from '@/views/smartdock/agent/appearancePresets';
import type { WorkbenchTheme } from '@/utils/theme';
import {
  SIDE_COLLAPSED_STORAGE_KEY,
  SIDE_DEFAULT_WIDTH,
  SIDE_MAX_WIDTH,
  SIDE_MIN_WIDTH,
  SIDE_WIDTH_STORAGE_KEY,
  clampSideWidth,
  dragSideWidth,
  nextFocusIndex,
  resizeSideWidthByKey,
  resolveResizeAutoCollapse
} from '@/components/Assistant/workspaceLayout';
import { getAgentPrefs, motionReduced } from '@/components/Assistant/prefsStore';
import { getAssistant, tryAcquireRemoteWatch, releaseRemoteWatch, PLAN_CONFIRM_TEXT, ASSISTANT_ISSUE_COPY } from '@/components/Assistant/useAssistant';
import type { AssistantBindings } from '@/components/Assistant/useAssistant';
import { useHelpModal } from '@/components/Assistant/helpModal';
import { relTime } from '@/components/Assistant/time';
import {
  CONVERSATION_SORT_OPTIONS,
  groupConversationsByTime,
  type ConversationSortKey
} from './conversationTimeGroup';
import {
  LONG_PRESS_MS,
  clampConvMenuPosition,
  convMenuItems,
  type ConvMenuAction
} from './conversationMenu';
import { advanceFindIndex, cycleFindIndex, findCountText, findTurnMatches, nextTaskSearchState, type FindScope } from './conversationFind';
import { displayTitle, renameSeed, shouldRename } from '@/utils/assistantTitle';
import { BusinessError } from '@/utils/businessError';
import { pushToast } from '@/components/Assistant/toastStore';
import { createInterruptGuard } from '@/components/Assistant/assistantAbort';
import { OPENING_BLOCKED_MSG, createOpeningGuard, shouldBlockSendForOpening } from '@/components/Assistant/assistantOpening';
import { resolveEscAction } from '@/components/Assistant/assistantEsc';
import { findVisibleHitlDock, fmtIsoTime, unwrap } from '@/components/Assistant/util';
import { useEarlierMessages, type HistoryRow } from '@/components/Assistant/useEarlierMessages';
import { assistantName } from '@/components/Assistant/nameState';
import MsgFlow from '@/components/Assistant/MsgFlow.vue';
import HitlDock from '@/components/Assistant/HitlDock.vue';
import PlanTip from '@/components/Assistant/PlanTip.vue';
import StatusCapsuleRow from '@/components/Assistant/StatusCapsuleRow.vue';
import { buildStatusCapsules } from '@/components/Assistant/statusCapsules';
import { buildDockState, type DockActionKey } from '@/components/Assistant/workspaceDock';
import { latestPendingPlan } from '@/components/Assistant/planDock';
import { collectPlanDirectory, planOpenBus, type PlanDirectoryItem } from '@/components/Assistant/planDirectory';
import { convPins, initConvPins, syncConvPins } from '@/components/Assistant/conversationPins';
import { filterUnreadConversations, loadLocalUnread, mergeLocalUnread, pinnedIdsFromRows, rowIsPinned, rowIsUnread, saveLocalUnread } from './conversationSync';
import { ensureAssistantScope, identityFromUser } from '@/components/Assistant/assistantScope';
import { initFavsScope } from '@/components/Assistant/favStore';
import { resetSkillCatalog } from '@/components/Assistant/skillState';
import { resetMcpCatalog } from '@/components/Assistant/mcpCatalog';
import {
  currentScopeEpoch,
  getActiveScope,
  isScopeEpochCurrent,
  registerInflight,
  subscribeScopeChange
} from '@/utils/scopeContext';
import { startTour } from '@/components/Assistant/useTour';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import BrandMark from '@/components/BrandMark.vue';
import AgentSideNav from '@/views/smartdock/agent/AgentSideNav.vue';
import AgentCommandPalette from '@/components/Assistant/AgentCommandPalette.vue';
import CautiousExpertReminder from './CautiousExpertReminder.vue';
import { paletteShortcutLabel } from '@/components/Assistant/agentPalette';
import { deleteConversationConfirm } from '@/components/Assistant/conversationManagement';
import ModuleDisabledHost from '@/components/ModuleDisabledState/Host.vue';
import { agentSubviewLabel, isAgentSubview } from '@/views/smartdock/agent/agentNav';
import { findExpertById, listExperts, unwrapExperts } from '@/api/smartdock/assistant/expert';
import {
  registerNewTaskRunner,
  selectExpert,
  selectedExpert,
  setExpertInConversation,
  takePendingExpert,
  toExpertPick
} from '@/views/smartdock/agent/bridge';
import AskUserCard from '@/components/Assistant/AskUserCard.vue';
import Composer from '@/components/Assistant/Composer.vue';
import SharePopover from './share/SharePopover.vue';
import GateCard from '@/components/Assistant/GateCard.vue';
import { clearGatePending, gatePending } from '@/components/Assistant/gatePending';
import StatPanel from '@/components/Assistant/StatPanel.vue';
import FilePanel from '@/components/Assistant/FilePanel.vue';
import WorkspaceSidePane from '@/components/Assistant/WorkspaceSidePane.vue';
import { stopSubagentRun } from '@/api/smartdock/assistant/subagent';
import { dispatchRunIdsFromTurns, subagentStore } from '@/components/Assistant/subagent/subagentStore';
import { siderTabs } from '@/components/Assistant/subagent/siderTabs';
import { useSubagentPolling } from '@/components/Assistant/subagent/useSubagentPolling';
import TeamPlanCard from '@/components/Assistant/TeamPlanCard.vue';
import TeamRunCard from '@/components/Assistant/TeamRunCard.vue';
import TeamMemberDrawer from '@/components/Assistant/TeamMemberDrawer.vue';
import {
  latestTeamRun,
  refreshTeamRuns,
  resetTeamRunsState,
  upsertTeamRun,
  useTeamPolling
} from '@/components/Assistant/useTeamPolling';
import { cacheTeams, getCachedTeamInfo } from '@/components/Assistant/teamView';
import {
  listExpertTeams,
  unwrapTeamList,
  type ExpertTeamRunPlanStepVo,
  type ExpertTeamRunStatus,
  type ExpertTeamRunVo
} from '@/api/smartdock/assistant/expertTeam';
import {
  selectTeam,
  selectedTeam,
  setTeamInConversation,
  teamInConversation,
  toTeamPick
} from '@/views/smartdock/agent/bridge';
import { FILE_PANEL_HOST, filePanel, sandboxBadgeModel, type SandboxBadgeModel } from '@/components/Assistant/filePanel';
import { getSandboxMemberStatus } from '@/api/smartdock/assistant/runtime';
import { resetSessionOpened } from '@/components/Assistant/fileTree';
import { createFileContentLoader } from '@/components/Assistant/filePanelLoader';
import type { FileQuoteRef } from '@/components/Assistant/fileQuote';
import { downloadSessionFile } from '@/components/Assistant/fileActions';
import { extOf, parseFileResult } from '@/components/Assistant/fileCard';
import { fileIconUrl, folderIconUrl } from '@/components/Assistant/fileIcon';
import { fileErrorMessage } from '@/api/smartdock/assistant/fileErrorMessage';
import {
  getWorkspaceFileContent,
  listWorkspaceFileVersions,
  listWorkspaceFiles,
  restoreWorkspaceFile,
  type WorkspaceFileVersionVo,
  type WorkspaceFileVo
} from '@/api/smartdock/assistant/workspaceFile';
import {
  SERVED_EXT,
  SESSION_MAX_BYTES,
  planFolderUpload,
  type UploadPlan
} from '@/components/Assistant/sessionFolderUpload';
import FolderProjectTree from '@/components/Assistant/FolderProjectTree.vue';
import type { CardAnchor } from '@/components/Assistant/FolderInfoCard.vue';
import ProjectIconPicker from '@/components/Assistant/ProjectIconPicker.vue';
import FolderUploadDialog, { FOLDER_NAME_MAX, folderNameLength, truncateFolderName } from '@/components/Assistant/FolderUploadDialog.vue';
import { folderWorkspace, folderKey } from '@/components/Assistant/folderWorkspaceStore';
import { folderUploadStore, folderUploadKey, type FolderUploadBatch } from '@/components/Assistant/folderUploadStore';
import { isLooseTask } from '@/components/Assistant/folderTree';
import { organizeErrorMessage } from '@/components/Assistant/fileOrganize';
import {
  listFolderTasks,
  type AssistantFolderTaskVo,
  type AssistantFolderVo
} from '@/api/smartdock/assistant/folder';
import type { AssistantTurn } from '@/components/Assistant/useAssistant';

/** 批3.5·题2（★案甲：整页公共积木）：宿主只有两个——会话页(默认)与 /agent 工作台。
 *  差异面刻意收到最小：variant 只控制 intro 槽位与少量样式钩子；能力零裁剪。 */
const props = withDefaults(defineProps<{ variant?: 'session' | 'agent'; noModel?: boolean; canEnterBackend?: boolean }>(), {
  variant: 'session' as const,
  noModel: false,
  canEnterBackend: false
});
const emit = defineEmits<{ enterBackend: [] }>();

const router = useRouter();
const route = useRoute();
const userStore = useUserStore();
const settingsStore = useSettingsStore();
const appStore = useAppStore();
const { locale } = useI18n();
const { logout: logoutAccount } = useAccountMenu();
/** 批 A Q3（2026-11-14 拍板案1）：主区换子页开关——左栏/顶栏原地不动、不出面包屑（ZCode 交互）。
 *  平台转向 Q12（2026-12-14）：从「只有自动化」放宽到 /agent 下全部子路由
 *  （自动化 / 业务模块 / 部署形态 / 能力中心）；设置页是另一个顶层页面，走不到这里。 */
const subView = computed(() => props.variant === 'agent' && isAgentSubview(route.path));
const subViewLabel = computed(() => agentSubviewLabel(route.path) || '工作台子页');
/** Q10-04：子页时是否还有需要保留/可返回的会话（运行中、有队列、有回合或非草稿） */
const subViewHasChat = computed(
  () => state.sending || state.queue.length > 0 || state.turns.length > 0 || !state.draftMode
);
// 作用域集成（Q2/Q3/Q7）：身份/持久化键按 tenantId:userId:scope 分格，进入即同步并迁移旧键
const scopeTick = ref(0);
const identity = computed(() => {
  scopeTick.value;
  return identityFromUser(userStore);
});
const activeScope = computed(() => {
  scopeTick.value;
  return getActiveScope();
});
ensureAssistantScope(identity.value);
initConvPins(identity.value, getActiveScope());
const prefs = computed(() => getAgentPrefs(identity.value, getActiveScope()));
const help = useHelpModal();

/** 题10 乙：当前活着的反问卡（一次只显示一张；ZCode 同形——问完一张换下一张） */
const askCard = computed(() => cur()?.askUsers?.[0] ?? null);
/** 题8 甲：答完/超时/忽略 → 落一行「已询问」回执，卡从停靠区撤下 */
function onAskUserDone(p: { id: string; outcome: 'answered' | 'cancelled' | 'timeout' | 'skipped'; answers: never[] }) {
  finishAskUserCard(p.id, p.outcome, p.answers);
}

const loading = ref(false);
const conversations = ref<AssistantConversation[]>([]);
const selected = ref<AssistantConversation | null>(null);
const selectedId = ref<number | string>('');
const kw = ref('');
const archOpen = ref(false);
/** Q7：工作台命令面板开关（Cmd/Ctrl+K 或左栏「搜索」入口打开） */
const paletteOpen = ref(false);
const paletteKeyLabel = paletteShortcutLabel(/Mac|iPhone|iPad/i.test(navigator.platform || navigator.userAgent));
function openPalette() {
  paletteOpen.value = true;
}
// ≤992 左侧会话栏改成「历史会话」抽屉
const sideOpen = ref(false);
const sideEl = ref<HTMLElement | null>(null);
/** 壳层 992 断点判定（与 layout 的 width-1<992 同口径）：手机上抽屉关闭时从 Tab 序移除 */
const mqMobile = window.matchMedia('(max-width: 992px)');
const isMobile = ref(mqMobile.matches);
const syncMobile = (e: MediaQueryListEvent) => {
  isMobile.value = e.matches;
};
/** Q10-07：桌面左栏可收起、可拖宽；宽度夹 264–480，收起 / 宽度记本机（手机档不套这一套） */
function readStoredSideWidth(): number {
  try {
    const raw = typeof localStorage === 'undefined' ? null : localStorage.getItem(SIDE_WIDTH_STORAGE_KEY);
    if (raw == null || raw === '') return SIDE_DEFAULT_WIDTH;
    return clampSideWidth(Number(raw));
  } catch {
    return SIDE_DEFAULT_WIDTH;
  }
}
function readStoredSideCollapsed(): boolean {
  try {
    return typeof localStorage !== 'undefined' && localStorage.getItem(SIDE_COLLAPSED_STORAGE_KEY) === '1';
  } catch {
    return false;
  }
}
const sideWidth = ref(readStoredSideWidth());
const sideCollapsed = ref(readStoredSideCollapsed());
const sideDragging = ref(false);
const sideStyle = computed<Record<string, string> | undefined>(() =>
  isMobile.value ? undefined : { width: `${sideWidth.value}px` }
);
watch(sideCollapsed, (v) => {
  try {
    localStorage.setItem(SIDE_COLLAPSED_STORAGE_KEY, v ? '1' : '0');
  } catch {
    /* 隐私模式下写不了：至少本次页面里收起/展开照常生效 */
  }
});
function collapseSide() {
  sideCollapsed.value = true;
}
function expandSide() {
  sideCollapsed.value = false;
}
let sideDragStartX = 0;
let sideDragStartWidth = SIDE_DEFAULT_WIDTH;
function persistSideWidth() {
  try {
    localStorage.setItem(SIDE_WIDTH_STORAGE_KEY, String(sideWidth.value));
  } catch {
    /* 隐私模式下写不了：宽度本次会话内照常生效 */
  }
}
function onSideDragMove(e: PointerEvent) {
  if (!sideDragging.value) return;
  sideWidth.value = dragSideWidth(sideDragStartWidth, e.clientX - sideDragStartX);
}
function stopSideDrag() {
  window.removeEventListener('pointermove', onSideDragMove);
  window.removeEventListener('pointerup', onSideDragEnd);
  window.removeEventListener('pointercancel', onSideDragEnd);
}
function onSideDragEnd() {
  if (!sideDragging.value) return;
  sideDragging.value = false;
  stopSideDrag();
  persistSideWidth();
}
function startSideResize(e: PointerEvent) {
  if (isMobile.value || sideCollapsed.value || e.button !== 0) return;
  e.preventDefault();
  sideDragStartX = e.clientX;
  sideDragStartWidth = sideWidth.value;
  sideDragging.value = true;
  window.addEventListener('pointermove', onSideDragMove);
  window.addEventListener('pointerup', onSideDragEnd);
  window.addEventListener('pointercancel', onSideDragEnd);
}
function onSideResizeKey(e: KeyboardEvent) {
  if (isMobile.value) return;
  const next = resizeSideWidthByKey(sideWidth.value, e.key);
  if (next == null) return;
  e.preventDefault();
  sideWidth.value = next;
  persistSideWidth();
}
/** Q10-22：手机抽屉打开时 Tab / Shift+Tab 圈在侧栏内，不穿到底层对话区 */
function onSideFocusKeydown(e: KeyboardEvent) {
  if (e.key !== 'Tab' || !isMobile.value || !sideOpen.value) return;
  const root = sideEl.value;
  if (!root) return;
  const items = Array.from(
    root.querySelectorAll<HTMLElement>(
      'button:not([disabled]), [href], input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])'
    )
  ).filter((el) => el.tabIndex >= 0 && el.getClientRects().length > 0 && el.getAttribute('aria-hidden') !== 'true');
  if (items.length === 0) {
    e.preventDefault();
    return;
  }
  const active = document.activeElement instanceof HTMLElement ? document.activeElement : null;
  const activeIndex = active ? items.indexOf(active) : -1;
  const next = nextFocusIndex(activeIndex, items.length, e.shiftKey);
  e.preventDefault();
  items[next]?.focus();
}
/** Q10-08：左下个人菜单（主题 / 语言 / 用量与成本 / 设置 / 退出登录） */
const userMenuOpen = ref(false);
const userMenuSub = ref<'' | 'theme' | 'lang'>('');
const userMenuEl = ref<HTMLElement | null>(null);
const userMenuBtnEl = ref<HTMLElement | null>(null);
const currentThemeLabel = computed(() => workbenchThemeOptionOf(settingsStore.workbenchTheme).label);
function closeUserMenu(refocus = false) {
  if (!userMenuOpen.value) return;
  userMenuOpen.value = false;
  userMenuSub.value = '';
  if (refocus) {
    void nextTick(() => userMenuBtnEl.value?.focus());
  }
}
function toggleUserMenu() {
  if (userMenuOpen.value) {
    closeUserMenu();
    return;
  }
  userMenuOpen.value = true;
  userMenuSub.value = '';
}
function toggleUserMenuSub(sub: 'theme' | 'lang') {
  userMenuSub.value = userMenuSub.value === sub ? '' : sub;
}
function pickWorkbenchTheme(theme: WorkbenchTheme) {
  settingsStore.setWorkbenchTheme(theme);
}
function pickLanguage(lang: string) {
  locale.value = lang;
  appStore.changeLanguage(lang);
}
function openUsageFromMenu() {
  closeUserMenu();
  void router.push('/tenant/ai-usage');
}
function openSettingsFromMenu() {
  closeUserMenu();
  openSettings();
}
function logoutFromMenu() {
  closeUserMenu();
  void logoutAccount();
}

/** 分钟级心跳：相对时间与「今天/昨天」分组要自己走，不能停在首次渲染 */
const nowTick = ref(Date.now());
let nowTimer: ReturnType<typeof setInterval> | null = null;
/** D-06：本机未读标记（后端只有「已读」没有未读反向接口）——按 identity:scope 落 localStorage，仅本机生效 */
let localUnreadIds = new Set<string>();
function unreadStoreParts(): { identity: string; scope: string } {
  const id = identity.value;
  return { identity: `${id.tenantId}:${id.userId}`, scope: getActiveScope() };
}
function reloadLocalUnread(): void {
  const { identity: id, scope } = unreadStoreParts();
  localUnreadIds = new Set(loadLocalUnread(id, scope));
}
function persistLocalUnread(): void {
  const { identity: id, scope } = unreadStoreParts();
  saveLocalUnread(id, scope, localUnreadIds);
}
/** 置顶（2026-11-04 批C：收进 conversationPins 单例，与抽屉共用同一份内存态）
 *  Q10-16：改为服务端为准——先乐观改本行与置顶表，再调 pin 接口；失败回滚并提示 */
const pins = convPins;
function syncPinsFromRows(rows: AssistantConversation[]) {
  // GLM54 P2-5：带迁移回调——首次同步把本地存量旧置顶补写服务端
  syncConvPins(pinnedIdsFromRows(rows), (id) => pinConversation(id, true));
}
/** Q10-17：打开会话即标记已读（清本行未读点 + 服务端更新 last_read_at；失败不挡打开） */
function markOpenedRead(c: AssistantConversation) {
  if (!c || c.id === 'tmp') return;
  c.unread = false;
  const row = conversations.value.find((x) => String(x.id) === String(c.id));
  if (row && row !== c) row.unread = false;
  // D-06：打开会话同时清掉本机未读标记（否则刷新后本机标记又把已读行顶成未读）
  if (localUnreadIds.delete(String(c.id))) {
    persistLocalUnread();
  }
  void markConversationRead(c.id).catch(() => {});
}
async function togglePin(c: AssistantConversation) {
  // 自查回修：临时行不可操作（假 ID 置顶=僵尸 pin，永远匹配不到真实会话）
  if (c.id === 'tmp') {
    return;
  }
  const id = String(c.id);
  const prevPins = [...pins.value];
  const prevPinned = rowIsPinned(c) || prevPins.includes(id);
  const next = !prevPinned;
  c.isPinned = next ? '1' : '0';
  syncConvPins(next ? [id, ...prevPins.filter((x) => x !== id)] : prevPins.filter((x) => x !== id));
  try {
    await pinConversation(c.id, next);
  } catch {
    c.isPinned = prevPinned ? '1' : '0';
    syncConvPins(prevPins);
    pushToast(next ? '置顶失败，请稍后再试' : '取消置顶失败，请稍后再试', 'err');
  }
}

/* ---- Q10-18：会话行右键 / 触摸长按菜单（Teleport fixed 定位，复用既有处理函数） ---- */
const convMenu = ref<{ left: number; top: number; c: AssistantConversation } | null>(null);
const convMenuEl = ref<HTMLElement | null>(null);
let longPressTimer: ReturnType<typeof setTimeout> | null = null;
let longPressFiredAt = 0;
function openConvMenuAt(x: number, y: number, c: AssistantConversation) {
  if (!c || c.id === 'tmp') {
    return;
  }
  const vw = typeof window === 'undefined' ? 1024 : window.innerWidth;
  const vh = typeof window === 'undefined' ? 768 : window.innerHeight;
  convMenu.value = { ...clampConvMenuPosition(x, y, vw, vh), c };
}
function openConvMenu(e: MouseEvent, c: AssistantConversation) {
  openConvMenuAt(e.clientX, e.clientY, c);
}
function closeConvMenu() {
  convMenu.value = null;
}
function cancelConvLongPress() {
  if (longPressTimer) {
    clearTimeout(longPressTimer);
    longPressTimer = null;
  }
}
function onConvPointerDown(e: PointerEvent, c: AssistantConversation) {
  if (e.pointerType === 'mouse' || c.id === 'tmp') {
    return;
  }
  if (e.target instanceof Element && e.target.closest('button, input')) {
    return;
  }
  cancelConvLongPress();
  const x = e.clientX;
  const y = e.clientY;
  longPressTimer = setTimeout(() => {
    longPressTimer = null;
    longPressFiredAt = Date.now();
    openConvMenuAt(x, y, c);
  }, LONG_PRESS_MS);
}
function onConvItemClick(c: AssistantConversation) {
  // 长按刚弹过菜单：同一次触摸的 click 不再误开会话
  if (Date.now() - longPressFiredAt < 900) {
    return;
  }
  return openFromList(c);
}
function convMenuItemsFor(c: AssistantConversation) {
  return convMenuItems(rowIsPinned(c) || pins.value.includes(String(c.id)));
}
function markConvUnread(c: AssistantConversation) {
  if (c.id === 'tmp') {
    return;
  }
  // D-06：后端只有「已读」没有反向接口——本地未读集合按 identity:scope 落 localStorage，刷新后仍保留（仅本机生效）
  localUnreadIds.add(String(c.id));
  persistLocalUnread();
  c.unread = true;
  pushToast('已标为未读（仅本机生效，换设备不同步）', 'info');
}
function onConvMenuAction(action: ConvMenuAction) {
  const c = convMenu.value?.c;
  closeConvMenu();
  if (!c) {
    return;
  }
  switch (action) {
    case 'pin':
      void togglePin(c);
      break;
    case 'rename':
      startRename(c);
      break;
    case 'unread':
      markConvUnread(c);
      break;
    case 'archive':
      void archiveConv(c);
      break;
    case 'delete':
      void deleteConv(c);
      break;
  }
}

/* ---- Q10-26：Ctrl/Cmd+F 查找条（当前会话匹配走 conversationFind + jumpToTurn；全部会话走标题模糊检索） ---- */
const findOpen = ref(false);
const findQuery = ref('');
const findScope = ref<FindScope>('current');
const findIndex = ref(0);
/** Q5-1 D15：本次查询/范围是否已经真正定位过；首次确认落首项，之后才按上下移动 */
const findApplied = ref(false);
const findInputEl = ref<HTMLInputElement | null>(null);
const findAllRows = ref<AssistantConversation[]>([]);
let findSeq = 0;
let findTimer: ReturnType<typeof setTimeout> | null = null;
const findMatches = computed(() => findTurnMatches(state.turns, findQuery.value));
const findTotal = computed(() =>
  findScope.value === 'all' ? findAllRows.value.length : findMatches.value.length
);
function onFindShortcut(e: KeyboardEvent) {
  // DSFlash D-15：子页（自动化 / 能力中心 / 归档 / 专家 / 设置）不接管，交还浏览器默认查找
  if (subView.value) return;
  if ((e.ctrlKey || e.metaKey) && !e.altKey && e.key.toLowerCase() === 'f') {
    e.preventDefault();
    openFindBar();
  }
}
function openFindBar() {
  if (subView.value) return;
  findOpen.value = true;
  findApplied.value = false;
  nextTick(() => {
    findInputEl.value?.focus();
    findInputEl.value?.select();
  });
}
function closeFindBar() {
  if (findTimer) {
    clearTimeout(findTimer);
    findTimer = null;
  }
  findOpen.value = false;
  findApplied.value = false;
}
async function runFindAllSearch() {
  const q = findQuery.value.trim();
  const seq = ++findSeq;
  if (!q) {
    findAllRows.value = [];
    return;
  }
  try {
    const res = (await listConversations({
      pageNum: 1,
      pageSize: 50,
      status: 'ALL',
      keyword: q,
      sort: convSort.value
    })) as unknown as { rows?: AssistantConversation[] };
    if (seq !== findSeq) return;
    findAllRows.value = res?.rows ?? [];
    if (findIndex.value >= findAllRows.value.length) {
      findIndex.value = 0;
    }
  } catch {
    if (seq === findSeq) {
      findAllRows.value = [];
    }
  }
}
function scheduleFindAllSearch() {
  if (findTimer) {
    clearTimeout(findTimer);
  }
  findTimer = setTimeout(() => {
    findTimer = null;
    if (findScope.value === 'all') {
      void runFindAllSearch();
    }
  }, 250);
}
function applyFindCurrent() {
  const total = findTotal.value;
  if (total <= 0) {
    return;
  }
  const idx = cycleFindIndex(findIndex.value, total, 0);
  findIndex.value = idx;
  if (findScope.value === 'all') {
    const row = findAllRows.value[idx];
    if (row) {
      void openConversation(row, { navigate: true });
    }
    return;
  }
  const match = findMatches.value[idx];
  if (match) {
    msgFlowRef.value?.jumpToTurn(match.turnId);
  }
}
function stepFind(delta: number) {
  const total = findTotal.value;
  if (total <= 0) {
    findIndex.value = 0;
    findApplied.value = false;
    return;
  }
  const next = advanceFindIndex(findIndex.value, total, delta, findApplied.value);
  findIndex.value = next.index;
  findApplied.value = next.applied;
  applyFindCurrent();
}
function pickFindScope(scope: FindScope) {
  if (findScope.value === scope) {
    return;
  }
  findScope.value = scope;
  findIndex.value = 0;
  findApplied.value = false;
  if (scope === 'all') {
    void runFindAllSearch();
  }
  nextTick(() => findInputEl.value?.focus());
}
watch(subView, (v) => {
  if (v) closeFindBar();
});
watch(findQuery, () => {
  findIndex.value = 0;
  findApplied.value = false;
  if (findScope.value === 'all') {
    scheduleFindAllSearch();
  }
});

/** 重命名（PATCH title；行内编辑 Enter/失焦保存，Esc 取消） */
const renamingId = ref<number | string>('');
const renameVal = ref('');
const renameRef = ref();
function startRename(c: AssistantConversation) {
  if (c.id === 'tmp') {
    return;
  }
  renamingId.value = c.id;
  // 2026-11-01 题8：脏标题回填空串（与抽屉同一把尺子），别把 JSON 残片塞进输入框
  renameVal.value = renameSeed(c);
  nextTick(() => (renameRef.value as HTMLInputElement[] | undefined)?.at(-1)?.focus());
}
async function saveRename(c: AssistantConversation) {
  if (renamingId.value !== c.id) {
    return;
  }
  const t = renameVal.value.trim();
  renamingId.value = '';
  // 回填写的是 renameSeed（脏标题空串），提交判据必须同源，否则原样回车会白发一次请求
  if (!shouldRename(t, c)) {
    return;
  }
  try {
    await renameConversation(c.id, t);
    c.title = t;
    ElMessage.success('已重命名');
  } catch {
    ElMessage.error('重命名失败，请稍后再试');
  }
}

async function archiveConv(c: AssistantConversation) {
  if (c.id === 'tmp') {
    return;
  }
  try {
    await ElMessageBox.confirm(`归档会话「${displayTitle(c).slice(0, 20)}」？归档后收进折叠条，可随时恢复。`, '归档确认', { type: 'warning' });
  } catch {
    return;
  }
  try {
    await archiveConversation(c.id);
    c.status = 'ARCHIVED';
    if (selectedId.value === c.id) {
      selected.value = { ...c };
      // 单例归档闸同步置位（AU-36）：抽屉/会话页任一宿主发送都拦
      state.curConvArchived = true;
    }
    ElMessage.success('已归档');
  } catch {
    ElMessage.error('归档失败，请稍后再试');
  }
}

async function restoreConv(c: AssistantConversation) {
  try {
    await restoreConversation(c.id);
    c.status = 'ACTIVE';
    // 归档时 selected 存的是副本（AU-15）：恢复只改行对象副本仍 ARCHIVED——
    // 头部「已归档」tag 残留 + onSend 拦发送；同步指回行对象
    if (selectedId.value === c.id) {
      selected.value = c;
      state.curConvArchived = false;
    }
    ElMessage.success('已恢复');
  } catch {
    ElMessage.error('恢复失败，请稍后再试');
  }
}

/** Q6：删除会话（二次确认写清标题；与归档区分：归档可恢复，删除不可恢复） */
async function deleteConv(c: AssistantConversation) {
  if (c.id === 'tmp') {
    return;
  }
  const copy = deleteConversationConfirm(displayTitle(c));
  try {
    await ElMessageBox.confirm(copy.message, copy.title, {
      confirmButtonText: copy.confirmButtonText,
      cancelButtonText: copy.cancelButtonText,
      type: 'warning'
    });
  } catch {
    return;
  }
  try {
    await deleteConversation(c.id);
    conversations.value = conversations.value.filter((x) => String(x.id) !== String(c.id));
    if (String(selectedId.value) === String(c.id)) {
      newSession();
      selected.value = null;
      selectedId.value = '';
      folderWorkspace.startDraft(null);
    }
    ElMessage.success('已删除');
  } catch {
    ElMessage.error('删除失败，请稍后再试');
  }
}

/** Q6：归档管理页入口（归档区顶部） */
function openArchivePage() {
  void router.push('/agent/archive');
}

/** Q7：面板「新任务」→ 与左栏新任务同一入口（含草稿 / 中断确认与子页切回） */
async function onPaletteNewTask() {
  paletteOpen.value = false;
  await onNewSession({ focusChat: true });
}

/** Q7：面板选中会话 → 与侧栏点会话同一打开路径（子页先切回 /agent） */
async function onPaletteOpenConversation(c: AssistantConversation) {
  paletteOpen.value = false;
  await openConversation(c, { navigate: true, focusChat: true });
}

// 等待会话时，用户可能已重新打开搜索、切到子页，或又把焦点移回了同一个按钮。
let paletteFocusVersion = 0;
// 在捕获阶段记录操作。等到冒泡时，确认草稿的同一次回车可能已经触发了会话加载。
function cancelPaletteFocus() {
  paletteFocusVersion++;
}
watch([paletteOpen, subView], ([open, away], [, wasAway]) => {
  if (open || (away && !wasAway)) cancelPaletteFocus();
});
function focusPaletteChat(version: number) {
  void nextTick(() => {
    if (version !== paletteFocusVersion || subView.value || paletteOpen.value || sideOpen.value) return;
    const active = document.activeElement;
    if (active === document.body || active?.matches('.side-toggle')) composerRef.value?.focus();
  });
}

/** 列表视图：置顶优先 → 今天/昨天/更早；归档独立折叠
 *  2026-11-01：搜索同时认原始标题与兜底显示名——脏标题在列表里显示「（未命名会话）」，只搜原文就搜不到。 */
const filtered = computed(() =>
  conversations.value.filter((c) => {
    const q = kw.value.trim().toLowerCase();
    if (!q) return true;
    return (c.title ?? '').toLowerCase().includes(q) || displayTitle(c).toLowerCase().includes(q);
  })
);
const archived = computed(() => filtered.value.filter((c) => c.status === 'ARCHIVED'));
const archivedExpanded = computed(() => (archOpen.value ? archived.value : []));
/** Q10-19：排序键与后端 listConversations 的 sort 枚举逐字一致 */
const convSort = ref<ConversationSortKey>('lastMsgDesc');
const grouped = computed(() => {
  void nowTick.value;
  // 项目工作区 F3：项目任务（folderId 非空或 folderTask === '1'）归左栏「项目」树，不进下方普通任务列表；
  // 筛选视图（已置顶 / 进行中 / 已归档）仍走 agentGroups 平铺（原行为）
  const act = filtered.value.filter(
    (c) => c.status !== 'ARCHIVED' && !(props.variant === 'agent' && !isLooseTask(c))
  );
  const g: Array<{ key: string; items: AssistantConversation[] }> = [];
  // Q4 甲（照 ZCode）：运行中的行浮到最上（含已置顶组之上），不新建分组标题；
  // 运行层用创建序（id 单调）稳定排序，不被流式事件刷得换位
  const running = act.filter((c) => rowStatus(c) === 'answering').sort((a, b) => {
    const na = Number(a.id);
    const nb = Number(b.id);
    return Number.isFinite(na) && Number.isFinite(nb) ? na - nb : String(a.id).localeCompare(String(b.id));
  });
  const runIds = new Set(running.map((c) => String(c.id)));
  if (running.length > 0) {
    g.push({ key: '', items: running });
  }
  const pin = act
    .filter((c) => !runIds.has(String(c.id)) && pins.value.includes(String(c.id)))
    .sort((a, b) => pins.value.indexOf(String(a.id)) - pins.value.indexOf(String(b.id)));
  const rest = act.filter((c) => !runIds.has(String(c.id)) && !pins.value.includes(String(c.id)));
  if (pin.length > 0) {
    g.push({ key: '已置顶', items: pin });
  }
  groupConversationsByTime(rest, { now: nowTick.value, sort: convSort.value }).forEach((grp) => {
    g.push({ key: grp.key, items: grp.items });
  });
  return g;
});

// 搜到已归档的会话时自动展开归档组（否则正文空白，像搜漏了）
watch(filtered, (list) => {
  if (kw.value.trim() && list.some((c) => c.status === 'ARCHIVED')) {
    archOpen.value = true;
  }
});
/** Q9-A：任务列表五视图——只认现有真实字段（更新时间 / 置顶 / 未读 / 运行中 / 已归档），不造项目 */
type TaskView = 'recent' | 'pinned' | 'unread' | 'running' | 'archived';
const TASK_VIEWS: Array<{ key: TaskView; label: string }> = [
  { key: 'recent', label: '最近更新' },
  { key: 'pinned', label: '已置顶' },
  { key: 'unread', label: '只看未读' },
  { key: 'running', label: '进行中' },
  { key: 'archived', label: '已归档' }
];
const taskFilter = ref<TaskView>('recent');
const taskFilterOpen = ref(false);
const filterWrapEl = ref<HTMLElement | null>(null);
const taskSearchOpen = ref(false);
function toggleTaskSearch() {
  const next = nextTaskSearchState(taskSearchOpen.value, kw.value);
  taskSearchOpen.value = next.open;
  kw.value = next.kw;
}
const moreOpen = ref(false);
const moreBtnEl = ref<HTMLButtonElement | null>(null);
const moreMenuEl = ref<HTMLElement | null>(null);
function moreRename() {
  moreOpen.value = false;
  if (selected.value) startRename(selected.value);
}
function morePin() {
  moreOpen.value = false;
  if (selected.value) togglePin(selected.value);
}
function moreArchive() {
  moreOpen.value = false;
  if (selected.value) void archiveConv(selected.value);
}
function moreDelete() {
  moreOpen.value = false;
  if (selected.value) void deleteConv(selected.value);
}
function moreNew() {
  moreOpen.value = false;
  void onNewSession();
}
/* Q18-2：成员「我的动作」——用既有 listActions({}) 只列本人写操作记录（后端按当前登录人裁剪），
   不恢复底部账本、不新增后端接口；导出权限归管理员审计页，成员只读。 */
const myActionsOpen = ref(false);
const myActionsLoading = ref(false);
const myActionsError = ref('');
const myActionsRows = ref<AssistantAction[]>([]);
let myActionsSeq = 0;
const MY_ACTION_STATUS_TEXT: Record<string, string> = {
  EXECUTING: '执行中',
  DONE: '已完成',
  FAILED: '失败',
  REJECTED: '已拒绝',
  REVOKED: '已撤回',
  REVOKING: '撤回中',
  REVOKE_FAILED: '撤回失败'
};
function myActionStatusText(status: string): string {
  return MY_ACTION_STATUS_TEXT[status] ?? status ?? '—';
}
async function loadMyActions() {
  const seq = ++myActionsSeq;
  myActionsLoading.value = true;
  myActionsError.value = '';
  try {
    const res = await listActions({});
    if (seq !== myActionsSeq) return;
    const rows = unwrap<AssistantAction[]>(res);
    myActionsRows.value = Array.isArray(rows) ? rows : [];
  } catch (e: any) {
    if (seq !== myActionsSeq) return;
    myActionsRows.value = [];
    myActionsError.value = String(e?.msg || e?.message || '写操作记录读取失败');
  } finally {
    if (seq === myActionsSeq) myActionsLoading.value = false;
  }
}
function openMyActions() {
  moreOpen.value = false;
  myActionsOpen.value = true;
  void loadMyActions();
}
function onMoreDocClick(e: Event) {
  if (!moreOpen.value) return;
  if (e.target instanceof Element && e.target.closest('.main-more-wrap')) return;
  moreOpen.value = false;
}
function pickTaskView(k: TaskView) {
  taskFilter.value = k;
  taskFilterOpen.value = false;
}
/** Q10-19：切换排序 → 回到第一页并按新 sort 重拉（服务端排序） */
function pickSort(k: ConversationSortKey) {
  taskFilterOpen.value = false;
  if (convSort.value === k) {
    return;
  }
  convSort.value = k;
  convPageNum.value = 1;
  convLoadInFlight = null;
  void loadConversations();
}
function onDocPointerDown(e: Event) {
  if (convMenu.value) {
    const menu = convMenuEl.value;
    if (!menu || !(e.target instanceof Node) || !menu.contains(e.target)) {
      closeConvMenu();
    }
  }
  if (userMenuOpen.value) {
    const wrap = userMenuEl.value;
    if (!wrap || !(e.target instanceof Node) || !wrap.contains(e.target)) {
      closeUserMenu();
    }
  }
  if (!taskFilterOpen.value) {
    return;
  }
  const wrap = filterWrapEl.value;
  if (wrap && e.target instanceof Node && wrap.contains(e.target)) {
    return;
  }
  taskFilterOpen.value = false;
}
const agentGroups = computed(() => {
  if (taskFilter.value === 'archived') {
    return [];
  }
  const act = filtered.value.filter((c) => c.status !== 'ARCHIVED');
  if (taskFilter.value === 'pinned') {
    const list = act.filter((c) => pins.value.includes(String(c.id)));
    return list.length ? [{ key: '已置顶', items: list }] : [];
  }
  if (taskFilter.value === 'unread') {
    const list = filterUnreadConversations(act);
    return list.length ? [{ key: '未读', items: list }] : [];
  }
  if (taskFilter.value === 'running') {
    const list = act.filter((c) => rowStatus(c) === 'answering');
    return list.length ? [{ key: '进行中', items: list }] : [];
  }
  return grouped.value;
});
/* 项目工作区 F3：项目任务（folderId 非空 / folderTask==='1'）统一由 FolderProjectTree 呈现（懒加载列表），
   下方 displayGroups 只放未归项目的普通任务；筛选视图沿用 agentGroups 平铺。 */
const displayGroups = computed(() => (props.variant === 'agent' ? agentGroups.value : grouped.value));
const displayArchived = computed(() =>
  props.variant === 'agent' ? (taskFilter.value === 'archived' ? archived.value : []) : archivedExpanded.value
);
const agentTaskCount = computed(() =>
  taskFilter.value === 'archived'
    ? archived.value.length
    : displayGroups.value.reduce((n, g) => n + g.items.length, 0)
);
const emptyList = computed(() => {
  if (displayGroups.value.length > 0 || displayArchived.value.length > 0) {
    return false;
  }
  if (props.variant === 'agent' && taskFilter.value === 'recent') {
    // 左栏项目树里有项目（或项目列表还没读回来）就不算空
    if (folderWorkspace.folders.length > 0) return false;
    if (!folderWorkspace.loaded && folderWorkspace.loading) return false;
  }
  return true;
});
/** 批A 审查回修 P1-2：分组日界改北京自然日（与 relTime 同口径）；Q10-19 起分组到周/月走 conversationTimeGroup */
/** 批A Q12（拍板 2026-10-11）：与抽屉 fpDayTime 一并收敛到共用 relTime（修无时区串
 *  本地解析负差恒「刚刚」+ 补「X 分钟前」档），两宿主口径单一真源 */
function dayTime(t?: string): string {
  // 读一下 tick 让模板在分钟级刷新时重渲染（否则「刚刚」能挂一整天）
  void nowTick.value;
  return relTime(t);
}
/** 批D Q11-A：侧栏行首状态槽（单槽互斥）。answering 只认生产相位
 *  （thinking/acting/writing）——done/error/waiting 时 sending 可能还没翻 false（收尾落账
 *  窗口），照转就是 lobehub masked-tail 教训的「内容停了圈还在转」；waiting=等用户确认卡不转。
 *  Q4（业务批4，dsflash P2 回修）：刷新后本地 sending/turns 已丢，吃后端瞬态 running
 *  （RUNNING 中的 run 存在即标"正在回答…"，与抽屉 watchRemoteRun 同源） */
function rowStatus(c: AssistantConversation): 'answering' | 'error' | 'ok' {
  const last = c.threadId === state.threadId ? state.turns[state.turns.length - 1] : null;
  if (state.sending && c.threadId === state.threadId) {
    if (last && (last.phase === 'thinking' || last.phase === 'acting' || last.phase === 'writing')) {
      return 'answering';
    }
  }
  if (c.threadId === state.threadId && last?.phase === 'error') {
    return 'error';
  }
  // Q4 甲（2026-11-07）：本地已终态时，旧列表里的 running 不顶回转圈（服务端收尾有延迟）
  const localTerminal = !!last && ['done', 'stopped', 'waiting'].includes(last.phase);
  if (c.running && !localTerminal) {
    return 'answering';
  }
  return 'ok';
}

/* ===== 右栏：单例 store 接管（与抽屉同一状态机；批A0 架构兑现） ===== */
const {
  state,
  cur,
  send,
  stop,
  resumeStreamingPlaceholder,
  removeElicitationCard,
  finishAskUserCard,
  resumeSay,
  resolveHitl,
  setAutoLevel,
  queueEdit,
  queueEditSubmit,
  queueEditCancel,
  queueMove,
  queueGo,
  queueDrop,
  queueResume,
  gateOk,
  rebuildFromHistory,
  earliestHistoryId,
  prependEarlierHistory,
  recoverInterrupt,
  newSession,
  loadTodo,
  branchFrom,
  restoredFromStorage
} = getAssistant(userStore.userId);
/** Q10-06：刷新恢复的 threadId 若不在首屏 50 条里，由 doLoadConversations 拉回历史或清成新草稿 */
let pendingRestoreThread = restoredFromStorage ? state.threadId : '';
/* G11（2026-12-01 查漏板）：长会话只载入尾部 100 条——顶部「加载更早的消息」按最早一条 id 向前
 * 翻一页（100 条）并前插重放。逻辑与守卫在 useEarlierMessages，这里只把宿主能力接进去。 */
const { earlierBusy, hasEarlier, applyHistory, resetEarlierState, loadEarlier } = useEarlierMessages({
  state,
  hasVolatilePlanState: () => getAssistant(userStore.userId).hasVolatilePlanState(),
  rebuildFromHistory,
  earliestHistoryId,
  prependEarlierHistory
});
/** B1（2026-12-16）：生成中切会话/新建先弹确认，确认后 stop 一次并给「已中断」回执 */
const interruptGuard = createInterruptGuard({
  getSending: () => state.sending,
  getThreadId: () => state.threadId,
  confirm: (opts) =>
    ElMessageBox.confirm(opts.message, opts.title, {
      confirmButtonText: opts.confirmButtonText,
      cancelButtonText: opts.cancelButtonText,
      type: opts.type
    }),
  stop: (pauseQueue) => stop(pauseQueue),
  notify: (text, kind) => pushToast(text, kind)
});
/** B2（2026-12-16）：打开会话加载历史期间 opening=true，发送闸与加载骨架共用它 */
const openingGuard = createOpeningGuard<AssistantConversation>({
  setOpening: (o) => {
    state.opening = o;
  },
  getSelection: () => ({ selected: selected.value, selectedId: selectedId.value }),
  setSelection: (s, id) => {
    selected.value = s;
    selectedId.value = id;
  }
});
// 单例多宿主绑定：会话页在场时草稿/toast/鉴权提示归本页（离开页面不清状态——单例池跨路由存续）
// H8：持有绑定引用——unbind 按身份弹，抽屉还开着时本页卸载不再误弹抽屉的绑定
const hostBinding: AssistantBindings = {
  onToast: (t: string) => pushToast(t),
  onAuthFailure: () => ElMessage.warning('登录已过期，请重新登录后再使用助手'),
  getDraft: () => composerRef.value?.draftText ?? '',
  clearDraft: () => composerRef.value?.clearDraft()
};
getAssistant(userStore.userId).bind(hostBinding);

// ===== 右侧文件栏（写文件拍板板 Q11 / Q12 / Q14，2026-12-04） =====
// 宿主职责：注册清单加载器、跟会话切换、把本轮写入结果同步进清单、按需拉内容 / 版本 / 恢复。
// 「拉内容」的状态口径（序号、换文件清空、从干净状态开始）在 filePanelLoader 里，那里有行为用例（多审二轮第 2 席 S2-2）
const fpLoader = createFileContentLoader({
  fetch: async (threadId, path, version) => {
    // 版本列表拿不到时降级成「不可翻页」，不连累正文
    const [content, versions] = await Promise.all([
      getWorkspaceFileContent(threadId, path, version),
      listWorkspaceFileVersions(threadId, path).catch(() => [] as WorkspaceFileVersionVo[])
    ]);
    return { content, versions };
  },
  errorMessage: (e, fallback) => fileErrorMessage(e, fallback)
});
const { content: fpContent, versions: fpVersions, loading: fpLoading, error: fpError } = fpLoader;
/** ≥1280 常驻右栏 400px；更窄退成 88% 抽屉（板 Q11） */
const mqFpWide = window.matchMedia('(min-width: 1280px)');
const fpWide = ref(mqFpWide.matches);
const syncFpWide = (e: MediaQueryListEvent) => {
  fpWide.value = e.matches;
};
mqFpWide.addEventListener('change', syncFpWide);
const fpDrawer = computed({
  get: () => !fpWide.value && filePanel.state.open,
  set: (v: boolean) => {
    if (!v) {
      filePanel.close();
    }
  }
});
/** Q9-1：右栏宽度由文件栏拖宽后写进 filePanel.state.width，这里把它接到让位计算用的 --fp-w 上 */
/** 拖宽也要给正文留活路：按 .main 的实际宽度算上限，不按视口（2026-12-06 12 机器实测 520px 时标题已被挤变形） */
const mainRef = ref<HTMLElement | null>(null);
const mainWidth = ref(0);
let mainRO: ResizeObserver | null = null;
const FP_MIN_CHAT = 360;
const fpMaxWidth = computed(() => (mainWidth.value > 0 ? Math.max(240, mainWidth.value - FP_MIN_CHAT) : 720));
/** Q10-25：窗口变窄自动收起右栏 / 左栏（只监听 window resize；只收不放；右栏只隐藏容器不关页签） */
const sidePaneVisible = computed(() => fpWide.value && filePanel.state.open);
const sidePaneActiveWidth = computed(() =>
  sidePaneVisible.value ? Math.min(filePanel.state.width, fpMaxWidth.value) : 0
);
function onWindowResize() {
  const el = mainRef.value;
  if (!el) return;
  const result = resolveResizeAutoCollapse({
    mainWidth: el.clientWidth,
    sidePaneOpen: sidePaneVisible.value,
    sidePaneWidth: sidePaneActiveWidth.value,
    sidebarCollapsed: sideCollapsed.value,
    isMobile: isMobile.value
  });
  if (result.collapseSidePane) {
    // 只隐藏容器：保留 mode/path 与页签状态（清空路径的关闭方法会丢页签上下文，不能在这里用）
    filePanel.state.open = false;
  }
  if (result.collapseSidebar) {
    sideCollapsed.value = true;
  }
}
onMounted(() => window.addEventListener('resize', onWindowResize));
onBeforeUnmount(() => window.removeEventListener('resize', onWindowResize));
onMounted(() => {
  const el = mainRef.value;
  if (!el) {
    return;
  }
  mainWidth.value = el.clientWidth;
  mainRO = new ResizeObserver(() => {
    mainWidth.value = mainRef.value?.clientWidth ?? 0;
  });
  mainRO.observe(el);
});
onBeforeUnmount(() => {
  mainRO?.disconnect();
  mainRO = null;
});
const fpVars = computed<Record<string, string>>(() => {
  if (!(fpWide.value && filePanel.state.open)) {
    return {};
  }
  // 存的还是用户拖出来的宽度；窗口不够宽时按上限收窄，别把正文挤没
  return { '--fp-w': `${Math.min(filePanel.state.width, fpMaxWidth.value)}px` };
});

/* ── 2026-12-28 拍板 Q1 案 1：右栏页签栏沙箱状态标签 ─────────────────────────
   从 FilePanel 提升到宿主：桌面常驻栏与手机抽屉共用一份状态，只请求一次；
   加载中 / 失败 / 未知状态为 null（不渲染标签，不闪假状态）。 */
const sandboxBadge = ref<SandboxBadgeModel | null>(null);
let sandboxSeq = 0;
let sandboxUnmounted = false;
async function refreshSandboxBadge(): Promise<void> {
  const seq = ++sandboxSeq;
  try {
    const status = await getSandboxMemberStatus();
    if (sandboxUnmounted || seq !== sandboxSeq) {
      return;
    }
    sandboxBadge.value = sandboxBadgeModel(status);
  } catch {
    if (sandboxUnmounted || seq !== sandboxSeq) {
      return;
    }
    sandboxBadge.value = null;
  }
}
// 面板打开 / 切会话时刷新；面板关闭清空并作废迟到回包
watch(
  () => (filePanel.state.open ? `1:${state.threadId || ''}` : ''),
  (key, old) => {
    if (!key) {
      sandboxSeq++;
      sandboxBadge.value = null;
      return;
    }
    if (key !== old) {
      sandboxBadge.value = null;
      void refreshSandboxBadge();
    }
  },
  { immediate: true }
);
/** 2026-12-28 拍板 Q1 案 1：沙箱不可用「去设置」→ 现有设置页沙箱环境分节 */
function onSandboxSettings(): void {
  router.push('/agent/settings?s=runtime');
}
/** 2026-12-28 拍板 Q1 案 1：文件面板空态「上传附件」→ 复用 Composer 现有附件上传通道 */
function onFpUpload(): void {
  composerRef.value?.pickFile();
}

filePanel.registerLoaders({ list: listWorkspaceFiles });
filePanel.setHosted(true);
// 告诉本组件树里的确认卡 / 文件卡：这里有文件栏宿主（壳层抽屉那边 provide(false)）
provide(FILE_PANEL_HOST, true);
onBeforeUnmount(() => {
  filePanel.setHosted(false);
  mqFpWide.removeEventListener('change', syncFpWide);
  mqNarrowTeam.removeEventListener('change', syncNarrowTeam);
  sandboxUnmounted = true;
  sandboxSeq++;
});

// Q13（2026-12-15 拍板）：草稿 threadId 在首次上传前会由 Composer 调 createDraftConversation 落库
// （state.draftCreated=true）；落库后同一个 threadId 可正常拉文件清单/传会话文件夹，不再一律映射空串。
// 未落库的纯草稿仍映射空串（会话行不存在必 404）；发送中只挂 threadId 不拉清单，等 sending 结束再补。
watch(
  () => [state.draftMode && !state.draftCreated ? '' : state.threadId, state.sending] as const,
  ([id, sending]) => filePanel.setThread(id, { eagerList: !sending }),
  { immediate: true }
);

/** 会写文件的工具：写 / 改 + 文档工具箱（写文件总板 v1.2 Q6-1：另存的新文件同样要进清单和右栏） */
function isFileWriteStep(name: string | undefined): boolean {
  return name === 'write_file' || name === 'edit_file' || name === 'doc_toolbox';
}

/** 本轮 / 历史回合里已完成的写文件结果 → 清单一行（工具返回的真数，不另查库） */
function fpVoOf(parsed: { path: string; name?: string; bytes?: number; lines?: number; version?: number; modifiedAt?: number }): WorkspaceFileVo {
  return {
    path: parsed.path,
    name: parsed.name ?? parsed.path.split('/').pop() ?? parsed.path,
    ext: extOf(parsed.path),
    bytes: parsed.bytes ?? 0,
    lines: parsed.lines ?? 0,
    version: parsed.version ?? 1,
    modifiedAt: parsed.modifiedAt ?? Date.now()
  };
}
const fpSeenSteps = new Set<string>();
/** 已完成的写文件步骤数（只在这个数变化时扫一遍；流式每帧都扫全量会白烧 CPU） */
const fpDoneCount = computed(() =>
  state.turns.reduce(
    (n, t) => n + (t.steps ?? []).filter((s) => s.status === 'ok' && isFileWriteStep(s.name) && s.resultFull).length,
    0
  )
);
function syncFpFromTurns(): void {
  for (const t of state.turns) {
    for (const s of t.steps ?? []) {
      if (s.status !== 'ok' || !isFileWriteStep(s.name) || !s.resultFull || fpSeenSteps.has(s.id)) {
        continue;
      }
      fpSeenSteps.add(s.id);
      const parsed = parseFileResult(s.resultFull);
      if (parsed) {
        // 清单刷新、文件栏正停在这个文件上时换成刚写的那一版（含「即将写入」→ 落盘版），都在状态机里
        void filePanel.onFileWritten(fpVoOf(parsed));
      }
    }
  }
}
watch(fpDoneCount, () => syncFpFromTurns(), { immediate: true });

/** 已收尾的写文件确认卡（点过取消 / 写入失败 / resume 被拒后重问都会经过 done）：
 *  文件栏若还停在它那张卡的「即将写入」上，说明没写成——状态机负责收起 */
const fpDoneCardIds = computed(() =>
  state.turns
    .filter((t) => t.hitl && t.hitl.cardState === 'done' && isFileWriteStep(t.hitl.toolName))
    .map((t) => String(t.hitl?.interruptId ?? ''))
    .filter(Boolean)
);
watch(fpDoneCardIds, (ids) => filePanel.settleIfUnwritten(ids), { immediate: true });

/** 项目任务里文件清单数量变了（助手写文件 / 删除 / 回收站恢复 / 上传）：顶行项目栏的「N 个文件」跟着重拉，
 *  别让右栏 4 个、顶行还写 3 个（阶段 5 真机读图发现）；草稿不归属项目，不拉 */
watch(
  () => filePanel.state.files.length,
  () => {
    const fid = folderWorkspace.currentFolderId;
    if (fid && !folderWorkspace.draftMode) {
      void folderWorkspace.getInfo(fid, { force: true });
    }
  }
);

/** 文件栏停在什么上变了（文件 / 版本 / 模式 / 同一个文件又被写了一次）就重拉一次内容；
 *  每次都把文件栏现状整个交给加载器——迟到的结果、迟到的错误由它按序号作废 */
async function loadFpContent(): Promise<void> {
  await fpLoader.load(filePanel.state);
}
// contentTick：文件栏正停着的文件又被写了一次（文件 / 版本 / 模式都没变），也要重拉
watch(
  () => [filePanel.state.mode, filePanel.state.path, filePanel.state.version, filePanel.state.contentTick],
  () => void loadFpContent(),
  { immediate: true }
);

function onFpRetry() {
  void filePanel.refreshList();
  void refreshSandboxBadge();
}

// ===== WP-E：子智能体目录 / 只读子会话（仅 agent 工作台启用；会话页传空线程即停轮询） =====
const subagentThreadId = computed(() => (props.variant === 'agent' ? state.threadId || '' : ''));
const subagentPolling = useSubagentPolling(subagentThreadId);

// 轮询在无活跃子体且无打开页签时停表；本轮新出现 dispatch_subagent 结果（含新建会话：
// 首轮目录请求早于会话落库 404 后已停表）时按 runId 变化立刻唤醒一轮，否则摘要行详情与
// 活跃中胶囊永远停在静态/缺失状态（2026-12-19 12 活体实测）。
const dispatchRunIds = computed(() => dispatchRunIdsFromTurns(state.turns).join('|'));
watch(dispatchRunIds, (ids) => {
  if (ids) {
    subagentPolling.refresh();
  }
});

/** 是否是当前会话专家团最近一次开团的成员 run（390 抽屉只接管团队成员，普通子体行为不变） */
function isTeamMemberRun(runId: string): boolean {
  const run = latestTeamRun();
  if (!run) return false;
  const id = String(runId || '');
  return !!id && (run.members ?? []).some((m) => String(m.runId) === id);
}

/** Q10-14：+ 面板「会话」段点某会话 → 列表有行直接开；首屏 50 条外先按 threadId 拉回再开 */
async function onOpenConversationFromAddMenu(threadId: string) {
  const id = String(threadId || '').trim();
  if (!id || id === state.threadId) return;
  let row: AssistantConversation | null = conversations.value.find((c) => String(c.threadId) === id) ?? null;
  if (!row) {
    try {
      const res = (await getConversationByThreadSilent(id)) as unknown as
        | { data?: AssistantConversation }
        | AssistantConversation;
      const data = (res as { data?: AssistantConversation })?.data ?? (res as AssistantConversation);
      if (data && typeof data === 'object' && String(data.threadId ?? '') === id) {
        row = data;
      }
    } catch {
      row = null;
    }
  }
  if (!row) {
    pushToast('会话不存在或暂时打不开', 'err');
    return;
  }
  if (!conversations.value.some((c) => String(c.threadId) === String(row!.threadId))) {
    conversations.value = [row, ...conversations.value];
  }
  await openConversation(row);
}

/** 右栏整体打开（不清文件页签与预览状态；仅把容器翻出来，供目录/子会话/计划页签直达） */
function ensureSidePaneOpen() {
  if (!filePanel.state.open) {
    filePanel.state.open = true;
  }
}

/** Q10-15：文件变更胶囊明细点击 → 右栏审查页签直达该文件的改动 */
function onOpenFileDiff(path: string) {
  if (!path) return;
  ensureSidePaneOpen();
  siderTabs.show('review');
  filePanel.openReview();
}

/** Q10-10：打开/复用文件页签并让 FilePanel 拉对应文件 */
function openFileTab(path: string, version?: number | null) {
  if (!path) return;
  siderTabs.openFile(path, { version: version ?? null });
  filePanel.openSaved({ path, version: version ?? null });
}

/** Q10-11：打开计划完整详情页签 */
function openPlanDetail(item: PlanDirectoryItem) {
  if (!item?.key) return;
  ensureSidePaneOpen();
  siderTabs.openPlan(item.key, { label: item.title || '计划' });
}

watch(
  () => planOpenBus.state.seq,
  () => {
    const planId = planOpenBus.state.planId;
    if (!planId) return;
    const item = planDirectory.value.find((p) => p.planId === planId);
    if (item) openPlanDetail(item);
  }
);

/** 摘要行 / 活动胶囊点开子体：桌面确保右栏宿主打开再切到该 run 的只读页签；<768px 团队成员走全屏成员抽屉 */
function onOpenSubagent(runId: string) {
  if (!runId) {
    return;
  }
  if (isNarrowTeam.value && isTeamMemberRun(runId)) {
    memberDrawerRunId.value = runId;
    siderTabs.openChild(runId, { label: subagentStore.findRun(runId)?.name });
    return;
  }
  if (!filePanel.state.open) {
    filePanel.openList();
  }
  const run = subagentStore.findRun(runId);
  siderTabs.showChild(runId, { label: run?.name });
}

/** 胶囊底部「子智能体目录 · N ›」→ 右栏目录页签 */
function openSubagentDirectory() {
  if (!filePanel.state.open) {
    filePanel.openList();
  }
  siderTabs.show('directory');
}

/** 右栏顶层「文件 / 审查」页签由 FilePanel 内部触发回写（embedded 模式） */
function onSideTab(tab: 'files' | 'review') {
  siderTabs.show(tab);
}

/** 活动胶囊行尾「停止」→ 停止接口 + 人话提示 + 立即刷新目录；done(ok) 告诉胶囊行请求结果（失败时放开按钮） */
async function onStopSubagent(runId: string, done?: (ok: boolean) => void) {
  if (!runId || !state.threadId) {
    done?.(false);
    return;
  }
  let ok = false;
  try {
    const res = await stopSubagentRun(runId, state.threadId);
    ok = true;
    ElMessage.success(res?.message || '已停止子智能体');
  } catch (e) {
    ElMessage.error(await fileErrorMessage(e, '停止失败，请稍后再试'));
  } finally {
    done?.(ok);
    subagentPolling.refresh();
  }
}
/** 目录「再显示 20 个」：请求结束（成功 / 失败 / 被忽略）由 done 回调放开按钮；轮询层的 loadMoreEnded（拉「已结束」列表的下一页）
 *  自己兜住异常，Promise 一定会完成 */
async function onDirectoryLoadMore(done?: () => void) {
  try {
    await subagentPolling.loadMoreEnded();
  } finally {
    done?.();
  }
}
/* ===== 专家团（第三期，2026-12-24 W4）：会话内计划卡 / 成员运行卡 / 用量卡 / 成员面板 ===== */
/** 390（<768px）成员过程全屏抽屉；桌面 ≥768 仍走并排右栏（WorkspaceSidePane） */
const mqNarrowTeam = window.matchMedia('(max-width: 767px)');
const isNarrowTeam = ref(mqNarrowTeam.matches);
const syncNarrowTeam = (e: MediaQueryListEvent) => {
  isNarrowTeam.value = e.matches;
};
mqNarrowTeam.addEventListener('change', syncNarrowTeam);
const memberDrawerRunId = ref('');
function closeMemberDrawer() {
  const id = memberDrawerRunId.value;
  memberDrawerRunId.value = '';
  if (id) siderTabs.closeChild(id);
}

let teamSyncSeq = 0;

const latestTeamPlanTurn = computed(() => {
  for (let i = state.turns.length - 1; i >= 0; i--) {
    if (state.turns[i].teamPlan) return state.turns[i];
  }
  return null;
});
const latestTeamPlan = computed(() => latestTeamPlanTurn.value?.teamPlan ?? null);

const teamHeader = computed(() => {
  if (!teamInConversation.value || !selectedTeam.value) return null;
  const id = String(selectedTeam.value.id);
  const info = getCachedTeamInfo(id);
  const name = info?.name || selectedTeam.value.name || '专家团';
  const leadName = info?.leadName || selectedTeam.value.leadName || '';
  const memberCount =
    info?.memberCount ?? selectedTeam.value.memberCount ?? selectedTeam.value.memberNames?.length ?? 0;
  return { name, sub: `主理人 ${leadName || '—'} · ${memberCount} 位成员` };
});

/** 计划卡（待确认 / 刚取消回执；历史刷新没有 CUSTOM 记忆时用轮询到的 pending_confirm 运行重建） */
const teamPlanCard = computed<{
  teamRunId: string;
  teamId: string;
  teamName: string;
  leadName: string;
  members: ExpertTeamRunPlanStepVo[];
  cardStatus: ExpertTeamRunStatus;
  adjustRequested: boolean;
} | null>(() => {
  const plan = latestTeamPlan.value;
  const run = latestTeamRun();
  const cachedLead = (id: string | number | null | undefined) =>
    getCachedTeamInfo(id)?.leadName || selectedTeam.value?.leadName || '';
  if (plan && plan.status === 'pending') {
    // 轮询已看到同一条开团记录离开 pending_confirm（另一标签页取消 / 已确认）→ 以服务端状态为准
    const syncedStatus = run && String(run.id) === plan.teamRunId ? run.status : null;
    if (!syncedStatus || syncedStatus === 'pending_confirm') {
      return {
        teamRunId: plan.teamRunId,
        teamId: plan.teamId,
        teamName: plan.teamName,
        leadName: plan.leadName || cachedLead(plan.teamId),
        members: plan.members,
        cardStatus: 'pending_confirm',
        adjustRequested: !!plan.adjustRequested
      };
    }
    if (syncedStatus === 'cancelled') {
      return {
        teamRunId: plan.teamRunId,
        teamId: plan.teamId,
        teamName: plan.teamName,
        leadName: plan.leadName || cachedLead(plan.teamId),
        members: plan.members,
        cardStatus: 'cancelled',
        adjustRequested: false
      };
    }
  }
  if (plan && plan.status === 'cancelled') {
    return {
      teamRunId: plan.teamRunId,
      teamId: plan.teamId,
      teamName: plan.teamName,
      leadName: plan.leadName || cachedLead(plan.teamId),
      members: plan.members,
      cardStatus: 'cancelled',
      adjustRequested: false
    };
  }
  if (!plan && run && run.status === 'pending_confirm') {
    const fromRun: ExpertTeamRunPlanStepVo[] = run.plan?.members?.length
      ? run.plan.members
      : (run.members ?? []).map((m) => ({
          expertId: m.expertId,
          name: m.name,
          color: m.color ?? null,
          icon: m.icon ?? null,
          task: m.task,
          version: null
        }));
    if (fromRun.length > 0) {
      return {
        teamRunId: String(run.id),
        teamId: String(run.teamId ?? ''),
        teamName: run.teamName || '专家团',
        leadName: cachedLead(run.teamId),
        members: fromRun,
        cardStatus: 'pending_confirm',
        adjustRequested: false
      };
    }
  }
  return null;
});

/** 运行卡：没有计划卡要展示时的最新一条开团记录（取消回执已由计划卡承接，不再出成员行） */
const teamRunCard = computed<ExpertTeamRunVo | null>(() => {
  if (teamPlanCard.value) return null;
  return latestTeamRun();
});
const teamRunLeadName = computed(() => {
  const run = teamRunCard.value;
  if (!run) return selectedTeam.value?.leadName || '';
  return getCachedTeamInfo(run.teamId)?.leadName || selectedTeam.value?.leadName || '';
});

/** 汇总消息刷新：只重拉消息与问题行并回放，不碰输入框草稿；失败返回 false 由轮询重试（最多 3 次） */
async function refreshTeamSummary(_run: ExpertTeamRunVo): Promise<boolean> {
  const tid = state.threadId;
  const fallbackRow = conversations.value.find((c) => c.id !== 'tmp' && c.threadId === tid);
  const convId = selected.value?.id && selected.value.id !== 'tmp' ? selected.value.id : fallbackRow?.id ?? null;
  if (!tid || convId === null || convId === 'tmp') return false;
  try {
    const [msgs, issues] = (await Promise.all([
      listMessages(convId, { limit: 100, tail: true }),
      listConversationIssues(convId).catch(() => null)
    ])) as unknown as [
      { data?: Array<{ role: string; content: string; totalTokens?: number; endReason?: string | null }> },
      { data?: AssistantRunIssue[] } | null
    ];
    if (state.threadId !== tid) return false;
    // 正在流式输出新回合时不用 DB 快照重建 turns，留给轮询下一轮重试
    if (state.sending) return false;
    applyHistory((msgs?.data ?? []) as HistoryRow[], tid, issues?.data ?? [], convId);
    return true;
  } catch {
    return false;
  }
}

/** 会话内开团记录轮询：启用条件 = 非草稿 + 线程存在 + 该会话绑团或本页出现过计划事件 */
useTeamPolling(() => state.threadId, {
  enabled: () =>
    !state.draftMode && !!state.threadId && (teamInConversation.value || state.turns.some((t) => !!t.teamPlan)),
  onSummaryReady: refreshTeamSummary
});

/** 打开已有会话后按 by-thread.teamId 恢复团徽标（字段可选；失败不拦会话打开） */
async function syncConversationTeam(threadId: string) {
  const seq = ++teamSyncSeq;
  selectTeam(null);
  setTeamInConversation(false);
  try {
    const res = await getConversationByThread(threadId);
    if (seq !== teamSyncSeq || state.threadId !== threadId) return;
    const tid = res?.data?.teamId;
    if (tid === null || tid === undefined || String(tid) === '') return;
    setTeamInConversation(true);
    selectExpert(null);
    setExpertInConversation(false);
    try {
      const listRes = await listExpertTeams();
      if (seq !== teamSyncSeq || state.threadId !== threadId) return;
      const list = unwrapTeamList(listRes).items;
      cacheTeams(list);
      const hit = list.find((t) => String(t.id) === String(tid));
      selectTeam(hit ? toTeamPick(hit) : { id: String(tid), name: '专家团', color: null });
    } catch {
      if (seq === teamSyncSeq && state.threadId === threadId) {
        selectTeam({ id: String(tid), name: '专家团', color: null });
      }
    }
  } catch {
    /* 字段可选 / 请求失败：保持现状，不打断会话打开 */
  }
}

/** 新计划事件到达（含刷新后重建）时立即拉一次运行列表，并让成员目录按本次开团过滤 */
const teamPlanRunKey = computed(() => teamPlanCard.value?.teamRunId || '');
watch(teamPlanRunKey, (id) => {
  if (id) refreshTeamRuns();
});
watch(
  [teamInConversation, () => latestTeamRun()?.id ?? ''],
  () => {
    siderTabs.setTeamFilter(teamInConversation.value ? (latestTeamRun()?.id ?? null) : null);
  },
  { immediate: true }
);

function onTeamPlanStatus(status: ExpertTeamRunStatus, run: ExpertTeamRunVo | null) {
  const turn = latestTeamPlanTurn.value;
  if (turn?.teamPlan) {
    turn.teamPlan.status = status as typeof turn.teamPlan.status;
  }
  if (run) upsertTeamRun(run);
  if (status === 'running') setTeamInConversation(true);
  refreshTeamRuns();
  subagentPolling.refresh();
}

/** 改计划：不发任何请求，只聚焦输入框 + 预填「请调整派工计划：」；卡片保持并标注等待重新出计划 */
function onTeamPlanAdjust(teamRunId: string) {
  const turn = [...state.turns].reverse().find((t) => t.teamPlan?.teamRunId === teamRunId);
  if (turn?.teamPlan) turn.teamPlan.adjustRequested = true;
  // 草稿为空才预填，避免覆盖用户已经打好的内容
  if (!composerRef.value?.draftText?.trim()) {
    composerRef.value?.setDraft('请调整派工计划：');
  }
  composerRef.value?.focus();
}

/** 答案区板 Q5-1（2026-12-17）：文件/审查行「引用」→ 输入框上方引用条 */
function onFpQuote(ref: FileQuoteRef) {
  composerRef.value?.addFileQuote(ref);
}

function onToggleFiles() {
  if (filePanel.state.open) {
    filePanel.close();
  } else {
    siderTabs.show('files');
    filePanel.openList();
  }
}
function onFpPick(path: string) {
  openFileTab(path);
}
/** Q1（板上原型 ppBack）：预览头返回箭头回到本会话文件清单 */
function onFpBack() {
  filePanel.openList();
  siderTabs.show('files');
}
function onFpVersion(version: number) {
  const path = filePanel.state.path;
  if (path) {
    openFileTab(path, version);
  }
}
function onFpDownload() {
  const s = filePanel.state;
  if (s.path) {
    void downloadSessionFile(s.threadId, s.path, s.version);
  }
}
/** Q6-1（2026-12-07）：历史版本弹窗里的「下载」——下指定那一版，不动当前正在看的那版 */
function onFpVersionDownload(version: number) {
  const s = filePanel.state;
  if (s.path) {
    void downloadSessionFile(s.threadId, s.path, version);
  }
}
async function onFpRestore() {
  const s = filePanel.state;
  if (!s.threadId || !s.path || !s.version) {
    return;
  }
  const version = s.version;
  // 板 Q14-1（验收行 8）：恢复也是一次写入，先弹系统确认框；写回前照样留底。
  try {
    await ElMessageBox.confirm(
      `把「${s.path}」恢复成第 ${version} 版？当前内容会先留一份底，恢复错了还能再恢复回来。`,
      '恢复成这版？',
      { type: 'warning', confirmButtonText: '恢复成这版', cancelButtonText: '取消' }
    );
  } catch {
    return; // 用户取消 / 关闭确认框：什么都不做
  }
  try {
    await restoreWorkspaceFile(s.threadId, s.path, version);
    ElMessage.success(`已恢复成第 ${version} 版（当前内容先留了底）`);
    await filePanel.refreshList();
    // 恢复=写回成新版本；回到「当前版」看结果
    openFileTab(s.path);
    await loadFpContent();
  } catch (e) {
    ElMessage.error(await fileErrorMessage(e, '恢复失败，请稍后再试'));
  }
}

/** 批3.6：agent 工作台空态（与 intro 槽位同一判据，另加 variant 闸门）。
 *  命中时：会话区让位、标题条收起、进门内容 + 输入框作为一组居中——
 *  旧版这里是被两块欢迎卡叠着挤到只剩 42% 的那条 243px 缝。 */
/** 批3.6：agent 工作台空态（进门内容 + 会话区让位的唯一判据）。
 *  `queue` 也要空：排队中的话下面已经在报「排队 N 条」，不能还算空态；
 *  `sending` 为 true 时同理。会话页 variant=session，这里恒 false。 */
const agEmpty = computed(
  () => props.variant === 'agent' && !selected.value && state.turns.length === 0 && !state.sending && state.queue.length === 0
);
/** Q3-1：非团会话标题旁的只读专家名（团会话已由 teamHeader 展示，不重复加标签） */
const headerExpertLabel = computed(() => {
  if (teamHeader.value || !selectedExpert.value) return '';
  return selectedExpert.value.name || '';
});
/** 2026-12-25 纸墨紧凑版：工作台列宽——草稿/空态 720，进入会话（有轮次）856；输入壳/正文同宽 840 */
const agentColMax = computed(() => (state.turns.length > 0 ? 856 : 720));
/** 左栏底部当前用户：首字圆标（与聊天气泡同口径）+ 身份。
 *  角色只从真实角色码翻译（superadmin→管理员，其余→成员）；昵称本身就叫「管理员」时不再重复，
 *  退回账号名。这里刻意不取租户名——/agent 是独立分区，不经业务壳，tenantName 不会加载，
 *  副行会随进入路径变化；账号名是确定值。 */
const userInitial = computed(() => (userStore.nickname || userStore.name || '我').trim().charAt(0) || '我');
/** 底栏设置：工作台壳进工作台设置页（A 版：技能/工具/审计都在那里）；
 *  会话页（/ai/assistant）沿用旧口径——超管进助手管理，成员进账号设置 */
function openSettings() {
  if (props.variant === 'agent') {
    goWorkspaceSettings();
    return;
  }
  router.push(userStore.roles.includes('superadmin') ? ASSISTANT_ADMIN_PATH : '/user/profile');
}
/** 左栏「设置」= 整页跳转（地址变，浏览器返回可用）；不套业务壳、不新增业务菜单 */
function goWorkspaceSettings() {
  router.push('/agent/settings');
}
/** 停靠区数据源（与抽屉同口径）：最近一张 pending 卡 */
const pendingTurn = computed(() => [...state.turns].reverse().find((t) => t.hitl?.cardState === 'pending') ?? null);
const pendingAsk = computed(() => pendingTurn.value?.hitl ?? null);
/** ZCode 参考模仿 Q2-1（仅 /agent 工作台）：状态胶囊行数据；会话页沿用原单颗待办胶囊 */
const capsuleItems = computed(() =>
  props.variant === 'agent' && !agEmpty.value && !props.noModel
    ? buildStatusCapsules({
        turns: state.turns,
        todoItems: state.todoItems,
        sending: state.sending,
        askPending: !!askCard.value,
        subagentRuns: subagentStore.allRuns()
      })
    : []
);
/** Q7-B：错误/限流/空回答/停止横幅（停在输入框上方）——只对最新一轮生效；
 *  用户关掉后不再弹同一条（同时旧的内联错误卡也不露出，避免「关了又冒出来」） */
const dismissedDock = ref(new Set<string>());
const dockNow = ref(Date.now());
let dockTimer: ReturnType<typeof setInterval> | null = null;
const dockSource = computed(() => buildDockState(state.turns[state.turns.length - 1], ASSISTANT_ISSUE_COPY));
const dockError = computed(() => {
  const s = dockSource.value;
  return s && !dismissedDock.value.has(s.id) ? s : null;
});
const dockRetryLeft = computed(() => {
  const at = dockSource.value?.retryAfterAt;
  if (!at) {
    return 0;
  }
  return Math.max(0, Math.ceil((at - dockNow.value) / 1000));
});
watch(
  () => [dockSource.value?.id ?? '', dockSource.value?.retryAfterAt ?? 0] as const,
  ([id, at]) => {
    if (dockTimer) {
      clearInterval(dockTimer);
      dockTimer = null;
    }
    if (id && at) {
      dockNow.value = Date.now();
      dockTimer = setInterval(() => {
        dockNow.value = Date.now();
        if (dockRetryLeft.value <= 0 && dockTimer) {
          clearInterval(dockTimer);
          dockTimer = null;
        }
      }, 250);
    }
  },
  { immediate: true }
);
onBeforeUnmount(() => {
  if (dockTimer) {
    clearInterval(dockTimer);
    dockTimer = null;
  }
});
function runDockAction(key: DockActionKey) {
  const d = dockError.value;
  if (!d) {
    return;
  }
  if (key === 'retry') {
    if (dockRetryLeft.value > 0 || state.sending) {
      return;
    }
    onSend(d.question, '');
    return;
  }
  if (key === 'resume') {
    onResume();
    return;
  }
  if (key === 'recover') {
    recoverInterrupt();
    return;
  }
  if (key === 'new-session') {
    void onNewSession();
  }
}
function dismissDockError() {
  if (dockError.value) {
    dismissedDock.value = new Set([...dismissedDock.value, dockError.value.id]);
  }
}
/** 最新一张待确认计划（Q5-A：旧卡只读，只有最新一张可操作） */
const pendingPlan = computed(() => latestPendingPlan(state.turns));
const activePlan = computed(() => pendingPlan.value?.plan ?? null);
/** Q10-11：会话全部计划目录（最新在前），右栏「计划」页签与详情页签的数据源 */
const planDirectory = computed(() => collectPlanDirectory(state.turns));
/** Composer 草稿（题四甲：有草稿时不藏输入框，草稿不能丢） */
const draftText = ref('');
/** 草稿作用域：新建态固定 draft（不跟临时 uuid 走），真实会话用 threadId */
const draftScope = computed(() => (state.draftMode ? 'draft' : selected.value?.threadId || state.threadId));
/** 用户点过「忽略」：卡仍留在消息流里可再操作，但输入框先还回来 */
const planCollapsed = ref(false);
/** 卡是否可操作（无反问抢位、有卡号）——生成中也保留，否则第 4 行写一半会被卸载丢字 */
const planCardActionable = computed(() => !!activePlan.value?.planId && !pendingAsk.value);
/** 卡在场（含生成收尾窗口）：输入框立即收起，不留第二块输入区；卡在流未完时只锁「提交」 */
const planCardShown = computed(() => planCardActionable.value);
const planTipShown = computed(() => planCardShown.value && planCollapsed.value);
watch(
  () => activePlan.value?.planId,
  () => {
    planCollapsed.value = false;
  }
);
watch(planCardShown, (v, old) => {
  // 计划决策完成/卡失效后，焦点还给输入框
  if (old && !v && !pendingAsk.value) {
    nextTick(() => composerRef.value?.focus());
  }
});
function expandPlanCard() {
  planCollapsed.value = false;
  // 输入框会被收走：把卡本身滚进视野并接住焦点，别让用户对着没有输入框的页面发呆
  nextTick(() => {
    const id = activePlan.value?.planId;
    const el = id ? (document.querySelector(`.dcs-pfc[data-plan-id="${id}"]`) as HTMLElement | null) : null;
    el?.scrollIntoView({ block: 'nearest' });
    el?.focus({ preventScroll: true });
  });
}
function collapsePlanCard() {
  planCollapsed.value = true;
  nextTick(() => composerRef.value?.focus());
}
/** 停靠区「改一下」：先取消本次确认（cancelled resume 清服务端悬挂），
 *  用户要求进排队，取消轮收尾后自动发出 */
function onDockRevise(m: string) {
  const text = m.trim();
  if (!text) {
    return;
  }
  resolveHitl(false);
  onSend(text, '');
}
// 停靠区收卡后焦点还给输入框（与抽屉同口径）；计划表单卡在消息流里，由卡自己接管焦点
watch(pendingAsk, (v, old) => {
  if (old && !v && !planCardShown.value) {
    nextTick(() => composerRef.value?.focus());
  }
});
const composerRef = ref<InstanceType<typeof Composer>>();
const cautiousReminderRef = ref<InstanceType<typeof CautiousExpertReminder>>();
/** Q6-1：输入框下方灰字「详情 ›」→ 手动打开非模态审慎提醒卡（不受已读限制） */
function openCautiousReminder() {
  cautiousReminderRef.value?.open();
}
/** Q4/Q5：Composer 实时上报的模型状态——当前是否管理员默认 / 默认模型是否可用 */
const composerModelState = ref({ currentIsDefault: false, canUseDefault: false });
function onComposerModelState(s: { currentIsDefault: boolean; canUseDefault: boolean }) {
  composerModelState.value = s;
}
/** Q4：提示卡「换一个模型」→ 只打开输入条模型选择器（不自动重发） */
function onOpenModelPickerFromCard() {
  composerRef.value?.openModelPicker?.();
}
/** Q4：提示卡「用默认模型再问一次」→ 切回管理员默认模型并按原问题重发一次（发送中不重复触发） */
function onRetryWithDefault(q: string) {
  if (!q || state.sending) {
    return;
  }
  composerRef.value?.switchToDefault?.();
  onSend(q, '');
}
const capsuleRef = ref<{ hasOpenPop?: () => boolean; escClosePop?: () => boolean } | null>(null);
// 反问卡答完/超时后把焦点还给输入框（与确认卡同口径；卡与 composer 共用同一块 dock）
watch(askCard, (v, old) => {
  if (old && !v && !pendingAsk.value && !planCardShown.value) {
    nextTick(() => composerRef.value?.focus());
  }
});
/** DP-3：统计面板跳转通道（step-jump/jump-confirm → MsgFlow expose） */
const msgFlowRef = ref<InstanceType<typeof MsgFlow>>();
/** Q2（20261011 拍板A）：todo 清单行跳转目标——清单是会话级而步骤分属各回合，
 *  跨回合取最近一次 todo_write 步骤 id；无（回放/未写过清单）=面板行不可点 */
const todoJumpId = computed(
  () =>
    state.turns
      .flatMap((t) => t.steps)
      .filter((s) => s.name === 'todo_write')
      .at(-1)?.id ?? null
);
const follow = ref(true);
/** 须知门（与 Drawer 同构）：派生态（AU-17）——单例 gatePendQ 非空且未同意即弹，
 * 双宿主不再各持本地 ref（旧路径：打开有消息会话静默置 gateDone，门卡滞留误补发）。
 * keep-alive 缓存下切到别的路由只 deactivate 不卸载：门卡 Teleport 仍挂 body 会与抽屉门卡
 * 同时出现两张（2026-12-26 活体审查 P1）——失活时隐藏，回到本页再交还工作区。 */
const workspaceActive = ref(true);
onActivated(() => {
  workspaceActive.value = true;
});
onDeactivated(() => {
  workspaceActive.value = false;
});
const showGate = computed(() => workspaceActive.value && !state.gateDone && !!state.gatePendQ);
let flowEl: HTMLElement | null = null;
function onScrollLock(el: HTMLElement | null) {
  if (flowEl) {
    flowEl.removeEventListener('scroll', onScrollEvt);
  }
  flowEl = el;
  flowEl?.addEventListener('scroll', onScrollEvt, { passive: true });
}
function onScrollEvt() {
  if (flowEl) {
    follow.value = flowEl.scrollHeight - flowEl.scrollTop - flowEl.clientHeight < 48;
  }
}

/* ===== Q8 消息编辑（板 2026-12-27 Q8 ★ 方案 1，照 ZCode）：只有最后一条用户消息能编辑 ===== */
/** 消息流出不出「编辑」：归档会话只读、没接入模型时不出 */
const editEnabled = computed(() => !state.curConvArchived && selected.value?.status !== 'ARCHIVED' && !props.noModel);
/** 进入编辑：输入框走编辑缓冲载入原消息（引用拆回引用条 + 原消息附件卡片 + 记录里的配置）；当前草稿已整套暂存，取消或提交成功后再放回 */
function onEditBegin(turn: AssistantTurn) {
  if (state.editing?.turnId === turn.id) return;
  void getAssistant(userStore.userId).beginEdit(turn).then((ok) => {
    if (!ok) return;
    composerRef.value?.beginEditInput(turn.question, turn.attachments ?? []);
    nextTick(() => composerRef.value?.focus());
  });
}
function onEditCancel() {
  getAssistant(userStore.userId).cancelEdit();
  // 退出编辑态后把进编辑前暂存的整套草稿放回输入区（字永远不丢）
  composerRef.value?.restoreEditInput();
  nextTick(() => composerRef.value?.focus());
}
async function onEditSubmit(
  q: string,
  stamp = '',
  fwd: Record<string, unknown> = {},
  attachments?: Array<{ name: string; size?: number }>
) {
  const res = await getAssistant(userStore.userId).submitEdit(q, attachments ?? []);
  if (!res.ok) {
    // 后端拦住了：留在编辑态（原因显示在编辑条上），输入区保持编辑内容
    composerRef.value?.editSubmitFailed();
    return;
  }
  // 回退成功才发新消息——仍走 onSend：归档闸 / 须知门 / 专家首条都在那里
  onSend(q, stamp, fwd, attachments && attachments.length ? attachments : undefined);
  // 清掉输入框里刚发出去的那句，再把进编辑前暂存的整套草稿放回输入区（字永远不丢）；须知门挂起时暂存保留，放行后由 clearGateHeld 恢复
  if (state.gateDone) composerRef.value?.finishEditSend(res.stash);
}

/* ===== Q8 会话分享（板 2026-12-27 Q8 ★ 方案 1）：顶栏入口 + 浮层 ===== */
const shareOpen = ref(false);
const shareWrapEl = ref<HTMLElement | null>(null);
/** 只在智能体工作台、打开了真实会话且已有回合时出（草稿 / 空会话没东西可分） */
const shareEnabled = computed(
  () => props.variant === 'agent' && !!selected.value && !agEmpty.value && state.turns.length > 0 && !state.draftMode
);
const shareConvId = computed(() => (selected.value ? String(selected.value.id) : ''));
const shareTitle = computed(() => (selected.value ? displayTitle(selected.value) : ''));
function closeShare() {
  shareOpen.value = false;
}
function onShareDocClick(e: Event) {
  if (!shareOpen.value) return;
  if (e.target instanceof Element && e.target.closest('.share-wrap')) return;
  shareOpen.value = false;
}
/** 勾选面板「定位」：把这一轮滚到眼前（服务端权威序号已在浮层里换算成界面 turnId） */
function onShareLocate(turnId: string) {
  if (turnId) msgFlowRef.value?.jumpToTurn(turnId);
}
watch(
  () => [selected.value?.id ?? '', state.draftMode] as const,
  () => {
    shareOpen.value = false;
  }
);

function onSend(q: string, stamp = '', fwd: Record<string, unknown> = {}, attachments?: Array<{ name: string; size?: number }>) {
  // B2（2026-12-16）：会话历史还在加载时，发送入口一律拦下（不带旧 threadId 发出去）
  if (shouldBlockSendForOpening(state.opening)) {
    pushToast(OPENING_BLOCKED_MSG, 'info');
    return;
  }
  // 归档会话前端拦截（批H P1-2；后端 ensureConversation 同口径 403 双保险）；
  // curConvArchived=单例闸（AU-36：抽屉打开的归档会话切到本页也拦）
  if (state.curConvArchived || selected.value?.status === 'ARCHIVED') {
    ElMessage.warning('该会话已归档（只读回放），请先在左侧「已归档」里恢复再发消息');
    return;
  }
  // 平台转向 STEP 3：没接入模型——输入框已收起，这里是历史会话里的「重发 / 追问」等旁路的兜底
  if (props.noModel) {
    ElMessage.warning('还没接入模型，接好之后才能对话');
    return;
  }
  follow.value = true;
  if (!state.gateDone) {
    // 门卡挂起期间未发出的请求级标记（思考档位/模型 pin/技能/戳）先暂存，放行时原样重发；
    // 专家/专家团仍按放行时的草稿态合并（见 onGateOk）
    gatePending.fwd = { ...fwd };
    gatePending.stamp = stamp;
    state.gatePendQ = q; // 须知门派生态：gatePendQ 非空即弹（AU-17）
    gatePending.attachments = attachments; // 挂起期间附件随放行一起发，取消则留在输入框
    gatePending.clearHeld = () => composerRef.value?.clearGateHeld(q); // 另一宿主放行时也要清本宿主输入框
    return;
  }
  // 工单 C：仅新会话首条消息带专家 id；会话建立后的后续消息、已清空专家都不带
  // 专家团（第三期）：已选专家团时只带 teamId（不带 expertId），会话首条即开团
  if (state.draftMode && selectedTeam.value) {
    const nextFwd: AssistantForwardedProps = { ...fwd, teamId: String(selectedTeam.value.id) };
    delete nextFwd.expertId;
    fwd = nextFwd;
  } else if (state.draftMode && selectedExpert.value) {
    fwd = { ...fwd, expertId: selectedExpert.value.id };
  }
  send(q, stamp, fwd, attachments);
  if (!state.draftMode) {
    setExpertInConversation(true);
    if (selectedTeam.value) setTeamInConversation(true);
  }
}
/** 须知门挂起时暂存的附件与请求标记（2026-12-25 Q7 方案二：挂起期间草稿/附件原位保留，放行才一起发出；
 * 2026-12-26 双宿主改共读 gatePending，切路由后由抽屉接手放行也不丢请求上下文） */
function onGateOk() {
  // 交接提示词被须知门挂起时，输入框里还留着同一句；放行后 gateOk 会把 pending 发出去，
  // 草稿必须同步清掉，否则用户再按回车就是第二条（三席审查 P1-2 的门控分支）
  const pending = state.gatePendQ;
  const att = gatePending.attachments;
  const heldFwd = gatePending.fwd ?? {};
  const stamp = gatePending.stamp;
  const clearHeld = gatePending.clearHeld;
  clearGatePending();
  // 专家模式一期（2026-12-22 12 真机补）：首次使用须知门晚于 onSend 的 fwd 拼装（gatePending 提前 return），
  // 不放行时重算会把首条 expertId 丢掉——新用户首选专家后首问变普通会话。按当前草稿态补带并标成已绑会话
  const fwd: AssistantForwardedProps | undefined =
    state.draftMode && selectedTeam.value
      ? { ...heldFwd, teamId: String(selectedTeam.value.id) }
      : state.draftMode && selectedExpert.value
        ? { ...heldFwd, expertId: selectedExpert.value.id }
        : heldFwd;
  if (fwd && state.draftMode && selectedTeam.value) {
    delete fwd.expertId;
  }
  gateOk(fwd, att, stamp);
  clearHeld?.();
  if (pending && fwd && !state.gatePendQ && !state.draftMode) {
    setExpertInConversation(true);
    if (selectedTeam.value) setTeamInConversation(true);
  }
}
/** 须知门取消（Esc / 点遮罩 / 取消按钮）：只收起门卡并回焦点，输入框草稿与附件原样保留 */
function onGateCancel() {
  state.gatePendQ = '';
  clearGatePending();
  void nextTick(() => composerRef.value?.focus());
}
function onStop() {
  stop(true);
}
function onResume() {
  follow.value = true;
  resumeSay();
}
function onQueueEdit(i: number) {
  // Q10-01：进入编辑态——原草稿暂存在编辑态里（不入队、不自动发），输入框回填目标原文
  const t = queueEdit(i, composerRef.value?.draftText ?? '');
  if (t) {
    composerRef.value?.setDraft(t);
    composerRef.value?.focus();
  }
}
function onQueueEditSubmit() {
  const d = queueEditSubmit(composerRef.value?.draftText ?? '');
  composerRef.value?.setDraft(d);
  composerRef.value?.focus();
}
function onQueueEditCancel() {
  const d = queueEditCancel();
  composerRef.value?.setDraft(d);
  composerRef.value?.focus();
}
function onQueueMove(i: number, delta: number) {
  queueMove(i, delta);
}
function onQueueGo(i: number) {
  queueGo(i);
}
function onQueueDrop(i: number) {
  queueDrop(i);
}
function onQueueResume() {
  queueResume();
}
/** 计划卡展示时输入框被收起——要回填草稿先展开输入框，等重挂后再写，避免静默丢字 */
async function putDraft(text: string, append: boolean) {
  if (planCardShown.value && !planCollapsed.value && draftText.value.trim() === '') {
    planCollapsed.value = true;
    await nextTick();
    await nextTick();
  }
  const cur = append ? (composerRef.value?.draftText ?? '') : '';
  composerRef.value?.setDraft(cur ? cur + '\n' + text : text);
  composerRef.value?.focus();
  return !!composerRef.value;
}
function onResend(text: string) {
  void putDraft(text, false);
}
/** BN-6 原型 stepsTry：新手「帮我填一句」=回填+聚焦+toast（不直接发） */
async function onFillDraft(text: string) {
  const filled = await putDraft(text, false);
  pushToast(filled ? '已帮你填好——点发送或按回车' : '先处理上面的计划卡，再点这句', filled ? 'ok' : 'info');
}
function onBranch(turn: AssistantTurn) {
  if (state.sending) {
    pushToast('等这轮回答完再分支', 'ok');
    return;
  }
  branchFrom(turn);
  // G11（多审 P2）：分支后是新的 thread（无历史可翻），游标必须复位——
  // 否则「加载更早」会把原会话的旧消息插进分支会话
  resetEarlierState();
  composerRef.value?.focus();
}
function onPageGoto(p: { missionId: string; missionName: string }) {
  pushToast(`已为你打开任务「${p.missionName.slice(0, 14)}」`);
  router.push(`/smartdock/mission/detail/${p.missionId}`);
}
function onDraftSet(text: string, append: boolean) {
  void putDraft(text, append);
}
/** 计划动作的前置闸：归档/禁用时 onSend 会整段早退，不能先把卡翻成“已确认/已修改” */
function planBlockedMsg(): string {
  if (state.curConvArchived || selected.value?.status === 'ARCHIVED') {
    return '该会话已归档（只读回放），请先恢复再执行计划';
  }
  if (state.banner === 'disabled') {
    return '管理员已暂停你的 AI 助手使用，这张计划卡现在不能执行';
  }
  return '';
}
/** 计划停靠区：开始执行（带本卡 planId，旧卡重复点击由后端 409 挡住） */
function onPlanConfirm(planId?: string) {
  const blocked = planBlockedMsg();
  if (blocked) {
    pushToast(blocked, 'info');
    return;
  }
  getAssistant(userStore.userId).notePlanDecision('confirm', planId);
  onSend(PLAN_CONFIRM_TEXT, '');
}
/** 计划停靠区：改一下——只发一句反馈，不再把整份计划回填输入框 */
function onPlanAdjust(planId: string | undefined, feedback: string) {
  const text = feedback.trim();
  if (!text) {
    return;
  }
  const blocked = planBlockedMsg();
  if (blocked) {
    pushToast(blocked, 'info');
    return;
  }
  getAssistant(userStore.userId).notePlanAdjust(planId);
  onSend(text, '');
}
/** 计划停靠区：取消只作废这张卡；卡留在聊天记录里显示「已取消」 */
function onPlanCancel(planId?: string) {
  // 题8（三席回修）：取消也是明确动作——下一次请求带 planDecision=cancel 解闸，
  // 否则后端硬闸要等 30 分钟 TTL 才放开写操作
  getAssistant(userStore.userId).notePlanDecision('cancel', planId);
  // ②（2026-10-31）：当场打清闸端点立即解闸，不等下一条消息；失败提示，下一条消息仍兜底
  getAssistant(userStore.userId)
    .cancelPlanOnServer(planId)
    .then((ok) => {
      if (!ok) {
        pushToast('取消请求没送达，下一条消息会自动重试', 'info');
      }
    });
}

/** 显式新任务/打开会话才需要离开子页回聊天主区；刷新子页、设置页往返、轮询等静默恢复不能调用它 */
async function ensureChatView(navigate: boolean) {
  if (navigate && subView.value) {
    await router.push('/agent');
  }
}
/** Q10-04：子页「返回当前对话」条——显式切回 /agent，聊天区 v-show 保活、运行态不丢 */
function backToChat() {
  void ensureChatView(true);
}

async function onNewSession(payload?: { folderId?: string | null; focusChat?: boolean }) {
  if (!(await interruptGuard.proceed('new'))) {
    return;
  }
  // 项目工作区 F6 / 契约 §10：当前草稿有未发文字 / 待发附件时先确认（保留草稿 / 丢弃 / 取消）
  if (!(await folderWorkspace.confirmDraftChange('new'))) {
    return;
  }
  // 子页主区渲染的是 router-view，不先切回 /agent 的话状态重置了、画面却还停在子页
  // 确认框中的点击和按键属于本次选择。只在确认后开始判断用户是否已移开焦点。
  const focusVersion = paletteFocusVersion;
  await ensureChatView(true);
  // 新任务继承规则（契约 §8）：显式带 folderId 优先；否则继承当前打开会话的项目（仅未归档）；
  // 否则空白草稿。普通任务 / 已归档项目 / 找不到项目都不继承。
  let nextFolderId: string | null = folderKey(payload?.folderId);
  if (nextFolderId === null) {
    const curFolder = folderKey(selected.value?.folderId);
    if (curFolder && folderWorkspace.folderById(curFolder)?.archived === false) {
      nextFolderId = curFolder;
    }
  }
  // 手机上点「新会话」后收起历史抽屉，新对话区直接可见
  sideOpen.value = false;
  openingGuard.cancel();
  newSession({ skipStop: true });
  // 工单 C：新任务不带旧会话的专家；召唤 / 选人后由调用方再放回 selectedExpert
  expertSyncSeq += 1;
  selectExpert(null);
  setExpertInConversation(false);
  // 专家团（第三期）：新任务清空团选择、会话绑定与运行缓存，目录过滤归零
  teamSyncSeq += 1;
  selectTeam(null);
  setTeamInConversation(false);
  resetTeamRunsState();
  siderTabs.setTeamFilter(null);
  resetEarlierState();
  selected.value = null;
  selectedId.value = '';
  // 搜索词一起清：不清的话新会话列表会被上一次的关键字过滤，用户以为会话没了
  kw.value = '';
  folderWorkspace.startDraft(nextFolderId);
  if (payload?.focusChat) focusPaletteChat(focusVersion);
}

/** 列表分页（AU-19）：后端 clamp pageSize=100，此前只拉 50 条弃 total——
 *  第 51 条起的旧会话 UI 永不可达；尾部「加载更多」按 total 追加 */
const convPageNum = ref(1);
const convTotal = ref(0);
/** 业务批(1015) Q15：当前会话行保底——服务端首轮 run 才落库，"新会话还没发第一句"
 *  时列表里没有它（须刷新才见的根因）；合成行按 threadId 去重，真实行到达即接管。
 *  自查回修(dspro/m3 P2)三处：①lastMessageTime 给当前北京墙钟——空串会被分组归进默认
 *  收起的「更早」组，即时置顶落空；②行内操作(打开/重命名/置顶/归档)对临时行全拦
 *  （假 ID 打真 API 只会弹"操作失败"假错误 + 僵尸置顶）；③计数不计临时行 */
function ensureCurRow(list: AssistantConversation[]): AssistantConversation[] {
  // 草稿态不插行（A 案）：列表里只放真实会话；新建后第一句发出、服务端落库再由列表刷新接管。
  // 真实会话被选中但不在首屏 50 条内时，仍保留一行保底，避免当前会话从列表里消失。
  if (state.draftMode || !selected.value || selected.value.threadId !== state.threadId) {
    return list;
  }
  if (!state.threadId || list.some((c) => c.threadId === state.threadId)) {
    return list;
  }
  const nowWall = new Date(Date.now() + 8 * 3600_000).toISOString().slice(0, 19).replace('T', ' ');
  // 题7② (2026-11-05)：首屏 50 条外的旧会话从设置页返回时，列表里找不到行——
  // 保底行不能一律叫「新会话」（用户会以为自己点错了）。当前选中的同一会话还留着标题，就沿用它。
  const kept = selected.value?.threadId === state.threadId ? (selected.value.title ?? '').trim() : '';
  return [{ id: 'tmp', threadId: state.threadId, title: kept || '新会话', lastMessageTime: nowWall, status: 'ACTIVE', running: state.sending }, ...list];
}
/** 真实会话数（不含临时行）：加载更多计数/可见性用它，防 +1 挤掉第 51 条 */
const realCount = computed(() => conversations.value.filter((c) => c.id !== 'tmp').length);
/** 同一时刻只允许一条列表请求：首屏 onMounted 和从设置页返回的 restoreSession 会同时触发，
 *  两条并发谁后回谁覆盖，偶发把刚恢复的临时行冲掉。后到的调用共享前一条的 Promise。 */
let convLoadInFlight: Promise<void> | null = null;
let convLoadSeq = 0;
function loadConversations(silent = false): Promise<void> {
  if (convLoadInFlight) return convLoadInFlight;
  let p: Promise<void>;
  p = doLoadConversations(silent).finally(() => {
    if (convLoadInFlight === p) convLoadInFlight = null;
  });
  convLoadInFlight = p;
  return p;
}
/** Q10-06：刷新恢复的 threadId 不在首屏 50 条里——按 threadId 拉回历史；找不到 / 加载失败则清成真正新草稿，
 *  不允许停在「草稿壳 + 旧 threadId」（否则发新消息会混进旧会话）。 */
async function restorePendingRestoredThread(threadId: string, stale: () => boolean) {
  pendingRestoreThread = '';
  if (stale() || state.threadId !== threadId || state.turns.length > 0 || state.sending) {
    return;
  }
  let row: AssistantConversation | null = null;
  try {
    const res = (await getConversationByThreadSilent(threadId)) as unknown as { data?: AssistantConversation } | AssistantConversation;
    if (stale() || state.threadId !== threadId) {
      return;
    }
    const data = (res as { data?: AssistantConversation })?.data ?? (res as AssistantConversation);
    if (data && typeof data === 'object' && String(data.threadId ?? '') === threadId) {
      row = data;
    }
  } catch {
    /* 会话不存在（被删 / 跨租户）或网络失败：走新草稿降级 */
  }
  if (!row) {
    if (!stale() && state.threadId === threadId) {
      newSession();
      selected.value = null;
      selectedId.value = '';
    }
    return;
  }
  if (!conversations.value.some((c) => String(c.threadId) === String(row!.threadId))) {
    conversations.value = [row, ...conversations.value];
  }
  await openConversation(row, { skipDraftGuard: true });
  if (!stale() && state.draftMode && state.threadId === threadId) {
    // 历史加载失败：不能停在草稿壳 + 旧 threadId
    newSession();
    selected.value = null;
    selectedId.value = '';
  }
}

async function doLoadConversations(silent: boolean) {
  const seq = ++convLoadSeq;
  const epoch = currentScopeEpoch();
  let cancelled = false;
  const unregister = registerInflight(getActiveScope(), {
    cancel: () => {
      cancelled = true;
    }
  });
  const stale = () => cancelled || seq !== convLoadSeq || !isScopeEpochCurrent(epoch);
  if (!silent) {
    loading.value = true;
  }
  try {
    // status=ALL（批H P1-1）：活跃+归档一起拉回由前端分组——后端默认只回 ACTIVE 会让
    // 归档折叠条刷新后恒空、恢复入口永不可达
    const res = (await listConversations({ pageNum: 1, pageSize: 50, status: 'ALL', sort: convSort.value })) as unknown as {
      rows?: AssistantConversation[];
      total?: number;
    };
    if (stale()) return;
    // D-06：本机未读标记与列表回包合并展示（按 identity:scope 读本地集合）
    reloadLocalUnread();
    const head = mergeLocalUnread(ensureCurRow(res?.rows ?? []), localUnreadIds);
    // Q10-16：服务端 isPinned 为准同步置顶表（首屏/静默刷新都以最新回包为准）
    syncPinsFromRows(head);
    if (silent) {
      // 自查回修(dspro P2)：静默补刷只换首页，已「加载更多」的尾段保留——此前整表替换把
      // 列表压回 50 条，刚翻到第 2 页的用户被无声打断；同 id 以新数据为准，临时行一律丢弃
      const headIds = new Set(head.map((c) => c.id));
      conversations.value = [...head, ...conversations.value.filter((c) => !headIds.has(c.id) && c.id !== 'tmp')];
      if (res?.total != null) {
        convTotal.value = res.total;
      }
    } else {
      conversations.value = head;
      convTotal.value = res?.total ?? head.length;
      convPageNum.value = 1;
    }
    // 草稿态第一句发出后：服务端已落库的真实行一出现就接管当前会话（标题/高亮跟上），
    // 不再靠临时行；只认 threadId 相同的行，避免把别人的会话选中。
    if (!selected.value) {
      const cur = conversations.value.find((c) => c.id !== 'tmp' && c.threadId === state.threadId);
      if (cur) {
        pendingRestoreThread = '';
        selected.value = cur;
        selectedId.value = cur.id;
        state.draftMode = false;
        // 题5 甲根因（2026-11-07）：刷新后左栏/顶栏已指向这个会话，正文却还是欢迎页（0 条消息）。
        // 标题、正文、读数必须同源——没有在飞回合时把历史拉回来；发送后的静默补刷 turns 非空，不会再拉。
        // 2026-11-15 批A Q3 补正：子页视图（subView，原只有自动化）里不自动重开——直开/刷新 /agent/automation
        // 时单例还记着上次会话，这里一开就走 openConversation 的「回 /agent」守卫，页面被弹回工作台。
        if (!subView.value && state.turns.length === 0 && !state.sending) {
          await openConversation(cur);
        }
      } else if (pendingRestoreThread && pendingRestoreThread === state.threadId && restoredFromStorage) {
        // Q10-06：刷新恢复了持久化 threadId 但不在首屏 50 条——拉回历史或降级新草稿
        await restorePendingRestoredThread(pendingRestoreThread, stale);
      }
    }
    // 项目工作区 F3：会话列表刷新后项目任务缓存作废；草稿转正后以真实行的 folderId 为准再对齐一次
    folderTreeRef.value?.invalidateTasks();
    syncFolderFromConversationList();
  } catch {
    /* 失败保持现有列表（request 层已 toast），勿变 unhandled rejection */
    // Q10-06：列表都没拉回来时也不能留草稿壳 + 旧 threadId 混搭
    if (pendingRestoreThread && pendingRestoreThread === state.threadId && !selected.value && !state.sending) {
      pendingRestoreThread = '';
      newSession();
      selected.value = null;
      selectedId.value = '';
    }
  } finally {
    if (!stale()) {
      loading.value = false;
    }
    unregister();
  }
}
const loadingMore = ref(false);
let convMoreSeq = 0;
async function loadMoreConversations() {
  // 慢网连点会并发翻页：先回的写 page3、后回的覆盖成 page2，顺序错乱还可能漏页
  if (loadingMore.value) {
    return;
  }
  loadingMore.value = true;
  convPageNum.value += 1;
  const seq = ++convMoreSeq;
  const epoch = currentScopeEpoch();
  let cancelled = false;
  const unregister = registerInflight(getActiveScope(), {
    cancel: () => {
      cancelled = true;
    }
  });
  const stale = () => cancelled || seq !== convMoreSeq || !isScopeEpochCurrent(epoch);
  try {
    const res = (await listConversations({ pageNum: convPageNum.value, pageSize: 50, status: 'ALL', sort: convSort.value })) as unknown as {
      rows?: AssistantConversation[];
      total?: number;
    };
    if (stale()) return;
    const incoming = res?.rows ?? [];
    // 按 id 合并追加（同 id 行以新数据为准；选中行引用更换由 openConversation 重新点击对齐）
    // 自查回修(glm53 P2)：真实行到达时先剥掉同 threadId 的临时行，防同一会话双行
    const realThreads = new Set(incoming.map((c) => c.threadId));
    const base = conversations.value.filter((c) => !(c.id === 'tmp' && realThreads.has(c.threadId)));
    const map = new Map(base.map((c) => [c.id, c]));
    for (const c of incoming) {
      map.set(c.id, c);
    }
    conversations.value = mergeLocalUnread([...map.values()], localUnreadIds);
    syncPinsFromRows(conversations.value);
    if (res?.total != null) {
      convTotal.value = res.total;
    }
  } catch {
    if (!stale()) convPageNum.value -= 1;
  } finally {
    if (!stale()) loadingMore.value = false;
    unregister();
  }
}

/** 左侧列表的显式点击入口：子页下需要先切回聊天主区 */
function openFromList(c: AssistantConversation) {
  // Q10-03：点左栏别的会话先立刻收掉输入区弹层（不等历史加载 / 草稿确认）
  if (c.threadId !== state.threadId || c.id !== selectedId.value) {
    composerRef.value?.closeAllPops?.();
  }
  return openConversation(c, { navigate: true });
}

/** 打开会话：DB messages 重放进单例（rebuildFromHistory 同步 threadId+清队列，P1-4/P1-3）
 *  opts.skipDraftGuard：程序自动打开刚新建的任务（上传完成）时跳过草稿确认——草稿文字跟着带进新任务
 *  opts.navigate=true 表示左侧列表的显式点击，子页下要先切回 /agent；静默恢复保持 false。 */
async function openConversation(c: AssistantConversation, opts: { skipDraftGuard?: boolean; navigate?: boolean; focusChat?: boolean } = {}) {
  // Q10-03：切到别的会话时先关输入区弹层（同会话重开不关）
  if (c.threadId !== state.threadId || c.id !== selectedId.value) {
    composerRef.value?.closeAllPops?.();
  }
  // 自查回修(dspro P2)：临时行=当前正在用的会话本身，点它只对齐选中态即可——
  // 走下方真实加载会拿 'tmp' 打 messages 接口报"会话加载失败"
  if (c.id === 'tmp') {
    const focusVersion = paletteFocusVersion;
    await ensureChatView(!!opts.navigate);
    sideOpen.value = false;
    selected.value = c;
    selectedId.value = c.id;
    if (opts.focusChat) focusPaletteChat(focusVersion);
    return;
  }
  // 业务批10 #2 P1：点开"正在生成的当前会话"不掐流——stop+重放会把消息区替换成 DB 快照，
  // 正在生成的部分丢失、尾部转圈直到收割；同 threadId 在飞时只对齐选中态，本地流继续播
  if (state.sending && state.threadId === c.threadId) {
    const focusVersion = paletteFocusVersion;
    await ensureChatView(!!opts.navigate);
    sideOpen.value = false;
    selected.value = c;
    selectedId.value = c.id;
    if (opts.focusChat) focusPaletteChat(focusVersion);
    return;
  }
  // B1：生成中切到别的会话先确认；取消则不改选中、不停流、不离开当前视图
  if (!(await interruptGuard.proceed('switch', c.threadId))) {
    return;
  }
  // 项目工作区 F6 / 契约 §10 / H01：从草稿或别的会话切过来，当前草稿有未发文字 / 待发附件先确认（保留 / 丢弃 / 取消）；
  // 同一会话重开（自动压缩重放 / 在途轮恢复）不弹——threadId 没变，草稿不会被清
  const sameConversation = !state.draftMode && state.threadId === c.threadId;
  if (!sameConversation && !opts.skipDraftGuard && !(await folderWorkspace.confirmDraftChange('switch'))) {
    return;
  }
  // 显式点击的会话要回聊天主区；设置页往返/轮询/刷新自动恢复只更新数据，不跳离子页
  const focusVersion = paletteFocusVersion;
  await ensureChatView(!!opts.navigate);
  // 手机端选完会话即收起历史抽屉，主对话区全宽
  sideOpen.value = false;
  // B2：确认之后才进入 opening；loader 代数同时防连点旧响应覆盖新会话
  const mySeq = openingGuard.begin(c, c.id);
  // R6-1 主审回修（2026-12-08）：每次打开会话都算新的一次——「刚由助手新建」徽章以这一刻为界，
  // 切走再回来就不该还标（文件栏关掉再开不重置，见 fileTree.sessionOpenedAtOf）
  resetSessionOpened(c.threadId);
  // 单例归档闸（AU-36）：rebuildFromHistory 开头 reset 会清位，rebuild 之后再置
  const archived = c.status === 'ARCHIVED';
  const epoch = currentScopeEpoch();
  let cancelled = false;
  const unregister = registerInflight(getActiveScope(), {
    cancel: () => {
      cancelled = true;
    }
  });
  try {
    // request 层返回整个 body（{code,msg,data}，与 TurnBlock resolveMessageId 同款取法）
    // 2026-11-11 Q3-2：同拉本会话「这轮为什么没回答」问题行（挂回对应回合；失败不拦会话打开）
    const [msgs, issues] = (await Promise.all([
      listMessages(c.id, { limit: 100, tail: true }),
      listConversationIssues(c.id).catch(() => null)
    ])) as unknown as [
      { data?: Array<{ role: string; content: string; totalTokens?: number; endReason?: string | null }> },
      { data?: AssistantRunIssue[] } | null
    ];
    if (cancelled || !isScopeEpochCurrent(epoch) || openingGuard.seq !== mySeq) {
      return;
    }
    const list = (msgs?.data ?? []) as HistoryRow[];
    const issueRows = issues?.data ?? [];
    // 空会话也走 applyHistory：保 threadId（AU-16）且把「更早」游标复位
    applyHistory(list, c.threadId, issueRows, c.id);
    // 项目工作区 F6：把当前会话的项目归属同步进共享状态（文件面板共享文件标签 / 草稿继承都读它）
    folderWorkspace.enterConversation(c.threadId, folderKey(c.folderId), { archived: c.status === 'ARCHIVED' });
    state.curConvArchived = archived;
    // B2：历史已落到单例（threadId 切到新会话）再撤 opening，之后发送才放行
    openingGuard.commit(mySeq);
    // Q5-1 D14：真正打开成功后才标已读（本地清点 + 服务端 last_read_at）；取消切换 / 加载失败都不动
    markOpenedRead(c);
    if (!cancelled) {
      // 专家团（第三期）：按 by-thread.teamId 恢复团徽标；先于专家同步执行同步段，避免读到上一会话遗留的 teamInConversation
      void syncConversationTeam(c.threadId);
      // 工单 C：按 by-thread 的 expertId 恢复该会话使用的专家（字段可选；失败不拦会话打开）
      void syncConversationExpert(c.threadId);
    }
    // ZCode 对齐 Q2（批B）：恢复该会话的任务清单（StatPanel TODO 分区）
    loadTodo(c.threadId);
    // 批6-#2：会话页在途轮恢复——run 仍 RUNNING（刷新/断连拆链，后端失联收割
    // ≤~45s 终局化）时挂 3s 轮询，终局后重放 openConversation 接上终态与中断徽标
    if (c.running) {
      watchPageRemote(c);
    }
    if (opts.focusChat) focusPaletteChat(focusVersion);
  } catch {
    // E-4：加载失败回滚到打开前的选中态（threadId 从未切过，回滚后左栏/消息区重新对齐）
    if (!cancelled && isScopeEpochCurrent(epoch) && openingGuard.fail(mySeq)) {
      ElMessage.error('会话加载失败，请稍后再试');
    }
  } finally {
    unregister();
  }
}

/** 批A：检测到自动压缩（上下文大幅回落）后重开当前会话——「已自动压缩」分隔条随历史重建出现。
 *  排队/生成中跳过（rebuild 会清队掐流），临时行无 DB 消息可拉。 */
function onCompacted() {
  if (state.queue.length > 0 || state.sending || !selected.value || selected.value.id === 'tmp') {
    return;
  }
  void openConversation(selected.value);
}

/** 批6-#2：会话页在途轮轮询（抽屉 watchRemoteRun 同源口径的本地瘦身版）。
 *  守卫：openingGuard.seq（连点换会话旧 tick 自灭）+ selectedId 仍在本会话 + 本地非在飞
 *  （用户刚发新问题时 rebuild 会擦在飞回合，远端结果下次打开可见）。 */
const pageWatchers = new Map<string, ReturnType<typeof setInterval>>();
function watchPageRemote(c: AssistantConversation) {
  const old = pageWatchers.get(c.threadId);
  if (old) {
    globalThis.clearInterval(old);
    pageWatchers.delete(c.threadId);
    releaseRemoteWatch(c.threadId);
  }
  // 批6-#2 回修（m3 P0-2）：抽屉（layout 常驻）已盯同 threadId 时不再挂第二份；
  // 对方收敛重建的是共享 turns，本页响应式自动跟随
  if (!tryAcquireRemoteWatch(c.threadId)) {
    return;
  }
  // 题5 续看：尾回合换新空占位并挂真流（重放从零重建，含已分段落库的部分正文场景）；
  // 未命中/失败静默走下方 3s 轮询兜底，终态后重开会话拉持久化真历史
  const placeholder = resumeStreamingPlaceholder();
  const mySeq = openingGuard.seq;
  let ticks = 0;
  const timer = globalThis.setInterval(async () => {
    ticks += 1;
    if (ticks > 60 || openingGuard.seq !== mySeq || selectedId.value !== c.id) {
      globalThis.clearInterval(timer);
      pageWatchers.delete(c.threadId);
      releaseRemoteWatch(c.threadId);
      // 业务批10 #2 P2：超限即熄行级转圈——run 卡 RUNNING（零事件盲区走 15min 兜底）时
      // 列表"正在回答…"会永转，本地先行收敛为非转圈态
      if (ticks > 60) {
        const mine = conversations.value.find((x) => x.threadId === c.threadId);
        if (mine) {
          mine.running = false;
        }
      }
      if (
        ticks > 60 &&
        openingGuard.seq === mySeq &&
        selectedId.value === c.id &&
        placeholder &&
        state.turns[state.turns.length - 1] === placeholder &&
        placeholder.phase === 'thinking'
      ) {
        placeholder.phase = 'done';
        ElMessage.info('生成时间过长，可能已中断；稍后重新打开该会话即可看到已生成的结果');
      }
      return;
    }
    try {
      const convs = (await listConversations({ pageNum: 1, pageSize: 50, status: 'ALL', sort: convSort.value })) as unknown as {
        rows?: AssistantConversation[];
      };
      const row = (convs?.rows ?? []).find((x) => x.threadId === c.threadId);
      if (row) {
        const mine = conversations.value.find((x) => x.threadId === c.threadId);
        if (mine) {
          mine.running = row.running;
        }
      }
      if (!row?.running) {
        globalThis.clearInterval(timer);
        pageWatchers.delete(c.threadId);
        releaseRemoteWatch(c.threadId);
        // 传新鲜行（running=false）防重放后再挂轮询；本地在飞时不重建（同抽屉 m3 P1-5）
        if (openingGuard.seq === mySeq && selectedId.value === c.id && !state.sending) {
          await openConversation(row ?? c);
        }
      }
    } catch {
      /* 网络抖动下轮再试；60 次上限兜底 */
    }
  }, 3000);
  pageWatchers.set(c.threadId, timer);
}

/** 作用域切换：清旧作用域内存态（列表/选中/在途），按新格重载会话；服务端数据不动 */
async function handleScopeChange() {
  scopeTick.value += 1;
  if (props.variant === 'agent') {
    abortUploadForScopeChange();
    folderWorkspace.reset();
    void folderWorkspace.load();
  }
  const id = identityFromUser(userStore);
  const nextScope = getActiveScope();
  initConvPins(id, nextScope);
  initFavsScope(id, nextScope);
  resetMcpCatalog();
  resetSkillCatalog();
  // 切作用域：旧格的「我的动作」记录不留在新格界面与请求里
  myActionsSeq += 1;
  myActionsOpen.value = false;
  myActionsRows.value = [];
  myActionsError.value = '';
  myActionsLoading.value = false;
  convLoadSeq += 1;
  convMoreSeq += 1;
  convLoadInFlight = null;
  loading.value = false;
  loadingMore.value = false;
  convRefreshTimers.forEach((t) => clearTimeout(t));
  convRefreshTimers = [];
  openingGuard.cancel();
  resetEarlierState();
  pageWatchers.forEach((t, tid) => {
    globalThis.clearInterval(t);
    releaseRemoteWatch(tid);
  });
  pageWatchers.clear();
  conversations.value = [];
  convTotal.value = 0;
  convPageNum.value = 1;
  selected.value = null;
  selectedId.value = '';
  kw.value = '';
  await loadConversations();
}
function syncScopeFromStore() {
  scopeTick.value += 1;
  if (props.variant === 'agent') {
    abortUploadForScopeChange();
    folderWorkspace.reset();
    void folderWorkspace.load();
  }
  ensureAssistantScope(identityFromUser(userStore));
}
const offScopeChange = subscribeScopeChange(() => {
  void handleScopeChange();
});
window.addEventListener('tenant-changed', syncScopeFromStore);
watch(() => [userStore.tenantId, userStore.userId], syncScopeFromStore);

/* ===== 工单 C（2026-12-21）：专家模式真实纵切 ===== */
let expertSyncSeq = 0;

/** 打开已有会话后按 threadId 查 by-thread.expertId（字段可选），把对应专家放回输入区标签。 */
async function syncConversationExpert(threadId: string) {
  const seq = ++expertSyncSeq;
  // 专家团会话：输入区挂只读团徽标，不恢复专家标签
  if (teamInConversation.value) {
    selectExpert(null);
    setExpertInConversation(false);
    return;
  }
  setExpertInConversation(true);
  // 先清掉上一个会话的专家，避免新会话历史已出、标签还挂着旧专家；查到本会话 expertId 再放回
  selectExpert(null);
  try {
    const res = await getConversationByThread(threadId);
    if (seq !== expertSyncSeq || state.threadId !== threadId) return;
    if (teamInConversation.value) {
      selectExpert(null);
      setExpertInConversation(false);
      return;
    }
    const eid = res?.data?.expertId;
    if (eid === null || eid === undefined) {
      selectExpert(null);
      return;
    }
    try {
      const listRes = await listExperts();
      if (seq !== expertSyncSeq || state.threadId !== threadId) return;
      if (teamInConversation.value) {
        selectExpert(null);
        setExpertInConversation(false);
        return;
      }
      const hit = findExpertById(unwrapExperts(listRes), eid);
      selectExpert(hit ? toExpertPick(hit) : { id: eid, name: '专家', color: null });
    } catch {
      if (seq === expertSyncSeq && state.threadId === threadId && !teamInConversation.value) {
        selectExpert({ id: eid, name: '专家', color: null });
      }
    }
  } catch {
    /* 接口未返回 expertId 或请求失败：保持现状，不打断会话打开 */
  }
}

/** 专家页「召唤」：预填通道里的待选专家 → 回 /agent 开新任务并选中。 */
async function consumePendingExpert() {
  const pending = takePendingExpert();
  if (!pending) return;
  const before = state.threadId;
  await onNewSession();
  if (state.threadId !== before) {
    setExpertInConversation(false);
    selectExpert(pending);
  }
}

// 从专家子页点「召唤」回到 /agent（或从其它子页回到聊天主区）时消费预填通道
watch(
  () => route.path,
  (p, prev) => {
    if (!isAgentSubview(p)) {
      void consumePendingExpert();
    }
    // Q6：从归档管理页回到工作台时静默重拉列表（恢复 / 删除后的状态同步）
    if (prev && prev.startsWith('/agent/archive')) {
      void loadConversations();
    }
  },
  { immediate: true }
);

// 已有会话里换/移除专家前，由专家标签或选择器确认后调用：回新任务
const unregisterExpertNewTask = registerNewTaskRunner(async () => {
  const before = state.threadId;
  await onNewSession();
  return state.threadId !== before;
});
onBeforeUnmount(() => {
  unregisterExpertNewTask();
});

onMounted(async () => {
  if (props.variant === 'agent') {
    void folderWorkspace.load();
  }
  await loadConversations();
});

// 工单 C：进入对话工作台主区（非已有会话恢复路径）从空白状态起步：清掉别处残留的专家
onMounted(() => {
  if (props.variant === 'agent') {
    selectExpert(null);
    setExpertInConversation(false);
    selectTeam(null);
    setTeamInConversation(false);
  }
});

/** 业务批(1015) Q15：答完递进补刷列表（3.5/5.5/9s，与追问侧车同款时序）——标题侧车
 *  几秒后才改写短标题，单次刷新常读旧值；静默模式不闪 loading；卸载回收防登出后 401 幽灵 */
let convRefreshTimers: ReturnType<typeof setTimeout>[] = [];
watch(
  () => state.sending,
  (v, old) => {
    // 第一条发出后服务端才落库：800ms 后静默补刷一次，让真实行尽快出现在左栏
    // （否则要等答完的 3.5s 补刷，用户会以为新会话没建）
    if (!old && v) {
      convRefreshTimers.push(setTimeout(() => void loadConversations(true), 800));
    }
    if (old && !v) {
      convRefreshTimers.forEach((t) => clearTimeout(t));
      convRefreshTimers = [3500, 5500, 9000].map((ms) => setTimeout(() => void loadConversations(true), ms));
    }
  }
);
onBeforeUnmount(() => {
  convRefreshTimers.forEach((t) => clearTimeout(t));
  cancelConvLongPress();
  if (nowTimer) {
    clearInterval(nowTimer);
    nowTimer = null;
  }
});

/** BN-10 原型 Esc 分层（B3 统一纯函数）：重命名 → pendingAsk/help → 菜单/侧栏/输入区弹层 → gate → 生成中 stop */
function onPageEsc(e: KeyboardEvent) {
  if (e.key !== 'Escape' || e.defaultPrevented) {
    return;
  }
  // Q8：分享浮层（含左侧勾选面板）盖在最上面，Esc 先收它
  if (shareOpen.value) {
    shareOpen.value = false;
    return;
  }
  // 上传弹框整块开在页面上时 Esc 归弹框管：确认态 = 取消、结束态 = 关闭、上传中不可关。
  // 页面这层挂在 document 上、比弹框（挂在 window 上）先收到按键，不在这里让开就会先一步停掉生成 / 关掉侧栏
  // （2026-12-20 审查查出）。最小化成胶囊时弹框不接 Esc，页面照常处理
  if (uploadDialogModal.value) {
    return;
  }
  const t = e.target as HTMLElement | null;
  const action = resolveEscAction({
    paletteOpen: paletteOpen.value,
    renaming: renamingId.value !== '' && renamingId.value !== null,
    pendingAsk: !!pendingAsk.value,
    helpOpen: help.open.value,
    capsuleOpen: !!capsuleRef.value?.hasOpenPop?.(),
    findOpen: findOpen.value,
    userMenuOpen: userMenuOpen.value,
    taskFilterOpen: taskFilterOpen.value,
    moreOpen: moreOpen.value,
    sessionMenuOpen: !!convMenu.value,
    sideOpen: sideOpen.value,
    composerPopOpen: !!composerRef.value?.hasOpenPop?.(),
    gateOpen: showGate.value,
    sending: state.sending,
    inputFocused: !!t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.isContentEditable)
  });
  if (action !== 'none') {
    e.preventDefault();
  }
  switch (action) {
    case 'palette':
      paletteOpen.value = false;
      return;
    case 'cancel-rename':
      renamingId.value = '';
      return;
    case 'pending-ask': {
      const dock = findVisibleHitlDock();
      dock?.focus({ preventScroll: true });
      if (!dock) {
        pushToast('还有一条确认未处理：请先在输入框上方选择确认或取消', 'info');
      }
      return;
    }
    case 'help':
      help.hide();
      return;
    case 'capsule':
      capsuleRef.value?.escClosePop?.();
      return;
    case 'find':
      closeFindBar();
      return;
    case 'user-menu':
      closeUserMenu(true);
      return;
    case 'task-filter':
      taskFilterOpen.value = false;
      return;
    case 'more-menu':
      moreOpen.value = false;
      moreBtnEl.value?.focus();
      return;
    case 'side':
      sideOpen.value = false;
      return;
    case 'composer-pop':
      composerRef.value?.escClosePop();
      return;
    case 'gate':
      onGateCancel();
      return;
    case 'stop':
      onStop();
      return;
    case 'task-menu':
    case 'session-menu':
      closeConvMenu();
      return;
    case 'none':
      return;
  }
}
watch(sideOpen, async (open) => {
  if (!isMobile.value) return;
  await nextTick();
  if (open) {
    sideEl.value?.querySelector<HTMLElement>('.side-close')?.focus();
  } else if (!mainRef.value?.contains(document.activeElement)) {
    // 从侧栏搜索并新建任务时，聊天框可能已经接管焦点。
    document.querySelector<HTMLElement>('.dcs-as-session .side-toggle')?.focus();
  }
});
onMounted(() => {
  nowTimer = setInterval(() => {
    nowTick.value = Date.now();
  }, 60_000);
  document.addEventListener('keydown', cancelPaletteFocus, true);
  document.addEventListener('pointerdown', cancelPaletteFocus, true);
  document.addEventListener('keydown', onPageEsc);
  document.addEventListener('keydown', onFindShortcut);
  document.addEventListener('pointerdown', onDocPointerDown);
  mqMobile.addEventListener('change', syncMobile);
});
onBeforeUnmount(() => {
  document.removeEventListener('keydown', cancelPaletteFocus, true);
  document.removeEventListener('pointerdown', cancelPaletteFocus, true);
  document.removeEventListener('keydown', onPageEsc);
  document.removeEventListener('keydown', onFindShortcut);
  document.removeEventListener('pointerdown', onDocPointerDown);
  if (findTimer) {
    clearTimeout(findTimer);
    findTimer = null;
  }
  mqMobile.removeEventListener('change', syncMobile);
  stopSideDrag();
});
// 路由离开弹栈归还绑定（批H P1-5）：抽屉 layout 常驻不重挂，不清会永久占用失效的 composerRef
onUnmounted(() => {
  if (props.variant === 'agent') {
    uploadRunSeq += 1;
    folderWorkspace.reset();
  }
  offScopeChange();
  window.removeEventListener('tenant-changed', syncScopeFromStore);
  getAssistant(userStore.userId).unbind(hostBinding);
  // 批6-#2：会话页轮询器随路由离开回收（同抽屉 dspro P2 泄漏口径）
  pageWatchers.forEach((t, tid) => {
    globalThis.clearInterval(t);
    releaseRemoteWatch(tid);
  });
  pageWatchers.clear();
});

/** 批3.5·题3：agent 壳的遥控口——新任务/灌草稿/聚焦/刷新列表（只暴露已有函数，不加新逻辑） */
/** 设置页往返（2026-11-05 拍板 A3）：回到工作台时把离开前的会话接上 + 还原草稿。
 *  只走内存交接（agent/bridge.ts），不写 localStorage——刷新即忘，跨标签页不串。
 *  找不到行（会话被删/归档到别的页）就安静返回空态，不报错。
 *  两条守卫（2026-11-05 三审 P2）：用户已经自己点开别的会话就不再抢；
 *  框里已有用户新打的字就不覆盖（恢复只补空框）。 */
async function restoreSession(threadId: string, draft?: string, title?: string) {
  if (!threadId) {
    return;
  }
  await loadConversations(true);
  // 用户已经自己点开了一条别的会话：尊重他的选择，恢复让路
  if (selected.value && selected.value.threadId !== threadId) {
    return;
  }
  // 含临时行（还没落库/在首屏 50 条之外）：选中它才能让标题与左栏高亮跟上
  const row = conversations.value.find((c) => c.threadId === threadId);
  // 题7②：首屏 50 条外=保底行没有真标题；带上来的标题只补「新会话」这一个占位，不覆盖真实标题
  if (row && row.id === 'tmp' && title?.trim()) {
    row.title = title.trim();
  }
  if (row && row.threadId !== selected.value?.threadId) {
    await openConversation(row);
  }
  if (draft && !(composerRef.value?.draftText ?? '').trim()) {
    composerRef.value?.setDraft(draft);
  }
}

/* ===== 项目工作区（F3 / F5 / F6 / 契约 §3、§4）：项目树 + 上传编排 + 图标弹框 + 文件面板联动 ===== */
const folderAccept = SERVED_EXT.map((e) => `.${e}`).join(',');
const folderDirInputRef = ref<HTMLInputElement | null>(null);
const folderTreeRef = ref<InstanceType<typeof FolderProjectTree> | null>(null);
/** 新建项目失败重试时复用同一 threadId（后端按 threadId 幂等；换 id 重试会留下两条空任务）。
 *  只在同一次弹框里复用：关掉弹框再打开就换新号（关弹框时清掉，见 closeUploadDialog） */
let pendingFolderTaskId = '';
/** 点 ＋ 后等待目录选择：null = 新建项目，非空 = 追加到该项目 */
let pendingUploadFolderId: string | null = null;
/** 上传编排代数：切作用域 / 卸载 / 新一轮上传都会递增，旧异步返回一律丢弃（不抢焦点） */
let uploadRunSeq = 0;
/** 弹框确认后、追加模式下查任务号的那一小会儿：挡住主按钮重复点击（同一次上传不许发两遍） */
let uploadConfirmBusy = false;
/** 还在传的每一批对应的那一轮上传（按批次键记；同一项目后发起的那一轮盖前面的）。
 *  关掉后来的确认弹框、回到上一批的进度胶囊时，按它把弹框交回那一轮：标题按新建 / 追加写、「重试失败项」认它的项目、
 *  它传完的收尾（弹框变结束态 / 胶囊收起）也归它管 */
const uploadRounds = new Map<string, UploadSettleCtx>();
/** 项目行「查看文件」的异步序号：晚回的旧请求不许抢焦点 */
let projectViewSeq = 0;

interface FolderUploadUi {
  visible: boolean;
  mode: 'create' | 'append';
  phase: 'confirm' | 'creating' | 'uploading' | 'settled';
  plan: UploadPlan<{ relPath: string; size: number; file: File }> | null;
  defaultName: string;
  /** 本地文件夹名超过 60 个字：默认名只截了前 60 个，弹框要提示一声（不静默截） */
  nameTruncated: boolean;
  targetName: string;
  usedBytes: number;
  targetFolderId: string | null;
  limitBytes: number;
  threadId: string;
}
const upload = reactive<FolderUploadUi>({
  visible: false,
  mode: 'create',
  phase: 'confirm',
  plan: null,
  defaultName: '',
  nameTruncated: false,
  targetName: '',
  usedBytes: 0,
  targetFolderId: null,
  limitBytes: SESSION_MAX_BYTES,
  threadId: ''
});
const uploadMinimized = computed(() => folderUploadStore.current?.minimized === true);
/** 传给弹框的「最小化」：只在上传阶段、且当前批次确实最小化时才为 true。
 *  上一批（别的项目）留下的最小化状态不许传给新打开的确认弹框——那会让它不接 Esc、不聚焦（2026-12-20 审查查出） */
const uploadDialogMinimized = computed(() => upload.phase === 'uploading' && uploadMinimized.value);
/** 上传弹框此刻是否整块遮罩开在页面上（确认 / 创建中 / 上传中未最小化 / 结束）；最小化成进度胶囊时为 false */
const uploadDialogModal = computed(() => upload.visible && !uploadDialogMinimized.value);
/** 现有未归档项目的名字：上传弹框按输入框里的名字现算重名提醒（归档项目不占名字） */
const uploadExistingNames = computed(() => folderWorkspace.folders.filter((f) => f.archived !== true).map((f) => String(f.name ?? '').trim()));

/** 错误文字统一走 organizeErrorMessage：后端人话 → 业务错误自带的话 → 中文兜底（断网 / 网关出错时不把英文给用户看） */
function folderErrText(e: unknown, fallback: string): string {
  return organizeErrorMessage(e, fallback);
}
/** 换了作用域 / 账号 / 租户、或退出了登录：上一个身份的上传一律作废——在传的中止、排队的不传、弹框关掉复位、
 *  待复用的任务编号清掉、晚回来的创建 / 查询结果全部丢弃（上传轮次 +1）。原先这里只重置了项目列表：创建到一半的弹框
 *  永远停在「正在创建项目…」、最小化的进度胶囊一直挂着、没传完的批次换个账号接着发（2026-12-20 审查查出） */
function abortUploadForScopeChange() {
  uploadRunSeq += 1;
  pendingFolderTaskId = '';
  pendingUploadFolderId = null;
  upload.visible = false;
  upload.plan = null;
  upload.nameTruncated = false;
  upload.usedBytes = 0;
  upload.threadId = '';
  upload.phase = 'confirm';
  folderUploadStore.dismissAll();
  uploadRounds.clear();
}
function newThreadId(): string {
  return typeof crypto !== 'undefined' && crypto.randomUUID
    ? crypto.randomUUID()
    : 'r-' + Date.now() + '-' + Math.random().toString(36).slice(2);
}

/** 打开「上传文件夹」：null = 新建项目，非空 = 追加到该项目；随后触发隐藏的 webkitdirectory input */
function openFolderUpload(folderId?: string | null) {
  pendingUploadFolderId = folderKey(folderId);
  const input = folderDirInputRef.value;
  if (!input) {
    return;
  }
  input.value = '';
  input.click();
}

/** 本地目录名：取第一个相对路径的首段（没有就空串，调用方回落「未命名项目」） */
function localDirName(entries: Array<{ relPath: string }>): string {
  const firstRel = entries[0]?.relPath || '';
  const seg = firstRel.split(/[\\/]/).filter(Boolean)[0] || '';
  return seg.trim();
}

/** 追加到已有项目时算已用字节：用该项目任一任务的文件清单求和；拿不到按 0 算（后端仍兜底） */
async function folderUsedBytes(folderId: string): Promise<number> {
  try {
    const tasks = await listFolderTasks(folderId, 1, 0);
    const tid = tasks?.[0]?.threadId;
    if (!tid) {
      return 0;
    }
    const rows = await listWorkspaceFiles(tid);
    return (rows ?? []).reduce((sum, f) => sum + (f.bytes || 0), 0);
  } catch {
    return 0;
  }
}

async function firstFolderThreadId(folderId: string): Promise<string> {
  try {
    const tasks = await listFolderTasks(folderId, 1, 0);
    return tasks?.[0]?.threadId || '';
  } catch {
    return '';
  }
}

/** 选完本地目录：预检 → 打开确认弹框（phase=confirm）；一个都不收也打开，由弹框显示「没有可上传的文件」 */
async function onFolderDirChange(e: Event) {
  const input = e.target as HTMLInputElement;
  const files = Array.from(input.files ?? []);
  input.value = '';
  const targetId = pendingUploadFolderId;
  pendingUploadFolderId = null;
  if (files.length === 0) {
    // 一个文件都没拿到，有两种情况，浏览器给的完全一样（change 事件 + 0 个文件；2026-12-20 真机实测）：
    // ① 选的是空文件夹；② 新版 Chrome 选完文件夹后自己还会再问一次「要上传 N 个文件吗」，用户在那里点了取消。
    // 在系统窗口里直接点「取消」是另一种事件（cancel），不进这里、静默。
    // → 打开弹框说明「项目里没有可上传的文件」，不静默、不建空任务。
    // 和选到了文件一样算新的一轮（2026-12-20 审查查出）：之前选的那个目录还在算已用空间，晚回来不许再盖一个确认弹框上来
    openEmptyUploadDialog(targetId);
    uploadRunSeq += 1;
    return;
  }
  const entries = files.map((f) => ({
    relPath: (f as File & { webkitRelativePath?: string }).webkitRelativePath || f.name,
    size: f.size,
    file: f
  }));
  const mode: 'create' | 'append' = targetId ? 'append' : 'create';
  const appendFolder = targetId ? folderWorkspace.folderById(targetId) ?? null : null;
  const run = ++uploadRunSeq;
  const epoch = currentScopeEpoch();
  let usedBytes = 0;
  if (targetId) {
    usedBytes = await folderUsedBytes(targetId);
    if (run !== uploadRunSeq || !isScopeEpochCurrent(epoch)) {
      return;
    }
  }
  const limitBytes = mode === 'create' ? SESSION_MAX_BYTES : Math.max(0, SESSION_MAX_BYTES - usedBytes);
  // 这里永远是放进项目：跳过原因里要说「项目」，不能沿用会话文件夹那套话术
  const plan = planFolderUpload(entries, limitBytes, '项目');
  const dirName = localDirName(entries) || '未命名项目';
  const defaultName = truncateFolderName(dirName);
  upload.mode = mode;
  upload.phase = 'confirm';
  upload.plan = plan;
  upload.defaultName = defaultName;
  upload.nameTruncated = mode === 'create' && folderNameLength(dirName) > FOLDER_NAME_MAX;
  upload.targetFolderId = targetId;
  upload.targetName = appendFolder?.name ?? '';
  upload.usedBytes = usedBytes;
  upload.limitBytes = limitBytes;
  upload.threadId = '';
  pendingFolderTaskId = '';
  upload.visible = true;
}

/** 空文件夹：弹框只说明「项目里没有可上传的文件」，不建项目、不建任务 */
function openEmptyUploadDialog(targetId: string | null) {
  const appendFolder = targetId ? (folderWorkspace.folderById(targetId) ?? null) : null;
  upload.mode = targetId ? 'append' : 'create';
  upload.phase = 'confirm';
  upload.plan = null;
  upload.defaultName = '';
  upload.nameTruncated = false;
  upload.targetFolderId = targetId;
  upload.targetName = appendFolder?.name ?? '';
  upload.usedBytes = 0;
  upload.threadId = '';
  pendingFolderTaskId = '';
  upload.visible = true;
}

function closeUploadDialog() {
  const wasVisible = upload.visible;
  upload.visible = false;
  upload.plan = null;
  upload.nameTruncated = false;
  upload.usedBytes = 0;
  if (upload.phase === 'confirm') {
    pendingFolderTaskId = '';
  }
  if (upload.phase !== 'uploading' && upload.phase !== 'creating') {
    upload.phase = 'confirm';
  }
  // 关掉的是后来又打开的那个弹框，而还有项目在后台传着（之前点过「最小化」）：关完回到它的进度胶囊，
  // 别把查看进度的入口一起关没（2026-12-20 审查查出；项目行上的进度不受影响）。
  // 弹框同时交回那一轮上传管（给它换一个新的轮次号）：不交的话它传完时收尾仍判「弹框归新一轮」，
  // 胶囊永远停在「上传中 n/n」不收（2026-12-20 真机查出）；标题、「重试失败项」认的项目也要跟着换回来。
  // 认不出是哪一轮（不是这个页面发起的批次）就不接：接了也没有人替它收尾
  if (upload.phase === 'confirm' && folderUploadStore.resumeMinimizedInflight()) {
    const inflight = folderUploadStore.current;
    const round = inflight ? uploadRounds.get(folderUploadKey(inflight.folderId, inflight.threadId)) : undefined;
    if (round) {
      uploadRunSeq += 1;
      round.run = uploadRunSeq;
      upload.mode = round.mode;
      upload.targetFolderId = round.folderId;
      upload.targetName = round.folderName;
      upload.threadId = round.threadId;
      upload.phase = 'uploading';
      upload.visible = true;
    }
  }
  if (!wasVisible) {
    return;
  }
  // 弹框是从「选择项目」菜单 / 项目行菜单里点出来的：打开时焦点所在的那个菜单项随菜单卸载已经不在页面上，
  // 弹框自己的「焦点还原」落空 → 焦点掉在页面上（键盘用户按 Tab 得从头走）。这里接回输入框；触屏不抢（会弹软键盘）
  void nextTick(() => {
    if (typeof document === 'undefined' || document.activeElement !== document.body) {
      return;
    }
    if (typeof window !== 'undefined' && window.matchMedia('(hover: none)').matches) {
      return;
    }
    composerRef.value?.focus?.();
  });
}

function onUploadVisible(v: boolean) {
  if (v) {
    upload.visible = true;
    return;
  }
  if (upload.phase === 'confirm') {
    // 确认态关掉 = 取消：同样作废这一轮（弹框三条关闭路径都走 cancel 事件，这里兜底）
    onUploadCancel();
    return;
  }
  if (upload.phase === 'settled') {
    closeUploadDialog();
    return;
  }
  // 创建中不可关闭；上传中关闭 = 最小化（弹框右上角关闭走 @minimize，这里兜底）
  if (upload.phase === 'uploading') {
    folderUploadStore.minimize();
  }
}

function onUploadCancel() {
  if (upload.phase !== 'confirm') {
    return;
  }
  // 取消 = 这一轮作废（上传轮次 +1）：追加到已有项目时点了「开始上传」要先查任务号，那一会儿弹框还在确认态、
  // 还能取消——不递增的话查完照样开始上传（2026-12-20 审查查出）
  uploadRunSeq += 1;
  closeUploadDialog();
}

function onUploadMinimize() {
  folderUploadStore.minimize();
}
function onUploadRestore() {
  folderUploadStore.restore();
}
function onUploadRetryFailed() {
  const key = upload.targetFolderId ? folderUploadKey(upload.targetFolderId) : '';
  if (!key) {
    return;
  }
  upload.phase = 'uploading';
  void folderUploadStore.retryFailed(key);
}

/** 弹框确认：新建 → createFolderTask（失败重试复用同一 threadId）→ load(true)；追加 → 用项目任一任务 threadId */
async function onUploadConfirm(name: string) {
  if (upload.phase !== 'confirm' || uploadConfirmBusy) {
    return;
  }
  const plan = upload.plan;
  if (!plan || plan.accepted.length === 0) {
    return;
  }
  const run = ++uploadRunSeq;
  const epoch = currentScopeEpoch();
  const mode = upload.mode;
  let folderId: string | null = upload.targetFolderId;
  let folderName = upload.targetName;
  let threadId = '';
  let createdRow: AssistantConversation | null = null;

  if (mode === 'create') {
    const trimmed = String(name ?? '').trim();
    const nameLen = folderNameLength(trimmed);
    if (nameLen < 1 || nameLen > FOLDER_NAME_MAX) {
      pushToast('项目名称须为 1-60 个字', 'err');
      return;
    }
    upload.phase = 'creating';
    try {
      const tid = pendingFolderTaskId || (pendingFolderTaskId = newThreadId());
      const res: any = await createFolderTask(tid, trimmed);
      const row = (res?.data ?? res) as AssistantConversation;
      // 两个防御分支只用固定文案：200 响应里的 msg 恒为「操作成功」，拿它当失败原因会弹一条红色的「操作成功」
      // （2026-12-20 审查查出）。取错误文字的规则不变：业务错误自带的话 → 中文兜底
      if (!row || !row.threadId) {
        throw new BusinessError(500, '项目创建失败');
      }
      const fid = folderKey(row.folderId);
      if (!fid) {
        throw new BusinessError(500, '项目创建失败');
      }
      folderId = fid;
      folderName = trimmed;
      threadId = row.threadId;
      createdRow = row;
      pendingFolderTaskId = '';
    } catch (e: unknown) {
      if (run !== uploadRunSeq) {
        return;
      }
      upload.phase = 'confirm';
      pushToast(folderErrText(e, '项目创建失败，请稍后再试'), 'err');
      return;
    }
    if (run !== uploadRunSeq || !isScopeEpochCurrent(epoch)) {
      return;
    }
    upload.targetFolderId = folderId;
    upload.targetName = folderName;
    await folderWorkspace.load(true);
    if (run !== uploadRunSeq || !isScopeEpochCurrent(epoch)) {
      return;
    }
  } else {
    if (!folderId) {
      upload.phase = 'confirm';
      return;
    }
    // 查这个项目下哪条任务还要一会儿：这一会儿弹框仍在确认态、主按钮还能点，挡住重复点击（同一次上传不许发两遍）
    uploadConfirmBusy = true;
    try {
      threadId = await firstFolderThreadId(folderId);
    } finally {
      uploadConfirmBusy = false;
    }
    if (run !== uploadRunSeq || !isScopeEpochCurrent(epoch)) {
      return;
    }
    if (!threadId) {
      threadId = newThreadId();
    }
  }

  upload.phase = 'uploading';
  upload.threadId = threadId;
  const ctx: UploadSettleCtx = {
    run,
    epoch,
    mode,
    folderId: folderId as string,
    folderName,
    threadId,
    createdRow,
    opened: false,
    // 发起上传那一刻人在哪（空白新任务 / 某个项目的新任务草稿 / 某条任务）、输入框里已有什么字：
    // 上传结束时人还在这里、没在等回答、也没再动输入框，才自动打开新任务
    originThreadId: state.threadId,
    originDraftFolderId: folderWorkspace.draftFolderId,
    originDraftText: composerRef.value?.draftText ?? ''
  };
  uploadRounds.set(folderUploadKey(folderId, threadId), ctx);
  try {
    await folderUploadStore.startUpload({
      folderId,
      folderName,
      threadId,
      files: plan.accepted,
      limitBytes: upload.limitBytes,
      // 同一项目上一批还在传时这一批排在它后面等；等的过程中用户换了账号 / 作用域，就不再开始
      abandoned: () => !isScopeEpochCurrent(epoch),
      onSettled: (batch: FolderUploadBatch) => {
        void handleUploadSettled(batch, ctx);
      }
    });
  } catch (e: unknown) {
    if (run === uploadRunSeq) {
      upload.phase = 'settled';
      pushToast(folderErrText(e, '上传失败，请稍后再试'), 'err');
    }
  }
}

interface UploadSettleCtx {
  run: number;
  epoch: number;
  mode: 'create' | 'append';
  folderId: string;
  folderName: string;
  threadId: string;
  createdRow: AssistantConversation | null;
  opened: boolean;
  /** 发起上传那一刻的当前任务号（空白新任务 = null） */
  originThreadId: string | null;
  /** 发起上传那一刻新任务草稿所属的项目（没选项目 = null） */
  originDraftFolderId: string | null;
  /** 发起上传那一刻输入框里的文字：结束时变了 = 人上传期间在打字 */
  originDraftText: string;
}

/** 上传结束（全部成功或部分失败触发；重试后再次触发）：摘要 toast + 失效信息卡/任务缓存 + 刷新列表 */
async function handleUploadSettled(batch: FolderUploadBatch, ctx: UploadSettleCtx) {
  if (!isScopeEpochCurrent(ctx.epoch)) {
    return; // 已切作用域 / 切账号：丢弃。工作台卸载不改作用域纪元，靠下面的「不是最新一轮」挡住弹框收尾（提示与列表刷新照常）
  }
  // 结算数字在第一个 await 之前先记下来（2026-12-20 审查查出）：下面刷新列表要等一会儿，这一会儿用户点了
  // 「重试失败项」，批次里的失败数会被清零重传，等刷新完再读就会把提示说成「失败 0 个」
  const firstFailure = batch.failures?.[0];
  const failedPart = firstFailure
    ? `（${firstFailure.name ? firstFailure.name + '：' : ''}${firstFailure.reason || '上传失败'}）`
    : '';
  const done = batch.done;
  const failed = batch.failed;
  const skipped = batch.skipped;
  // 后来又开过新一轮上传（这个批次最小化后又选了目录 / 又传了一个文件夹）：弹框、气泡、焦点都归新一轮，
  // 旧批次的收尾不碰它们；但「传完了 / 有文件失败」必须照常说、项目下的任务列表也照常刷新。
  // 2026-12-20 真机：A 最小化 → 再传 B，A 传完一个字不出，A 里有文件失败也一个字不出（原先这里第一行就整段丢弃）
  const superseded = ctx.run !== uploadRunSeq;
  if (!superseded) {
    upload.phase = 'settled';
    // 最小化着的批次结束：不把摘要弹框弹回页面上挡人（计划 H16「上传不锁死页面」）。弹框的阶段一变就会按
    // 「没最小化」画出来，所以必须赶在第一个 await 之前关掉；摘要走下面的提示，失败清单与重试留在顶行与文件面板
    // （打开这个项目下的任务就能看到）
    if (batch.minimized === true) {
      closeUploadDialog();
    }
  }
  const folderId = folderKey(batch.folderId ?? ctx.folderId) ?? ctx.folderId;
  folderWorkspace.invalidateInfo(folderId);
  folderTreeRef.value?.invalidateFolder(folderId);
  await loadConversations(true);
  if (!isScopeEpochCurrent(ctx.epoch)) {
    return;
  }
  folderTreeRef.value?.invalidateFolder(folderId);
  // 提示排在「是不是最新一轮」的判断之前：刷新列表的这一会儿用户又发起了新上传，也不能把这批的完成 / 失败吞掉
  pushToast(
    `「${ctx.folderName || '项目'}」上传完成：成功 ${done} 个 / 失败 ${failed} 个 / 跳过 ${skipped} 个${failedPart}`,
    failed > 0 ? 'err' : skipped > 0 ? 'info' : 'ok'
  );
  if (superseded || ctx.run !== uploadRunSeq) {
    return; // 弹框、焦点、右栏都归新一轮上传管
  }
  // 当前打开的就是这个项目里的会话：让右栏文件清单也强制刷新（面板没挂载时由下次显式打开刷新兜底）
  if (state.threadId && !state.draftMode && folderWorkspace.threadFolderId === folderId) {
    void filePanel.refreshList({ force: true });
  }
  if (ctx.mode !== 'create' || ctx.opened) {
    return;
  }
  // 新任务只在这一刻自动打开一次（重试后再次结束也不拉）：人已经切到别的任务 / 别的项目就只留提示，
  // 不把人拉回来——计划 F2-5「异步返回时若已切走，不自动打开」（真机上曾出现：人在别的任务里打字，
  // 上传一结束页面被换成新任务，后面的字打进了新任务）
  ctx.opened = true;
  // 人正在等回答，或者上传期间在输入框里动过字（打了一半的问题 / 改了已有草稿）：同样只留提示，不自动打开——
  // 打开别的任务会先弹「中断生成」的确认；不弹确认时正在打的字会落到新任务的输入框里（2026-12-20 审查查出）
  if (
    state.sending ||
    (composerRef.value?.draftText ?? '') !== ctx.originDraftText ||
    state.threadId !== ctx.originThreadId ||
    folderWorkspace.draftFolderId !== ctx.originDraftFolderId
  ) {
    return;
  }
  const row =
    conversations.value.find((c) => c.threadId === ctx.threadId) ??
    ctx.createdRow ??
    ({
      id: ctx.threadId,
      threadId: ctx.threadId,
      title: ctx.folderName,
      lastMessageTime: '',
      status: 'ACTIVE',
      folderTask: '1',
      folderId: ctx.folderId
    } as AssistantConversation);
  await openConversation(row, { skipDraftGuard: true, navigate: true });
  if (ctx.run !== uploadRunSeq || !isScopeEpochCurrent(ctx.epoch)) {
    return;
  }
  if (state.threadId === ctx.threadId && fpWide.value) {
    siderTabs.show('files');
    filePanel.openList({ force: true });
  }
}

function conversationFromFolderTask(task: AssistantFolderTaskVo): AssistantConversation {
  return {
    id: task.id,
    threadId: task.threadId,
    title: task.title ?? null,
    lastMessageTime: task.lastMessageTime ?? '',
    status: task.archived ? 'ARCHIVED' : 'ACTIVE',
    running: task.running === true,
    folderTask: '1',
    folderId: task.folderId,
    lastRunStatus: task.lastRunStatus ?? null
  } as AssistantConversation;
}

/** 打开右侧文件面板并切到文件页签 */
function openFilesTab(force = false) {
  siderTabs.show('files');
  filePanel.openList(force ? { force: true } : undefined);
}

/** Composer 顶行「查看文件」：打开右侧文件面板文件页签并强制刷新 */
function onViewFiles() {
  siderTabs.show('files');
  filePanel.openList({ force: true });
}

/** 左栏点项目任务：打开旧会话；桌面端自动展开文件面板文件页签，窄屏只聚焦输入框（不自动盖住对话） */
async function onOpenFolderTask(payload: { task: AssistantFolderTaskVo; folder: AssistantFolderVo }) {
  await openConversation(conversationFromFolderTask(payload.task), { navigate: true });
  if (state.threadId !== payload.task.threadId) {
    return;
  }
  if (fpWide.value) {
    openFilesTab();
  } else {
    focusComposer();
  }
}

/** 任务行「查看文件」：打开该任务并强制刷新文件面板文件页签（显式动作，任何宽度都开） */
async function onViewTaskFiles(payload: { task: AssistantFolderTaskVo; folder: AssistantFolderVo }) {
  await openConversation(conversationFromFolderTask(payload.task), { navigate: true });
  if (state.threadId === payload.task.threadId) {
    openFilesTab(true);
  }
}

async function onArchiveFolderTask(payload: { task: AssistantFolderTaskVo; folder: AssistantFolderVo }) {
  const conv = conversationFromFolderTask(payload.task);
  await archiveConv(conv);
  folderTreeRef.value?.invalidateFolder(payload.folder.id);
  if (conv.status === 'ARCHIVED') {
    void loadConversations(true);
  }
}

async function onRenameFolderTask(payload: { task: AssistantFolderTaskVo; folder: AssistantFolderVo }, title: string) {
  try {
    // 请求标静默、这里只弹一条：原先全局弹一条 + 这里再弹一条固定文案，失败时两条提示叠在一起，
    // 后端给的原因还被固定文案挡住（2026-12-20 审查查出；与回修 F10 的「取字只认后端人话」同一口径）
    await renameConversation(payload.task.id, title, { silent: true });
    folderTreeRef.value?.invalidateFolder(payload.folder.id);
    void loadConversations(true);
  } catch (e: unknown) {
    pushToast(folderErrText(e, '重命名失败，请稍后再试'), 'err');
  }
}

function focusComposer() {
  nextTick(() => composerRef.value?.focus());
}

/** 项目信息卡要避开的区域：输入框整块（计划 F3：信息卡不遮挡输入区；输入框收起时返回空） */
function composerRect(): CardAnchor | null {
  const el = composerRef.value?.$el as HTMLElement | undefined | null;
  if (!el || typeof el.getBoundingClientRect !== 'function') {
    return null;
  }
  const r = el.getBoundingClientRect();
  return r.width > 0 && r.height > 0 ? { left: r.left, top: r.top, right: r.right, bottom: r.bottom } : null;
}

/** 项目行「新建任务」：显式带当前 folderId 新开草稿，焦点进输入框；已归档项目只读，不新开 */
async function onNewTaskInFolder(folder: AssistantFolderVo) {
  const fid = folderKey(folder.id);
  if (!fid || folder.archived === true) {
    return;
  }
  await onNewSession({ folderId: fid });
  if (folderWorkspace.draftMode && folderWorkspace.draftFolderId === fid) {
    focusComposer();
  }
}

/** 项目行「查看文件」：打开该项目下最近一条任务并打开右侧文件面板；没有任务只提示不报错 */
async function onProjectViewFiles(folder: AssistantFolderVo) {
  const fid = folderKey(folder.id);
  if (!fid) {
    return;
  }
  const run = ++projectViewSeq;
  const epoch = currentScopeEpoch();
  let tasks: AssistantFolderTaskVo[] = [];
  try {
    tasks = await listFolderTasks(fid, 1, 0);
  } catch (e: unknown) {
    if (run !== projectViewSeq || !isScopeEpochCurrent(epoch)) {
      return;
    }
    pushToast(folderErrText(e, '项目任务读取失败'), 'err');
    return;
  }
  if (run !== projectViewSeq || !isScopeEpochCurrent(epoch)) {
    return;
  }
  const first = tasks?.[0];
  if (!first) {
    pushToast('这个项目还没有任务', 'info');
    return;
  }
  await openConversation(conversationFromFolderTask(first), { navigate: true });
  if (run !== projectViewSeq || !isScopeEpochCurrent(epoch)) {
    return;
  }
  if (state.threadId === first.threadId) {
    openFilesTab(true);
  }
}

/** 项目改名 / 置顶 / 归档 / 恢复：走 folderWorkspace，失败用现有 pushToast 提示后端原话 */
async function onRenameFolder(folder: AssistantFolderVo) {
  const id = folderKey(folder.id);
  if (!id) {
    return;
  }
  let next = '';
  try {
    const res = (await ElMessageBox.prompt('项目名称（1–60 字）', '重命名项目', {
      inputValue: folder.name,
      confirmButtonText: '保存',
      cancelButtonText: '取消',
      inputValidator: (v: string) => {
        const len = folderNameLength(String(v ?? '').trim());
        return (len >= 1 && len <= FOLDER_NAME_MAX) || '项目名称须为 1-60 个字';
      }
    })) as { value?: string };
    next = String(res?.value ?? '').trim();
  } catch {
    return;
  }
  if (!next || next === folder.name) {
    return;
  }
  try {
    await folderWorkspace.rename(id, next);
  } catch (e: unknown) {
    pushToast(folderErrText(e, '重命名失败，请稍后再试'), 'err');
  }
}

async function onSetFolderPinned(folder: AssistantFolderVo, pinned: boolean) {
  const id = folderKey(folder.id);
  if (!id) {
    return;
  }
  try {
    await folderWorkspace.setPinned(id, pinned);
  } catch (e: unknown) {
    pushToast(folderErrText(e, pinned ? '置顶失败，请稍后再试' : '取消置顶失败，请稍后再试'), 'err');
  }
}

async function onSetFolderArchived(folder: AssistantFolderVo, archived: boolean) {
  const id = folderKey(folder.id);
  if (!id) {
    return;
  }
  try {
    await folderWorkspace.setArchived(id, archived);
  } catch (e: unknown) {
    pushToast(folderErrText(e, archived ? '归档失败，请稍后再试' : '恢复失败，请稍后再试'), 'err');
  }
}

/* ---- 项目图标弹框（FE-4）：apply-icon 走 folderWorkspace.setIcon ---- */
const iconPickerVisible = ref(false);
const iconPickerFolder = ref<{ id: string; name: string; icon: string | null }>({ id: '', name: '', icon: null });
function openProjectIconPicker(folder: AssistantFolderVo) {
  const id = folderKey(folder.id);
  if (!id) {
    return;
  }
  iconPickerFolder.value = { id, name: folder.name, icon: folder.icon ?? null };
  iconPickerVisible.value = true;
}
function onIconPickerVisible(v: boolean) {
  iconPickerVisible.value = v;
}
const applyProjectIcon = (id: string | number, icon: string | null) => folderWorkspace.setIcon(String(id), icon);
function onProjectIconApplied() {
  iconPickerVisible.value = false;
}

/* ---- 草稿转正 / 列表对齐 / 首句发出：任务缓存与当前项目归属 ---- */
/** 会话列表刷新后以真实行为准对齐项目归属（草稿转正 / 跨端改归属都能回正） */
function syncFolderFromConversationList(): void {
  if (!state.threadId || state.draftMode || folderWorkspace.draftMode) {
    return;
  }
  const row = conversations.value.find((c) => c.threadId === state.threadId);
  if (!row) {
    return;
  }
  const rowFolder = folderKey(row.folderId);
  if (rowFolder !== folderWorkspace.threadFolderId) {
    folderWorkspace.enterConversation(row.threadId, rowFolder, { archived: row.status === 'ARCHIVED' });
    folderTreeRef.value?.invalidateTasks();
  }
}

// 草稿转正（契约 §6）：第一句发出后 state.draftMode=false 且 threadId 换了，而共享状态还停在草稿态
// → 用转正前的 draftFolderId 归位到该会话，并作废该项目的任务缓存（真实行到达后由列表对齐）
watch(
  () => [state.draftMode, state.threadId] as const,
  ([draftMode, tid]) => {
    if (draftMode || !tid) {
      return;
    }
    if (tid === folderWorkspace.threadId) {
      return;
    }
    const draftFolder = folderKey(folderWorkspace.draftFolderId);
    folderWorkspace.enterConversation(tid, draftFolder, { archived: false });
    if (draftFolder) {
      folderTreeRef.value?.invalidateFolder(draftFolder);
    }
  },
  { immediate: true }
);

// 首句发出：项目任务缓存作废（项目树重新拉任务，草稿行由真实行接管）
watch(
  () => state.sending,
  (v, old) => {
    if (!old && v) {
      folderTreeRef.value?.invalidateTasks();
    }
  }
);

defineExpose({
  newSession: onNewSession,
  openConversation,
  /** Q5-1 手机档：顶栏「历史会话」按钮打开左栏抽屉（≤992 时 .side 变 mobile-open 抽屉） */
  openSide: () => {
    sideOpen.value = true;
  },
  restoreSession,
  /** 当前会话 threadId（设置页往返时记快照用；空态=空串） */
  currentThreadId: computed(() => state.threadId || ''),
  /** 当前会话的显示标题（题7②：带过设置页再回来，列表找不到行时接上标题） */
  currentTitle: computed(() => (selected.value ? displayTitle(selected.value) : '')),
  /** 单例里已经装着一条有内容的会话：没快照时用它兜底接回原会话 */
  hasSession: computed(() => state.turns.length > 0),
  reloadConversations: () => void loadConversations(true),
  setDraft: (t: string) => composerRef.value?.setDraft(t),
  /** 读草稿 / 清空 / 悬停灰字层：工作台悬停预填要判"框里有没有字、是不是我们填的那句"（批5 题四甲） */
  draftText: computed(() => composerRef.value?.draftText ?? ''),
  clearDraft: () => composerRef.value?.clearDraft(),
  setGhostText: (t: string | null) => composerRef.value?.setGhostText(t),
  focusComposer: () => composerRef.value?.focus()
});

watch(moreOpen, async (open) => {
  if (!open) return;
  await nextTick();
  moreMenuEl.value?.querySelector<HTMLButtonElement>('button')?.focus();
});
onMounted(() => {
  document.addEventListener('pointerdown', onMoreDocClick);
  document.addEventListener('pointerdown', onShareDocClick);
});
onBeforeUnmount(() => {
  document.removeEventListener('pointerdown', onMoreDocClick);
  document.removeEventListener('pointerdown', onShareDocClick);
});
</script>

<style lang="scss" scoped>
.dcs-as-session {
  display: flex;
  gap: 12px;
  /* Q21（2026-10-29 拍板前实测）：底部恒空 96px——原公式扣 --session-chrome
     （= app-chrome + 16 + --app-fab-yield 80），而壳层 .main-container/.app-main 早已改通高贴底，
     那 80px 是「给悬浮球让位」的历史值；本页悬浮球 v-show=false（index.vue：/ai/assistant 路由下整体隐藏），
     于是 1440×900 实测 root 底 804 / 视口 900，白空 96（80+16）。
     Q23（2026-10-29）：只扣页头，呼吸位交给 padding——全局 box-sizing=border-box，
     再减 24 等于「padding 之外又多留 24」，实测四边 12/12/12/36 不齐；现在四边同为 12。 */
  height: calc(100vh - var(--app-chrome) - var(--sp-top, 0px) - env(safe-area-inset-bottom, 0px));
  height: calc(100dvh - var(--app-chrome) - var(--sp-top, 0px) - env(safe-area-inset-bottom, 0px));
  padding: 12px;

  .side {
    width: 264px;
    flex: none;
    position: relative;
    display: flex;
    flex-direction: column;
    /* 题七甲（2026-11-04）：ZCode 同款——左栏是贴着窗口的一块浅灰面板，不是白卡；
       负 margin 吃掉根容器的 12px 呼吸位，右侧主对话区仍是白卡。 */
    margin: -12px 0 -12px -12px;
    padding: 0;
    line-height: 1.5;
    font-size: 13px;
    border: 0;
    border-radius: 0;
    background: var(--app-raised, #f5f5f5);
    overflow: hidden;

    .side-hd {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 8px;
      padding: 10px 12px 6px;

      .side-t {
        font-size: 14px;
        font-weight: 600;
        color: var(--dcs-text-primary);
      }
    }
    .side-search {
      margin: 0 10px 8px;
      width: calc(100% - 20px);
    }

    /* 批3.6：agent 壳左栏（新任务 / 五项导航 / 搜索）。
       只在本分支渲染，会话页走上面 .side-hd 旧样式，一行不受影响。
       字号只用 13（档内），间距只用 4/8/12，圆角 8——全部对齐 dcs-tokens。
       2026-11-13 视觉批 F5：原「SmartDock 工作区」行已删（不可点、零信息量，
       且把「新任务」挤下第一行）；样式随之移除，避免留孤儿选择器。 */
    .ag-side-hd {
      display: flex;
      align-items: center;
      gap: 8px;
      padding: 12px 8px 4px;

      .side-close {
        margin-left: auto;
      }
    }
    /* ZCode 同款新任务行：ghost、32px、左对齐、14px、无边框；悬停只铺一层浅中性底 */
    .ag-new {
      flex: 1;
      display: flex;
      align-items: center;
      justify-content: flex-start;
      gap: 8px;
      height: 32px;
      padding: 0 10px;
      border: 0;
      border-radius: 8px;
      background: transparent;
      color: var(--dcs-text-primary);
      font-family: inherit;
      font-size: 14px;
      font-weight: 400;
      cursor: pointer;
      transition: background-color 0.16s;

      &:hover {
        background: color-mix(in srgb, var(--app-text, #181818) 6%, transparent);
      }
      &:active {
        background: color-mix(in srgb, var(--app-text, #181818) 10%, transparent);
      }
      /* 焦点环跟本组件自己的按钮走：宿主 index.vue 那条 :is(button,[role=button]) 是 scoped，
         穿不进这个文件，否则同屏会出现「2px 深色环 + 浏览器默认蓝环」两套 */
      &:focus-visible {
        outline: 2px solid var(--el-color-primary);
        outline-offset: 2px;
      }
    }
    .ag-side-search {
      margin: 2px 8px 4px;
      width: calc(100% - 16px);
    }
    /* 会话列表头（ZCode 的列表标题行）：14px/500 弱色 + 搜索/筛选图标；顶部细分隔线 */
    .ag-list-hd {
      display: flex;
      align-items: center;
      gap: 4px;
      margin-top: 8px;
      padding: 10px 8px 4px 10px;
      border-top: 1px solid var(--dcs-border-color-lighter);
      font-size: 14px;
      font-weight: 500;
      color: var(--dcs-text-secondary);
      user-select: none;
    }
    .ag-list-title {
      flex: 1;
      min-width: 0;
    }
    .ag-list-ic {
      flex: none;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      width: 24px;
      height: 24px;
      border: 0;
      border-radius: var(--dcs-radius-sm);
      background: transparent;
      color: var(--dcs-text-secondary);
      cursor: pointer;

      &:hover,
      &.on {
        background: color-mix(in srgb, var(--app-text, #181818) 6%, transparent);
        color: var(--dcs-text-primary);
      }
      &:focus-visible {
        outline: 2px solid var(--el-color-primary);
        outline-offset: 1px;
      }
    }
    .ag-filter-wrap {
      position: relative;
      flex: none;
    }
    .ag-filter-menu {
      position: absolute;
      top: calc(100% + 4px);
      right: 0;
      z-index: 20;
      min-width: 128px;
      padding: 4px;
      border: 1px solid var(--color-border);
      border-radius: 8px;
      background: var(--color-menu);
      box-shadow: 0 8px 24px rgb(0 0 0 / 12%);
      display: flex;
      flex-direction: column;
      gap: 1px;
    }
    .ag-filter-it {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 8px;
      width: 100%;
      padding: 6px 8px;
      border: 0;
      border-radius: var(--dcs-radius-sm);
      background: transparent;
      color: var(--dcs-text-regular);
      font-family: inherit;
      font-size: 13px;
      text-align: left;

      cursor: pointer;

      &:hover {
        background: var(--el-fill-color-light);
      }
      &.on {
        color: var(--dcs-text-primary);
        font-weight: 500;
        background: color-mix(in srgb, var(--app-text, #181818) 6%, transparent);
      }
    }
    .ag-filter-sep {
      height: 1px;
      margin: 3px 2px;
      background: var(--color-border, var(--dcs-border-color-lighter));
    }
    .ag-filter-hd {
      padding: 2px 8px;
      color: var(--dcs-text-placeholder);
      font-size: 12px;
    }
    .ag-search-row {
      padding: 0 8px 4px;
    }
    .ag-task-sec {
      padding: 2px 0 2px;
    }
    .ag-task-sec-hd {
      display: flex;
      align-items: center;
      gap: 4px;
      width: 100%;
      padding: 4px 10px;
      border: 0;
      background: transparent;
      color: var(--dcs-text-placeholder);
      font-family: inherit;
      font-size: 12px;
      cursor: pointer;

      &:hover {
        color: var(--dcs-text-secondary);
      }
      &:focus-visible {
        outline: 2px solid var(--el-color-primary);
        outline-offset: -2px;
      }
      .ag-task-count {
        margin-left: auto;
        font-variant-numeric: tabular-nums;
      }
    }
    /* 底部当前用户（只在 agent 壳渲染）——把「我是谁」钉在左栏底，不再挤进顶栏。
       2026-11-13 视觉批 F5b：去掉上方那条 border-top——左栏本来就没有别处横线，
       单独一条把底部分成一个「工具栏」；ZCode 同位置也没有分隔线。 */
    .ag-user {
      position: relative;
      flex: none;
      display: flex;
      align-items: center;
      gap: 8px;
      padding: 8px 10px;

      .ag-uav {
        width: 28px;
        height: 28px;
        flex: none;
        display: grid;
        place-items: center;
        border-radius: 50%;
        background: var(--dcs-text-primary);
        color: var(--el-bg-color);
        font-size: 12px;
        font-weight: 500;
      }
      .ag-umeta {
        flex: 1;
        min-width: 0;

        b {
          display: block;
          font-size: 13px;
          font-weight: 500;
          line-height: 1.3;
          color: var(--dcs-text-primary);
          overflow: hidden;
          text-overflow: ellipsis;
          white-space: nowrap;
        }
        span {
          display: none;
        }
      }
      .ag-uset {
        flex: none;
        width: 28px;
        height: 28px;
        display: inline-flex;
        align-items: center;
        justify-content: center;
        font-size: 13px;
        border: 0;
        border-radius: 6px;
        background: transparent;
        color: var(--dcs-text-secondary);
        cursor: pointer;

        &:hover {
          background: color-mix(in srgb, var(--app-text, #181818) 6%, transparent);
          color: var(--dcs-text-primary);
        }
        &:focus-visible {
          outline: 2px solid var(--el-color-primary);
          outline-offset: 1px;
        }
      }
    }

    .side-body {
      flex: 1;
      overflow-y: auto;
      padding: 0 8px 10px;
    }
    /* 工作台空的会话列表（ZCode 口径：线性图标 + 一行字，不加插画不加底色） */
    .ag-side-empty {
      display: flex;
      flex-direction: column;
      align-items: center;
      gap: 8px;
      padding: 26px 12px 14px;
      color: var(--dcs-text-placeholder);
      font-size: 12px;
      text-align: center;

      p {
        margin: 0;
      }
    }
  }

  /* Q5-1（2026-12-11）：工作台独立壳——整页平铺，左栏贴窗口边、主区不再套一张带边框的白卡。
     只挂在 .ws-in-agent 上，业务会话页（/ai/assistant）仍用原来的 12px 呼吸位 + 白卡。
     侧栏底色用 --el-fill-color：亮色跟 --app-raised（#fbfaf7）、深色 #25231f，随色板自动切，
     不写死颜色是为了不把深色档刷成浅色板。字号 14 是 Q5 基准（13 只留给元信息）。 */
  &.ws-in-agent {
    padding: 0;
    gap: 0;

    .side {
      margin: 0;
      background: var(--el-fill-color);
      font-size: 14px;
    }
    .main {
      border: 0;
      /* 圆角不再显式清零：底色透明 + 无边框后圆角不可见，
         留着还会多一条档外字面量（令牌门禁抓的就是这种） */
      background: transparent;
    }
    /* 2026-12-22 视觉改版：工作台会话阅读列收窄到 840（会话列 856，输入壳/正文同宽）；
       2026-12-25 纸墨紧凑版草稿列 720（有轮次 856）；长答案不再横跨整块面板 */
    :deep(.dcs-comp.full) {
      padding: 8px 8px 16px;
    }
    .main.ag-has-turns :deep(.dcs-comp.full .box) {
      max-width: calc(var(--dcs-col-max, 856px) - 16px);
    }
    .main.ag-has-turns :deep(.dcs-comp.full .queue-bar) {
      max-width: calc(var(--dcs-col-max, 856px) - 16px);
    }
    :deep(.dcs-flow.full) {
      padding: 28px 24px 16px;
    }
    .main.ag-has-turns :deep(.dcs-flow.full > *:not(.tobot):not(.rail)) {
      max-width: calc(var(--dcs-col-max, 856px) - 16px);
    }
    .main.ag-has-turns :deep(.dcs-flow.full) {
      gap: 16px;
    }
    .main.ag-has-turns :deep(.dcs-turn .bub) {
      line-height: 1.8;
    }
    .main.ag-has-turns :deep(.dcs-turn .bub .md p) {
      margin-bottom: 10px;
    }
    .ws-caps {
      padding: 0 8px 8px;
    }
    /* 顶部导航（AgentSideNav）自带 14px，这里只剩「新任务」按钮 */
    .ag-new {
      font-size: 14px;
    }
  }
  /* 分组头对齐 ZCode 日期标题：14px/500 弱色，不重复挂计数徽标 */
  .grp {
    display: flex;
    align-items: center;
    gap: 6px;
    padding: 10px 10px 4px;
    font-size: 14px;
    font-weight: 500;
    color: var(--dcs-text-secondary);
  }
  /* 2026-11-11：会话行与归档折叠条改成键盘可达（role=button + tabindex + Enter/Space），
     焦点必须看得见——用内缩环，256px 窄栏里不会被裁掉；focus-within 只负责显示行内操作 */
  .conv-item:focus-visible,
  .arch-fold:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: -2px;
  }

  .conv-item {
    display: flex;
    align-items: center;
    gap: 6px;
    min-height: 32px;
    padding: 0 8px;
    border-radius: 8px;
    cursor: pointer;
    position: relative;

    &:hover {
      background: color-mix(in srgb, var(--app-text, #181818) 6%, transparent);

      .c-ops {
        visibility: visible;
      }
    }
    /* 时间与操作同一个右槽：hover 只藏时间（保宽不横跳），操作绝对定位盖在同一位置 */
    &:hover.has-ops .c-time,
    &:focus-within.has-ops .c-time,
    &:hover.has-ops .c-unread,
    &:focus-within.has-ops .c-unread {
      visibility: hidden;
    }
    &:focus-within .c-ops {
      visibility: visible;
    }
    &.on {
      background: color-mix(in srgb, var(--app-text, #181818) 9%, transparent);
    }
    &.archived {
      opacity: 0.75;
    }
    .sslot {
      width: 16px;
      height: 16px;
      flex: none;
    }
    .s-pin {
      width: 16px;
      height: 16px;
      flex: none;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      color: var(--dcs-text-placeholder);
    }
    .sdot {
      /* 16px 状态槽：外槽定宽，圆点 7px 居中（与抽屉 sdot/统计面板 spdot 同 7px） */
      width: 16px;
      height: 16px;
      flex: none;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      background: transparent;

      &::before {
        content: '';
        width: 7px;
        height: 7px;
        border-radius: 50%;
        background: var(--dcs-color-success);
      }
    }
    /* 批D Q11-A：出错红点（最近一轮 error） */
    .sdot-err::before {
      background: var(--dcs-color-danger);
    }
    /* 批D Q11-A：回答中旋转标——EP loading 同款顺时针，主色弧线 */
    .sspin {
      flex: none;
      width: 16px;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      color: var(--el-color-primary);
      animation: dcs-sspin 0.9s linear infinite;
    }
    @keyframes dcs-sspin {
      to {
        transform: rotate(360deg);
      }
    }
    .c-main {
      flex: 1;
      min-width: 0;
    }
    .c-title {
      font-size: 14px;
      color: var(--dcs-text-primary);
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    .c-time {
      flex: none;
      font-size: 12px;
      color: var(--dcs-text-placeholder);
      font-variant-numeric: tabular-nums;
      /* Q4 甲：转圈与相对时间同一行、居中对齐 */
      display: inline-flex;
      align-items: center;
      gap: 4px;
    }
    /* Q10-17：未读蓝点（只认服务端 unread；不只靠颜色，title/aria-label 写明「未读」） */
    .c-unread {
      flex: none;
      width: 7px;
      height: 7px;
      border-radius: 999px;
      background: var(--el-color-primary);
    }
    .c-rename {
      width: 100%;
      font: inherit;
      font-size: 13px;
      border: 1px solid var(--el-color-primary);
      border-radius: var(--dcs-radius-sm);
      padding: 1px 4px;
      color: var(--dcs-text-primary);
      outline: none;
    }
    .c-ops {
      visibility: hidden;
      position: absolute;
      right: 8px;
      top: 50%;
      transform: translateY(-50%);
      display: flex;
      gap: 2px;

      button {
        border: none;
        background: none;
        cursor: pointer;
        font-size: 12px;
        padding: 2px;
        border-radius: var(--dcs-radius-sm);

        &:hover {
          background: var(--el-fill-color);
        }
        /* Q10-24：悬停操作按钮键盘聚焦可见（不只靠悬停） */
        &:focus-visible {
          outline: 2px solid var(--el-color-primary);
          outline-offset: 1px;
          background: var(--el-fill-color);
        }
      }
    }
  }
  /* 触摸屏没有 hover：操作常显（否则重命名/置顶/归档在手机上永不可达） */
  @media (hover: none) {
    .conv-item .c-ops {
      visibility: visible;
    }
    .conv-item.has-ops .c-time {
      visibility: hidden;
    }
  }
  .arch-fold {
    display: flex;
    align-items: center;
    gap: 6px;
    margin-top: 6px;
    /* R4 二改视觉统一：与「更早」折叠条同为虚线分隔 + chevron 右推（视觉席批注） */
    border-top: 1px dashed var(--dcs-border-color-lighter);
    font-size: 12px;
    color: var(--dcs-text-secondary);
    padding: 8px 6px;
    cursor: pointer;
    user-select: none;

    &:hover {
      color: var(--el-color-primary);
    }
    > .iswap:last-child {
      margin-left: auto;
    }
  }
  .load-more {
    padding: 8px 0 4px;
    text-align: center;
    font-size: 12px;
    color: var(--el-color-primary);
    cursor: pointer;
    user-select: none;

    &:hover {
      text-decoration: underline;
    }
  }

  /* 批3.6：agent 工作台空态布局。
     实机取证（1440×900 /agent）：.main 828 = intro 77 + 卡片区 285 + 标题条 45
     + 会话区 243 + 输入框 156，而欢迎卡本身 497 高——被塞进 243，只露 42% 还被输入框切断；
     根因是「工作台欢迎区」与 MsgFlow 自带的欢迎卡两块叠着。现在：
     ① 欢迎卡由 hide-welcome 关掉（MsgFlow 层）② 会话区在空态塌 0（这里）
     ③ 标题条在空态收起（「新会话」与进门内容重复）④ 剩下的内容作为一组居中。
     会话页 variant=session，agEmpty 恒 false，以上一条都不会命中。 */
  .main.ag-empty {
    /* 批4：整组下沉。实测原来是一像素不差的几何居中（上 295 / 下 294），但框内「上紧下松」——
       标题到输入框只有输入框自己的 8px 内边距，卡片下面却空 294px，眼睛就把整块读高了。
       center 对齐下 padding-top 只会把内容推下「一半」，所以乘 2：1080 屏 lift=28px、整组下沉约 56px。
       手机档在下方的 ≤992 里归零——那档内容已经比一屏高，下沉会把输入框顶出首屏。 */
    --ag-lift: clamp(0px, 2.6vh, 30px);
    padding-top: calc(var(--ag-lift) * 2);
    /* 批4：输入框投影走令牌，深色只换值。原来深色另写一条选择器，两条类计数相同，
       是靠一个 html 类型选择器破平局——日后给亮色那条多挂一个类，深色就静默失效 */
    --ag-box-shadow: var(--shadow-composer-soft);
    justify-content: center;
    /* 视口一矮（1440×720、125% 缩放）整组就比可用高还高：flex 居中 + overflow:hidden
       会把上下两端同时裁掉且够不到。safe center 在溢出时自动退化成 flex-start，
       配 overflow-y:auto 才有滚动口；不支持 safe 的浏览器退回上一行 center，不会更差。 */
    justify-content: safe center;
    overflow-y: auto;
    overflow-x: hidden;

    /* Q5-1（2026-12-11）：.chat-stage 是 .dcs-flow 外层的伸缩宿主（下方 .main :deep(.chat-stage)
       给了 flex:1）。只把内层 .dcs-flow 压成 0 高，外层仍吃满余高——空态就留着 300+px 空白，
       整组被顶到上半屏。两层一起塌掉，标题/输入框/chips 才作为一组真正居中。 */
    :deep(.chat-stage) {
      flex: 0 0 0;
      min-height: 0;
      height: 0;
      overflow: hidden;
    }
    /* 会话区是 MsgFlow 的根节点，用 :deep 穿透（同下方 992 断点的写法）。
       visibility:hidden 是兜底：万一哪天 height:0 被别的规则盖掉，里面的按钮也不会被 Tab 到 */
    :deep(.dcs-flow) {
      flex: 0 0 0;
      min-height: 0;
      height: 0;
      padding-top: 0;
      padding-bottom: 0;
      overflow: hidden;
      visibility: hidden;
    }
    /* 输入区平时坐在灰色页脚带上（和消息区分层）；空态没有消息，这条带子会横切白卡，
       看起来像一条悬空的灰杠——空态改成透明，输入框直接浮在白卡上。
       深色档例外：.box 与 .main 同为 --el-bg-color，透明后输入卡只剩 1px 描边、糊在面板里，
       所以深色下把 .box 抬一档底色，形体还在。 */
    :deep(.dcs-comp) {
      background: transparent;
      /* 批4：标题下沿到输入框上沿原来只有 8px（输入框自己的内边距），标题等于贴在框上。
         20 是 4/8/12/16/24/32 六档里的「一档半再多」，实测 1440/1920 都读得开 */
      padding-top: 20px;
    }
    /* :not(.focus) 是必需的：这条规则的类计数高于 Composer 自己的 .box.focus，
       不排除聚焦态就把蓝焦点边压掉了——全站只有本页「点了输入框没反应」 */
    :deep(.dcs-comp .box:not(.focus)) {
      border-color: var(--dcs-border-color);
    }
    :deep(.dcs-comp .box) {
      /* 批4：本页唯一「你要动手」的东西。原来只有 0 1px 2px 4%，和卡片一个平面；
         现在近处一条细边 + 远处一层柔光，让它成为页面上唯一浮起来的物件。
         再重一档就成浮层卡片，和整站「安静边框」的基调冲突——这是上限 */
      box-shadow: var(--ag-box-shadow);
    }
  }
  /* safe center 不支持时退回 flex-start（老 Chrome/Safari）：宁可贴着顶部，
     也别「居中后被上下同时裁掉、还没滚动口」 */
  @supports not (justify-content: safe center) {
    .main.ag-empty {
      justify-content: flex-start;
    }
  }

  /* 批4：手机档不下沉。390×844 实测内容本来就比一屏高 22px（要滚动才看得完第三张卡），
     再下沉只会把输入框往首屏外推；间隙也从 20 收到 12，省 8px 给技能卡 */
  @media (max-width: 992px) {
    .main.ag-empty {
      --ag-lift: 0px;
    }
    .main.ag-empty :deep(.dcs-comp) {
      padding-top: 12px;
    }
  }
  /* 批4：宽而矮的窗口（1440×720、宽屏拉半高）内容放不下时 safe center 会退成 flex-start，
     下沉就从「视觉补偿」变成「白占一块死区」把输入框再往下顶。内容高约 417、可用高约视口-74，
     解 417 + lift×2 > 可用高 得视口 < 520，把闸放在 560 留余量 */
  @media (min-width: 993px) and (max-height: 560px) {
    .main.ag-empty {
      --ag-lift: 0px;
    }
  }

  /* 右侧文件栏宿主（Q11）：贴 .main 右缘的 400px 竖栏，压在让位带之上 */
  .fp-host {
    position: absolute;
    top: 0;
    right: 0;
    bottom: 0;
    width: var(--fp-w, 400px);
    z-index: 4;
  }

  .main {
    flex: 1;
    min-width: 0;
    position: relative;
    display: flex;
    flex-direction: column;
    border: 1px solid var(--dcs-border-color-lighter);
    border-radius: var(--app-card-radius);
    background: var(--el-bg-color);
    overflow: hidden;
    /* 批 A Q3：自动化视图宿主——撤掉会话区专属的左右让位与画布伪元素，
       自动化页自带灰底与滚动（.auto-ws/.auto-main），这里只当一块完整画布 */
    &.auto-host {
      padding-right: 0;
      padding-left: 0;

      &::after {
        display: none;
      }
    }
    /* Q10-04：子页顶部的返回当前对话条（会话运行/保留时可见） */
    .sub-return-bar {
      display: flex;
      flex: none;
      align-items: center;
      justify-content: space-between;
      gap: 8px;
      padding: 6px 16px;
      border-bottom: 1px solid var(--dcs-border-color-lighter);
      background: var(--el-fill-color-light);
      font-size: 13px;
      color: var(--dcs-text-secondary);
    }
    .sub-return-bar .srb-tx {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      min-width: 0;
    }
    .sub-return-bar .srb-go {
      flex: none;
      height: 26px;
      padding: 0 10px;
      border: 1px solid var(--dcs-border-color-light);
      border-radius: var(--dcs-radius-sm);
      background: var(--el-bg-color);
      color: var(--dcs-text-primary);
      font-family: inherit;
      font-size: 12px;
      cursor: pointer;
    }
    .sub-return-bar .srb-go:hover {
      border-color: var(--el-color-primary);
      color: var(--el-color-primary);
    }
    /* Q8/Q9/三反馈② 廊位：StatPanel 按容器宽解算（fills P+4 / capped 2P+956-W / 0 贴列）写
       --sp-strip，本层消费——胶囊与面板始终贴内容列右缘，宽屏不再漂在空档；
       StatPanel 为 absolute 浮层不吃本层 padding，正文列与聊天框一起让、一起回
       Q32（2026-10-30）：mini 退状态点时另写 --sp-strip-l，**左右等量**——
       旧版只让右侧，列按剩余区居中 ⇒ 左 25 / 右 48（1280）差 23px，肉眼就是歪的 */
    /* 写文件 Q11（2026-12-04）：右侧文件栏常驻 400px——正文列与聊天框一起让位，
       文件栏自己 absolute 贴在右缘（和 StatPanel 同一套让位思路） */
    &.has-fp {
      --fp-w: 400px;
      /* 2026-12-06：文件栏打开时只为它让位，不再叠加 StatPanel 的 --sp-strip。
         统计胶囊已挪到文件栏左边（下面的 !important 规则），落在这一段让位里；
         两份都让的话 520px 栏宽把正文挤到 250px，标题只剩一个字 */
      padding-right: var(--fp-w, 400px);
    }
    padding-right: calc(var(--sp-strip, 0px) + var(--fp-w, 0px));
    padding-left: var(--sp-strip-l, 0px);
    transition:
      padding-right 0.3s ease,
      padding-left 0.3s ease;

    /* Q9-1：拖宽时让位跟手走，过渡动画反而像延迟（松手再恢复动画） */
    &.fp-resizing {
      transition: none;
    }

    /* Q28（2026-10-30 用户实拍两个红框）：让位带不留白。面板是浮在会话画布上的一层，
       它身后这条竖带以前是 .main 的白底，和右侧白卡糊成一片白；现在按答案区同一档
       画布色（--el-fill-color-light）铺底，整块读作「画布继续向右延」，面板落在画布上。
       伪元素只吃 padding 区（内容都在 padding-box 内），不遮任何子元素。 */
    &::after {
      content: '';
      position: absolute;
      inset: 0 0 0 auto;
      width: var(--sp-strip, 0px);
      background: var(--el-fill-color-light, #f5f5f5);
      pointer-events: none;
      transition: width 0.3s ease;
      /* Q36：滚动区（.dcs-flow）现在压进让位带里，得让它画在这条带之上——
         否则 6px 滚动条正好被带子盖掉（带子是定位元素，默认压在普通流内容上）。 */
      z-index: 0;
    }
    /* 文件栏打开时：统计胶囊挪到文件栏左边；让位带也左移，不钻到文件栏下面。
       StatPanel 的右锚是 JS 写的内联样式（按内容列现算），普通选择器盖不过内联；
       这里用 !important 覆盖，关掉文件栏后规则失效、内联运回接管。 */
    &.has-fp :deep(.stat-panel) {
      right: calc(var(--fp-w, 400px) + 16px) !important;
    }
    &.has-fp::after {
      /* 让位只留文件栏这一段，已经没有 --sp-strip 的空档要铺带子；再画会盖到正文上 */
      display: none;
    }

    .main-hd {
      display: flex;
      align-items: center;
      gap: 8px;
      /* Q29：标题跟正文列同一左缘——正文列居中后，标题还钉 14px 会在宽屏错开一大截
         （1920 实测列左 214、标题左 14）。列被帽限制时列左 =（内容区 − 列帽）/ 2；
         列撑满时上式会掉到负数，用 25 兜底（= 列内距，与 .box 实宽同位） */
      padding: 10px 14px;
      padding-left: calc(var(--sp-strip-l, 0px) + max(25px, calc((100% - var(--dcs-col-max, 900px)) / 2)));
      /* Q32：左侧让位后标题条会被推离卡片左缘、下边框缺一小段——负外边距吃掉让位宽、
         内距再补回来（padding 百分比对内层是「父内容宽」，不吃这层负 margin，故补一个 strip-l） */
      margin-left: calc(-1 * var(--sp-strip-l, 0px));
      /* Q28：让位带铺色后，标题条横贯整条（否则白底在带口断一刀）——
         负外边距吃掉让位宽、右内距补回来，文字位置不变，下边框一直画到右缘 */
      margin-right: calc(-1 * var(--sp-strip, 0px));
      padding-right: calc(14px + var(--sp-strip, 0px));
      position: relative;
      /* Q18：高于 .dcs-flow(1) 与 .dcs-comp(2)——标题栏的 ⋯ 菜单是它的子层，
         同 z=1 时被后面的消息流盖住，菜单看得见但点不到 */
      z-index: 3;
      background: var(--el-bg-color);
      border-bottom: 1px solid var(--dcs-border-color-lighter);
      font-weight: 600;
      color: var(--dcs-text-primary);

      /* Q9-1 拖宽后实测：右栏越宽、这一行越窄，裸 span 会缩到「一个字一行」。
         标题吃剩余宽度、放不下就省略号；徽章与按钮不收缩 */
      .main-hd-title {
        flex: 1 1 auto;
        min-width: 0;
        overflow: hidden;
        text-overflow: ellipsis;
        white-space: nowrap;
      }

      .el-tag {
        flex-shrink: 0;
      }

      /* 右栏开关（预览页重做 2026-12-07，照 ZCode WorkspaceSidePaneToggleButton）：
         ghost 图标按钮，开时带选中底；size=icon-md 的 28px 见方，图标 16px */
      .fp-toggle {
        margin-left: 4px;
        flex-shrink: 0;
        display: inline-flex;
        align-items: center;
        justify-content: center;
        width: 28px;
        height: 28px;
        padding: 0;
        border: 1px solid transparent;
        background: none;
        color: var(--dcs-text-secondary);
        border-radius: var(--dcs-radius-sm);
        cursor: pointer;

        &:hover {
          background: var(--el-fill-color-light);
          color: var(--dcs-text-primary);
        }
        &.on {
          background: var(--el-fill-color);
          color: var(--dcs-text-primary);
        }
        &:focus-visible {
          outline: 1px solid var(--el-color-primary);
          outline-offset: -1px;
        }
      }
    }
    /* 2026-12-07（02D）：MsgFlow 根下多了一层 .chat-stage（回合刻度的固定层宿主），
       弹性伸缩要在这一层吃满，内层 .dcs-flow 再撑满它。
       .main 是 flex 列，stage 作为子项默认 auto 宽——显式 width:100% 才能让
       下面 .dcs-flow.full 的负边距（滚动条贴右缘）仍然算在同一个宽度基准上。 */
    :deep(.chat-stage) {
      flex: 1;
      min-height: 0;
      width: 100%;
      min-width: 0;
    }
    :deep(.dcs-flow) {
      flex: 1;
    }
    /* Q36（2026-10-30 用户红圈「这个滚动条能不能放在最右侧」）：消息区滚动条原来贴的是
       「内容列右缘 + 24」，离卡内右缘整整一个让位宽（1920 实测滚动条 1715–1720、卡内右缘 1907）——
       因为滚动容器是 .dcs-flow，而让位是 .main 的 padding。把让位带并进滚动容器：
       负外边距吃掉 .main 的 padding-right，再由自己的 padding-right 补回来。
       **内容盒宽一格不变**（= 卡宽 − strip − 48 − 滚动条），所以列几何与 Q29–Q35 的两侧缝全部不动；
       变的只是滚动口——从「卡宽 − strip」变成整卡宽，滚动条因此贴到卡内右缘。
       与 .main-hd 用的是同一条负边距手法。过渡也必须同一条 0.3s：否则展开/收起时 .main 的 padding
       在动、负 margin 一步到位，滚动口会短暂比卡还宽（被 overflow:hidden 裁掉、滚动条闪一下）。 */
    :deep(.dcs-flow.full) {
      margin-right: calc(-1 * var(--sp-strip, 0px));
      padding-right: calc(24px + var(--sp-strip, 0px));
      position: relative;
      z-index: 1;
      transition:
        margin-right 0.3s ease,
        padding 0.3s ease;
    }
    /* A5 原型：欢迎卡限宽 640。宽屏加宽批 P2 回修（视觉席像素级实锤）：帽+auto 原落在
       .dcs-hero 容器层——flex 里 auto margin 压过 >* 规则的 flex-start，卡片对着整个
       主区居中，与内容列中轴错位 126px；帽下移到卡片层，容器吃列几何（.dcs-flow.full > *
       同列帽/贴左），卡片在列内居中=与输入框同中轴 */
    :deep(.dcs-hero .hero-card) {
      width: 100%;
      max-width: 640px;
      margin-inline: auto;
    }
    }
  }

/* 手机档文件抽屉（2026-12-06）：抽屉自带的标题栏关掉了，面板自己的标题栏顶到最上面，内边距跟着归零
   （原先四边各 20px：390 宽的屏上面板只占 295px，头顶还多一个重复的标题栏）。
   抽屉根节点由 el-drawer 渲染、teleport 到 body、身上没有 scope id——这条必须走 :global、写在顶层 */
:global(.fp-drawer .el-drawer__body) {
  padding: 0;
}

/* ≤992：左侧会话栏改历史抽屉，主对话区全宽 */
.side-toggle,
.side-close,
.side-mask {
  display: none;
}

/* 2026-11-11：原生 button 不继承父级字号，浏览器默认 13.3333px；壳内图标按钮显式归 13 档 */
.side-close,
.side-toggle {
  font-size: 13px;
}

@media (max-width: 992px) {
  .dcs-as-session {
    gap: 0;
    /* Q21 同口径：手机档 padding 8 → 四边同 8；悬浮球在会话路由同样隐藏，不再预留 fab-yield。
       Q23：呼吸位只靠 padding，公式不再额外减 16（box-sizing=border-box 会叠成 24）。 */
    height: calc(100vh - var(--app-chrome) - var(--sp-top, 0px) - env(safe-area-inset-bottom, 0px));
    height: calc(100dvh - var(--app-chrome) - var(--sp-top, 0px) - env(safe-area-inset-bottom, 0px));
    padding: 8px;

    .side {
      position: fixed;
      top: 0;
      bottom: 0;
      left: 0;
      z-index: 1201;
      width: min(28rem, 88vw);
      margin: 0;
      height: 100dvh;
      padding-top: var(--sp-top, 0px);
      padding-bottom: env(safe-area-inset-bottom, 0px);
      border-top: 0;
      border-bottom: 0;
      border-left: 0;
      border-radius: 0;
      transform: translateX(-100%);
      transition: transform 0.25s ease;

      &.mobile-open {
        transform: translateX(0);
      }
    }

    .side-mask {
      display: block;
      position: fixed;
      inset: 0;
      z-index: 1200;
      background: rgb(0 0 0 / 32%);
    }

    .side-toggle {
      display: inline-flex;
      align-items: center;
      flex: none;
      gap: 4px;
      min-height: 44px;
      padding: 0;
      border: none;
      background: none;
      color: var(--el-color-primary);
      font-size: 13px;
      font-weight: 500;
      cursor: pointer;
    }

    .side-close {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      flex: none;
      width: 44px;
      height: 44px;
      margin-left: auto;
      border: none;
      background: none;
      color: var(--dcs-text-secondary);
      cursor: pointer;
    }

    .main {
      width: 100%;
      padding-right: 0;

      /* Q8-B（照 ZCode 手机 web）：手机档空态自然居中（safe center 溢出时退化为
         flex-start + 可滚，不会把上下两端同时裁掉）；卡片已改 2 列，不再需要
         旧口径「竖排比一屏高所以贴顶」 */
      &.ag-empty {
        justify-content: safe center;
        overflow-y: auto;
        overflow-x: hidden;
        /* 手机档 .main 只清了右内距，左内距还挂着 StatPanel 写的 --sp-strip-l；
           空态面板是隐藏的，两边一起清干净，否则内容列会被整体右推 */
        padding-left: 0;

      }

      /* 手机端不占对话宽度；进度信息在消息流里仍可见。
         Q5 乙（2026-11-09 拍板）：≤560 改成「状态点 + 底部抽屉」——不再整块藏掉，
         手机用户不该少一只眼睛；窄平板档（560~992）仍不占宽度。 */
      :deep(.stat-panel) {
        display: none;
      }
      @media (max-width: 560px) {
        :deep(.stat-panel) {
          display: block;
        }
      }

      /* Q36：面板隐藏时让位本该是 0，但 StatPanel 仍会按宿主宽写 --sp-strip；
         这里把负边距收回去，否则滚动口会比卡片宽出一个 strip（被 overflow 裁掉、滚动条看不见） */
      :deep(.dcs-flow.full) {
        margin-right: 0;
        padding: 16px 16px 16px;
      }
    }

    /* 注意：这些规则在 .dcs-as-session 嵌套里，必须写 &.ws-in-agent，
       写 .ws-in-agent 会被编译成 .dcs-as-session .ws-in-agent（同一元素永远不命中） */
    &.ws-in-agent :deep(.dcs-flow.full) {
      padding: 16px 16px 16px;
    }
    &.ws-in-agent .main .main-hd {
      height: 48px;
      min-height: 48px;
      padding: 0 12px;
      box-sizing: border-box;
    }
    &.ws-in-agent .side-close {
      width: 32px;
      height: 32px;
    }
    &.ws-in-agent .ag-list-hd {
      height: 28px;
      margin-top: 0;
      padding: 0 8px 0 10px;
      box-sizing: border-box;
    }
    &.ws-in-agent .ag-task-sec-hd {
      height: 28px;
      padding: 0 10px;
      box-sizing: border-box;
    }
  }
}
/* ZCode 参考模仿 Q2-1：状态胶囊行宿主（与 Composer 同一列几何与横向 padding） */
.ws-caps {
  flex: none;
  position: relative;
  z-index: 3;
  padding: 0 24px 4px;
}
/* Q7-B：错误/限流横幅（中性表面，不铺红；等待态只有信息图标带琥珀色） */
.ws-dock-banner {
  flex: none;
  position: relative;
  z-index: 3;
  display: flex;
  align-items: center;
  gap: 8px;
  width: calc(100% - 16px);
  max-width: calc(var(--dcs-col-max, 856px) - 16px);
  margin: 0 auto 8px;
  padding: 9px 10px 9px 12px;
  border: 0.5px solid var(--color-border, var(--dcs-border-color-light));
  border-radius: 12px;
  background: var(--color-surface, var(--el-bg-color));
  color: var(--color-foreground-subtle, var(--dcs-text-regular));
  font-size: 13px;
  line-height: 1.5;

  .wb-ic {
    display: inline-flex;
    flex: none;
    color: var(--color-destructive, var(--dcs-color-danger, #f56c6c));
    opacity: 0.75;
  }
  &.rate .wb-ic {
    color: var(--color-warning, var(--el-color-warning, #e6a23c));
  }
  .wb-txt {
    min-width: 0;
    flex: 1;
  }
  .wb-wait {
    flex: none;
    font-size: 12px;
    color: var(--dcs-text-placeholder);
    font-variant-numeric: tabular-nums;
  }
  .wb-retry {
    flex: none;
    border: 0;
    border-radius: 8px;
    padding: 4px 10px;
    font-size: 12px;
    line-height: 18px;
    cursor: pointer;
    color: var(--color-primary-foreground, var(--el-bg-color));
    background: var(--color-primary, var(--dcs-text-primary, #1f2328));

    &:disabled {
      cursor: not-allowed;
      color: var(--el-text-color-placeholder);
      background: var(--color-surface, var(--el-fill-color-light));
    }
  }
  .wb-x {
    flex: none;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: 24px;
    height: 24px;
    border: 0;
    border-radius: var(--dcs-radius-sm);
    background: none;
    color: var(--dcs-text-placeholder);
    cursor: pointer;

    &:hover {
      color: var(--dcs-text-regular);
      background: var(--el-fill-color-light);
    }
  }
}
@media (max-width: 992px) {
  .ws-dock-banner {
    width: calc(100% - 16px);
    margin-bottom: 6px;
  }
}

/* ============================================================
   2026-12-15 ZCode 配色拍板 Q6/Q7/Q8 工作台壳覆盖（仅 .ws-in-agent）
   ============================================================ */
.dcs-as-session.ws-in-agent {
  padding: 8px 8px 8px 0;
  gap: 0;
  background: transparent;
}
.dcs-as-session.ws-in-agent .side {
  margin: 0;
  width: 264px;
  background: transparent;
  font-size: 14px;
}
.dcs-as-session.ws-in-agent .main {
  border: 0.5px solid var(--app-border);
  border-radius: 12px;
  background: var(--app-ground);
  box-shadow: 0 1px 2px rgb(0 0 0 / 4%);
}
.dcs-as-session.ws-in-agent .ag-brand {
  flex: none;
  display: flex;
  align-items: center;
  gap: 8px;
  height: 48px;
  padding: 0 12px;
  color: var(--color-foreground);
  font-size: 14px;
  font-weight: 600;
  white-space: nowrap;
}
.dcs-as-session.ws-in-agent .ag-brand-tx {
  overflow: hidden;
  text-overflow: ellipsis;
}
/* Q10-07：侧栏收起入口 / 拖宽手柄 / 收起后的展开栏 */
.dcs-as-session.ws-in-agent .ag-brand .side-collapse {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  padding: 0;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--color-foreground-subtle, var(--dcs-text-secondary));
  cursor: pointer;
}
.dcs-as-session.ws-in-agent .ag-brand .side-collapse:hover {
  background: var(--color-hover, var(--dcs-bg-fill-light));
  color: var(--color-foreground, var(--dcs-text-primary));
}
.dcs-as-session.ws-in-agent .ag-brand .side-collapse:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: 1px;
}
.side-resizer {
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  width: 4px;
  z-index: 6;
  cursor: col-resize;
  touch-action: none;
}
.side-resizer:hover,
.side-resizer:focus-visible {
  background: var(--dcs-border-color);
  outline: none;
}
.side-reopen {
  flex: none;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  width: 44px;
  padding: 12px 0 8px;
}
.side-reopen-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  padding: 0;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--color-foreground-subtle, var(--dcs-text-secondary));
  cursor: pointer;
}
.side-reopen-btn:hover {
  background: var(--color-hover, var(--dcs-bg-fill-light));
  color: var(--color-foreground, var(--dcs-text-primary));
}
.side-reopen-btn:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: 1px;
}
/* Q10-08：左下个人菜单 */
.ag-user-btn {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 4px;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;
}
.ag-user-btn:hover {
  background: color-mix(in srgb, var(--app-text, #181818) 6%, transparent);
}
.ag-user-btn:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: 1px;
}
.ag-user-menu {
  position: absolute;
  left: 8px;
  right: 8px;
  bottom: calc(100% + 4px);
  z-index: 30;
  display: flex;
  flex-direction: column;
  padding: 4px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-md);
  background: var(--dcs-bg-card);
  box-shadow: 0 8px 24px rgb(0 0 0 / 12%);
}
.ag-um-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  width: 100%;
  min-height: 32px;
  padding: 0 8px;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--dcs-text-primary);
  font-family: inherit;
  font-size: 13px;
  text-align: left;
  cursor: pointer;
}
.ag-um-row:hover {
  background: var(--dcs-bg-fill-light);
}
.ag-um-row:focus-visible,
.ag-um-opt:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: -2px;
}
.ag-um-val {
  color: var(--dcs-text-secondary);
  font-size: 12px;
}
.ag-um-sub {
  display: flex;
  flex-direction: column;
  padding: 2px 0 4px 8px;
}
.ag-um-opt {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  min-height: 30px;
  padding: 0 8px;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--dcs-text-regular);
  font-family: inherit;
  font-size: 13px;
  text-align: left;
  cursor: pointer;
}
.ag-um-opt:hover {
  background: var(--dcs-bg-fill-light);
}
.ag-um-opt.on {
  color: var(--dcs-color-primary);
}
.ag-um-sep {
  height: 1px;
  margin: 4px 0;
  background: var(--dcs-border-color-light);
}
.ag-um-danger {
  color: var(--dcs-color-danger);
}
@media (max-width: 992px) {
  .dcs-as-session.ws-in-agent .ag-brand .side-collapse {
    display: none;
  }
}
.dcs-as-session.ws-in-agent .ag-side-hd {
  padding: 4px 8px 4px;
}
.dcs-as-session.ws-in-agent .ag-new {
  gap: 8px;
  height: 32px;
  font-size: 14px;
  color: var(--color-foreground);
}
.dcs-as-session.ws-in-agent .ag-new:hover {
  background: var(--color-hover);
}
.dcs-as-session.ws-in-agent .ag-new:active {
  background: var(--color-selected);
}
.dcs-as-session.ws-in-agent .ag-new.on {
  background: var(--color-selected);
}
.dcs-as-session.ws-in-agent .ag-list-count {
  flex: none;
  margin-right: 2px;
  color: var(--app-faint);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}
.dcs-as-session.ws-in-agent .ag-list-ic:hover,
.dcs-as-session.ws-in-agent .ag-list-ic.on {
  background: var(--color-surface-hover);
  color: var(--color-foreground);
}
.dcs-as-session.ws-in-agent .ag-filter-menu {
  background: var(--color-menu);
  border-color: var(--color-border);
}
.dcs-as-session.ws-in-agent .ag-filter-it:hover {
  background: var(--color-menu-hover);
}
.dcs-as-session.ws-in-agent .ag-filter-it.on {
  background: var(--color-surface-hover);
}
/* ZCode ProjectTaskRows 日期标题：px-2.5 pt-2 pb-1 text-ui-base font-medium text-foreground-subtle；
   纯文字，不画卡片/胶囊/阴影/箭头/计数，也没有左侧引导线 */
.dcs-as-session.ws-in-agent .grp {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 8px 10px 4px;
  border: 0;
  background: transparent;
  box-shadow: none;
  color: var(--color-foreground-subtle);
  font-size: 14px;
  font-weight: 500;
  user-select: none;
}
.dcs-as-session.ws-in-agent .conv-item:hover {
  background: var(--color-surface-hover);
}
.dcs-as-session.ws-in-agent .conv-item.on {
  background: var(--color-selected);
}
.dcs-as-session.ws-in-agent .conv-item .c-ops {
  right: 4px;
  gap: 0;
}
.dcs-as-session.ws-in-agent .conv-item .c-ops button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  padding: 0;
  border-radius: var(--dcs-radius-sm);
}
.dcs-as-session.ws-in-agent .conv-item .c-ops button:hover {
  background: var(--color-hover);
}
.dcs-as-session.ws-in-agent .main .main-hd.ag-main-hd {
  height: 48px;
  min-height: 48px;
  padding: 0 12px;
  margin-left: 0;
  margin-right: 0;
  box-sizing: border-box;
  background: transparent;
  border-bottom: 1px solid color-mix(in srgb, var(--color-foreground) 5%, transparent);
  color: var(--color-foreground);
  font-size: 14px;
  font-weight: 600;
}
.dcs-as-session.ws-in-agent .main .main-hd.ag-main-hd.is-draft {
  border-bottom-color: transparent;
}
.dcs-as-session.ws-in-agent .main .main-hd.ag-main-hd .main-hd-title {
  flex: 0 1 auto;
  min-width: 0;
  font-size: 14px;
  font-weight: 600;
}
/* Q3-1：非团会话标题旁只读专家标签（无底色胶囊、无箭头、不可点，超出省略不挤右栏按钮） */
.dcs-as-session.ws-in-agent .main .main-hd.ag-main-hd .main-hd-expert {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex: 0 1 auto;
  min-width: 0;
  max-width: 120px;
  font-size: 12px;
  font-weight: 400;
  color: var(--dcs-text-secondary, #6b6b6b);
  white-space: nowrap;
  cursor: default;
}

.dcs-as-session.ws-in-agent .main .main-hd.ag-main-hd .main-hd-expert .main-hd-expert-tx {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
@media (max-width: 640px) {
  /* 390 标题栏总宽紧：标题保底 4 个汉字（56px），专家标签上限 64px 只作辅助标记 */
  .dcs-as-session.ws-in-agent .main .main-hd.ag-main-hd .main-hd-title {
    flex: 1 1 auto;
    min-width: 56px;
  }
  .dcs-as-session.ws-in-agent .main .main-hd.ag-main-hd .main-hd-expert {
    max-width: 52px;
    flex: 0 0 auto;
  }
  .dcs-as-session.ws-in-agent .main .main-hd.ag-main-hd .main-hd-expert .iswap {
    display: none;
  }
}
/* 图标接线板 Q5：灰色线框文件夹 → ZCode 同款橙色文件夹图标（16px） */
.dcs-as-session.ws-in-agent .main .main-hd.ag-main-hd .main-hd-ico {
  flex: none;
  width: 16px;
  height: 16px;
  display: block;
  object-fit: contain;
}
.dcs-as-session.ws-in-agent .main .main-hd.ag-main-hd .sp {
  flex: 1;
}
.dcs-as-session.ws-in-agent .main-hd-more {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  padding: 0;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--color-foreground-subtle);
  cursor: pointer;
}
.dcs-as-session.ws-in-agent .main-hd-more:hover {
  background: var(--color-hover);
  color: var(--color-foreground);
}
.dcs-as-session.ws-in-agent .main-more-wrap {
  position: relative;
  flex: none;
}
/* Q8 会话分享：浮层（含左侧勾选面板）贴在分享按钮下方、右缘对齐；z-index 压过右栏与消息流 */
.dcs-as-session.ws-in-agent .share-wrap {
  position: relative;
  flex: none;
}
.dcs-as-session.ws-in-agent .share-wrap > .share-row {
  position: absolute;
  top: calc(100% + 6px);
  right: 0;
  z-index: 40;
}
@media (max-width: 640px) {
  .dcs-as-session.ws-in-agent .share-wrap > .share-row {
    position: fixed;
    left: 8px;
    right: 8px;
    top: 56px;
    z-index: 60;
  }
}
.dcs-as-session.ws-in-agent .main-more-menu {
  position: absolute;
  top: calc(100% + 4px);
  left: 0;
  z-index: 30;
  min-width: 120px;
  padding: 4px;
  border: 1px solid var(--color-border);
  border-radius: 8px;
  background: var(--color-menu);
  box-shadow: 0 8px 24px rgb(0 0 0 / 12%);
  display: flex;
  flex-direction: column;
  gap: 1px;
}
.dcs-as-session.ws-in-agent .main-more-menu button {
  width: 100%;
  padding: 6px 8px;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--color-foreground);
  font-family: inherit;
  font-size: 13px;
  text-align: left;
  cursor: pointer;
}
.dcs-as-session.ws-in-agent .main-more-menu button:hover {
  background: var(--color-menu-hover);
}
.dcs-as-session.ws-in-agent .hd-back {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 28px;
  padding: 0 8px;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--color-foreground-subtle);
  font-family: inherit;
  font-size: 12px;
  font-weight: 400;
  white-space: nowrap;
  cursor: pointer;
}
.dcs-as-session.ws-in-agent .hd-back:hover {
  background: var(--color-hover);
  color: var(--color-foreground);
}
.dcs-as-session.ws-in-agent .hd-back-m {
  display: none;
}
.dcs-as-session.ws-in-agent .main.ag-empty .main-hd.ag-main-hd {
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  z-index: 2;
}
.my-actions-note {
  margin: 0 0 var(--dcs-space-md);
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-base);
  line-height: 1.6;
}
.my-actions-state {
  display: flex;
  align-items: center;
  gap: var(--dcs-space-sm);
  padding: var(--dcs-space-lg) 0;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-base);
}
.my-actions-error {
  color: var(--dcs-color-danger);
}
.my-actions-retry {
  padding: 2px var(--dcs-space-sm);
  border: 1px solid var(--dcs-border-color);
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-sm);
  cursor: pointer;
}
.my-actions-list {
  display: flex;
  flex-direction: column;
  gap: var(--dcs-space-xs);
  max-height: 50vh;
  margin: 0;
  padding: 0;
  overflow-y: auto;
  list-style: none;
}
.my-actions-row {
  display: grid;
  grid-template-columns: 140px 140px 80px minmax(0, 1fr);
  gap: var(--dcs-space-sm);
  align-items: start;
  padding: var(--dcs-space-sm) 0;
  border-bottom: 1px solid var(--dcs-border-color-lighter);
  font-size: var(--dcs-font-base);
}
.my-actions-time,
.my-actions-status {
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
}
.my-actions-summary {
  min-width: 0;
  overflow-wrap: anywhere;
  color: var(--dcs-text-regular);
}
@media (max-width: 992px) {
  .my-actions-row {
    grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  }
  .dcs-as-session.ws-in-agent {
    padding: 0;
  }
  .dcs-as-session.ws-in-agent .main.ag-empty {
    padding-top: 48px;
  }
  .dcs-as-session.ws-in-agent .side {
    background: var(--app-frame);
  }
  .dcs-as-session.ws-in-agent .main {
    border: 0;
    border-radius: var(--dcs-radius-xs);
    box-shadow: none;
  }
  .dcs-as-session.ws-in-agent .hd-back-tx {
    display: none;
  }
  .dcs-as-session.ws-in-agent .hd-back-m {
    display: inline;
  }
}

/* 项目工作区 F3：旧「文件夹」区样式已随旧区一并移除；保留普通任务行里的文件夹任务小图标 */
.dcs-as-session .side {
  .conv-item .s-folder {
    width: 16px;
    height: 16px;
    flex: none;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    color: var(--dcs-text-secondary);
  }
}

/* ===== 专家团（第三期，2026-12-24 W4）：会话头团名 / 计划卡与运行卡停靠区 ===== */
.main-hd-team {
  flex: 0 1 auto;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 1px;
  line-height: 1.2;
}
.main-hd-team-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--color-foreground, var(--dcs-text-primary));
  font-size: 14px;
  font-weight: 600;
  line-height: 18px;
}
.main-hd-team-sub {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--color-foreground-subtle, var(--dcs-text-secondary));
  font-size: var(--dcs-font-xs);
  font-weight: 400;
  line-height: 16px;
}
.ag-team-tag {
  flex: none;
  display: inline-flex;
  align-items: center;
  height: 22px;
  padding: 0 8px;
  border: 1px solid var(--color-border, var(--dcs-border-color-light));
  border-radius: var(--dcs-radius-sm);
  background: var(--color-card, var(--dcs-bg-card));
  color: var(--color-foreground-subtle, var(--dcs-text-secondary));
  font-size: var(--dcs-font-xs);
  font-weight: 500;
  white-space: nowrap;
}
.ws-team-dock {
  flex: none;
  width: 100%;
  min-width: 0;
  padding: 0 24px 8px;
  box-sizing: border-box;
}
.ws-team-inner {
  width: 100%;
  min-width: 0;
  max-width: calc(var(--dcs-col-max, 856px) - 16px);
  margin: 0 auto;
}
@media (max-width: 640px) {
  .ws-team-dock {
    padding: 0 10px 8px;
  }
  /* 390 头部：团名已说明是专家团，窄屏收起重复徽标并收紧间距，避免团名被挤成一个字 */
  .dcs-as-session.ws-in-agent .main .main-hd.ag-main-hd {
    gap: 4px;
  }
  .dcs-as-session.ws-in-agent .main .main-hd.ag-main-hd .ag-team-tag {
    display: none;
  }
}

/* Q7（2026-12-27）：左栏「搜索」行——与 AgentSideNav 导航行同规格（32px / 圆角 8 / 14px），
   位于「新任务」之后、导航之前；右侧显示快捷键。 */
.dcs-as-session.ws-in-agent .ag-search {
  display: flex;
  align-items: center;
  gap: 8px;
  width: calc(100% - 16px);
  height: 32px;
  margin: 0 8px 4px;
  padding: 0 10px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--color-foreground-subtle, var(--dcs-text-secondary));
  font-family: inherit;
  font-size: 14px;
  text-align: left;
  cursor: pointer;
}
.dcs-as-session.ws-in-agent .ag-search:hover {
  background: var(--color-surface-hover, color-mix(in srgb, var(--app-text) 6%, transparent));
  color: var(--color-foreground, var(--dcs-text-primary));
}
.dcs-as-session.ws-in-agent .ag-search:focus-visible {
  outline: 2px solid var(--color-ask-foreground, var(--el-color-primary));
  outline-offset: 2px;
}
.dcs-as-session.ws-in-agent .ag-search-tx {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.dcs-as-session.ws-in-agent .ag-search-key {
  flex: none;
  color: var(--app-faint);
  font-size: 12px;
}
/* Q6：归档区「归档管理」入口（已归档筛选视图顶部） */
.dcs-as-session.ws-in-agent .ag-archive-entry {
  padding: 0 8px 4px;
}
.dcs-as-session.ws-in-agent .ag-archive-link {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  height: 32px;
  padding: 0 10px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--color-foreground-subtle, var(--dcs-text-secondary));
  font-family: inherit;
  font-size: 14px;
  text-align: left;
  cursor: pointer;
}
.dcs-as-session.ws-in-agent .ag-archive-link:hover {
  background: var(--color-surface-hover, color-mix(in srgb, var(--app-text) 6%, transparent));
  color: var(--color-foreground, var(--dcs-text-primary));
}
.dcs-as-session.ws-in-agent .ag-archive-link:focus-visible {
  outline: 2px solid var(--color-ask-foreground, var(--el-color-primary));
  outline-offset: 2px;
}
.dcs-as-session.ws-in-agent .ag-archive-go {
  margin-left: auto;
}
/* Q10-18：会话右键 / 长按菜单（Teleport 到 body） */
.conv-ctx {
  position: fixed;
  z-index: 3000;
  min-width: 132px;
  padding: 4px;
  border: 1px solid var(--color-border, var(--dcs-border-color-light));
  border-radius: var(--dcs-radius-md);
  background: var(--color-menu, var(--dcs-bg-card));
  box-shadow: 0 8px 24px rgb(0 0 0 / 12%);
  display: flex;
  flex-direction: column;
  gap: 1px;
}
.conv-ctx-it {
  display: block;
  width: 100%;
  padding: 6px 8px;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--dcs-text-regular);
  font-family: inherit;
  font-size: 13px;
  text-align: left;
  cursor: pointer;
}
.conv-ctx-it:hover {
  background: var(--color-menu-hover, var(--el-fill-color-light));
}
.conv-ctx-it:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: -2px;
}
/* Q10-26：Ctrl/Cmd+F 查找条（居中顶部，窄屏可折行） */
.ws-find {
  position: fixed;
  /* DSFlash D-15：避开顶部全局提示条（--notice-h 由工作台外框按提示条高度注入，非工作台回退 0px） */
  top: calc(var(--notice-h, 0px) + 12px);
  left: 50%;
  transform: translateX(-50%);
  z-index: 3000;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  width: min(640px, calc(100vw - 16px));
  max-width: calc(100vw - 16px);
  padding: 6px 8px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-md);
  background: var(--dcs-bg-card);
  color: var(--dcs-text-regular);
  box-shadow: 0 8px 24px rgb(0 0 0 / 12%);
  box-sizing: border-box;
}
.ws-find-in {
  flex: 1 1 160px;
  min-width: 0;
  height: 28px;
  padding: 0 8px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-sm);
  background: var(--dcs-bg-card);
  color: var(--dcs-text-primary);
  font-family: inherit;
  font-size: 13px;
  outline: none;
}
.ws-find-in:focus {
  border-color: var(--el-color-primary);
}
.ws-find-cnt {
  flex: 0 0 auto;
  min-width: 34px;
  color: var(--dcs-text-secondary);
  font-size: 12px;
  text-align: center;
  font-variant-numeric: tabular-nums;
}
.ws-find-nav,
.ws-find-scope {
  display: flex;
  align-items: center;
  gap: 2px;
}
.ws-find-scope {
  flex-wrap: wrap;
}
.ws-find-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 24px;
  height: 24px;
  padding: 0 4px;
  border: 0;
  border-radius: var(--dcs-radius-xs);
  background: transparent;
  color: var(--dcs-text-regular);
  font-family: inherit;
  font-size: 13px;
  cursor: pointer;
}
.ws-find-btn:hover {
  background: var(--el-fill-color-light);
}
.ws-find-btn:focus-visible,
.ws-find-scope-btn:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: 1px;
}
.ws-find-scope-btn {
  height: 24px;
  padding: 0 6px;
  border: 1px solid transparent;
  border-radius: var(--dcs-radius-xs);
  background: transparent;
  color: var(--dcs-text-secondary);
  font-family: inherit;
  font-size: 12px;
  cursor: pointer;
}
.ws-find-scope-btn.on {
  border-color: var(--el-color-primary);
  color: var(--el-color-primary);
}
.ws-find-x {
  margin-left: auto;
}
</style>
