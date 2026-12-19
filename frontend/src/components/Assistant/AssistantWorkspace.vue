<template>
  <div
    class="dcs-as-session"
    :class="{ 'ws-in-agent': variant === 'agent', 'motion-reduced': motionReduced(prefs) }"
    :style="{ '--dcs-answer-size': prefs.answerSize === 'large' ? '15.5px' : '14px' }"
  >
    <!-- 左：会话列表（搜索/新会话/置顶/时间分组/归档折叠）；≤992 变历史会话抽屉 -->
    <div v-if="sideOpen" class="side-mask" @click="sideOpen = false"></div>
    <aside
      ref="sideEl"
      class="side"
      :class="{ 'mobile-open': sideOpen }"
      aria-label="会话列表"
      :role="isMobile && sideOpen ? 'dialog' : undefined"
      :aria-modal="isMobile && sideOpen ? 'true' : undefined"
      :aria-hidden="isMobile && !sideOpen ? 'true' : undefined"
      :inert="(isMobile && !sideOpen) || undefined"
    >
      <!-- 批3.6：agent 壳左栏 = 新任务 + 导航 + 搜索；会话页走下面旧分支，一行不变。
           2026-12-15 左栏按 ZCode 极简重做：业务与后台管理入口回企业后台，左栏只留智能体自己的导航。 -->
      <template v-if="variant === 'agent'">
        <!-- Q7-1（ZCode 同构）：品牌在侧栏顶部 48px；header 收进右侧会话面板内 -->
        <div class="ag-brand">
          <BrandMark :size="22" />
          <span class="ag-brand-tx">智能体工作台</span>
        </div>
        <div class="ag-side-hd">
          <button class="ag-new" type="button" @click="onNewSession"><IconSpan name="message-circle-plus" :size="16" /> 新任务</button>
          <button class="side-close" type="button" aria-label="关闭会话列表" @click="sideOpen = false"><IconSpan name="x" /></button>
        </div>
        <AgentSideNav @navigate="sideOpen = false" />
        <!-- 图标接线板 Q1补-1（2026-12-18）：文件夹区——上传本地文件夹时先命名，左栏单列带细线文件夹图标的条目。
             默认视图单列、不进下方时间分组；筛选视图（已置顶 / 进行中 / 已归档）隐藏本区，文件夹任务在列表里平铺（行首保留文件夹图标）。 -->
        <div v-if="taskFilter === 'recent'" class="ag-folder-sec" data-folder-section>
          <div class="ag-folder-hd">
            <span class="ag-folder-title">文件夹</span>
            <span class="ag-list-count">{{ agentFolderCount }}</span>
            <span class="sp" />
            <button
              type="button"
              class="ag-list-ic ag-folder-add"
              title="上传文件夹（先命名再创建文件夹任务）"
              aria-label="添加文件夹"
              @click="pickFolderForTask"
            >
              <IconSpan name="plus" :size="14" />
            </button>
          </div>
          <div v-if="displayFolderTasks.length > 0" class="ag-folder-list">
            <div
              v-for="c in displayFolderTasks"
              :key="c.id"
              class="conv-item ag-folder-row"
              :class="{ on: c.id === selectedId }"
              :aria-current="c.id === selectedId ? 'true' : undefined"
              :tabindex="0"
              @keydown.enter.prevent="openFolderTask(c)"
              @keydown.space.prevent="openFolderTask(c)"
              @click="openFolderTask(c)"
            >
              <span class="s-folder" aria-hidden="true"><IconSpan name="folder" :size="16" /></span>
              <div class="c-main">
                <div class="c-title" @dblclick.stop="startRename(c)">
                  <template v-if="renamingId === c.id">
                    <input
                      ref="renameRef"
                      v-model="renameVal"
                      class="c-rename"
                      maxlength="60"
                      @keydown.enter.stop="saveRename(c)"
                      @keydown.esc.stop="renamingId = ''"
                      @blur="saveRename(c)"
                    />
                  </template>
                  <template v-else>{{ displayTitle(c) }}</template>
                </div>
              </div>
              <span v-if="renamingId !== c.id && c.id !== 'tmp'" class="c-ops">
                <button
                  type="button"
                  title="更多"
                  aria-label="更多"
                  aria-haspopup="menu"
                  :aria-expanded="folderMenuId === c.id"
                  @click.stop="toggleFolderMenu(c.id)"
                  @keydown.stop
                >
                  <IconSpan name="ellipsis" :size="14" />
                </button>
              </span>
              <div v-if="folderMenuId === c.id" class="ag-folder-menu" role="menu" @click.stop @keydown.stop>
                <button type="button" role="menuitem" class="ag-filter-it" @click="folderMenuRename(c)">重命名</button>
                <button type="button" role="menuitem" class="ag-filter-it" @click="folderMenuAppend(c)">上传文件夹</button>
                <button type="button" role="menuitem" class="ag-filter-it" @click="folderMenuPin(c)">{{ pins.includes(String(c.id)) ? '取消置顶' : '置顶' }}</button>
                <button type="button" role="menuitem" class="ag-filter-it" @click="folderMenuArchive(c)">归档</button>
              </div>
            </div>
            <button
              v-if="folderTasks.length > FOLDER_SECTION_LIMIT"
              type="button"
              class="ag-folder-more"
              @click="folderExpanded = !folderExpanded"
            >
              {{ folderExpanded ? '收起' : `显示全部 ${folderTasks.length} 个` }}
            </button>
          </div>
          <button v-else type="button" class="ag-folder-empty" @click="pickFolderForTask">
            {{ kw.trim() ? '没有匹配的文件夹' : '还没有文件夹 · 点 ＋ 上传' }}
          </button>
        </div>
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
            @click="taskSearchOpen = !taskSearchOpen"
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
            </div>
          </div>
        </div>
        <div v-if="taskSearchOpen" class="ag-search-row">
          <el-input v-model="kw" class="ag-side-search" placeholder="搜索会话标题" aria-label="搜索会话标题" clearable :prefix-icon="SearchIcon" />
        </div>
      </template>

      <template v-else>
        <div class="side-hd">
          <span class="side-t">我的助手会话</span>
          <div class="side-ops">
            <el-button link type="primary" :loading="loading" title="刷新" @click="loadConversations()"><IconSpan name="refresh" /></el-button>
            <el-button link type="primary" title="新会话" @click="onNewSession"><IconSpan name="plus" /> 新会话</el-button>
          </div>
          <button class="side-close" type="button" aria-label="关闭会话列表" @click="sideOpen = false"><IconSpan name="x" /></button>
        </div>
        <el-input v-model="kw" class="side-search" placeholder="搜索会话标题" clearable :prefix-icon="SearchIcon" />
      </template>

      <div class="side-body">
        <!-- 工作台空态（ZCode 口径）：一枚线性图标 + 一句说明，不用 Element 默认 3D 纸盒；
             会话页（variant=session）仍走原 el-empty，双宿主互不影响 -->
        <div
          v-if="variant === 'agent' && !loading && emptyList"
          class="ag-side-empty"
        >
          <IconSpan name="message" :size="18" />
          <p>{{ kw.trim() ? `没有匹配「${kw.trim()}」的会话` : taskFilter === 'archived' ? '还没有已归档的任务' : taskFilter === 'pinned' ? '还没有置顶任务' : taskFilter === 'running' ? '当前没有进行中的任务' : '还没有会话——点上面「新任务」开始' }}</p>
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
                @keydown.enter.prevent="openConversation(c)"
                @keydown.space.prevent="openConversation(c)"
                @click="openConversation(c)"
              >
                <!-- Q9-A：左侧 16px 槽只放「置顶 / 运行 / 出错」；图标接线板 Q1补-1：筛选视图平铺的文件夹任务行首保留文件夹图标 -->
                <span v-if="c.folderTask === '1'" class="s-folder" aria-hidden="true"><IconSpan name="folder" :size="16" /></span>
                <span v-else-if="pins.includes(String(c.id))" class="s-pin" title="已置顶"><IconSpan name="map-pin" :size="14" /></span>
                <span v-else-if="rowStatus(c) === 'error'" class="sdot sdot-err" title="最近一轮出错，可点重试" />
                <span v-else-if="rowStatus(c) === 'answering'" class="sspin" title="正在回答…"><IconSpan name="loader-circle" :size="14" /></span>
                <span v-else class="sslot" aria-hidden="true" />
                <div class="c-main">
                  <div class="c-title" @dblclick.stop="startRename(c)">
                    <template v-if="renamingId === c.id">
                      <input
                        ref="renameRef"
                        v-model="renameVal"
                        class="c-rename"
                        maxlength="60"
                        @keydown.enter="saveRename(c)"
                        @keydown.esc.stop="renamingId = ''"
                        @blur="saveRename(c)"
                      />
                    </template>
                    <template v-else>{{ displayTitle(c) }}</template>
                  </div>
                </div>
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
            @keydown.enter.prevent="openConversation(c)"
            @keydown.space.prevent="openConversation(c)"
            @click="openConversation(c)"
          >
            <span v-if="c.folderTask === '1'" class="s-folder" aria-hidden="true"><IconSpan name="folder" :size="16" /></span>
            <div class="c-main">
              <div class="c-title">{{ displayTitle(c) }}</div>
            </div>
            <span class="c-time">{{ dayTime(c.lastMessageTime) }}</span>
            <span class="c-ops"><button title="恢复会话" @click.stop="restoreConv(c)">↩</button></span>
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
      <div v-if="variant === 'agent'" class="ag-user">
        <span class="ag-uav" aria-hidden="true">{{ userInitial }}</span>
        <div class="ag-umeta">
          <b>{{ userStore.nickname || userStore.name || '当前用户' }}</b>
        </div>
        <button class="ag-uset" type="button" title="设置" aria-label="设置" @click="openSettings">
          <IconSpan name="settings" :size="16" />
        </button>
      </div>
    </aside>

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
      <router-view />
      <!-- 已关闭模块的内联空态（接口回 MODULE_DISABLED 时淡入）：铺满主区，不遮顶栏与左栏 -->
      <ModuleDisabledHost variant="agent" />
    </section>
    <section v-else ref="mainRef" class="main" :style="fpVars" :inert="(isMobile && sideOpen) || undefined" :class="{ 'ag-empty': agEmpty, 'ag-has-turns': variant === 'agent' && state.turns.length > 0, 'has-fp': filePanel.state.open && fpWide, 'fp-resizing': filePanel.state.resizing }">
      <!-- Q7-1（ZCode 同构）：工作台 header 在会话面板内：文件夹图标 + 标题 + ⋯ 更多菜单 + 右侧动作；
           draft/空态保留 48px 行放右侧动作，不渲染标题、无下边框 -->
      <div v-if="variant === 'agent'" class="main-hd ag-main-hd" :class="{ 'is-draft': agEmpty }">
        <button class="side-toggle" type="button" @click="sideOpen = true"><IconSpan name="history" :size="16" /> 历史会话</button>
        <template v-if="!agEmpty">
          <img class="main-hd-ico" :src="folderIconUrl()" alt="" aria-hidden="true" />
          <span class="main-hd-title">{{ selected ? displayTitle(selected) : '新会话' }}</span>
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
              <button type="button" role="menuitem" @click="moreNew">新任务</button>
              <button type="button" role="menuitem" data-action="my-actions" @click="openMyActions">我的动作</button>
            </div>
          </div>
        </template>
        <span class="sp" />
        <el-tag v-if="selected?.status === 'ARCHIVED' && !agEmpty" size="small" type="warning">已归档（只读回放，发消息前先恢复）</el-tag>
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
        <span class="main-hd-title">{{ selected ? displayTitle(selected) : '新会话' }}</span>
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
        :hide-welcome="agEmpty"
        @scroll-lock="onScrollLock"
        @resolve-hitl="resolveHitl"
        @pick="(p) => onSend(p, '')"
        @resend="onResend"
        @resend-run="(q) => onSend(q, '')"
        @resume="onResume"
        @recover-interrupt="recoverInterrupt"
        @fill="onFillDraft"
        @new-session="onNewSession"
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
          :items="capsuleItems"
          @open-subagent="onOpenSubagent"
          @stop-subagent="onStopSubagent"
          @open-directory="openSubagentDirectory"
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
        @draft-change="draftText = $event"
        @send="onSend"
        @stop="onStop"
        @queue-edit="onQueueEdit"
        @queue-go="onQueueGo"
        @queue-drop="onQueueDrop"
        @queue-resume="onQueueResume"
        @auto-level="setAutoLevel"
        @open-help="help.show()"
        @new-session="onNewSession"
        @compacted="onCompacted"
      />

      <!-- 平台转向 STEP 3（2026-12-14）：会话页没接入模型——输入框已收起，这里由宿主在原位放一条说明
           （空态走 intro 槽、换整块引导）；不传该槽位的宿主什么都不渲染 -->
      <div v-if="props.noModel && !agEmpty" class="no-model-host"><slot name="no-model" /></div>

      <!-- 批3.6：agent 空态第二段进门内容（技能条）——必须落在输入框之后，
           与原型 D3 同序（标题 → 输入框 → 技能卡）；会话页不传该槽位，什么都不渲染 -->
      <slot v-if="agEmpty" name="intro-foot" />

      <gate-card v-if="showGate" @ok="onGateOk" />

      <!-- 统计面板（DP-3：会话页=全屏形态，对齐原型 statdock 挂 fp-main 右上）
           Q10-1：工作台要 1:1 对齐 ZCode 聊天列宽（1152 / 输入 1136 / 正文 1104），
           ZCode 没有右侧常驻统计条；工作台的待办/文件/活跃已由胶囊行承接，
           这里在 agent 变体不挂统计面板，避免它写 --sp-strip 把列宽挤成 1024。 -->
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
          :show-directory="variant === 'agent' ? undefined : false"
          @close="filePanel.close()"
          @retry="subagentPolling.refresh()"
          @load-more="subagentPolling.loadMoreEnded()"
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
          :show-directory="variant === 'agent' ? undefined : false"
          @close="filePanel.close()"
          @retry="subagentPolling.refresh()"
          @load-more="subagentPolling.loadMoreEnded()"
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

    <!-- 图标接线板 Q1补-1：上传文件夹前先确认名称（默认本地文件夹原名，1–60 字可改；只传副本） -->
    <el-dialog
      v-model="folderDialogOpen"
      :title="folderDialogTitle"
      width="min(420px, 92vw)"
      append-to-body
      :close-on-click-modal="!folderCreating"
      :close-on-press-escape="!folderCreating"
      :show-close="!folderCreating"
      :before-close="onFolderDialogBeforeClose"
    >
      <div class="fd-body">
        <template v-if="!folderAppendTarget">
          <label class="fd-label" for="fd-name-input">文件夹名称</label>
          <el-input
            id="fd-name-input"
            v-model="folderNameDraft"
            maxlength="60"
            show-word-limit
            placeholder="给这个文件夹起个名字"
            :disabled="folderCreating"
            @keydown.enter="confirmFolderTask"
          />
        </template>
        <p class="fd-sum">{{ folderPlanSummary }}</p>
        <p class="fd-note">只传副本，原文件夹不会变；子目录会拍平；隐藏文件 / 超 3 层 / 不支持的类型 / 单个超 10 MB / 同名 / 超 50 MB 的会跳过。</p>
        <p v-if="folderCreating" class="fd-progress" role="status">{{ folderProgressText }}</p>
      </div>
      <template #footer>
        <el-button :disabled="folderCreating" @click="cancelFolderDialog">取消</el-button>
        <el-button
          type="primary"
          :loading="folderCreating"
          :disabled="folderCreating || (!folderAppendTarget && !folderNameValid)"
          @click="confirmFolderTask"
        >{{ folderAppendTarget ? '上传文件夹' : '创建文件夹任务' }}</el-button>
      </template>
    </el-dialog>
    <input ref="folderDirInputRef" type="file" hidden webkitdirectory multiple :accept="folderAccept" @change="onFolderDirChange" />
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
  listActions,
  listConversationIssues,
  listConversations,
  listMessages,
  renameConversation,
  restoreConversation,
  type AssistantAction,
  type AssistantConversation,
  type AssistantRunIssue
} from '@/api/smartdock/assistant';
import { useUserStore } from '@/store/modules/user';
import { getAgentPrefs, motionReduced } from '@/components/Assistant/prefsStore';
import { getAssistant, tryAcquireRemoteWatch, releaseRemoteWatch, PLAN_CONFIRM_TEXT, ASSISTANT_ISSUE_COPY } from '@/components/Assistant/useAssistant';
import type { AssistantBindings } from '@/components/Assistant/useAssistant';
import { useHelpModal } from '@/components/Assistant/helpModal';
import { relTime, cnDayDiff } from '@/components/Assistant/time';
import { displayTitle, renameSeed, shouldRename } from '@/utils/assistantTitle';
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
import { convPins, initConvPins, toggleConvPin } from '@/components/Assistant/conversationPins';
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
import ModuleDisabledHost from '@/components/ModuleDisabledState/Host.vue';
import { agentSubviewLabel, isAgentSubview } from '@/views/smartdock/agent/agentNav';
import AskUserCard from '@/components/Assistant/AskUserCard.vue';
import Composer from '@/components/Assistant/Composer.vue';
import GateCard from '@/components/Assistant/GateCard.vue';
import StatPanel from '@/components/Assistant/StatPanel.vue';
import FilePanel from '@/components/Assistant/FilePanel.vue';
import WorkspaceSidePane from '@/components/Assistant/WorkspaceSidePane.vue';
import { stopSubagentRun } from '@/api/smartdock/assistant/subagent';
import { dispatchRunIdsFromTurns, subagentStore } from '@/components/Assistant/subagent/subagentStore';
import { siderTabs } from '@/components/Assistant/subagent/siderTabs';
import { useSubagentPolling } from '@/components/Assistant/subagent/useSubagentPolling';
import { FILE_PANEL_HOST, filePanel } from '@/components/Assistant/filePanel';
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
  uploadWorkspaceFile,
  type WorkspaceFileVersionVo,
  type WorkspaceFileVo
} from '@/api/smartdock/assistant/workspaceFile';
import {
  SERVED_EXT,
  SESSION_MAX_BYTES,
  asFlatFile,
  folderUploadSummary,
  formatSize,
  planFolderUpload,
  type UploadPlan
} from '@/components/Assistant/sessionFolderUpload';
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
/** 批 A Q3（2026-11-14 拍板案1）：主区换子页开关——左栏/顶栏原地不动、不出面包屑（ZCode 交互）。
 *  平台转向 Q12（2026-12-14）：从「只有自动化」放宽到 /agent 下全部子路由
 *  （自动化 / 业务模块 / 部署形态 / 能力中心）；设置页是另一个顶层页面，走不到这里。 */
const subView = computed(() => props.variant === 'agent' && isAgentSubview(route.path));
const subViewLabel = computed(() => agentSubviewLabel(route.path) || '工作台子页');
// 作用域集成（Q2/Q3/Q7）：身份/持久化键按 tenantId:userId:scope 分格，进入即同步并迁移旧键
const scopeTick = ref(0);
const identity = computed(() => {
  scopeTick.value;
  return identityFromUser(userStore);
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
// ≤992 左侧会话栏改成「历史会话」抽屉
const sideOpen = ref(false);
const sideEl = ref<HTMLElement | null>(null);
/** 壳层 992 断点判定（与 layout 的 width-1<992 同口径）：手机上抽屉关闭时从 Tab 序移除 */
const mqMobile = window.matchMedia('(max-width: 992px)');
const isMobile = ref(mqMobile.matches);
const syncMobile = (e: MediaQueryListEvent) => {
  isMobile.value = e.matches;
};

/** 分钟级心跳：相对时间与「今天/昨天」分组要自己走，不能停在首次渲染 */
const nowTick = ref(Date.now());
let nowTimer: ReturnType<typeof setInterval> | null = null;
/** 置顶（2026-11-04 批C：收进 conversationPins 单例，与抽屉共用同一份内存态） */
const pins = convPins;
function togglePin(c: AssistantConversation) {
  // 自查回修：临时行不可操作（假 ID 置顶=僵尸 pin，永远匹配不到真实会话）
  if (c.id === 'tmp') {
    return;
  }
  toggleConvPin(String(c.id));
}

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
const grouped = computed(() => {
  void nowTick.value;
  // 图标接线板 Q1补-1：默认视图的文件夹任务在「文件夹」区单列，不进下方时间分组（筛选视图另走 agentGroups 平铺）
  const act = filtered.value.filter(
    (c) => c.status !== 'ARCHIVED' && !(props.variant === 'agent' && c.folderTask === '1')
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
  const byDay = new Map<string, AssistantConversation[]>();
  rest.forEach((c) => {
    byDay.set(dayBucket(c.lastMessageTime), [...(byDay.get(dayBucket(c.lastMessageTime)) ?? []), c]);
  });
  ['今天', '昨天', '更早'].forEach((k) => {
    if (byDay.has(k)) {
      g.push({ key: k, items: byDay.get(k)! });
    }
  });
  return g;
});

// 搜到已归档的会话时自动展开归档组（否则正文空白，像搜漏了）
watch(filtered, (list) => {
  if (kw.value.trim() && list.some((c) => c.status === 'ARCHIVED')) {
    archOpen.value = true;
  }
});
/** Q9-A：任务列表四视图——只认现有真实字段（更新时间 / 置顶 / 运行中 / 已归档），不造项目或未读 */
type TaskView = 'recent' | 'pinned' | 'running' | 'archived';
const TASK_VIEWS: Array<{ key: TaskView; label: string }> = [
  { key: 'recent', label: '最近更新' },
  { key: 'pinned', label: '已置顶' },
  { key: 'running', label: '进行中' },
  { key: 'archived', label: '已归档' }
];
const taskFilter = ref<TaskView>('recent');
const taskFilterOpen = ref(false);
const filterWrapEl = ref<HTMLElement | null>(null);
const taskSearchOpen = ref(false);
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
function onDocPointerDown(e: Event) {
  if (folderMenuId.value !== '' && e.target instanceof Element && !e.target.closest('.ag-folder-row')) {
    folderMenuId.value = '';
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
  if (taskFilter.value === 'running') {
    const list = act.filter((c) => rowStatus(c) === 'answering');
    return list.length ? [{ key: '进行中', items: list }] : [];
  }
  return grouped.value;
});
/** 图标接线板 Q1补-1（2026-12-18）：文件夹任务 = folderTask==='1' 的会话。
 *  默认「最近更新」视图：活跃文件夹任务在「文件夹」区单列（不在下方时间分组重复出现）；
 *  筛选视图（已置顶 / 进行中 / 已归档）：隐藏文件夹区，文件夹任务与普通任务一起按原规则平铺。 */
const isFolderTask = (c: AssistantConversation) => c.folderTask === '1';
const FOLDER_SECTION_LIMIT = 3;
const folderTasks = computed(() => {
  const list = filtered.value.filter((c) => isFolderTask(c) && c.status !== 'ARCHIVED');
  // 置顶优先（与下方任务列表同口径）：已置顶的排前面，同组按置顶顺序
  return list.sort((a, b) => {
    const ia = pins.value.indexOf(String(a.id));
    const ib = pins.value.indexOf(String(b.id));
    if (ia === -1 && ib === -1) return 0;
    if (ia === -1) return 1;
    if (ib === -1) return -1;
    return ia - ib;
  });
});
const folderExpanded = ref(false);
const displayFolderTasks = computed(() =>
  folderExpanded.value ? folderTasks.value : folderTasks.value.slice(0, FOLDER_SECTION_LIMIT)
);
const agentFolderCount = computed(() => folderTasks.value.length);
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
  return !(props.variant === 'agent' && taskFilter.value === 'recent' && folderTasks.value.length > 0);
});
/** 批A 审查回修 P1-2：分组日界改北京自然日（cnDayDiff=now−item 天数），与 relTime 的
 *  「今天/昨天」判定同一套口径——修前浏览器本地零点与北京零点在时差窗内错开，会出现
 *  「行内显示昨天 22:00 却挂在今天分组」的自相矛盾 */
function dayBucket(t?: string): string {
  void nowTick.value;
  const diff = cnDayDiff(t);
  if (diff === null) {
    return '更早';
  }
  return diff <= 0 ? '今天' : diff === 1 ? '昨天' : '更早';
}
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
  branchFrom
} = getAssistant(userStore.userId);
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

filePanel.registerLoaders({ list: listWorkspaceFiles });
filePanel.setHosted(true);
// 告诉本组件树里的确认卡 / 文件卡：这里有文件栏宿主（壳层抽屉那边 provide(false)）
provide(FILE_PANEL_HOST, true);
onBeforeUnmount(() => {
  filePanel.setHosted(false);
  mqFpWide.removeEventListener('change', syncFpWide);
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

/** 摘要行 / 活动胶囊点开子体：确保右栏宿主打开，再切到该 run 的只读页签（同一 run 只开一个） */
function onOpenSubagent(runId: string) {
  if (!runId) {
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

/** 活动胶囊行尾「停止」→ 停止接口 + 人话提示 + 立即刷新目录 */
async function onStopSubagent(runId: string) {
  if (!runId || !state.threadId) {
    return;
  }
  try {
    const res = await stopSubagentRun(runId, state.threadId);
    ElMessage.success(res?.message || '已停止子智能体');
  } catch (e) {
    ElMessage.error(await fileErrorMessage(e, '停止失败，请稍后再试'));
  } finally {
    subagentPolling.refresh();
  }
}
/** 答案区板 Q5-1（2026-12-17）：文件/审查行「引用」→ 输入框上方引用条 */
function onFpQuote(ref: FileQuoteRef) {
  composerRef.value?.addFileQuote(ref);
}

function onToggleFiles() {
  if (filePanel.state.open) {
    filePanel.close();
  } else {
    filePanel.openList();
  }
}
function onFpPick(path: string) {
  filePanel.openSaved({ path });
}
/** Q1（板上原型 ppBack）：预览头返回箭头回到本会话文件清单 */
function onFpBack() {
  filePanel.openList();
}
function onFpVersion(version: number) {
  const path = filePanel.state.path;
  if (path) {
    filePanel.openSaved({ path, version });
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
    filePanel.openSaved({ path: s.path });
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
/** Q10-1：工作台列宽照 ZCode——草稿/空态 672，进入会话（有轮次）1152；输入壳再内缩 8px 得 1136 */
const agentColMax = computed(() => (state.turns.length > 0 ? 1152 : 672));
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
 * 双宿主不再各持本地 ref（旧路径：打开有消息会话静默置 gateDone，门卡滞留误补发） */
const showGate = computed(() => !state.gateDone && !!state.gatePendQ);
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
    state.gatePendQ = q; // 须知门派生态：gatePendQ 非空即弹（AU-17）
    return;
  }
  send(q, stamp, fwd, attachments);
}
function onGateOk() {
  // 交接提示词被须知门挂起时，输入框里还留着同一句；放行后 gateOk 会把 pending 发出去，
  // 草稿必须同步清掉，否则用户再按回车就是第二条（三席审查 P1-2 的门控分支）
  const pending = state.gatePendQ;
  gateOk();
  if (pending && composerRef.value?.draftText === pending) composerRef.value?.clearDraft();
}
function onStop() {
  stop(true);
}
function onResume() {
  follow.value = true;
  resumeSay();
}
function onQueueEdit(i: number) {
  // BN-4 原型口径：撤回的条目回填前，先护住用户正在打的草稿（queueEdit 内入队+toast）
  const t = queueEdit(i, composerRef.value?.draftText ?? '');
  if (t) {
    composerRef.value?.setDraft(t);
    composerRef.value?.focus();
  }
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

async function onNewSession() {
  if (!(await interruptGuard.proceed('new'))) {
    return;
  }
  // 手机上点「新会话」后收起历史抽屉，新对话区直接可见
  sideOpen.value = false;
  openingGuard.cancel();
  newSession({ skipStop: true });
  resetEarlierState();
  selected.value = null;
  selectedId.value = '';
  // 搜索词一起清：不清的话新会话列表会被上一次的关键字过滤，用户以为会话没了
  kw.value = '';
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
    const res = (await listConversations({ pageNum: 1, pageSize: 50, status: 'ALL' })) as unknown as {
      rows?: AssistantConversation[];
      total?: number;
    };
    if (stale()) return;
    const head = ensureCurRow(res?.rows ?? []);
    // 草稿态第一句发出后：服务端已落库的真实行一出现就接管当前会话（标题/高亮跟上），
    // 不再靠临时行；只认 threadId 相同的行，避免把别人的会话选中。
    if (!selected.value) {
      const cur = head.find((c) => c.id !== 'tmp' && c.threadId === state.threadId);
      if (cur) {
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
      }
    }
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
  } catch {
    /* 失败保持现有列表（request 层已 toast），勿变 unhandled rejection */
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
    const res = (await listConversations({ pageNum: convPageNum.value, pageSize: 50, status: 'ALL' })) as unknown as {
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
    conversations.value = [...map.values()];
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

/** 打开会话：DB messages 重放进单例（rebuildFromHistory 同步 threadId+清队列，P1-4/P1-3） */
async function openConversation(c: AssistantConversation) {
  // 自查回修(dspro P2)：临时行=当前正在用的会话本身，点它只对齐选中态即可——
  // 走下方真实加载会拿 'tmp' 打 messages 接口报"会话加载失败"
  if (c.id === 'tmp') {
    sideOpen.value = false;
    selected.value = c;
    selectedId.value = c.id;
    return;
  }
  // 业务批10 #2 P1：点开"正在生成的当前会话"不掐流——stop+重放会把消息区替换成 DB 快照，
  // 正在生成的部分丢失、尾部转圈直到收割；同 threadId 在飞时只对齐选中态，本地流继续播
  if (state.sending && state.threadId === c.threadId) {
    sideOpen.value = false;
    selected.value = c;
    selectedId.value = c.id;
    return;
  }
  // B1：生成中切到别的会话先确认；取消则不改选中、不停流、不离开当前视图
  if (!(await interruptGuard.proceed('switch', c.threadId))) {
    return;
  }
  // Q4：子页视图里只恢复会话数据，不跳回 /agent 首页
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
    state.curConvArchived = archived;
    // B2：历史已落到单例（threadId 切到新会话）再撤 opening，之后发送才放行
    openingGuard.commit(mySeq);
    // ZCode 对齐 Q2（批B）：恢复该会话的任务清单（StatPanel TODO 分区）
    loadTodo(c.threadId);
    // 批6-#2：会话页在途轮恢复——run 仍 RUNNING（刷新/断连拆链，后端失联收割
    // ≤~45s 终局化）时挂 3s 轮询，终局后重放 openConversation 接上终态与中断徽标
    if (c.running) {
      watchPageRemote(c);
    }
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
      const convs = (await listConversations({ pageNum: 1, pageSize: 50, status: 'ALL' })) as unknown as {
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
  ensureAssistantScope(identityFromUser(userStore));
}
const offScopeChange = subscribeScopeChange(() => {
  void handleScopeChange();
});
window.addEventListener('tenant-changed', syncScopeFromStore);
watch(() => [userStore.tenantId, userStore.userId], syncScopeFromStore);

onMounted(async () => {
  await loadConversations();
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
  if (nowTimer) {
    clearInterval(nowTimer);
    nowTimer = null;
  }
});

/** BN-10 原型 Esc 分层（B3 统一纯函数）：重命名 → pendingAsk/help → 菜单/侧栏/输入区弹层 → gate → 生成中 stop */
function onPageEsc(e: KeyboardEvent) {
  if (e.key !== 'Escape') {
    return;
  }
  const t = e.target as HTMLElement | null;
  const action = resolveEscAction({
    renaming: renamingId.value !== '' && renamingId.value !== null,
    pendingAsk: !!pendingAsk.value,
    helpOpen: help.open.value,
    taskFilterOpen: taskFilterOpen.value,
    moreOpen: moreOpen.value,
    sideOpen: sideOpen.value,
    composerPopOpen: !!composerRef.value?.hasOpenPop?.(),
    gateOpen: showGate.value,
    sending: state.sending,
    inputFocused: !!t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.isContentEditable)
  });
  switch (action) {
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
      return;
    case 'stop':
      onStop();
      return;
    case 'task-menu':
    case 'session-menu':
    case 'none':
      return;
  }
}
watch(sideOpen, async (open) => {
  if (!isMobile.value) return;
  await nextTick();
  if (open) {
    sideEl.value?.querySelector<HTMLElement>('.side-close')?.focus();
  } else {
    document.querySelector<HTMLElement>('.dcs-as-session .side-toggle')?.focus();
  }
});
onMounted(() => {
  nowTimer = setInterval(() => {
    nowTick.value = Date.now();
  }, 60_000);
  document.addEventListener('keydown', onPageEsc);
  document.addEventListener('pointerdown', onDocPointerDown);
  mqMobile.addEventListener('change', syncMobile);
});
onBeforeUnmount(() => {
  document.removeEventListener('keydown', onPageEsc);
  document.removeEventListener('pointerdown', onDocPointerDown);
  mqMobile.removeEventListener('change', syncMobile);
});
// 路由离开弹栈归还绑定（批H P1-5）：抽屉 layout 常驻不重挂，不清会永久占用失效的 composerRef
onUnmounted(() => {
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

/* ===== 图标接线板 Q1补-1（2026-12-18）：文件夹区——选本地文件夹 → 命名 → 建文件夹任务 → 传副本 ===== */
const folderAccept = SERVED_EXT.map((e) => `.${e}`).join(',');
const folderDirInputRef = ref<HTMLInputElement | null>(null);
const folderDialogOpen = ref(false);
const folderCreating = ref(false);
const folderNameDraft = ref('');
const folderPlan = ref<UploadPlan<{ relPath: string; size: number; file: File }> | null>(null);
/** 追加上传目标：null=新建文件夹任务；非空=给已有文件夹任务追加文件夹 */
const folderAppendTarget = ref<AssistantConversation | null>(null);
const folderProgress = ref({ done: 0, total: 0 });
/** 新建文件夹任务失败重试时复用同一 threadId（后端按 threadId 幂等；换 id 重试会留下两条空任务） */
let pendingFolderTaskId = '';
const folderMenuId = ref<number | string>('');
const folderNameValid = computed(() => {
  const n = folderNameDraft.value.trim();
  return n.length >= 1 && n.length <= 60;
});
const folderDialogTitle = computed(() => {
  const t = folderAppendTarget.value;
  return t ? `上传到「${displayTitle(t)}」` : '添加文件夹';
});
const folderPlanSummary = computed(() => {
  const p = folderPlan.value;
  if (!p) return '';
  return `将上传 ${p.accepted.length} 个文件（${formatSize(p.totalBytes)}）${p.rejected.length ? `；跳过 ${p.rejected.length} 个` : ''}`;
});
const folderProgressText = computed(() => {
  const { done, total } = folderProgress.value;
  return total > 0 ? `正在上传 ${done}/${total}…` : '正在创建文件夹任务…';
});
let folderRunId = 0;
function newThreadId(): string {
  return typeof crypto !== 'undefined' && crypto.randomUUID
    ? crypto.randomUUID()
    : 'r-' + Date.now() + '-' + Math.random().toString(36).slice(2);
}
function pickFolderForTask() {
  folderAppendTarget.value = null;
  folderDirInputRef.value?.click();
}
function appendFolderToTask(c: AssistantConversation) {
  folderAppendTarget.value = c;
  folderDirInputRef.value?.click();
}
async function onFolderDirChange(e: Event) {
  const input = e.target as HTMLInputElement;
  const files = Array.from(input.files ?? []);
  input.value = '';
  if (files.length === 0) {
    folderAppendTarget.value = null;
    return;
  }
  const entries = files.map((f) => ({
    relPath: (f as File & { webkitRelativePath?: string }).webkitRelativePath || f.name,
    size: f.size,
    file: f
  }));
  const appendTo = folderAppendTarget.value;
  // 追加到已有文件夹任务时按「剩余配额」预检（已用字节从清单算；拉不到清单按 0 算，后端仍会兜底）
  let used = 0;
  if (appendTo) {
    try {
      const rows = await listWorkspaceFiles(appendTo.threadId);
      used = (rows ?? []).reduce((sum, f) => sum + (f.bytes || 0), 0);
    } catch {
      used = 0;
    }
  }
  const plan = planFolderUpload(entries, Math.max(0, SESSION_MAX_BYTES - used));
  if (plan.accepted.length === 0) {
    // 一个都不收：不弹命名框、不建任务（空文件夹 / 全被跳过 / 全超限）
    pushToast(folderUploadSummary(plan), plan.rejected.length > 0 ? 'err' : 'ok');
    folderAppendTarget.value = null;
    pendingFolderTaskId = '';
    return;
  }
  folderPlan.value = plan;
  pendingFolderTaskId = '';
  const firstRel = plan.accepted[0].relPath || '';
  const seg = firstRel.split(/[\\/]/).filter(Boolean)[0] || '';
  folderNameDraft.value = appendTo ? displayTitle(appendTo) : (seg || '文件夹').slice(0, 60);
  folderProgress.value = { done: 0, total: plan.accepted.length };
  folderDialogOpen.value = true;
}
function onFolderDialogBeforeClose(done: () => void) {
  if (folderCreating.value) return;
  folderPlan.value = null;
  folderAppendTarget.value = null;
  pendingFolderTaskId = '';
  done();
}
function cancelFolderDialog() {
  if (folderCreating.value) return;
  folderDialogOpen.value = false;
  folderPlan.value = null;
  folderAppendTarget.value = null;
  pendingFolderTaskId = '';
}
async function confirmFolderTask() {
  if (folderCreating.value) return;
  const plan = folderPlan.value;
  if (!plan || plan.accepted.length === 0) return;
  const appendTo = folderAppendTarget.value;
  const name = folderNameDraft.value.trim();
  if (!appendTo && !folderNameValid.value) {
    pushToast('文件夹名称须为 1-60 个字符', 'err');
    return;
  }
  folderCreating.value = true;
  const run = ++folderRunId;
  folderProgress.value = { done: 0, total: plan.accepted.length };
  let task: AssistantConversation;
  try {
    if (appendTo) {
      task = appendTo;
    } else {
      const tid = pendingFolderTaskId || (pendingFolderTaskId = newThreadId());
      const res: any = await createFolderTask(tid, name);
      const row = (res?.data ?? res) as AssistantConversation;
      if (!row || !row.threadId) {
        throw new Error(res?.msg || '文件夹任务创建失败');
      }
      pendingFolderTaskId = '';
      task = row;
    }
  } catch (e: any) {
    if (run !== folderRunId) return;
    folderCreating.value = false;
    pushToast(e?.message || e?.msg || '文件夹任务创建失败，请稍后再试', 'err');
    return;
  }
  let failed = 0;
  let firstErr = '';
  let done = 0;
  for (const item of plan.accepted) {
    try {
      await uploadWorkspaceFile(task.threadId, asFlatFile(item.file, item.relPath));
    } catch (e: any) {
      failed += 1;
      if (!firstErr) firstErr = e?.message || e?.msg || '上传失败';
    } finally {
      done += 1;
      folderProgress.value = { done, total: plan.accepted.length };
    }
  }
  if (run !== folderRunId) {
    folderCreating.value = false;
    return;
  }
  folderCreating.value = false;
  folderDialogOpen.value = false;
  folderPlan.value = null;
  folderAppendTarget.value = null;
  await loadConversations(true);
  const created = conversations.value.find((c) => c.threadId === task.threadId);
  const target = created ?? task;
  await openConversation(target);
  const opened = state.threadId === target.threadId;
  if (opened) filePanel.openList();
  const openHint = opened ? '' : '（可在左侧文件夹区打开）';
  if (failed === 0) {
    pushToast(
      appendTo
        ? `已上传 ${plan.accepted.length} 个文件到「${displayTitle(task)}」${plan.rejected.length ? `，跳过 ${plan.rejected.length} 个` : ''}`
        : `已创建文件夹任务「${displayTitle(task)}」：上传 ${plan.accepted.length} 个文件${plan.rejected.length ? `，跳过 ${plan.rejected.length} 个` : ''}${openHint}`,
      plan.rejected.length ? 'info' : 'ok'
    );
  } else {
    pushToast(
      appendTo
        ? `已上传到「${displayTitle(task)}」：${plan.accepted.length - failed} 个成功、${failed} 个失败（${firstErr}）；失败的可稍后在输入框「＋ → 上传到会话文件夹」重传${plan.rejected.length ? `，另跳过 ${plan.rejected.length} 个` : ''}`
        : `已创建文件夹任务「${displayTitle(task)}」：上传 ${plan.accepted.length - failed} 个成功、${failed} 个失败（${firstErr}）；失败的可稍后在输入框「＋ → 上传到会话文件夹」重传${plan.rejected.length ? `，另跳过 ${plan.rejected.length} 个` : ''}${openHint}`,
      'err'
    );
  }
}
async function openFolderTask(c: AssistantConversation) {
  // 点开文件夹任务并打开右侧文件栏（手机档抽屉由 openConversation 收起）；
  // 必须等会话真正切换完再开文件栏：openConversation 内有异步接口，nextTick 时 threadId 还没切（审查 P1 回修）
  await openConversation(c);
  if (state.threadId === c.threadId) filePanel.openList();
}
function toggleFolderMenu(id: number | string) {
  folderMenuId.value = folderMenuId.value === id ? '' : id;
}
function folderMenuRename(c: AssistantConversation) {
  folderMenuId.value = '';
  startRename(c);
}
function folderMenuAppend(c: AssistantConversation) {
  folderMenuId.value = '';
  appendFolderToTask(c);
}
function folderMenuPin(c: AssistantConversation) {
  folderMenuId.value = '';
  togglePin(c);
}
function folderMenuArchive(c: AssistantConversation) {
  folderMenuId.value = '';
  void archiveConv(c);
}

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
onMounted(() => document.addEventListener('pointerdown', onMoreDocClick));
onBeforeUnmount(() => document.removeEventListener('pointerdown', onMoreDocClick));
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
     侧栏底色用 --el-fill-color：亮色正好 #f0f0f0，深色各皮肤自动跟（T7 #1a1a1a / 深色 #2b2b2b），
     不写死 #f0f0f0 是为了不把深色档刷成浅色板。字号 14 是 Q5 基准（13 只留给元信息）。 */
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
    /* Q10-1（照 ZCode 几何）：输入 dock 左右只留 8px（会话列 1152 → 输入壳 1136）；
       轮正文再内缩 24px（→ 1104）；空态草稿列 672 不变 */
    :deep(.dcs-comp.full) {
      padding: 8px 8px 16px;
    }
    .main.ag-has-turns :deep(.dcs-comp.full .box) {
      max-width: calc(var(--dcs-col-max, 1152px) - 16px);
    }
    .main.ag-has-turns :deep(.dcs-comp.full .queue-bar) {
      max-width: calc(var(--dcs-col-max, 1152px) - 16px);
    }
    :deep(.dcs-flow.full) {
      padding: 24px 24px 16px;
    }
    .main.ag-has-turns :deep(.dcs-flow.full > *:not(.tobot):not(.rail)) {
      max-width: calc(var(--dcs-col-max, 1152px) - 48px);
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
    &:focus-within.has-ops .c-time {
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
  max-width: calc(var(--dcs-col-max, 1152px) - 16px);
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

/* ===== 图标接线板 Q1补-1（2026-12-18）：左栏「文件夹」区 + 添加文件夹命名框 ===== */
.dcs-as-session .side {
  .ag-folder-sec {
    padding: 2px 0 2px;
    /* 文件夹很多时本区自身滚动，别把下方任务列表挤没（审查 P2 回修） */
    max-height: 38vh;
    overflow-y: auto;
    flex: none;
  }
  .ag-folder-hd {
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
  .ag-folder-title {
    flex: 1;
    min-width: 0;
  }
  .ag-folder-list {
    display: flex;
    flex-direction: column;
    gap: 1px;
  }
  .ag-folder-row {
    padding-right: 32px;

    .s-folder {
      width: 16px;
      height: 16px;
      flex: none;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      color: var(--dcs-text-secondary);
    }
    .c-ops {
      visibility: visible;
    }
  }
  .ag-folder-more {
    align-self: flex-start;
    padding: 4px 10px;
    border: 0;
    background: transparent;
    color: var(--dcs-text-secondary);
    font-family: inherit;
    font-size: 12px;
    cursor: pointer;

    &:hover {
      color: var(--dcs-text-primary);
      text-decoration: underline;
    }
  }
  .ag-folder-empty {
    display: block;
    width: 100%;
    padding: 6px 10px;
    border: 0;
    background: transparent;
    color: var(--dcs-text-placeholder);
    font-family: inherit;
    font-size: 12px;
    text-align: left;
    cursor: pointer;

    &:hover {
      color: var(--dcs-text-secondary);
    }
  }
  .ag-folder-menu {
    position: absolute;
    top: calc(100% - 2px);
    right: 4px;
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
  .ag-folder-row .ag-folder-menu .ag-filter-it {
    padding: 6px 8px;
  }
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
.fd-body {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.fd-label {
  font-size: 13px;
  color: var(--dcs-text-secondary);
}
.fd-sum {
  margin: 0;
  font-size: 13px;
  color: var(--dcs-text-primary);
}
.fd-note {
  margin: 0;
  font-size: 12px;
  line-height: 1.5;
  color: var(--dcs-text-secondary);
}
.fd-progress {
  margin: 0;
  font-size: 12px;
  color: var(--el-color-primary);
}
.dcs-as-session.ws-in-agent .ag-folder-hd {
  height: 28px;
  margin-top: 0;
  padding: 0 8px 0 10px;
  box-sizing: border-box;
}
.dcs-as-session.ws-in-agent .ag-folder-hd .ag-list-ic:hover,
.dcs-as-session.ws-in-agent .ag-folder-hd .ag-list-ic.on {
  background: var(--color-surface-hover);
  color: var(--color-foreground);
}
.dcs-as-session.ws-in-agent .ag-folder-row:hover {
  background: var(--color-surface-hover);
}
.dcs-as-session.ws-in-agent .ag-folder-row.on {
  background: var(--color-selected);
}
.dcs-as-session.ws-in-agent .ag-folder-row .c-ops {
  right: 4px;
  gap: 0;
}
.dcs-as-session.ws-in-agent .ag-folder-row .c-ops button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  padding: 0;
  border-radius: var(--dcs-radius-sm);
}
.dcs-as-session.ws-in-agent .ag-folder-row .c-ops button:hover {
  background: var(--color-hover);
}
.dcs-as-session.ws-in-agent .ag-folder-menu {
  background: var(--color-menu);
  border-color: var(--color-border);
}
.dcs-as-session.ws-in-agent .ag-folder-menu .ag-filter-it:hover {
  background: var(--color-menu-hover);
}
</style>
