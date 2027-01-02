<template>
  <div v-if="allowed" class="set-ws">
    <!-- 题7① (2026-11-05)：没权限的人不渲染整页，只等 onMounted 跳 403——否则会先闪一帧设置页内容。
         注意：根节点不能是「注释 + 元素」两兄弟——那会编译成 Fragment，App.vue 的淡出（mode="out-in"）
         在 Fragment 上收不到 afterLeave，离开本页时整页白屏（2026-11-05 三席审查 P0）。
         所以注释挪进 div，无权限时由下面的空 div 兜住根节点。 -->
    <!-- 顶栏（48px，与工作台同高）：返回工作台 / 面包屑 / 当前身份。真路由整页跳转，地址会变 -->
    <header class="set-top">
      <nav class="set-crumb" aria-label="当前位置">
        <span>工作台</span><IconSpan name="chevron-right" :size="14" class="sl" /><span>设置</span><IconSpan name="chevron-right" :size="14" class="sl" /><b>{{ currentLabel }}</b>
      </nav>
      <span class="sp"></span>
      <button v-if="canEnterBackend" type="button" class="set-enter-backend" @click="goEnterpriseBackend">
        进入企业后台<IconSpan name="arrow-up-right" :size="14" />
      </button>
      <!-- 2026-12-25 设计板 Q8（四套共用）：<640 两行顶栏——第一行返回 / 标题「设置」/ 进入企业后台图标钮 + 「更多 ▾」按钮，
           第二行文字分节条独立横滑（右端渐隐提示还有内容）；641+ 桌面保持原组件不动 -->
      <div class="set-mobile-bar">
        <div class="set-mh-row">
          <button type="button" class="set-mh-back" aria-label="返回工作台" @click="backToWorkbench">
            <IconSpan name="arrow-left" :size="18" />
          </button>
          <span class="set-mh-title">设置</span>
          <span class="set-mh-sp"></span>
          <button
            v-if="canEnterBackend"
            type="button"
            class="set-mh-btn"
            aria-label="进入企业后台"
            title="进入企业后台"
            @click="goEnterpriseBackend"
          >
            <IconSpan name="arrow-up-right" :size="15" />
          </button>
          <!-- 2026-12-28 Q6-1：原「展开侧栏」图标按钮改成带文字「更多 ▾」，仍打开同一 #set-mnav-panel 抽屉 -->
          <button
            ref="mobileNavBtnRef"
            type="button"
            class="set-mh-btn set-mh-more"
            :aria-label="mobileNavOpen ? '收起设置分节' : '更多设置分节'"
            :aria-expanded="mobileNavOpen ? 'true' : 'false'"
            aria-controls="set-mnav-panel"
            :title="mobileNavOpen ? '收起设置分节' : '更多设置分节'"
            @click="toggleMobileNav"
          >
            更多 ▾
          </button>
        </div>
        <div class="set-mnav-wrap" :class="{ 'at-end': mobileNavAtEnd }">
          <nav ref="mobileNavRef" class="set-mnav-scroll" aria-label="设置分节">
            <div class="set-mnav-track">
              <template v-for="g in navGroups" :key="g.key">
                <template v-for="it in g.items" :key="it.key">
                  <button
                    v-if="it.ready !== false"
                    type="button"
                    class="set-mnav-item"
                    :class="{ on: section === it.section && !it.to }"
                    :aria-current="section === it.section && !it.to ? 'page' : undefined"
                    :data-nav-key="it.key"
                    @click="onNavClick(it)"
                  >
                    <span class="set-mnav-label">{{ it.label }}</span>
                  </button>
                </template>
              </template>
            </div>
          </nav>
        </div>
      </div>
    </header>

    <!-- 演示模式板 Q7-1（2026-12-24）：演示账号登录时的常驻细条；.set-ws 是纵向 flex，同下一条不用手算高度 -->
    <DemoNotice />

    <!-- Q8：顶栏「更多 ▾」按钮展开的全部设置分节侧栏（<640 才显示；点分节/遮罩/Esc 收起） -->
    <div v-if="mobileNavOpen" class="set-mnav-mask" role="presentation" @click.self="closeMobileNav()">
      <aside
        id="set-mnav-panel"
        ref="mobileNavPanelRef"
        class="set-mnav-panel"
        role="dialog"
        aria-modal="true"
        aria-label="设置分节"
        @keydown="onMobileNavKeydown"
      >
        <div class="set-mnav-phead">
          <b>设置分节</b>
          <button type="button" class="set-mnav-close" aria-label="收起侧栏" @click="closeMobileNav()">
            <IconSpan name="x" :size="16" />
          </button>
        </div>
        <button type="button" class="set-mnav-search" aria-label="搜索设置" @click="openSearchFromMobile">
          <IconSpan name="search" :size="15" /><span>搜索设置</span>
        </button>
        <template v-for="g in navGroups" :key="g.key">
          <div class="set-mnav-pg">{{ g.label }}</div>
          <button
            v-for="it in g.items"
            v-show="it.ready !== false"
            :key="it.key"
            type="button"
            class="set-mnav-pitem"
            :class="{ on: section === it.section && !it.to }"
            @click="onNavClick(it)"
          >
            <span>{{ it.label }}</span>
            <small v-if="it.hint" class="set-mnav-pitem-hint">{{ it.hint }}</small>
          </button>
        </template>
      </aside>
    </div>

    <!-- 平台转向 §3.4.5（2026-12-14）：计费模块关着时顶栏下多一条「用量照记，不扣费，限额不生效」；
         .set-ws 是纵向 flex、.set-body 吃余高，所以这一条不用手算高度 -->
    <BillingClosedNotice />

    <div class="set-body">
      <!-- 264px 子导航：只列真入口；没建的分节保留「待做」，不做假开关 -->
      <aside class="set-nav" aria-label="设置分节">
        <button class="set-back" type="button" @click="backToWorkbench">
          <IconSpan name="arrow-left" :size="16" /> 返回工作台
        </button>

        <button type="button" class="set-search" aria-label="搜索设置" @click="openSearch()">
          <IconSpan name="search" :size="16" /><span class="set-search-tx">搜索设置</span><kbd>Ctrl K</kbd>
        </button>

        <div v-for="g in navGroups" :key="g.key" class="set-nav-group">
          <div class="set-grp">{{ g.label }}</div>
          <template v-for="it in g.items" :key="it.key">
            <button
              v-if="it.ready !== false"
              type="button"
              class="set-row"
              :class="{ on: section === it.section && !it.to }"
              :aria-current="section === it.section && !it.to ? 'page' : undefined"
              :data-nav-key="it.key"
              @click="onNavClick(it)"
            >
              <IconSpan :name="it.icon" :size="16" /><span class="set-row-label">{{ it.label }}</span>
              <span v-if="it.hint" class="set-row-hint">{{ it.hint }}</span>
              <span v-if="it.to" class="set-ext" aria-hidden="true"><IconSpan name="arrow-up-right" :size="14" /></span>
            </button>
          </template>
        </div>
      </aside>

      <main class="set-main">
        <!-- ============ 常规（原七行 + 回答偏好，共八项）：只影响本人的聊天手感（按账号同步、本机 localStorage 兜底） ============ -->
        <section v-if="section === 'general'" class="set-sheet general" aria-label="常规">
          <div class="gen-head">
            <h1>常规</h1>
            <p>本机改完立即生效，不用保存。同步成功后，其他设备登录同一账号也能用。</p>
          </div>

          <div class="gen-scroll">
            <div class="gen-card">
              <div class="gen-grp">回答偏好</div>
              <div class="gen-row gen-row-answer" data-set-row="answer-preference">
                <div class="gen-main">
                  <b>主助手怎么回答你</b>
                  <small>写清你喜欢的语气、格式与长度（最多 200 字）；改完即生效，写进主助手提示词，跟着账号走。留空按默认风格。</small>
                </div>
                <div class="gen-ctl gen-ctl-answer">
                  <el-input
                    v-model="prefs.answerPreference"
                    type="textarea"
                    :rows="3"
                    maxlength="200"
                    show-word-limit
                    resize="vertical"
                    placeholder="比如：先给结论再展开；少用术语；中文回答……"
                    aria-label="回答偏好"
                  />
                </div>
              </div>
            </div>

            <div class="gen-card">
<div class="gen-grp">输入</div>
            <div class="gen-row" data-set-row="send-key">
              <div class="gen-main">
                <b>发送键</b>
                <small>按哪个键把消息发出去；另一种组合始终是换行（Shift+Enter 永远换行）。</small>
                <small v-if="keySync.pending && !keySync.busy" class="key-sync" role="status">
                  发送键只在本机生效，尚未同步。
                  <button type="button" @click="keySync.retry()">重试同步</button>
                </small>
              </div>
              <div class="gen-seg" role="radiogroup" aria-label="发送键">
                <button
                  type="button"
                  role="radio"
                  :aria-checked="prefs.sendKey === 'enter'"
                  :class="{ on: prefs.sendKey === 'enter' }"
                  @click="prefs.sendKey = 'enter'"
                >
                  Enter 发送
                </button>
                <button
                  type="button"
                  role="radio"
                  :aria-checked="prefs.sendKey === 'ctrl-enter'"
                  :class="{ on: prefs.sendKey === 'ctrl-enter' }"
                  @click="prefs.sendKey = 'ctrl-enter'"
                >
                  Ctrl+Enter 发送
                </button>
              </div>
            </div>


            </div>

            <div class="gen-card">
<div class="gen-grp">输出</div>
            <div class="gen-row" data-set-row="stream-output">
              <div class="gen-main">
                <b>流式输出</b>
                <small>开着是边生成边出字；关掉先等这一轮跑完，再一次性显示（内容不变，只是不滚屏）。</small>
              </div>
              <div class="gen-ctl">
                <el-switch v-model="prefs.streamOutput" aria-label="流式输出" />
                <span class="gen-state">{{ prefs.streamOutput ? '边生成边显示' : '跑完再显示' }}</span>
              </div>
            </div>
            <div class="gen-row" data-set-row="tools-open">
              <div class="gen-main">
                <b>工具调用默认展开</b>
                <small>助手查数据、调工具的过程行：开着默认摊开明细；关掉默认收起，点一下那一行再看。</small>
              </div>
              <div class="gen-ctl">
                <el-switch v-model="prefs.toolsOpen" aria-label="工具调用默认展开" />
                <span class="gen-state">{{ prefs.toolsOpen ? '默认展开' : '默认收起' }}</span>
              </div>
            </div>
            <div class="gen-row" data-set-row="show-thinking">
              <div class="gen-main">
                <b>过程显示</b>
                <small>展开每条回复的思考过程：开着默认展开；关掉默认收起，点哪条开哪条。</small>
              </div>
              <div class="gen-ctl">
                <el-switch v-model="showThink" aria-label="过程显示" />
                <span class="gen-state">{{ showThink ? '默认展开' : '默认收起' }}</span>
              </div>
            </div>
            <div class="gen-row" data-set-row="auto-retry">
              <div class="gen-main">
                <b>失败时自动重试</b>
                <small>网络抖一下、服务临时 5xx：自动再试 1 次，不打断你。鉴权失败/额度用完这类不会硬试。</small>
              </div>
              <div class="gen-ctl">
                <el-switch v-model="prefs.autoRetry" aria-label="失败时自动重试" />
                <span class="gen-state">{{ prefs.autoRetry ? '最多重试 1 次' : '失败就停' }}</span>
              </div>
            </div>


            </div>

            <div class="gen-card">
<div class="gen-grp">显示</div>
            <div class="gen-row" data-set-row="motion">
              <div class="gen-main">
                <b>动效强度</b>
                <small>折叠、滑入、扫光这些动画的强弱。跟随系统=听操作系统的「减少动态效果」开关。</small>
              </div>
              <div class="gen-seg" role="radiogroup" aria-label="动效强度">
                <button
                  type="button"
                  role="radio"
                  :aria-checked="prefs.motion === 'system'"
                  :class="{ on: prefs.motion === 'system' }"
                  @click="prefs.motion = 'system'"
                >
                  跟随系统
                </button>
                <button
                  type="button"
                  role="radio"
                  :aria-checked="prefs.motion === 'full'"
                  :class="{ on: prefs.motion === 'full' }"
                  @click="prefs.motion = 'full'"
                >
                  标准
                </button>
                <button
                  type="button"
                  role="radio"
                  :aria-checked="prefs.motion === 'reduced'"
                  :class="{ on: prefs.motion === 'reduced' }"
                  @click="prefs.motion = 'reduced'"
                >
                  减弱
                </button>
              </div>
            </div>
            <div class="gen-row" data-set-row="answer-size">
              <div class="gen-main">
                <b>回答字号</b>
                <small>只放大助手的回答正文；你的消息、按钮和表格不跟着变。</small>
              </div>
              <div class="gen-seg" role="radiogroup" aria-label="回答字号">
                <button
                  type="button"
                  role="radio"
                  :aria-checked="prefs.answerSize === 'standard'"
                  :class="{ on: prefs.answerSize === 'standard' }"
                  @click="prefs.answerSize = 'standard'"
                >
                  标准
                </button>
                <button
                  type="button"
                  role="radio"
                  :aria-checked="prefs.answerSize === 'large'"
                  :class="{ on: prefs.answerSize === 'large' }"
                  @click="prefs.answerSize = 'large'"
                >
                  大号
                </button>
              </div>
            </div>


            </div>

            <div class="gen-card">
<div class="gen-grp">提问</div>
            <div class="gen-row" data-set-row="ask-auto-continue">
              <div class="gen-main">
                <b>提问自动继续</b>
                <small>
                  助手反问、你又没空答时：开着 5 分钟后按最稳妥的默认往下走（写操作仍会停下等你）；关掉不自动继续，最多等你 8 分钟，到点助手改用文字问你。
                </small>
              </div>
              <div class="gen-ctl">
                <el-switch v-model="prefs.askAutoContinue" aria-label="提问自动继续" />
                <span class="gen-state">{{ prefs.askAutoContinue ? '5 分钟没答就继续' : '不自动继续' }}</span>
              </div>
            </div>


            </div>
<p class="gen-foot">
              这些是聊天手感，不是平台策略——技能、工具谁能用、每日额度在「能力中心」与「管理」里配。
            </p>

          </div>
        </section>

        <!-- ============ 外观：5 套工作台主题卡（2026-12-26 五套主题补全 C5） ============ -->
        <section v-else-if="section === 'appearance'" class="set-sheet general" aria-label="外观">
          <div class="gen-head">
            <h1>外观</h1>
            <p>工作台提供 5 套外观主题，切换后立即生效；只影响智能体工作台，企业后台与登录页不跟随。</p>
          </div>

          <div class="gen-scroll">
            <div class="gen-card">
              <div class="gen-grp">主题</div>
              <div class="ws-theme-grid" role="radiogroup" aria-label="工作台主题" data-set-row="theme-mode">
                <template v-for="item in WORKBENCH_THEME_OPTIONS" :key="item.value">
                  <button type="button" role="radio" :aria-checked="workbenchTheme === item.value" :class="{ on: workbenchTheme === item.value }" :data-ws-theme-option="item.value" @click="setWorkbenchTheme(item.value)">
                    <span class="ws-theme-preview" aria-hidden="true" :style="{ background: item.preview.bg }">
                      <span class="ws-theme-preview-shell" :style="{ background: item.preview.shell }">
                        <span class="ws-theme-preview-card" :style="{ background: item.preview.card }"></span>
                      </span>
                    </span>
                    <span class="ws-theme-name">{{ item.label }}</span>
                  </button>
                </template>
              </div>
            </div>
            <p class="gen-foot">主题选择只保存在本机浏览器，不写入账号。</p>
          </div>
        </section>

        <!-- ============ 记忆：开关 + 条数 + 壳内嵌入记忆管理（Q4-1：不跳企业后台） ============ -->
        <section v-else-if="section === 'memory'" class="set-sheet memory" aria-label="记忆">
          <div class="gen-head">
            <h1>记忆</h1>
            <p>你告诉助手的偏好会沉淀下来，换会话也不会忘。开关、条数、搜索、修改与出处都在当前设置壳内完成。</p>
          </div>
          <div class="gen-scroll mem-overview">
            <div class="gen-card">
              <div class="gen-grp">长期记忆</div>
              <div class="set-card">
                <div class="set-line" data-set-row="memory-enabled">
                  <div class="set-line-main">
                    <b>记住我的偏好</b>
                    <span v-if="!memTenantEnabled" class="set-line-sub">长期记忆未开启：由管理员在后台开启后可用</span>
                    <span v-else class="set-line-sub">关掉后：不再把记忆发给模型，也不再保存新的；已经记下的不会删除。</span>
                  </div>
                  <el-switch
                    v-model="memPrefOn"
                    size="small"
                    :loading="memPrefSaving"
                    :disabled="!canManageMemory || memLoading || !memTenantEnabled"
                    :title="canManageMemory ? '' : '当前账号没有管理记忆的权限'"
                    @change="onToggleMemPref"
                  />
                </div>
                <!-- P1 / D18：租户级「回合结束后自动记」（管理员才看得到；跟随记忆总开关 D14） -->
                <div v-if="canManageConfig" class="set-line" data-set-row="memory-auto">
                  <div class="set-line-main">
                    <b>回合结束后自动记</b>
                    <span class="set-line-sub">开启后，每段有内容的对话结束后会调用模型，把值得长期保留的偏好记下来（解析失败最多再试 1 次；默认开启）。</span>
                    <span v-if="!memTenantEnabled" class="set-line-sub">长期记忆未开启时不起作用</span>
                  </div>
                  <el-switch
                    v-model="memAutoOn"
                    size="small"
                    :loading="memAutoSaving"
                    :disabled="memAutoSaving || memLoading || !memTenantEnabled"
                    :title="memTenantEnabled ? '' : '长期记忆未开启时不起作用'"
                    @change="onToggleMemAuto"
                  />
                </div>
                <div class="set-line" data-set-row="memory-usage">
                  <div class="set-line-main">
                    <!-- 两段各自不折行：窄屏只在中间的「·」处换行，不会把「约 208 字」拆成两截 -->
                    <b>
                      <span class="set-nowrap">已记 {{ memCount }} / {{ memMax }} 条 ·</span>
                      <span class="set-nowrap">清单 {{ memCatalogCount }} 条 · 约 {{ memCatalogChars }} 字</span>
                      <span v-if="memAutoQuota" class="set-nowrap">· {{ memAutoQuota }}</span>
                    </b>
                    <span class="set-line-sub">条数越多，每轮对话越贵：记忆会和你的问题一起发给模型。</span>
                  </div>
                  <span v-if="memLoading" class="set-line-sub">读取中…</span>
                  <span v-else-if="memError" class="set-line-sub mem-err">{{ memError }}</span>
                  <el-button v-if="memError" size="small" @click="loadMemoryPanel">重试</el-button>
                  <span v-else class="set-line-sub">在下方管理记忆</span>
                </div>
              </div>
            </div>
            <p class="mem-note">记忆会把清单里的条目随每轮对话带给模型（最多约 3000 字）。</p>
          </div>
          <div class="set-embed mem-embed" :key="`memory:${scope}:${scopeEpoch}`">
            <MemoryPage />
          </div>
        </section>

        <!-- ============ 账号与安全：Q9-1 默认密码提醒开关 + 修改密码入口 ============ -->
        <section v-else-if="section === 'security'" class="set-sheet general" aria-label="账号与安全">
          <div class="gen-head">
            <h1>账号与安全</h1>
            <p>管理登录密码、默认密码提醒，查看数据保留说明。</p>
          </div>
          <div class="gen-scroll">
            <div class="gen-card">
              <div class="gen-grp">账号安全</div>
              <div class="gen-row" data-set-row="default-pwd-reminder">
                <div class="gen-main">
                  <b>默认密码提醒</b>
                  <small>关闭后每次登录都不再提示更换默认密码；本次登录点过 × 后也可在这里重新打开恢复提醒。</small>
                </div>
                <div class="gen-ctl">
                  <el-switch
                    :model-value="!userStore.defaultPwdDismissed"
                    aria-label="默认密码提醒"
                    @change="onToggleDefaultPwdReminder"
                  />
                  <span class="gen-state">
                    {{ userStore.defaultPwdDismissed ? (userStore.defaultPwdPermanentlyDismissed ? '已关闭' : '本次登录已关闭') : '已开启' }}
                  </span>
                </div>
              </div>
              <div class="gen-row" data-set-row="change-password">
                <div class="gen-main">
                  <b>登录密码</b>
                  <small>修改当前账号的登录密码；在设置壳内完成，不离开本页。</small>
                </div>
                <div class="gen-ctl">
                  <el-button v-if="!pwdOpen" size="small" @click="openPasswordForm">去修改</el-button>
                  <el-button v-else size="small" @click="pwdOpen = false">收起</el-button>
                </div>
              </div>
              <div v-if="pwdOpen" class="pwd-embed" data-set-row="change-password-form">
                <ResetPwd embedded @close="pwdOpen = false" />
              </div>
              <!-- 业务走向板 Q20-1 ⑤：保留期说明与「导出 / 删除我的数据」入口 -->
              <div class="gen-row" data-set-row="clear-local-cache">
                <div class="gen-main">
                  <b>清空本机缓存</b>
                  <small>只清当前浏览器里你的个人偏好、草稿、收藏和上次现场；不影响服务端数据，也不影响其他账号。</small>
                </div>
                <div class="gen-ctl">
                  <el-button size="small" type="danger" plain data-action="clear-scope-cache" @click="onClearScopeCache">清空…</el-button>
                </div>
              </div>
              <div class="gen-row" data-set-row="data-retention">
                <div class="gen-main">
                  <b>我的数据保留多久</b>
                  <small>消息、会话、写操作记录和工作区文件各保留多久、到期怎么处理，以及怎么导出或删除我的数据。</small>
                </div>
                <div class="gen-ctl">
                  <el-button size="small" @click="openRetentionPage">查看说明</el-button>
                </div>
              </div>
            </div>
          </div>
        </section>

        <!-- ============ 数据与统计（2026-12-27 对齐 ZCode 板 Q8）：分享管理 ============ -->
        <section v-else-if="section === 'data'" class="set-sheet general" aria-label="数据与统计" data-set-row="settings-data">
          <div class="gen-head">
            <h1>数据与统计</h1>
            <p>管理你分享出去的对话链接。</p>
          </div>
          <div class="gen-scroll">
            <div class="gen-card">
              <div class="gen-grp">分享</div>
              <my-shares-panel />
            </div>
          </div>
        </section>

        <!-- ============ 模型设置（2026-12-26 拍板 Q4-1 恢复）：管理员复用企业后台同一套面板，普通成员只读可用模型 ============ -->
        <section v-else-if="section === 'model'" class="set-sheet general model" aria-label="模型设置" data-set-row="model-settings">
          <div class="gen-head">
            <h1>模型设置</h1>
            <p>{{ canManageModels ? '维护可用模型与厂商配置。' : '查看当前可用模型；需要调整请联系管理员。' }}</p>
          </div>
          <div class="model-wrap">
            <ModelSettingsPanel :tenant-id="identity.tenantId" />
          </div>
        </section>

        <!-- ============ 租户管理（Q5/Q6）：平台级项置顶、敏感项成员只留「由管理员管理」 ============ -->
        <section v-else-if="section === 'tenant'" class="set-sheet general" aria-label="租户管理" data-set-row="tenant-admin-links">
          <div class="gen-head">
            <h1>租户管理</h1>
            <p>团队·公司=公司共享层、租户=管理配置层；会话、记忆与偏好仍归本人。平台级部署与环境由负责人或平台管理员管理，敏感配置由管理员管理。</p>
          </div>
          <div class="gen-scroll">
            <div class="gen-card">
              <div class="gen-grp">平台级</div>
              <div class="gen-row">
                <div class="gen-main">
                  <b>部署形态 <span class="scope-tag">平台级</span></b>
                  <small>当前：{{ deployModeLabel }} · 平台级 · 仅负责人或平台管理员可改</small>
                </div>
                <div class="gen-ctl">
                  <el-button size="small" @click="goSection('deployment')">查看部署形态</el-button>
                </div>
              </div>
              <div v-if="effectiveRuntimeAccess === 'hidden'" class="gen-row">
                <div class="gen-main">
                  <b>环境与运行 <span class="scope-tag">平台级</span></b>
                  <small>沙箱不可用 · 由管理员管理</small>
                </div>
              </div>
            </div>

            <div class="gen-card">
              <div class="gen-grp">企业后台管理</div>
              <div v-for="link in tenantLinks" :key="link.key" class="gen-row">
                <div class="gen-main">
                  <b>{{ link.title }}</b>
                  <small>{{ link.desc }}</small>
                </div>
                <div class="gen-ctl">
                  <el-button v-if="link.allowed" size="small" @click="goTenantLink(link.to)">{{ link.action }}</el-button>
                  <span v-else-if="link.key === 'ai' || link.key === 'members'" class="gen-state">由管理员管理</span>
                  <span v-else class="gen-state">找管理员</span>
                </div>
              </div>
              <div v-for="row in tenantSensitiveExtra" :key="row.key" class="gen-row">
                <div class="gen-main">
                  <b>{{ row.title }}</b>
                  <small>{{ row.desc }}</small>
                </div>
                <div class="gen-ctl">
                  <el-button v-if="row.allowed" size="small" @click="goTenantLink(row.to)">去企业后台管理</el-button>
                  <span v-else class="gen-state">{{ row.placeholder || '由管理员管理' }}</span>
                </div>
              </div>
            </div>

            <div v-if="tenantExtraRows.length" class="gen-card">
              <div class="gen-grp">管理入口</div>
              <div v-for="row in tenantExtraRows" :key="row.key" class="gen-row">
                <div class="gen-main">
                  <b>{{ row.title }}</b>
                  <small>{{ row.desc }}</small>
                </div>
                <div class="gen-ctl">
                  <el-button size="small" @click="goTenantLink(row.to)">去企业后台管理</el-button>
                </div>
              </div>
            </div>
          </div>
        </section>

        <!-- ============ 部署形态（Q4-1）：兼容保留分节；部署形态回独立页 /agent/deployment，设置壳地址不直达 ============ -->
        <section
          v-else-if="section === 'deployment'"
          class="set-sheet embed-sheet"
          aria-label="部署形态"
          data-set-row="deployment-mode"
        >
          <DeploymentPanel embedded />
        </section>

        <!-- ============ 子智能体（2026-12-19 子智能体 + 联网搜索批 Q2/Q5）：列表 + 同页编辑表单 ============ -->
        <section
          v-else-if="section === 'subagents'"
          class="set-sheet embed-sheet"
          aria-label="子智能体"
          data-set-row="cap-subagents"
        >
          <SettingsSubagentList :scope="scope" :scope-epoch="scopeEpoch" :can-edit="canManageSubagents" />
        </section>

        <!-- ============ 行为与工具（Q10）：子智能体总在后台运行开关 + 联网搜索只读用量 ============ -->
        <section
          v-else-if="section === 'behavior'"
          class="set-sheet embed-sheet"
          aria-label="行为与工具"
          data-set-row="cap-behavior"
        >
          <SettingsBehaviorPanel :scope="scope" :scope-epoch="scopeEpoch" :can-edit="canManageBehavior" />
        </section>

        <!-- ============ 知识库（2026-12-23 外接知识库批 Q1-1）：连接表单 + 允许专家使用的知识库 + 文档卡 ============ -->
        <section
          v-else-if="section === 'knowledge'"
          class="set-sheet embed-sheet"
          aria-label="知识库"
          data-set-row="cap-knowledge"
        >
          <KnowledgePanel :scope="scope" :scope-epoch="scopeEpoch" :can-manage="canManageKnowledge" />
        </section>

        <!-- ============ 智能体七项（Q1-1 / Q7-1 + 2026-12-19 子智能体批 + 2026-12-23 外接知识库批）：子智能体/行为与工具/知识库/沙箱环境/技能/工具/MCP 都是一级分节 ============ -->
        <section v-else-if="section === 'runtime'" class="set-sheet runtime-sheet" aria-label="沙箱环境">
          <div class="gen-head runtime-head">
            <div class="runtime-head__main">
              <h1>沙箱环境</h1>
              <p>查看沙箱状态、试跑一次与最近结果；总开关与资源参数请到企业后台配置。</p>
            </div>
            <el-button size="small" :loading="runtimeRefreshing" @click="refreshRuntime">刷新</el-button>
          </div>
          <div class="runtime-body" data-set-row="cap-runtime">
            <SettingsSandboxPanel
              ref="sandboxPanelRef"
              :runtime-access="effectiveRuntimeAccess"
              :degraded="runtimeDegraded"
              :scope-epoch="scopeEpoch"
            />
          </div>
        </section>

        <section
          v-else-if="isAgentCapabilitySection"
          class="set-sheet embed-sheet"
          :aria-label="SECTION_LABEL[section]"
          :data-set-row="`cap-${agentCapSection}`"
        >
          <SettingsAgentCapabilitySkeleton :section="agentCapSection" :scope="scope" :scope-epoch="scopeEpoch" />
        </section>

        <!-- 审计等旧能力分节仍保留旧面板接线（不在左栏导航，旧地址/内部入口兼容） -->
        <section
          v-else-if="isCapabilitySection(section)"
          class="set-sheet embed-sheet"
          :aria-label="capAriaLabel"
        >
          <SettingsCapabilityPanel :section="capSection" :scope="scope" :scope-epoch="scopeEpoch" :draft-key="capDraftKey" />
        </section>

      </main>
    </div>

    <!-- ZCode 参考模仿 Q3-1：搜索只定位、不改值；选中后跳分节、滚动到行并高亮约 2 秒 -->
    <div v-if="searchOpen" class="ss-mask" role="presentation" @mousedown.self.prevent @click.self="closeSearch()">
      <div class="ss-dialog" role="dialog" aria-modal="true" aria-label="搜索设置" @keydown.stop="onSearchKey" @mousedown="keepSearchFocus">
        <div class="ss-bar">
          <IconSpan name="search" :size="15" />
          <input
            ref="searchInputRef"
            v-model="searchQuery"
            class="ss-input"
            type="text"
            placeholder="搜索设置项…"
            aria-label="搜索设置项"
            autocomplete="off"
            role="combobox"
            aria-expanded="true"
            aria-autocomplete="list"
            aria-controls="ss-results"
            :aria-activedescendant="searchResults[searchIdx] ? 'ss-option-' + searchResults[searchIdx].id : undefined"
          />
          <button type="button" class="ss-esc" @click="closeSearch()">Esc</button>
        </div>
        <div id="ss-results" class="ss-list" role="listbox" aria-label="设置搜索结果">
          <button
            v-for="(r, i) in searchResults"
            :key="r.id"
            type="button"
            role="option"
            class="ss-it"
            :class="{ on: i === searchIdx }"
            :aria-selected="i === searchIdx ? 'true' : 'false'"
            @click="chooseSearch(r)"
            :id="'ss-option-' + r.id"
            :tabindex="i === searchIdx ? 0 : -1"
            @focus="searchIdx = i"
            @mousemove="hoverSearchItem(i)"
          >
            <span class="ss-it-top">
              <b>{{ r.title }}</b>
              <span class="ss-tag">{{ searchSectionLabel(r.section) }}</span>
            </span>
            <span class="ss-desc">{{ r.desc }}</span>
          </button>
          <p v-if="!searchResults.length" class="ss-empty">没有匹配「{{ searchQuery.trim() }}」的设置项</p>
        </div>
        <div class="ss-foot">↑↓ 选择 · Enter 打开 · Esc 关闭</div>
      </div>
    </div>
    <el-drawer
      v-model="retentionDrawerOpen"
      title="数据保留说明"
      :size="retentionDrawerNarrow ? '100%' : '560px'"
      append-to-body
      class="retention-drawer"
      data-retention-drawer
    >
      <RetentionDrawerContent v-if="retentionDrawerOpen" embedded />
      <template #footer>
        <el-button type="primary" data-retention-drawer-close @click="closeRetentionDrawer">知道了</el-button>
      </template>
    </el-drawer>
  </div>
  <div v-else class="set-blocked" aria-hidden="true">
    <!-- 无权限时的占位根：v-if 为假只渲染注释节点，注释接不住过渡（见上方注释），这里留个真实元素 -->
  </div>
</template>

<script setup lang="ts">
/**
 * 工作台设置页（Q2/Q3/Q4/Q5/Q6/Q7/Q17 设置作用域）。
 *
 * - 真路由 /agent/settings 唯一设置壳：部署形态 / 技能 / 工具 / MCP / 知识库 / 审计 / 记忆 / 修改密码都在壳内完成；
 * - 顶部三段切换：个人 / 团队·公司 / 租户（Solo 隐藏团队·公司）；切换走 scopeContext.switchScope（默认 keep、
 *   取消旧作用域在途请求、epoch 丢弃迟到结果），切到目标作用域按新作用域重新加载，切走不弹窗；
 * - 分作用域场景（上次分节）按 tenantId:userId:scope 保存，切回自动回上次现场；
 * - 手动「清空本机缓存」二次确认，只清当前用户当前作用域本机缓存，不动服务端与别的格子；
 * - 左栏分「个人 / 工作区 / 智能体」三组（Q4-1 恢复工作区→模型设置），不显示作用域徽标（后端作用域概念不上界面）；普通成员敏感项只留「由管理员管理」；
 * - 旧 key 迁移只迁本人键到 personal，全局键不归第一个登录账号。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, provide, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ElMessage, ElMessageBox } from 'element-plus';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import { nextFocusIndex } from '@/components/Assistant/workspaceLayout';
import { isPaletteShortcut } from '@/components/Assistant/agentPalette';
import BillingClosedNotice from '@/components/BillingClosedNotice/index.vue';
import DemoNotice from '@/components/DemoNotice/index.vue';
import { useUserStore } from '@/store/modules/user';
import { useSettingsStore } from '@/store/modules/settings';
import { useDeploymentStore } from '@/store/modules/deployment';
import { useModuleStore } from '@/store/modules/module';
import { usePermissionStore } from '@/store/modules/permission';
import { BACKEND_HOME_PATH, hasBackendMenus, readBackendPath } from '@/utils/workspaceNav';
import { NOT_FOUND_ROUTE_PATH } from '@/router';
import {
  getAssistantConfig,
  getAssistantMemoryOverview,
  getAssistantMemoryPref,
  setAssistantMemoryPref,
  updateAssistantConfig,
} from '@/api/smartdock/assistant';
import { clearPrefSync, getAgentPrefs, sendKeySync } from '@/components/Assistant/prefsStore';
import { ensureAssistantScope, identityFromUser } from '@/components/Assistant/assistantScope';
import { getAssistant } from '@/components/Assistant/useAssistant';
import { resolveTenantAdminLinks } from './tenantAdminLinks';
import { WORKBENCH_THEME_OPTIONS } from './appearancePresets';
import ModelSettingsPanel from './ModelSettingsPanel.vue';
import MemoryPage from '@/views/smartdock/assistant/memory/index.vue';
import RetentionDrawerContent from '@/views/smartdock/assistant/retention/index.vue';
import ResetPwd from '@/views/system/user/profile/resetPwd.vue';
import DeploymentPanel from './deployment/index.vue';
import SettingsCapabilityPanel from './SettingsCapabilityPanel.vue';
import SettingsAgentCapabilitySkeleton from './SettingsAgentCapabilitySkeleton.vue';
import SettingsSubagentList from './settingsCapability/SettingsSubagentList.vue';
import SettingsBehaviorPanel from './settingsCapability/SettingsBehaviorPanel.vue';
import KnowledgePanel from './knowledge/KnowledgePanel.vue';
import SettingsSandboxPanel from './runtime/SettingsSandboxPanel.vue';
import MySharesPanel from './share/MySharesPanel.vue';
import { dropSkillDraft } from '@/views/smartdock/assistant/caps/skillDraftStash';
import { broadcastMemoryPref, subscribeMemoryPref } from '@/views/smartdock/assistant/memory/memoryPrefSync';
import { subscribeMemoryChanged } from '@/views/smartdock/assistant/memory/memoryChangedSync';
import { autoQuotaText, memoryAutoOptionEnabled, memoryErrorText } from '@/views/smartdock/assistant/memory/memoryView';
import { resolveRuntimeDegraded } from './runtime/runtimePanel';
import {
  availableScopes,
  clearScope,
  currentScopeEpoch,
  getActiveScope,
  isScopeEpochCurrent,
  loadLastScene,
  registerInflight,
  resolveDefaultScope,
  saveLastScene,
  scopeKey,
  switchScope,
  subscribeScopeChange,
  SCOPE_LABELS,
  type ScopeKey
} from '@/utils/scopeContext';
import {
  buildSettingsNav,
  hasSettingsPerm,
  isCapabilitySection,
  isPlatformAdminActor,
  isSettingsSection,
  resolveRuntimeAccess,
  resolveSettingsSection,
  resolveTenantExtraRows,
  resolveTenantSensitiveRows,
  sectionScope,
  type RuntimeAccess,
  type SettingsNavItem,
  type SettingsSectionKey
} from './settingsScope';
import {
  buildSettingsNavGroups,
  canManageAgentSection,
  isAgentSettingsSection,
  isMobileNavAtEnd,
  resolveSettingsRouteSection,
  type SettingsNavGroupView
} from './settingsNavGroups';
import type { WorkbenchTheme } from '@/utils/theme';
import {
  filterSettingsSearch,
  SETTINGS_SEARCH_INDEX,
  SETTINGS_SECTION_LABEL,
  type SettingsSearchEntry
} from './settingsSearch';

defineOptions({ name: 'AgentWorkspaceSettings' });

const route = useRoute();
const router = useRouter();
provide('smartdock-memory-embedded', true);
const userStore = useUserStore();
const deployStore = useDeploymentStore();
const moduleStore = useModuleStore();
const settingsStore = useSettingsStore();
/** 作用域/身份变化 tick：设置页所有缓存格与模型面板都跟解析后的实际租户（选中租户镜像优先）走 */
const scopeTick = ref(0);
const identity = computed(() => {
  scopeTick.value;
  return identityFromUser(userStore);
});
const prefs = computed(() => getAgentPrefs(identity.value, getActiveScope()));
const keySync = computed(() => sendKeySync(prefs.value));
/** 过程显示（原模型弹层 T-2 开关）：与工作台共用同一个 assistant 单例，沿用既有 assistant:thinkShow:<userId> 持久化。 */
const assistant = getAssistant(identity.value);
const showThink = computed({
  get: () => assistant.state.showThink,
  set: (v: boolean) => assistant.setThinkShow(v)
});

/* ---------- 权限与身份 ---------- */
const perms = computed(() => userStore.permissions);
const canEditSkills = computed(() => perms.value.includes('*:*:*') || perms.value.includes('smartdock:assistant:skill:edit'));
const canAudit = computed(() => perms.value.includes('*:*:*') || perms.value.includes('smartdock:assistant:audit:query'));
/** 管理员视角=能审计 / 能改技能 / 有助手配置权；其余按成员/发布人视角（A′） */
const isManager = computed(
  () => canAudit.value || canEditSkills.value || perms.value.includes('*:*:*') || perms.value.includes('smartdock:assistant:config')
);
const allowed = computed(() => perms.value.includes('*:*:*') || perms.value.includes('agentws:workspace:use'));
/** 发布人档与后端 ToolIdentity.from 同一套串（少一个就会被标成「成员」，与列表自相矛盾） */
const PUBLISHER_PERMS = ['smartdock:mission:edit', 'smartdock:mission:audit', 'smartdock:task:add', 'smartdock:task:edit', 'smartdock:audit:audit'];
const isAdminLevel = computed(() => isManager.value || userStore.roles.includes('superadmin') || userStore.roles.includes('admin'));
const canPublish = computed(() => isAdminLevel.value || PUBLISHER_PERMS.some((p) => perms.value.includes(p)));

const roleTextOf = computed(() => (isAdminLevel.value ? '管理员' : canPublish.value ? '发布人' : '成员'));
/** 右上角「身份 · 名字」：昵称本身就叫「管理员」时不重复（同左栏用户行的口径） */
const scopeText = computed(() => {
  const role = roleTextOf.value;
  const nick = (userStore.nickname || userStore.name || '').trim();
  return nick && nick !== role ? `${role} · ${nick}` : role;
});

const isOwner = computed(() => deployStore.vo?.owner === true);
const actorInput = computed(() => ({
  userId: userStore.userId,
  roles: userStore.roles,
  permissions: perms.value,
  isOwner: isOwner.value,
  mode: deployStore.mode
}));
const runtimeDegraded = computed(() =>
  resolveRuntimeDegraded(undefined, import.meta.env.VITE_RUNTIME_PANEL_DEGRADED)
);
const effectiveRuntimeAccess = computed<RuntimeAccess>(() => {
  const base = resolveRuntimeAccess(actorInput.value);
  return base === 'edit' && runtimeDegraded.value ? 'readonly' : base;
});
const canManageModels = computed(
  () =>
    isPlatformAdminActor(actorInput.value) ||
    hasSettingsPerm(perms.value, 'smartdock:ai:list') ||
    hasSettingsPerm(perms.value, 'smartdock:ai:add') ||
    hasSettingsPerm(perms.value, 'smartdock:ai:edit')
);

/* ---------- 分节导航（设置壳内分节 + 左栏按作用域分区） ---------- */
const SECTION_LABEL: Record<SettingsSectionKey, string> = {
  general: '常规',
  model: '模型设置',
  appearance: '外观',
  memory: '记忆',
  security: '账号与安全',
  data: '数据与统计',
  tenant: '租户管理',
  deployment: '部署形态',
  subagents: '子智能体',
  behavior: '行为与工具',
  skills: '技能',
  tools: '工具',
  mcp: 'MCP',
  knowledge: '知识库',
  audit: '审计',
  runtime: '沙箱环境'
};
/** 业务走向板 Q3-1：企业后台管理链接，按菜单权限串判定（没有就不给死链） */
const tenantLinks = computed(() => resolveTenantAdminLinks(perms.value));
const tenantSensitiveRows = computed(() => resolveTenantSensitiveRows(actorInput.value));
const tenantSensitiveExtra = computed(() =>
  tenantSensitiveRows.value.filter((row) => row.key === 'quota' || row.key === 'billing')
);
const tenantExtraRows = computed(() => resolveTenantExtraRows(actorInput.value));
const deployModeLabel = computed(() => {
  const mode = deployStore.vo?.mode || deployStore.mode;
  return mode === 'solo' ? '单人部署' : mode === 'shared' ? '团队部署' : mode === 'org' ? '组织部署' : '—';
});

/* ---------- 作用域状态（顶部三段切换 / 默认落点 / 旧 key 迁移） ---------- */
const scope = ref<ScopeKey>('personal');
const scopeEpoch = ref(currentScopeEpoch());
/** 沙箱环境页头唯一刷新按钮：面板暴露 refreshAll，按钮 loading 跟着 Promise 走 */
const sandboxPanelRef = ref<{ refreshAll: () => Promise<unknown> } | null>(null);
const runtimeRefreshing = ref(false);
async function refreshRuntime() {
  if (runtimeRefreshing.value) return;
  runtimeRefreshing.value = true;
  try {
    await sandboxPanelRef.value?.refreshAll();
  } finally {
    runtimeRefreshing.value = false;
  }
}
const scopeOptions = computed(() => availableScopes(deployStore.mode));
/** 个人组里的外观/安全保留既有导航文案与图标（旧守卫测试与现有入口共用） */
const PERSONAL_NAV_LEGACY: Record<string, { key: string; label: string; icon: string; ready: boolean }> = {
  appearance: { key: 'appearance', label: '外观', icon: 'layers', ready: true },
  security: { key: 'security', label: '账号与安全', icon: 'lock', ready: true }
};
/**
 * 左栏四组（2026-12-31 Q3-1 起管理员首组为「管理」6 个企业后台外链，普通成员无管理组）：
 * 管理 + 个人（常规 / 外观 / 记忆 / 账号与安全 / 用量与成本）+ 工作区（模型设置）+ 智能体七项；
 * 成员只读可见、管理员可操作。
 */
const navGroups = computed<SettingsNavGroupView[]>(() =>
  buildSettingsNavGroups({
    ...actorInput.value,
    runtimeAccess: effectiveRuntimeAccess.value,
    // 2027-01-01 审查回修：模块目录已加载时按真实开关过滤外链（计费关闭则「计费与钱包」不显示）
    moduleEnabled: moduleStore.loaded ? { billing: moduleStore.isEnabled('billing') } : undefined
  }).map((g) => ({
    ...g,
    items: g.items.map((it) => {
      if (it.key === 'appearance') return { ...it, label: '外观', icon: 'layers', ready: true };
      if (it.key === 'security') return { ...it, label: '账号与安全', icon: 'lock', ready: true };
      return it;
    })
  }))
);

/** Q12：进入企业后台按后台菜单权限显示；设置页只留这一个轻量出口 */
const canEnterBackend = computed(() => hasBackendMenus(usePermissionStore().getTopbarRoutes()));
function goEnterpriseBackend() {
  let target = BACKEND_HOME_PATH;
  const last = readBackendPath();
  if (last && !last.startsWith('http')) {
    try {
      const resolved = router.resolve(last);
      const leaf = resolved.matched[resolved.matched.length - 1];
      if (leaf && leaf.path !== NOT_FOUND_ROUTE_PATH && !resolved.name?.toString().startsWith('NotFound')) {
        target = last;
      }
    } catch {
      /* 解析不了就回后台首页 */
    }
  }
  void router.push(target);
}
const section = ref<SettingsSectionKey>('general');
const mobileNavRef = ref<HTMLElement | null>(null);
const mobileNavOpen = ref(false);
const mobileNavAtEnd = ref(false);
const mobileNavPanelRef = ref<HTMLElement | null>(null);
const mobileNavBtnRef = ref<HTMLButtonElement | null>(null);
/** 分节条是否已滚到最右：控制右端渐隐遮罩显隐（滚到末尾取消，避免遮住最后一项） */
function syncMobileNavFade() {
  const scroller = mobileNavRef.value;
  if (!scroller) return;
  mobileNavAtEnd.value = isMobileNavAtEnd(scroller.scrollLeft, scroller.clientWidth, scroller.scrollWidth);
}
function onMobileNavScroll() {
  syncMobileNavFade();
}
function closeMobileNav(restoreFocus = true) {
  if (!mobileNavOpen.value) return;
  mobileNavOpen.value = false;
  if (restoreFocus) void nextTick(() => mobileNavBtnRef.value?.focus());
  void nextTick(scrollMobileNavToActive);
}
function toggleMobileNav() {
  if (mobileNavOpen.value) closeMobileNav();
  else mobileNavOpen.value = true;
}
/** 手机侧栏内键盘：Esc 收起并还焦点给开启钮；Tab / Shift+Tab 锁在抽屉可聚焦按钮内 */
function onMobileNavKeydown(e: KeyboardEvent) {
  if (e.key === 'Escape') {
    e.preventDefault();
    e.stopPropagation();
    closeMobileNav();
    return;
  }
  if (e.key !== 'Tab') return;
  const panel = mobileNavPanelRef.value;
  if (!panel) return;
  const items = Array.from(panel.querySelectorAll<HTMLElement>('button:not([disabled])')).filter(
    (el) => el.style.display !== 'none'
  );
  if (!items.length) return;
  const first = items[0];
  const last = items[items.length - 1];
  const active = document.activeElement as HTMLElement | null;
  if (e.shiftKey) {
    if (active === first || !active || !panel.contains(active)) {
      e.preventDefault();
      last.focus();
    }
  } else if (active === last || !active || !panel.contains(active)) {
    e.preventDefault();
    first.focus();
  }
}
watch(mobileNavOpen, (open) => {
  if (open) {
    void nextTick(() => {
      mobileNavPanelRef.value?.querySelector<HTMLElement>('button:not([disabled])')?.focus();
    });
  }
});
let mobileMq: MediaQueryList | null = null;
function onMobileBreakpointChange() {
  // 从手机档拉宽到 641+：侧栏是 <640 专用层，不能留在桌面遮住内容
  if (mobileMq && !mobileMq.matches) closeMobileNav(false);
  void nextTick(scrollMobileNavToActive);
}
function scrollMobileNavToActive() {
  const scroller = mobileNavRef.value;
  if (!scroller || scroller.clientWidth === 0) return;
  syncMobileNavFade();
  const active = scroller.querySelector<HTMLElement>('.set-mnav-item.on');
  if (!active) return;
  const sr = scroller.getBoundingClientRect();
  const ar = active.getBoundingClientRect();
  if (ar.left >= sr.left + 8 && ar.right <= sr.right - 8) return;
  scroller.scrollLeft = Math.max(0, scroller.scrollLeft + ar.left - sr.left - 8);
  syncMobileNavFade();
}
watch(section, () => {
  mobileNavOpen.value = false;
  void nextTick(scrollMobileNavToActive);
});
watch(navGroups, () => {
  void nextTick(scrollMobileNavToActive);
});
const currentLabel = computed(() => SECTION_LABEL[section.value]);
const isAgentCapabilitySection = computed(
  () => section.value === 'skills' || section.value === 'tools' || section.value === 'mcp'
);
/** 子智能体定义写权限 = subagent:edit；行为开关 = subagent:edit 或 assistant:config（均含平台管理员） */
const canManageSubagents = computed(() =>
  canManageAgentSection('subagents', { ...actorInput.value, runtimeAccess: effectiveRuntimeAccess.value })
);
const canManageBehavior = computed(() =>
  canManageAgentSection('behavior', { ...actorInput.value, runtimeAccess: effectiveRuntimeAccess.value })
);
/** 知识库连接写接口只认 assistant:config（与后端同口径）；成员只读可见 */
const canManageKnowledge = computed(() =>
  canManageAgentSection('knowledge', { ...actorInput.value, runtimeAccess: effectiveRuntimeAccess.value })
);
const agentCapSection = computed<'skills' | 'tools' | 'mcp'>(() =>
  section.value === 'skills' || section.value === 'tools' || section.value === 'mcp' ? section.value : 'skills'
);
const capSection = computed<'skills' | 'tools' | 'mcp' | 'audit'>(() =>
  isCapabilitySection(section.value) ? section.value : 'skills'
);
const capAriaLabel = computed(() => SECTION_LABEL[section.value] || '能力');
/** 技能编辑器没保存的编辑按「谁 + 哪个作用域」暂存（Q3-1：切走不弹窗、切回还在） */
const capDraftKey = computed(() => `skills:${scopeKey(identity.value, scope.value)}`);

function runLegacyMigration() {
  if (!identity.value.userId) return;
  try {
    ensureAssistantScope(identity.value, { deploymentMode: deployStore.mode });
  } catch {
    // 本机缓存不可用时不阻断设置页
  }
}
/** 作用域/身份变化（本页切换、跨标签页同步、平台管理员切租户）：更新 epoch，记忆/能力面板随 epoch 重载 */
const offScopeChange = subscribeScopeChange((event) => {
  scopeEpoch.value = event.epoch;
  scopeTick.value += 1;
  if (scopeOptions.value.includes(event.to)) {
    scope.value = event.to;
    if (!isSectionAllowedFor(event.to, section.value)) {
      section.value = defaultSectionForScope(event.to);
    }
  }
});
function syncScopeFromStore() {
  scopeTick.value += 1;
  ensureAssistantScope(identityFromUser(userStore), { deploymentMode: deployStore.mode });
}
runLegacyMigration();
watch(
  () => identity.value.userId,
  (uid) => {
    if (uid) runLegacyMigration();
  }
);
window.addEventListener('tenant-changed', syncScopeFromStore);

function defaultSectionForScope(target: ScopeKey): SettingsSectionKey {
  if (target === 'company') return 'skills';
  if (target === 'tenant') return 'tenant';
  return 'general';
}

function isSectionAllowedFor(target: ScopeKey, key: SettingsSectionKey): boolean {
  // 设置页固定个人壳：个人四项 + 模型设置（Q4-1）+ 智能体七项按各自口径放行（成员只读可见）
  if (resolveSettingsRouteSection(key) === key) return target === 'personal';
  if (sectionScope(key, deployStore.mode) !== target) return false;
  if (key === 'runtime' && effectiveRuntimeAccess.value === 'hidden') return false;
  if (key === 'audit' && !canAudit.value) return false;
  return true;
}

function switchScopeState(target: ScopeKey): { accepted: boolean; epoch: number } {
  if (target === scope.value && target === getActiveScope()) {
    return { accepted: true, epoch: scopeEpoch.value };
  }
  const res = switchScope(target, {
    mode: 'keep',
    identity: identity.value,
    deploymentMode: deployStore.mode
  });
  if (res.accepted) {
    scope.value = res.to;
    scopeEpoch.value = res.epoch;
  }
  return { accepted: res.accepted, epoch: res.epoch };
}

function applySectionQuery(key: SettingsSectionKey, target: ScopeKey, method: 'replace' | 'push' = 'replace') {
  const query: Record<string, string> = {};
  if (key !== 'general' || target !== 'personal') query.s = key;
  if (target !== 'personal') query.scope = target;
  if (method === 'push') void router.push({ path: '/agent/settings', query });
  else void router.replace({ path: '/agent/settings', query });
}

/** 顶部三段切换：默认 keep 保留并切换；切走不弹窗；切回自动回该作用域上次分节 */
function selectScope(next: ScopeKey) {
  if (next === scope.value) return;
  if (!scopeOptions.value.includes(next)) return;
  // 用户已经手动切了：之前因形态未加载而记下的地址意图作废
  pendingRouteSync = null;
  const res = switchScopeState(next);
  if (!res.accepted) return;
  const saved = loadLastScene(identity.value, next);
  const savedSection =
    saved && typeof saved.section === 'string' && isSettingsSection(saved.section) && isSectionAllowedFor(next, saved.section)
      ? saved.section
      : defaultSectionForScope(next);
  section.value = savedSection;
  saveLastScene(identity.value, next, { ...(saved ?? {}), section: savedSection });
  applySectionQuery(savedSection, next, 'replace');
}

/** 手动清空本机缓存：二次确认；只清当前用户当前作用域，不动服务端与别的格子 */
async function onClearScopeCache() {
  const target = scope.value;
  const label = SCOPE_LABELS[target];
  try {
    await ElMessageBox.confirm(
      `只清空「${label}」作用域在当前浏览器里的本机缓存（偏好、草稿、收藏、上次现场）；不影响服务端数据，也不影响其它账号或作用域。`,
      '清空本机缓存',
      {
        confirmButtonText: '清空本机缓存',
        cancelButtonText: '取消',
        type: 'warning'
      }
    );
  } catch {
    return;
  }
  const res = clearScope(identity.value, target);
  clearPrefSync(identity.value, target);
  // 技能编辑器暂存在内存里的没保存编辑也算这个格子的本机草稿，一并丢掉
  dropSkillDraft(capDraftKey.value);
  ElMessage.success(
    res.removed.length ? `已清空「${label}」作用域本机缓存（${res.removed.length} 项）` : `「${label}」作用域本机缓存已是空的`
  );
  if (section.value === 'memory') void loadMemoryPanel();
}

/**
 * P2-05：部署形态还没加载完时，owner / 平台管理员的身份和可选作用域都还不准（直达 ?s=runtime 会被误判成不可见）。
 * 这时被改写的地址意图先记着，形态加载完再按原地址重算一次；用户已经手动切过分节就作废，不把用户拽回去。
 */
let pendingRouteSync: (() => void) | null = null;

/** 分节状态跟地址：设置页接受个人四项 + 模型设置（Q4-1，?s=model）+ 智能体七项直达；其余旧管理地址落「常规」 */
function syncFromRoute(rawS: unknown) {
  const next = resolveSettingsRouteSection(rawS);
  if (next !== section.value) section.value = next;
  scope.value = 'personal';
  saveLastScene(identity.value, 'personal', {
    ...(loadLastScene(identity.value, 'personal') ?? {}),
    section: next
  });
}

watch(
  () => route.query.s,
  (rawS) => syncFromRoute(rawS),
  { immediate: true }
);

watch(
  () => deployStore.loaded,
  (loaded) => {
    if (!loaded) return;
    const rerun = pendingRouteSync;
    pendingRouteSync = null;
    rerun?.();
  }
);

// Solo 形态加载完成后：隐藏团队·公司作用域，当前若停在公司分组则迁到个人/租户
watch(
  () => deployStore.mode,
  (mode) => {
    if (mode !== 'solo' || scope.value !== 'company') return;
    const own = sectionScope(section.value, 'solo');
    const nextScope: ScopeKey = own === 'tenant' ? 'tenant' : 'personal';
    const res = switchScopeState(nextScope);
    if (!res.accepted) return;
    const nextSection =
      nextScope === 'tenant' && (section.value === 'general' || !isSectionAllowedFor(nextScope, section.value))
        ? 'tenant'
        : section.value;
    section.value = nextSection;
    applySectionQuery(nextSection, nextScope, 'replace');
  }
);

function onNavClick(it: SettingsNavItem) {
  mobileNavOpen.value = false;
  if (it.to) {
    goTenantLink(it.to);
    return;
  }
  if (it.section) goSection(it.section, it.scope);
}

function goSection(key: SettingsSectionKey, targetScope?: ScopeKey) {
  if (!isSettingsSection(key)) return;
  // 用户已经手动切了：之前因形态未加载而记下的地址意图作废
  pendingRouteSync = null;
  // 个人四项、模型设置（Q4-1）与智能体七项都挂在固定个人壳里；其余旧管理分节仍按原作用域归属
  const own = resolveSettingsRouteSection(key) === key ? 'personal' : targetScope ?? sectionScope(key, deployStore.mode);
  const nextScope = scopeOptions.value.includes(own) ? own : 'personal';
  if (nextScope !== scope.value) {
    const res = switchScopeState(nextScope);
    if (!res.accepted) return;
  }
  section.value = key;
  saveLastScene(identity.value, scope.value, {
    ...(loadLastScene(identity.value, scope.value) ?? {}),
    section: key
  });
  applySectionQuery(key, nextScope, 'replace');
}

/** 业务走向板 Q3-1：租户分节里的「去企业后台管理」 */
function goTenantLink(path: string) {
  void router.push(path);
}

// ===== 记忆分节（Q4-1：开关/条数 + 壳内嵌入记忆管理） =====
const canManageMemory = computed(() => perms.value.includes('*:*:*') || perms.value.includes('smartdock:assistant:memory:manage'));
/** P1 / D18：租户级配置权限（才看得到「回合结束后自动记」一行；没有权限整行不渲染） */
const canManageConfig = computed(() => perms.value.includes('*:*:*') || perms.value.includes('smartdock:assistant:config'));
const memPrefOn = ref(true);
const memPrefSaving = ref(false);
const memAutoOn = ref(true);
const memAutoSaving = ref(false);
const memTenantEnabled = ref(true);
const memLoading = ref(false);
const memError = ref('');
const memCount = ref(0);
const memMax = ref(50);
const memCatalogCount = ref(0);
const memCatalogChars = ref(0);
const memAutoCalls = ref<number | null>(null);
const memAutoLimit = ref<number | null>(null);
const memAutoQuota = computed(() => autoQuotaText(memAutoCalls.value, memAutoLimit.value));
let memReq = 0;
/** P2-08：壳内嵌入的记忆页里同一个开关保存成功时会广播，这里跟着变，两处显示一致 */
const offMemPrefSync = subscribeMemoryPref((enabled) => {
  memPrefOn.value = memTenantEnabled.value && enabled;
});
/** 2026-12-21：内嵌记忆页里改完 / 删完 / 撤销完 / 整理完会广播变更，这里把上方「长期记忆」概览条重新拉一次 */
const offMemChangedSync = subscribeMemoryChanged(() => {
  if (section.value === 'memory') void loadMemoryPanel();
});

async function loadMemoryPanel() {
  const my = ++memReq;
  const capturedScope = scope.value;
  const epoch = currentScopeEpoch();
  let cancelled = false;
  const unregister = registerInflight(capturedScope, {
    cancel: () => {
      cancelled = true;
    }
  });
  const stale = () => cancelled || my !== memReq || !isScopeEpochCurrent(epoch);
  memLoading.value = true;
  memError.value = '';
  try {
    const [overviewRes, prefRes, configRes] = await Promise.allSettled([
      getAssistantMemoryOverview(),
      getAssistantMemoryPref(),
      canManageConfig.value ? getAssistantConfig() : Promise.resolve(null)
    ]);
    if (stale()) return;
    if (overviewRes.status === 'fulfilled') {
      const overview = (
        overviewRes.value as unknown as {
          data?: {
            activeCount?: number;
            maxCount?: number;
            catalogCount?: number;
            catalogChars?: number;
            tenantEnabled?: boolean;
            autoCallsToday?: number | null;
            autoCallLimit?: number | null;
          };
        }
      )?.data;
      memCount.value = overview?.activeCount ?? 0;
      memMax.value = overview?.maxCount ?? 50;
      memCatalogCount.value = overview?.catalogCount ?? 0;
      memCatalogChars.value = overview?.catalogChars ?? 0;
      memTenantEnabled.value = overview?.tenantEnabled !== false;
      memAutoCalls.value = typeof overview?.autoCallsToday === 'number' ? overview.autoCallsToday : null;
      memAutoLimit.value = typeof overview?.autoCallLimit === 'number' ? overview.autoCallLimit : null;
    } else {
      throw overviewRes.reason;
    }
    if (prefRes.status === 'fulfilled') {
      const pref = (prefRes.value as unknown as { data?: { enabled?: boolean } })?.data;
      memPrefOn.value = memTenantEnabled.value && pref?.enabled !== false;
    } else {
      memPrefOn.value = memTenantEnabled.value;
    }
    if (configRes.status === 'fulfilled') {
      const cfgRaw = configRes.value as unknown as {
        data?: { effective?: { memoryOptions?: Record<string, string> | null } };
        effective?: { memoryOptions?: Record<string, string> | null };
      };
      const effective = cfgRaw?.data?.effective ?? cfgRaw?.effective;
      memAutoOn.value = memoryAutoOptionEnabled(effective?.memoryOptions);
    } else {
      memAutoOn.value = true;
    }
  } catch (e: any) {
    if (!stale()) memError.value = memoryErrorText(e, '记忆信息读取失败，请稍后再试');
  } finally {
    if (!stale()) memLoading.value = false;
    unregister();
  }
}

async function onToggleMemPref(val: boolean | string | number) {
  const want = val === true;
  const my = ++memReq;
  const capturedScope = scope.value;
  const epoch = currentScopeEpoch();
  let cancelled = false;
  const unregister = registerInflight(capturedScope, {
    cancel: () => {
      cancelled = true;
    }
  });
  const stale = () => cancelled || my !== memReq || !isScopeEpochCurrent(epoch);
  memPrefSaving.value = true;
  memError.value = '';
  try {
    const r = (await setAssistantMemoryPref(want) as unknown as { data?: { enabled?: boolean } })?.data;
    if (stale()) return;
    memPrefOn.value = r?.enabled !== false;
    // P2-08：下方记忆页也有同一个开关，保存成功就广播一次，两边显示一致
    broadcastMemoryPref(memPrefOn.value);
  } catch (e: any) {
    if (!stale()) {
      memPrefOn.value = !want;
      memError.value = memoryErrorText(e, '记忆开关保存失败，请稍后再试');
    }
  } finally {
    if (!stale()) memPrefSaving.value = false;
    unregister();
  }
}

/** P1：租户级「回合结束后自动记」只提交 auto 一个键（后端与原有 recall / consolidate 键合并） */
async function onToggleMemAuto(val: boolean | string | number) {
  const on = val === true;
  memAutoSaving.value = true;
  try {
    await updateAssistantConfig({ memoryOptions: JSON.stringify({ auto: on ? '1' : '0' }) });
    ElMessage.success(on ? '已开启：回合结束后会自动记下值得保留的偏好' : '已关闭：回合结束后不再自动记下');
  } catch (e: any) {
    memAutoOn.value = !on;
    ElMessage.error(memoryErrorText(e, '自动记下开关保存失败，请稍后再试'));
  } finally {
    memAutoSaving.value = false;
  }
}

/* ---------- 外观（2026-12-26 五套主题补全 C5）：5 张工作台主题卡 ---------- */
const workbenchTheme = computed(() => settingsStore.workbenchTheme);
function setWorkbenchTheme(theme: WorkbenchTheme) {
  settingsStore.setWorkbenchTheme(theme);
}
/** 默认密码提醒开关：打开恢复提醒，关闭永久不再提醒（只存本机） */
function onToggleDefaultPwdReminder(val: boolean | string | number) {
  if (val === true) userStore.restoreDefaultPwdPrompt();
  else userStore.dismissDefaultPwdPromptForever();
}
const pwdOpen = ref(false);
function openPasswordForm() {
  pwdOpen.value = true;
}
/** Q2.1：数据保留说明在设置壳内 560px 抽屉打开，关闭仍回「账号与安全」 */
const retentionDrawerOpen = ref(false);
const retentionDrawerNarrow = useMediaQuery('(max-width: 760px)');
function openRetentionPage() {
  retentionDrawerOpen.value = true;
}
function closeRetentionDrawer() {
  retentionDrawerOpen.value = false;
}

watch(
  section,
  (v) => {
    if (v === 'memory') void loadMemoryPanel();
    if (v !== 'security') pwdOpen.value = false;
  },
  { immediate: true }
);
watch(scopeEpoch, () => {
  if (section.value === 'memory') void loadMemoryPanel();
});

/** 返回工作台：从工作台来的走浏览器返回（工作台会接回刚才的会话与草稿）；
 *  直接打开/刷新进来的没有上一页，就 push 到 /agent。
 *  600ms 内只认第一次点击：连点两下会触发两次 back，第二下会把工作台一起退掉。 */
let lastBackAt = 0;
function backToWorkbench() {
  const now = Date.now();
  if (now - lastBackAt < 600) return;
  lastBackAt = now;
  const back = (window.history.state as { back?: unknown } | null)?.back;
  if (typeof back === 'string' && (back === '/agent' || back.startsWith('/agent?'))) {
    router.back();
    return;
  }
  router.push('/agent');
}

/* ---------- 搜索设置（ZCode 参考模仿 Q3-1）：只定位不改值；全部入口留在设置壳内 ---------- */
const searchOpen = ref(false);
const searchQuery = ref('');
const searchIdx = ref(0);
const searchInputRef = ref<HTMLInputElement | null>(null);
const VISIBLE_SEARCH_SECTIONS = new Set([
  'general',
  'model',
  'appearance',
  'memory',
  'security',
  'data',
  'runtime',
  'subagents',
  'behavior',
  'skills',
  'tools',
  'mcp',
  'knowledge'
]);
const searchResults = computed(() =>
  filterSettingsSearch(searchQuery.value, SETTINGS_SEARCH_INDEX, {
    canAudit: canAudit.value,
    // 成员也能看到沙箱环境只读摘要，搜索不按 hidden 隐藏 runtime 条目
    runtimeAccess: effectiveRuntimeAccess.value === 'hidden' ? 'readonly' : effectiveRuntimeAccess.value,
    canManageModels: canManageModels.value
  }).filter((r) => VISIBLE_SEARCH_SECTIONS.has(r.section))
);
function searchSectionLabel(sectionKey: string): string {
  if (sectionKey === 'runtime') return '沙箱环境';
  if (sectionKey === 'mcp') return 'MCP';
  return SETTINGS_SECTION_LABEL[sectionKey as keyof typeof SETTINGS_SECTION_LABEL] || '设置';
}
let foundTimer: number | undefined;

watch([searchResults, searchQuery], ([rows, text], [previous, oldText]) => {
  if (!searchOpen.value) return;
  if (text !== oldText) {
    searchIdx.value = 0;
    return;
  }
  const current = previous[searchIdx.value];
  if (!current) return;
  searchIdx.value = rows.findIndex((row) => row.id === current.id);
  if (searchIdx.value < 0 && document.activeElement?.matches('.ss-it')) searchInputRef.value?.focus();
});
watch([scopeEpoch, () => route.fullPath], () => {
  // 身份或分节已变，不能再把焦点交给上一个页面的操作按钮。
  searchReturnFocus = null;
  closeSearch();
});

/** 搜索关闭后焦点归还目标（2026-12-26 活体审查 P2：手机侧栏开搜索→Esc 曾丢到 BODY）。
 * 默认记住打开前的聚焦元素；从手机侧栏进入时显式归还给顶栏「更多 ▾」钮。 */
let searchReturnFocus: HTMLElement | null = null;
function openSearch(returnFocus?: HTMLElement | null) {
  if (!allowed.value) return;
  searchReturnFocus =
    returnFocus === undefined
      ? document.activeElement instanceof HTMLElement
        ? document.activeElement
        : null
      : returnFocus;
  searchOpen.value = true;
  searchQuery.value = '';
  searchIdx.value = 0;
  void nextTick(() => searchInputRef.value?.focus());
}
function closeSearch(restoreFocus = true) {
  if (!searchOpen.value) return;
  searchOpen.value = false;
  const target = searchReturnFocus;
  searchReturnFocus = null;
  if (!restoreFocus) return;
  void nextTick(() => {
    if (searchOpen.value || !mobileNavBtnRef.value || document.activeElement !== document.body) return;
    if (target?.isConnected) target.focus();
    if (document.activeElement === document.body) document.querySelector<HTMLElement>('.set-search')?.focus();
    if (document.activeElement === document.body) mobileNavBtnRef.value?.focus();
  });
}
/** 手机侧栏里的搜索入口：先收起侧栏再开搜索弹层（顶栏只保留进入企业后台图标钮与「更多 ▾」按钮） */
function openSearchFromMobile() {
  const returnTo = mobileNavBtnRef.value;
  closeMobileNav(false);
  openSearch(returnTo);
}
function keepSearchFocus(e: MouseEvent) {
  if (!(e.target instanceof Element && e.target.closest('input, button'))) e.preventDefault();
}
function hoverSearchItem(index: number) {
  if (!document.activeElement?.matches('.ss-it')) searchIdx.value = index;
}
function onSearchKey(e: KeyboardEvent) {
  if (e.isComposing || e.keyCode === 229) return;
  const dialog = e.currentTarget as HTMLElement;
  if (e.key === 'Tab') {
    e.preventDefault();
    const order = Array.from(dialog.querySelectorAll<HTMLElement>('.ss-input, .ss-esc, .ss-it.on'));
    const index = order.findIndex((item) => item === document.activeElement);
    order[nextFocusIndex(index, order.length, e.shiftKey)]?.focus();
    return;
  }
  if (e.key === 'Escape' || isPaletteShortcut(e)) {
    e.preventDefault();
    if (!e.repeat) closeSearch();
    return;
  }
  const onInput = e.target === searchInputRef.value;
  if (!onInput && e.target !== dialog.querySelector('.ss-it.on')) return;
  if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
    e.preventDefault();
    if (!searchResults.value.length) return;
    searchIdx.value = nextFocusIndex(searchIdx.value, searchResults.value.length, e.key === 'ArrowUp');
    void nextTick(() => {
      const current = dialog.querySelector<HTMLElement>('.ss-it.on');
      if (!onInput) current?.focus({ preventScroll: true });
      current?.scrollIntoView({ block: 'nearest' });
    });
  } else if (onInput && e.key === 'Enter') {
    e.preventDefault();
    const hit = searchResults.value[searchIdx.value];
    if (hit) chooseSearch(hit);
  }
}
function highlightRow(id: string) {
  if (foundTimer) window.clearTimeout(foundTimer);
  document.querySelectorAll('.set-found').forEach((el) => el.classList.remove('set-found'));
  const el = document.querySelector<HTMLElement>(`[data-set-row="${id}"]`);
  if (!el) return;
  el.classList.add('set-found');
  // 只定位容器，不能把回车交给行内的开关、改密或清空按钮。
  el.tabIndex = -1;
  el.focus({ preventScroll: true });
  el.scrollIntoView({ block: 'center' });
  foundTimer = window.setTimeout(() => el.classList.remove('set-found'), 2200);
}
function chooseSearch(r: SettingsSearchEntry) {
  closeSearch(false);
  // 搜索索引里的条目现在都指向设置内分节（旧的外跳地址 to 已删），不会再离开设置壳
  if (!isSettingsSection(r.section)) return;
  goSection(r.section);
  void nextTick(() => {
    if (section.value === r.section && !searchOpen.value && document.activeElement === document.body) highlightRow(r.id);
  });
}
function onSearchHotkey(e: KeyboardEvent) {
  if (e.isComposing || e.keyCode === 229) return;
  if (e.key === 'Escape' && mobileNavOpen.value) {
    closeMobileNav();
    return;
  }
  if (!isPaletteShortcut(e)) return;
  e.preventDefault();
  if (e.repeat || retentionDrawerOpen.value) return;
  const layer = document.activeElement?.closest('[aria-modal="true"], [role="dialog"], [role="menu"]');
  if (layer && layer !== mobileNavPanelRef.value) return;
  if (mobileNavOpen.value) openSearchFromMobile();
  else openSearch();
}

/* ---------- 挂载 ---------- */
onMounted(() => {
  runLegacyMigration();
  if (!deployStore.loaded) void deployStore.fetch();
  if (!moduleStore.loaded) void moduleStore.fetch();
  if (!allowed.value) {
    void router.replace('/403');
  }
  document.addEventListener('keydown', onSearchHotkey);
  if (typeof window.matchMedia === 'function') {
    mobileMq = window.matchMedia('(max-width: 640px)');
    mobileMq.addEventListener?.('change', onMobileBreakpointChange);
  }
  mobileNavRef.value?.addEventListener('scroll', onMobileNavScroll, { passive: true });
  void nextTick(scrollMobileNavToActive);
});
onBeforeUnmount(() => {
  offScopeChange();
  offMemPrefSync();
  offMemChangedSync();
  window.removeEventListener('tenant-changed', syncScopeFromStore);
  document.removeEventListener('keydown', onSearchHotkey);
  mobileNavRef.value?.removeEventListener('scroll', onMobileNavScroll);
  mobileMq?.removeEventListener?.('change', onMobileBreakpointChange);
  mobileMq = null;
  if (foundTimer) window.clearTimeout(foundTimer);
});
</script>


<style lang="scss" scoped>
@use '@/components/Assistant/search-focus';

/* 与工作台同一套令牌：底色 / 面板 / 文字都走 ZCode 令牌（明暗自动跟），1px 边、圆角 8/10、无阴影。
   尺寸照板里已过审的 A3 1:1 模拟：顶栏 48 / 子导航 264 / 列表 360 / 行 50；字号走令牌档位，
   个别 10 / 11px 的小标签是改版前就有的，登记在令牌基线里。 */
.set-ws {
  /* 本地色槽只做语义别名：值全部指向全局 ZCode 令牌，明暗自动跟。
     文字三档：--text-2 次级 / --mut 说明 / --faint 最淡（占位级，纸底与面板底都 ≥ 4.5:1）。
     动作色 --acc 是墨色不是色板主色：工作台动作色 = 文字色（Q13），蓝 / 陶土留给选中态与链接。 */
  --bd: var(--app-border);
  --bd-soft: var(--app-rule);
  --bg: var(--app-ground);
  --panel: var(--app-surface);
  --text: var(--app-text);
  --text-2: var(--app-muted);
  --mut: var(--app-faint);
  --faint: var(--el-text-color-placeholder);
  --fill: var(--app-raised);
  --hover: var(--app-raised);
  --well: var(--app-raised);
  --acc: var(--app-text);
  --acc-txt: var(--app-surface);
  --app-chrome: 0px;
  height: 100vh;
  height: 100dvh;
  display: flex;
  flex-direction: column;
  background: var(--bg);
  color: var(--text);
  font-size: 13px;
  line-height: 1.45;
}

/* Q5-1（2026-12-11）：本页唯一一个 EP 主按钮（记忆节的「去记忆页」）跟随本页墨色主色
   （--acc，令牌随色板与明暗走），不再露 Element 默认蓝；其余控件不动（本批只跟令牌，不改布局）。
   只覆盖 CSS 变量不够：theme-framed.scss 的 `.el-button--primary.is-plain` 直接写
   color / border-color，优先级压过变量继承——这里直接给属性和 hover 态，且选择器多一层
   `.set-ws` 作用域，稳定压住全局规则（批2 审查 P1-1）。 */
.set-ws :deep(.el-button.is-plain.el-button--primary) {
  --el-button-text-color: var(--acc-txt);
  --el-button-bg-color: var(--acc);
  --el-button-border-color: var(--acc);
  --el-button-hover-text-color: var(--acc-txt);
  --el-button-hover-bg-color: var(--acc);
  --el-button-hover-border-color: var(--acc);
  color: var(--acc-txt);
  background: var(--acc);
  border-color: var(--acc);
}
.set-ws :deep(.el-button.is-plain.el-button--primary:hover) {
  color: var(--acc-txt);
  background: var(--acc);
  border-color: var(--acc);
}

/* 顶栏 */
.set-top {
  flex: none;
  height: 48px;
  display: flex;
  align-items: center;
  gap: 0;
  padding: 0 18px;
  background: var(--panel);
  border-bottom: 1px solid var(--bd);
}
.set-back {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 6px 0 0;
  border: 0;
  background: none;
  color: var(--text-2);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
  white-space: nowrap;

  &:hover {
    color: var(--text);
  }
  &:focus-visible {
    outline: 2px solid var(--text);
    outline-offset: 2px;
    border-radius: 4px;
  }
}
.set-sep {
  width: 1px;
  height: 14px;
  margin: 0 12px;
  background: var(--bd);
  flex: none;
}
.set-crumb {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 12px;
  color: var(--mut);

  b {
    font-weight: 500;
    color: var(--text);
  }
  .sl {
    color: var(--faint);
  }
}
.sp {
  flex: 1;
}
.set-scope {
  font-size: 11px;
  color: var(--mut);
  white-space: nowrap;
}

/* 主体：264 子导航 + 内容 */
.set-body {
  flex: 1;
  min-height: 0;
  display: flex;
}
.set-nav {
  width: 264px;
  flex: none;
  padding: 14px 12px 10px;
  display: flex;
  flex-direction: column;
  min-height: 0;
  overflow-y: auto;
}
.set-grp {
  padding: 12px 10px 5px;
  font-size: 11px;
  color: var(--mut);
}
.set-row {
  display: flex;
  align-items: center;
  gap: 9px;
  width: 100%;
  height: 32px;
  padding: 0 9px;
  border: 0;
  border-radius: 8px;
  background: none;
  color: var(--text-2);
  font: inherit;
  font-size: 13px;
  text-align: left;
  white-space: nowrap;
  cursor: pointer;

  &:hover {
    background: var(--hover);
    color: var(--text);
  }
  &:focus-visible {
    outline: 2px solid var(--text);
    outline-offset: 2px;
  }
  &.on {
    background: var(--app-active);
    color: var(--text);
    font-weight: 500;
  }
  .set-ext {
    margin-left: auto;
    color: var(--faint);
    font-size: 12px;
  }
  &.soon {
    color: var(--mut);
    cursor: default;

    &:hover {
      background: none;
      color: var(--mut);
    }
  }
}
.soon-tag {
  margin-left: auto;
  font-size: 11px;
  color: var(--mut);
}
.set-navfoot {
  margin-top: auto;
  padding: 10px 10px 2px;
  font-size: 11px;
  line-height: 1.7;
  color: var(--mut);
}

/* 内容区：白卡内再分 360 列表 + 详情 */
.set-main {
  flex: 1;
  min-width: 0;
  padding: 14px 16px 16px;
  display: flex;
}
.set-sheet {
  flex: 1;
  min-width: 0;
  display: flex;
  background: var(--panel);
  border: 1px solid var(--bd);
  border-radius: 10px;
  overflow: hidden;
}
.set-sheet.general {
  flex-direction: column;
  overflow: hidden;
}
.gen-head {
  padding: 18px 20px 12px;
  border-bottom: 1px solid var(--bd-soft);

  h1 {
    margin: 0;
    /* 旧兜底 20px；工作台最终标题在 Q5-1 覆盖段：桌面 26px / 窄屏 20px */
    font-size: 20px;
    line-height: 28px;
    font-weight: 600;
    letter-spacing: -0.01em;
  }
  p {
    margin: 4px 0 0;
    font-size: 11px;
    line-height: 1.55;
    color: var(--mut);
  }
}
.gen-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 0 20px 20px;
}
.gen-grp {
  margin: 18px 0 2px;
  font-size: 11px;
  line-height: 16px;
  color: var(--mut);
}
/* 2026-11-13 视觉批 Q0①：记忆分节的 .set-line 系列原来只有模板没有样式
   （真机计算值 display:block、零内距零边框），标题和说明被当同一段文字连排。
   形态按 08 节模拟图：标题在内容区顶部（和「常规」一样竖排），行与行之间发丝线，
   不套外框（外框会把「一条设置」画成一张卡，页面上别的分节都不是这个形状）。
   竖排这条同时是 390 档的修：默认 .set-sheet 是横向 flex，窄屏下卡片会被挤成一条竖字。 */
.set-sheet.memory {
  flex-direction: column;
  overflow: hidden;
}
.set-line {
  display: flex;
  align-items: center;
  gap: 16px;
  min-height: 52px;
  padding: 10px 0;

  & + .set-line {
    border-top: 1px solid var(--bd-soft);
  }

  > .el-switch,
  > .el-button {
    flex: none;
  }
}
.set-line-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;

  b {
    font-size: 13px;
    font-weight: 500;
    line-height: 20px;
    color: var(--text);
  }
}
.set-line-sub {
  display: block;
  font-size: 12px;
  line-height: 1.6;
  color: var(--mut);
}
.mem-note {
  margin: 10px 0 0;
  font-size: 12px;
  line-height: 1.6;
  color: var(--mut);
}
.gen-row {
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 12px 0;
  border-bottom: 1px solid var(--bd-soft);

  &:last-of-type {
    border-bottom: 0;
  }
}
.gen-main {
  min-width: 0;

  b {
    display: block;
    font-size: 13px;
    font-weight: 500;
    line-height: 20px;
    color: var(--text);
  }
  small {
    display: block;
    margin-top: 2px;
    font-size: 11px;
    line-height: 1.6;
    color: var(--mut);
  }
}
.gen-main .key-sync {
  color: var(--text);
  button {
    color: inherit;
    background: transparent;
    border: 0;
    padding: 4px 0;
    text-decoration: underline;
    cursor: pointer;
    font: inherit;
  }
}
.gen-ctl {
  flex: none;
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 8px;
}
.gen-state {
  font-size: 11px;
  color: var(--mut);
  white-space: nowrap;
}
/* 回答偏好（2026-12-25 顺手必修 6）：多行输入独占一行，最长 200 字 */
.gen-row-answer {
  flex-direction: column;
  align-items: stretch;
  gap: 8px;
}
.gen-ctl-answer {
  margin-left: 0;
  align-items: stretch;
  width: 100%;

  :deep(.el-textarea) {
    width: 100%;
  }
  :deep(.el-textarea__inner) {
    font-size: var(--dcs-font-base);
    line-height: 20px;
    border-radius: var(--dcs-radius-md);
  }
}
.gen-seg {
  flex: none;
  margin-left: auto;
  display: inline-flex;
  gap: 2px;
  padding: 2px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--well);

  button {
    height: 26px;
    padding: 0 10px;
    border: 0;
    border-radius: 6px;
    background: transparent;
    color: var(--text-2);
    font: inherit;
    font-size: 11px;
    line-height: 26px;
    white-space: nowrap;
    cursor: pointer;

    &:hover {
      color: var(--text);
    }
    &.on {
      background: var(--panel);
      color: var(--text);
      box-shadow: 0 1px 2px color-mix(in srgb, var(--app-text) 8%, transparent);
    }
    &:focus-visible {
      outline: 2px solid var(--text);
      outline-offset: 1px;
    }
  }
}
.gen-foot {
  margin: 18px 0 0;
  padding-top: 12px;
  border-top: 1px solid var(--bd-soft);
  font-size: 11px;
  line-height: 1.6;
  color: var(--mut);
}
@media (max-width: 720px) {
  .gen-row {
    flex-direction: column;
    align-items: stretch;
    gap: 8px;
  }
  .gen-seg,
  .gen-ctl {
    margin-left: 0;
    align-self: flex-start;
  }
}

.set-list {
  width: 360px;
  flex: none;
  display: flex;
  flex-direction: column;
  min-height: 0;
  border-right: 1px solid var(--bd-soft);
}
.set-lhead {
  padding: 18px 18px 0;

  h1 {
    margin: 0;
    /* 旧兜底 20px；工作台最终标题在 Q5-1 覆盖段：桌面 26px / 窄屏 20px */
    font-size: 20px;
    line-height: 28px;
    font-weight: 600;
    letter-spacing: -0.01em;
  }
  p {
    margin: 4px 0 0;
    font-size: 11px;
    line-height: 1.55;
    color: var(--mut);
  }
}
.set-search {
  margin: 12px 16px 2px;
  width: calc(100% - 32px);

  :deep(.el-input__wrapper) {
    height: 32px;
    border-radius: 8px;
    box-shadow: 0 0 0 1px var(--bd) inset;
    background: var(--panel);
  }
  :deep(.el-input__inner) {
    font-size: 12px;
  }
}
.set-lgrouph {
  display: flex;
  align-items: center;
  padding: 10px 16px 4px;
  font-size: 11px;
  color: var(--mut);

  span:last-child {
    margin-left: auto;
    font-variant-numeric: tabular-nums;
  }
}
.set-rows {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 0 8px 4px;
}
.set-row2 {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  min-height: 50px;
  padding: 5px 8px;
  border: 0;
  border-radius: 8px;
  background: none;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;

  &:hover {
    background: var(--hover);
  }
  &:focus-visible {
    outline: 2px solid var(--text);
    outline-offset: -2px;
  }
  &.on {
    background: var(--app-active);
  }
}
.set-ic {
  width: 15px;
  height: 15px;
  flex: none;
  display: grid;
  place-items: center;
  color: var(--mut);

  .set-row2.on & {
    color: var(--text);
  }
}
.set-rmain {
  min-width: 0;
  flex: 1;
  display: block;
}
.set-name {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  font-weight: 500;
  line-height: 18px;
  color: var(--text);
  white-space: nowrap;
}
.set-tag {
  flex: none;
  padding: 0 5px;
  border-radius: 4px;
  background: var(--hover);
  color: var(--app-muted);
  font-size: 11px;
  font-weight: 400;
  line-height: 16px;
  white-space: nowrap;
}
.set-ds {
  display: block;
  margin-top: 1px;
  font-size: 11px;
  line-height: 16px;
  color: var(--mut);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.set-lempty {
  margin: 8px 16px;
  font-size: 11px;
  line-height: 1.6;
  color: var(--mut);
}
.set-lfoot {
  flex: none;
  padding: 9px 16px;
  border-top: 1px solid var(--bd-soft);
  font-size: 11px;
  line-height: 1.5;
  color: var(--mut);
}
.set-lfontlink {
  padding: 0;
  border: 0;
  background: none;
  color: var(--text-2);
  font: inherit;
  font-size: 11px;
  text-decoration: underline;
  cursor: pointer;

  &:hover {
    color: var(--text);
  }
}

/* 详情 */
.set-detail {
  flex: 1;
  min-width: 0;
  padding: 22px 26px 20px;
  overflow-y: auto;
}
.set-mback {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  margin: -4px 0 10px;
  padding: 0;
  border: 0;
  background: none;
  color: var(--text-2);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
}
.set-dh {
  display: flex;
  align-items: center;
  gap: 8px;

  h2 {
    margin: 0;
    font-size: 20px;
    line-height: 26px;
    font-weight: 600;
    letter-spacing: -0.01em;
  }
}
.set-meta {
  margin-top: 4px;
  font-size: 11px;
  color: var(--mut);

  code {
    padding: 1px 4px;
    border-radius: 4px;
    background: var(--hover);
    color: var(--app-muted);
    font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
    font-size: 10px;
  }
}
.set-desc {
  margin: 12px 0 0;
  font-size: 13px;
  line-height: 1.7;
  color: var(--text-2);
}
.set-well {
  margin-top: 16px;
  padding: 2px 12px;
  border: 1px solid var(--bd-soft);
  border-radius: 8px;
  background: var(--well);
}
.set-kv {
  display: grid;
  grid-template-columns: 64px 1fr;
  gap: 10px;
  padding: 8px 0;
  font-size: 12px;
  line-height: 1.5;

  & + .set-kv {
    border-top: 1px solid var(--bd-soft);
  }
  b {
    font-weight: 400;
    color: var(--mut);
  }
  span {
    color: var(--text-2);
  }
  kbd {
    padding: 0 3px;
    border: 1px solid var(--bd);
    border-radius: 3px;
    font-family: inherit;
    font-size: 11px;
  }
}
.set-label {
  display: flex;
  align-items: center;
  margin: 16px 0 6px;
  font-size: 11px;
  color: var(--mut);

  span {
    margin-left: auto;
    font-variant-numeric: tabular-nums;
  }
}
.set-steps {
  margin: 0;
  padding: 0;
  list-style: none;

  li {
    display: flex;
    gap: 9px;
    padding: 3px 0;
    font-size: 12px;
    line-height: 1.6;
    color: var(--text-2);
  }
  .n {
    width: 14px;
    flex: none;
    color: var(--mut);
    font-variant-numeric: tabular-nums;
  }
}
.set-say {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 16px;

  span {
    font-size: 12px;
    color: var(--text-2);
    white-space: nowrap;
  }
}
.set-actions {
  display: flex;
  gap: 8px;
  margin-top: 18px;
}
.set-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 32px;
  padding: 0 14px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--panel);
  color: var(--text);
  font: inherit;
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;

  &:hover {
    border-color: var(--text);
  }
  &:focus-visible {
    outline: 2px solid var(--text);
    outline-offset: 2px;
  }
  &:disabled {
    opacity: 0.6;
    cursor: default;
  }
  &.primary {
    background: var(--acc);
    border-color: var(--acc);
    color: var(--acc-txt);
  }
}
.set-hint {
  margin: 10px 0 0;
  font-size: 11px;
  line-height: 1.65;
  color: var(--mut);
}
.set-empty {
  margin-top: 2px;
  padding: 9px 12px;
  border: 1px dashed var(--bd);
  border-radius: 8px;
  background: var(--well);
  font-size: 11px;
  line-height: 1.6;
  color: var(--mut);
}
.set-dnote {
  margin: 10px 0 0;
  font-size: 12px;
  color: var(--mut);
}

/* 审计分节 */
.set-sheet.audit {
  flex-direction: column;
  padding: 18px 20px 10px;
  overflow: hidden;
}
.audit-hd {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  flex: none;

  h1 {
    margin: 0;
    /* 旧兜底 20px；工作台最终标题在 Q5-1 覆盖段：桌面 26px / 窄屏 20px */
    font-size: 20px;
    line-height: 28px;
    font-weight: 600;
    letter-spacing: -0.01em;
  }
  p {
    margin: 4px 0 0;
    max-width: 720px;
    font-size: 11px;
    line-height: 1.6;
    color: var(--mut);
  }
  .set-btn {
    margin-left: auto;
    flex: none;
  }
}
.audit-filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin: 14px 0 10px;
  flex: none;

  .f-180 {
    width: 180px;
  }
  .f-160 {
    width: 160px;
  }
  .f-140 {
    width: 140px;
  }
  .f-330 {
    width: 330px;
  }
}
.audit-scroll {
  flex: 1;
  min-height: 0;
  overflow: auto;
}
.set-sheet.audit :deep(.el-pagination) {
  margin-top: 8px;
  justify-content: flex-end;
}

/* 工具分节（题2 甲：表格；390 在容器内横滚，和审计表同款） */
.set-sheet.tools {
  flex-direction: column;
  padding: 18px 20px 10px;
  overflow: hidden;

  .audit-hd p {
    max-width: 760px;
  }
}
.tools-table :deep(.el-table__cell) {
  padding: 9px 0;
  vertical-align: top;
}
.tool-nm {
  font-size: 13px;
  line-height: 18px;
  color: var(--text);
}
.tool-ds {
  margin-top: 2px;
  font-size: 11px;
  line-height: 16px;
  color: var(--mut);
}
.tool-mut {
  font-size: 12px;
  color: var(--mut);
}
.risk {
  font-size: 12px;
  color: var(--mut);

  &.r-high {
    color: var(--el-color-danger);
    font-weight: 500;
  }
  &.r-mid {
    color: var(--text-2);
  }
}
/* 窄屏工具行：分类/风险/权限/状态并成一行，跟在描述下面 */
.tool-meta {
  margin-top: 4px;
  font-size: 12px;
  color: var(--text-2);

  .tool-st-inline {
    display: inline-flex;

    &::before {
      content: '·';
      margin-right: 6px;
      color: var(--faint);
    }
  }
}
.tool-st {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--text-2);
  white-space: nowrap;

  .dot {
    width: 6px;
    height: 6px;
    border-radius: 50%;
    background: var(--faint);
    flex: none;

    &.d-ready {
      background: var(--el-color-success);
    }
    &.d-waiting {
      background: var(--el-color-warning);
    }
    &.d-admin {
      background: var(--app-text);
    }
    &.d-off {
      background: var(--app-faint);
    }
  }
}
.tools-foot {
  flex: none;
  margin: 10px 0 0;
  font-size: 11px;
  color: var(--mut);

  .set-lfontlink {
    margin-left: 4px;
  }
}
/* 手机档（992 断点，全仓统一）：子导航变横条；列表/详情单列切换，无横向溢出 */
@media (max-width: 992px) {
  .set-top {
    padding: 0 12px;
  }
  .set-crumb {
    display: none;
  }
  .set-sep {
    display: none;
  }
  .set-body {
    flex-direction: column;
  }
  .set-nav {
    width: auto;
    flex: none;
    flex-direction: row;
    /* Q5-1 手机档（板 STEP 2 验收）：六个分节全可见——390 一行放不下（528px），
       横滑又没有任何提示，MCP 与审计会被静默裁掉；改成换行两排，判据从「能滑到」变「看得见」 */
    flex-wrap: wrap;
    align-items: center;
    gap: 6px;
    padding: 8px 12px;
    overflow: visible;
    border-bottom: 1px solid var(--bd);
  }
    .set-grp,
  .set-navfoot {
    display: none;
  }
  .set-row {
    width: auto;
    flex: none;
    padding: 0 12px;
  }
  .set-row.soon {
    display: none;
  }
  .set-main {
    padding: 8px;
  }
  .set-sheet {
    border-radius: 8px;
  }
  .set-list {
    width: 100%;
    border-right: 0;
  }
  .set-list.is-hidden,
  .set-detail.is-hidden {
    display: none;
  }
  .set-detail {
    padding: 16px 16px 20px;
  }
  .set-sheet.audit {
    padding: 14px 12px 8px;
  }
  .audit-hd {
    flex-wrap: wrap;
  }
  .audit-hd .set-btn {
    margin-left: 0;
  }
  .audit-filters {
    .f-180,
    .f-160,
    .f-140,
    .f-330 {
      width: 100%;
    }
  }
}

/* 批 A Q5（2026-11-14）：开关打开色从业务蓝收中性深墨——工作台动作色 = 文字色（Q13 拍），
   蓝（含业务蓝）留给业务壳主操作；语义绿/红不动。「去记忆页」是主操作，保留品牌色。 */
:deep(.el-switch.is-checked .el-switch__core) {
  background-color: var(--app-text);
  border-color: var(--app-text);
}

/* ZCode 参考模仿 Q3-1：左侧「搜索设置」按钮 + 居中搜索弹层 + 目标行 2 秒高亮 */
.set-search {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  height: 32px;
  margin: 0 0 6px;
  padding: 0 9px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--panel);
  color: var(--mut);
  font: inherit;
  font-size: 12px;
  text-align: left;
  cursor: pointer;

  &:hover {
    border-color: var(--text-2);
    color: var(--text);
  }
  &:focus-visible {
    outline: 2px solid var(--text);
    outline-offset: 2px;
  }
}
.set-search-tx {
  flex: 1;
  min-width: 0;
}
.set-search kbd {
  flex: none;
  padding: 1px 5px;
  border: 1px solid var(--bd);
  border-radius: 4px;
  background: var(--fill);
  color: var(--mut);
  font-family: inherit;
  font-size: 12px;
  line-height: 16px;
}
.set-found {
  position: relative;
  border-radius: 8px;
  background-color: var(--app-accent-soft, var(--app-active));
  box-shadow: 0 0 0 2px var(--app-accent, var(--text));
  transition:
    box-shadow 0.2s,
    background-color 0.2s;
}
.ss-dialog :is(.ss-input, .ss-esc, .ss-it):focus-visible {
  @include search-focus.ring;
}
.ss-mask {
  position: fixed;
  inset: 0;
  z-index: 3000;
  display: flex;
  align-items: flex-start;
  justify-content: center;
  padding: 18vh 12px 12px;
  background: var(--el-mask-color);
}
.ss-dialog {
  width: min(520px, 100%);
  max-height: min(62dvh, 480px);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  border: 1px solid var(--bd);
  border-radius: 12px;
  background: var(--panel);
  box-shadow: var(--app-card-shadow);
  color: var(--text);
}
.ss-bar {
  flex: none;
  display: flex;
  align-items: center;
  gap: 8px;
  height: 46px;
  padding: 0 12px;
  border-bottom: 1px solid var(--bd-soft);
  color: var(--mut);
}
.ss-input {
  flex: 1;
  min-width: 0;
  height: 32px;
  border: 0;
  outline: none;
  background: transparent;
  color: var(--text);
  font: inherit;
  font-size: 14px;
}
.ss-esc {
  flex: none;
  height: 22px;
  padding: 0 6px;
  border: 1px solid var(--bd);
  border-radius: 4px;
  background: var(--fill);
  color: var(--mut);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
}
.ss-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 6px;
}
.ss-it {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
  width: 100%;
  padding: 8px 10px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--text);
  font: inherit;
  text-align: left;
  cursor: pointer;
}
.ss-it.on {
  background: var(--app-active, var(--hover));
}
.ss-it-top {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  font-size: 13px;

  b {
    font-weight: 600;
  }
}
.ss-tag {
  margin-left: auto;
  flex: none;
  color: var(--mut);
  font-size: 12px;
}
.ss-desc {
  color: var(--text-2);
  font-size: 12px;
  line-height: 17px;
}
.ss-empty {
  margin: 20px 10px;
  color: var(--mut);
  font-size: 13px;
  text-align: center;
}
.ss-foot {
  flex: none;
  padding: 7px 12px;
  border-top: 1px solid var(--bd-soft);
  color: var(--mut);
  font-size: 12px;
}
@media (max-width: 640px) {
  .set-search {
    width: auto;
    flex: none;
    padding: 0 10px;
    margin: 0;
  }
  .set-search-tx,
  .set-search kbd {
    display: none;
  }
  .ss-mask {
    padding-top: 10vh;
  }
}

/* ============================================================
   2026-12-15 ZCode 配色拍板 Q5-1 / Q3-1：设置页外框 + 内容面板 + 分组白卡
   ============================================================ */
.set-ws {
  background: var(--app-frame);
  color: var(--text);
}
.set-top {
  height: 48px;
  padding: 0 16px;
  background: transparent;
  border-bottom: 0;
}
.set-crumb {
  gap: 6px;
  font-size: 14px;
  color: var(--mut);
  .sl {
    display: inline-flex;
    color: var(--faint);
  }
  b {
    font-weight: 500;
    color: var(--text);
  }
}
.set-scope {
  font-size: 12px;
  color: var(--mut);
}
.set-body {
  padding: 0;
  gap: 0;
}
.set-nav {
  width: 264px;
  padding: 12px 10px 10px;
  background: transparent;
  border: 0;
}
.set-nav .set-back {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  height: 32px;
  margin: 0 0 6px;
  padding: 0 10px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--color-foreground-subtle, var(--app-muted));
  font-size: 14px;
  text-align: left;
  cursor: pointer;
  &:hover {
    background: var(--color-surface-hover, var(--app-raised));
    color: var(--color-foreground, var(--app-text));
  }
}
.set-search {
  height: 32px;
  margin: 0 0 6px;
  padding: 0 10px;
  border: 1px solid var(--color-border, var(--app-border));
  border-radius: 8px;
  background: transparent;
  color: var(--color-foreground-subtle, var(--app-faint));
  font-size: 12px;
  &:hover {
    background: var(--color-surface-hover, var(--app-raised));
    border-color: var(--color-border-hover, var(--app-border));
    color: var(--color-foreground, var(--app-text));
  }
}
.set-search kbd {
  border-color: var(--color-border, var(--app-border));
  background: var(--color-surface, var(--app-raised));
  color: var(--color-foreground-subtle, var(--app-faint));
}
.set-grp {
  padding: 12px 10px 4px;
  font-size: 12px;
  color: var(--color-foreground-subtlest, var(--app-faint));
}
.set-row {
  height: 32px;
  gap: 8px;
  padding: 0 10px;
  border-radius: 8px;
  color: var(--color-foreground-subtle, var(--app-muted));
  font-size: 14px;
  &:hover {
    background: var(--color-surface-hover, var(--app-raised));
    color: var(--color-foreground, var(--app-text));
  }
  &.on {
    background: var(--color-selected, var(--app-active));
    color: var(--color-foreground, var(--app-text));
    font-weight: 500;
  }
  .set-ext {
    display: inline-flex;
    align-items: center;
    color: var(--color-foreground-subtlest, var(--app-faint));
  }
  .set-row-hint {
    color: var(--color-foreground-subtlest, var(--app-faint));
    font-size: 12px;
    white-space: nowrap;
  }
}
.set-navfoot {
  padding: 10px 10px 2px;
  font-size: 12px;
  color: var(--color-foreground-subtlest, var(--app-faint));
}
.set-main {
  margin: 0 8px 8px 0;
  padding: 0;
  background: var(--color-background, var(--app-ground));
  border: 1px solid var(--color-border, var(--app-border));
  border-radius: 12px;
  overflow: hidden;
}
.set-sheet {
  flex-direction: column;
  background: transparent;
  border: 0;
  border-radius: var(--dcs-radius-xs);
  overflow: hidden;
}
.gen-head {
  padding: 20px 24px 8px;
  border-bottom: 0;
  h1 {
    font-size: 26px;
    line-height: 34px;
    font-weight: 600;
  }
  p {
    margin-top: 4px;
    font-size: 14px;
    line-height: 1.5;
    color: var(--color-foreground-subtle, var(--app-faint));
  }
}
.runtime-head {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}
.runtime-head__main {
  min-width: 0;
}
.gen-scroll {
  padding: 0 24px 24px;
}
/* 2026-12-22 视觉改版：常规类分节（常规/外观/账号安全/模型/租户）内容列收在 1040，长行不跨整块面板 */
.set-sheet.general > .gen-head,
.set-sheet.general > .gen-scroll {
  width: 100%;
  max-width: 1040px;
  box-sizing: border-box;
}
.gen-card {
  margin-top: 12px;
  border: 1px solid var(--color-border, var(--app-border));
  border-radius: 12px;
  background: var(--color-card, var(--app-surface));
  overflow: hidden;
}
.gen-card > .gen-grp {
  margin: 0;
  padding: 10px 16px;
  border-bottom: 1px solid var(--color-border, var(--app-border));
  font-size: 12px;
  line-height: 18px;
  font-weight: 500;
  color: var(--color-foreground-subtle, var(--app-faint));
}
.gen-card > .gen-row {
  margin: 0;
  padding: 14px 16px;
  border-bottom: 1px solid var(--color-border, var(--app-border));
  &:last-child {
    border-bottom: 0;
  }
}
.gen-main b,
.set-line-main b {
  font-size: 14px;
  font-weight: 500;
  line-height: 20px;
  color: var(--color-foreground, var(--app-text));
}
.gen-main small,
.set-line-sub {
  font-size: 14px;
  line-height: 1.5;
  color: var(--color-foreground-subtle, var(--app-faint));
}
.gen-state {
  font-size: 12px;
  color: var(--color-foreground-subtle, var(--app-faint));
}
.gen-seg {
  border-color: var(--color-border, var(--app-border));
  background: var(--color-surface, var(--app-raised));
  button {
    font-size: 12px;
    color: var(--color-foreground-subtle, var(--app-muted));
    &:hover {
      color: var(--color-foreground, var(--app-text));
    }
    &.on {
      background: var(--color-card, var(--app-surface));
      color: var(--color-foreground, var(--app-text));
      box-shadow: 0 1px 2px rgb(0 0 0 / 8%);
    }
  }
}
/* 2026-12-26 五套主题补全 C5：外观 5 张主题卡（桌面一行 5 列；窄屏 3 / 2 列不溢出）。
   预览块的三槽色值由模板 :style 内联绑定（来自 appearancePresets，不在本文件写字面色值）。 */
.ws-theme-grid {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 12px;
  padding: 14px 16px 16px;
}
.ws-theme-grid > button {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  padding: 8px;
  border: 1px solid var(--color-border, var(--app-border));
  border-radius: var(--dcs-radius-md);
  background: var(--color-card, var(--app-surface));
  color: var(--color-foreground, var(--app-text));
  font: inherit;
  font-size: var(--dcs-font-base);
  text-align: left;
  cursor: pointer;
  transition:
    border-color 0.15s ease,
    box-shadow 0.15s ease;
}
.ws-theme-grid > button:hover {
  border-color: var(--color-border-hover, var(--app-muted));
}
.ws-theme-grid > button:focus-visible {
  outline: 2px solid var(--color-foreground, var(--app-text));
  outline-offset: 2px;
}
.ws-theme-grid > button.on {
  border-color: var(--color-primary, var(--app-text));
  box-shadow: 0 0 0 1px var(--color-primary, var(--app-text));
}
.ws-theme-preview {
  display: block;
  height: 56px;
  padding: 6px;
  box-sizing: border-box;
  border: 1px solid var(--color-border, var(--app-border));
  border-radius: var(--dcs-radius-sm);
  overflow: hidden;
}
.ws-theme-preview-shell {
  display: block;
  width: 100%;
  height: 100%;
  padding: 6px;
  box-sizing: border-box;
  border-radius: var(--dcs-radius-sm);
}
.ws-theme-preview-card {
  display: block;
  width: 100%;
  height: 100%;
  box-sizing: border-box;
  border: 1px solid var(--color-border, var(--app-border));
  border-radius: var(--dcs-radius-sm);
}
.ws-theme-name {
  display: block;
  min-width: 0;
  font-size: var(--dcs-font-xs);
  line-height: 1.4;
  color: var(--color-foreground, var(--app-text));
  overflow-wrap: anywhere;
}
.ws-theme-grid > button.on .ws-theme-name {
  font-weight: 600;
}
@media (max-width: 992px) {
  .ws-theme-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
.gen-foot {
  margin: 16px 0 0;
  padding-top: 12px;
  border-top: 0;
  font-size: 12px;
  color: var(--color-foreground-subtlest, var(--app-faint));
}
.set-card {
  border: 0;
  background: transparent;
}
.set-line {
  padding: 14px 16px;
  min-height: 0;
  & + .set-line {
    border-top: 1px solid var(--color-border, var(--app-border));
  }
}
.mem-note {
  margin: 12px 2px 0;
  font-size: 12px;
  color: var(--color-foreground-subtlest, var(--app-faint));
}
/* 模型设置分节：头固定、面板填满余高，由面板内部左右栏各自滚动 */
.model-wrap {
  flex: 1;
  min-height: 0;
  display: flex;
  overflow: hidden;
  > * {
    flex: 1;
    min-width: 0;
  }
}
.set-ws :deep(.el-switch.is-checked .el-switch__core) {
  background-color: var(--color-primary, var(--app-text));
  border-color: var(--color-primary, var(--app-text));
}
@media (max-width: 992px) {
  .set-body {
    padding: 0;
  }
  .set-nav {
    width: auto;
    padding: 8px 12px;
    border-bottom: 1px solid var(--color-border, var(--app-border));
  }
  .set-nav .set-back {
    width: auto;
    margin: 0;
    padding: 0 10px;
  }
  .set-search {
    margin: 0;
  }
  .set-main {
    margin: 0;
    border: 0;
    border-radius: var(--dcs-radius-xs);
  }
  .gen-head {
    padding: 16px 16px 6px;
    h1 {
      font-size: 20px;
      line-height: 28px;
    }
  }
  .gen-scroll {
    padding: 0 12px 16px;
  }
  .gen-card > .gen-row {
    flex-direction: column;
    align-items: stretch;
    gap: 8px;
  }
  .gen-card > .gen-row .gen-seg,
  .gen-card > .gen-row .gen-ctl {
    margin-left: 0;
    align-self: flex-start;
  }
}

/* ===== Q2/Q3/Q4/Q5/Q6/Q17 设置作用域、内嵌分节补充样式（全部走全局令牌与令牌档位） ===== */
.set-enter-backend {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 30px;
  padding: 0 10px;
  border: 1px solid var(--app-border);
  border-radius: 8px;
  background: transparent;
  color: var(--app-muted);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
}
.set-enter-backend:hover {
  background: var(--app-raised);
  color: var(--app-text);
}
.set-enter-backend:focus-visible {
  outline: 2px solid var(--app-text);
  outline-offset: 2px;
}
.set-scope-seg {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  padding: 2px;
  margin-right: 10px;
  border: 1px solid var(--app-border);
  border-radius: 999px;
  background: var(--app-raised);
  max-width: 100%;
  overflow-x: auto;
}
.set-scope-btn {
  height: 26px;
  padding: 0 10px;
  border: 0;
  border-radius: 999px;
  background: transparent;
  color: var(--app-muted);
  font: inherit;
  font-size: 12px;
  white-space: nowrap;
  cursor: pointer;
}
.set-scope-btn:hover {
  color: var(--app-text);
}
.set-scope-btn.on {
  background: var(--app-active);
  color: var(--app-text);
  font-weight: 500;
}
.set-scope-btn:focus-visible {
  outline: 2px solid var(--app-text);
  outline-offset: 2px;
}
.set-clear {
  display: flex;
  align-items: center;
  gap: 6px;
  width: 100%;
  height: 30px;
  margin-top: 6px;
  padding: 0 9px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--app-muted);
  font: inherit;
  font-size: 12px;
  text-align: left;
  cursor: pointer;
}
.set-clear:hover {
  background: var(--app-raised);
  color: var(--app-text);
}
.set-grp-scope {
  float: right;
  color: var(--app-faint);
  font-size: 12px;
}
.set-row-label {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.set-embed {
  flex: 1;
  min-height: 0;
  min-width: 0;
  overflow: auto;
  display: flex;
  flex-direction: column;
  border-top: 1px solid var(--app-rule);
}
.set-sheet.embed-sheet {
  flex-direction: column;
  overflow: hidden;
}
.set-sheet.embed-sheet > * {
  flex: 1;
  min-height: 0;
  min-width: 0;
}
.set-sheet.runtime-sheet {
  flex-direction: column;
  overflow: hidden;
}
.runtime-body {
  flex: 1;
  min-height: 0;
  min-width: 0;
  overflow: auto;
  padding: 16px 20px 20px;
}
.mem-overview {
  flex: none;
  max-height: 42%;
}
.mem-embed {
  overflow: auto;
  padding: 0 20px 20px;
}
.mem-embed :deep(.dcs-as-memory) {
  padding: 0;
  min-height: 0;
  background: transparent;
  /* 全站 .app-container 带 margin-inline: auto；在这里它是纵向弹性容器的子项，横向 auto 外边距会让它不再拉伸——
     加载骨架屏内容窄时整块缩成一条居中，数据到了又撑满，会跳一下。清掉 auto 外边距，始终占满 */
  margin-inline: 0;
}
.mem-err {
  color: var(--el-color-danger);
}
.set-nowrap {
  white-space: nowrap;
}
.pwd-embed {
  margin-top: 12px;
  padding: 12px;
  max-width: 560px;
  border: 1px solid var(--app-rule);
  border-radius: 8px;
  background: var(--app-ground);
}
.scope-tag {
  display: inline-block;
  margin-left: 6px;
  padding: 1px 6px;
  border: 1px solid var(--app-border);
  border-radius: 4px;
  color: var(--app-muted);
  font-size: 12px;
  font-weight: 400;
  vertical-align: middle;
}
@media (max-width: 992px) {
  .set-top {
    flex-wrap: wrap;
    height: auto;
    min-height: 48px;
    gap: 6px 10px;
    padding: 6px 12px;
  }
  .set-scope-seg {
    margin-right: 0;
  }
  .set-nav .set-clear {
    height: 36px;
  }
  .runtime-body,
  .mem-embed {
    padding-left: 12px;
    padding-right: 12px;
  }
}

/* 手机档（992 断点）：记忆分节改整张面板单层滚动。
   42% 上限在 390 下会把上方概览（加了「回合结束后自动记」后更高）裁在折叠边界、切成半截说明文字，
   和下方内嵌记忆页看起来像两张卡叠在一起；窄屏放开上限、把滚动交给整张面板。 */
@media (max-width: 992px) {
  .set-sheet.memory {
    overflow-x: hidden;
    overflow-y: auto;
  }
  .mem-overview {
    max-height: none;
    overflow: visible;
  }
  .mem-embed {
    flex: none;
    overflow: visible;
  }
}

/* 左栏两组（个人 / 智能体）：桌面纵向分组，窄屏并入横向换行条（分组标题由原 .set-grp 隐藏规则收起） */
.set-nav-group {
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.set-nav-group + .set-nav-group {
  margin-top: 4px;
}
@media (max-width: 992px) {
  .set-nav-group {
    display: contents;
  }
}

/* ============================================================
   2026-12-19 设置页手机档 v2（拍板 Q1-1 / Q2-1 / Q3-1 / Q4-1 / Q5-1）：
   只在 <640 生效（对齐 ZCode compact-web），641–992 与 1440 桌面一行不改。
   ============================================================ */
.set-mobile-bar {
  display: none;
}
.set-mnav-mask {
  display: none;
}
@media (max-width: 640px) {
  .set-top {
    height: auto;
    min-height: 0;
    padding: 0;
    flex-direction: column;
    flex-wrap: nowrap;
    align-items: stretch;
    gap: 0;
    background: transparent;
    border-bottom: 0;
  }
  .set-top > .set-crumb,
  .set-top > .sp,
  .set-top > .set-enter-backend {
    display: none;
  }
  .set-mobile-bar {
    display: flex;
    flex-direction: column;
    width: 100%;
    height: auto;
    min-width: 0;
    padding: 0;
  }
  /* 第一行：返回 / 标题「设置」/ 进入企业后台 36px 图标钮 / 「更多 ▾」按钮 */
  .set-mh-row {
    display: flex;
    align-items: center;
    gap: 6px;
    height: 48px;
    min-width: 0;
    padding: 0 10px;
  }
  .set-mh-back {
    flex: none;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: 36px;
    height: 36px;
    padding: 0;
    border: 0;
    border-radius: var(--dcs-radius-md);
    background: transparent;
    color: var(--color-foreground-subtle, var(--app-muted));
    cursor: pointer;
  }
  .set-mh-back:hover {
    background: var(--color-surface-hover, var(--app-raised));
    color: var(--color-foreground, var(--app-text));
  }
  .set-mh-back:focus-visible,
  .set-mh-btn:focus-visible {
    outline: 2px solid var(--color-foreground, var(--app-text));
    outline-offset: 2px;
  }
  .set-mh-title {
    min-width: 0;
    color: var(--color-foreground, var(--app-text));
    font-size: var(--dcs-font-xl);
    font-weight: 600;
    line-height: 20px;
  }
  .set-mh-sp {
    flex: 1;
    min-width: 0;
  }
  .set-mh-btn {
    flex: none;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: 36px;
    height: 36px;
    padding: 0;
    border: 1px solid var(--color-border, var(--app-border));
    border-radius: var(--dcs-radius-md);
    background: var(--color-card, var(--app-surface));
    color: var(--color-foreground-subtle, var(--app-muted));
    cursor: pointer;
  }
  .set-mh-btn:hover {
    background: var(--color-surface-hover, var(--app-raised));
    color: var(--color-foreground, var(--app-text));
  }
  .set-mh-btn[aria-expanded='true'] {
    background: var(--color-surface-hover, var(--app-active));
    color: var(--color-foreground, var(--app-text));
  }
  /* 2026-12-28 Q6-1：「更多 ▾」带文字按钮（同一抽屉入口），宽度随文案不挤压标题 */
  .set-mh-more {
    width: auto;
    min-width: 52px;
    height: 36px;
    padding: 0 10px;
    font: inherit;
    font-size: var(--dcs-font-base);
    line-height: 1;
    white-space: nowrap;
  }
  /* 第二行：文字分节条独立一行、横向滑动（无图标，当前项底部 2px 下划线） */
  .set-mnav-wrap {
    position: relative;
    width: 100%;
    min-width: 0;
  }
  /* 右端渐隐：提示分节条还能继续横滑；滚到最右（at-end）后淡出，不遮最后一项 */
  .set-mnav-wrap::after {
    content: '';
    position: absolute;
    top: 0;
    right: 0;
    bottom: 1px;
    width: 28px;
    pointer-events: none;
    opacity: 1;
    background: linear-gradient(to right, transparent, var(--app-frame, var(--app-ground)) 85%);
    transition: opacity 0.15s ease;
  }
  .set-mnav-wrap.at-end::after {
    opacity: 0;
  }
  .set-mnav-scroll {
    position: relative;
    display: flex;
    align-items: stretch;
    width: 100%;
    min-width: 0;
    height: 44px;
    padding: 0 10px;
    overflow-x: auto;
    overflow-y: hidden;
    border-bottom: 1px solid var(--color-border, var(--app-border));
    scrollbar-width: none;
    -webkit-overflow-scrolling: touch;
  }
  .set-mnav-scroll::-webkit-scrollbar {
    display: none;
  }
  .set-mnav-track {
    display: flex;
    align-items: stretch;
    gap: 18px;
    width: max-content;
    height: 100%;
    padding: 0 4px;
    white-space: nowrap;
  }
  .set-mnav-item {
    position: relative;
    display: inline-flex;
    align-items: center;
    flex: none;
    height: 44px;
    padding: 0 8px;
    border: 0;
    background: transparent;
    color: var(--color-foreground-subtle, var(--app-muted));
    font: inherit;
    font-size: var(--dcs-font-base);
    line-height: 1;
    white-space: nowrap;
    cursor: pointer;
  }
  .set-mnav-item:hover {
    color: var(--color-foreground, var(--app-text));
  }
  .set-mnav-item:focus-visible {
    outline: 2px solid var(--color-foreground, var(--app-text));
    outline-offset: -3px;
  }
  .set-mnav-item.on {
    color: var(--color-foreground, var(--app-text));
    font-weight: 600;
  }
  .set-mnav-item.on::after {
    content: '';
    position: absolute;
    left: 0;
    right: 0;
    bottom: 0;
    height: 2px;
    background: var(--color-foreground, var(--app-text));
  }
  /* 「更多 ▾」展开的全部设置分节侧栏 */
  .set-mnav-mask {
    position: fixed;
    inset: 0;
    z-index: 90;
    display: flex;
    background: var(--el-overlay-color-lighter);
  }
  .set-mnav-panel {
    display: flex;
    flex-direction: column;
    width: min(296px, 84vw);
    height: 100%;
    padding: 10px 10px 20px;
    overflow-y: auto;
    background: var(--color-card, var(--app-surface));
    border-right: 1px solid var(--color-border, var(--app-border));
    box-shadow: var(--shadow-status-panel);
  }
  .set-mnav-phead {
    display: flex;
    align-items: center;
    justify-content: space-between;
    height: 40px;
    padding: 0 4px 0 10px;
  }
  .set-mnav-phead b {
    color: var(--color-foreground, var(--app-text));
    font-size: var(--dcs-font-lg);
    font-weight: 600;
  }
  .set-mnav-close {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: 36px;
    height: 36px;
    padding: 0;
    border: 0;
    border-radius: var(--dcs-radius-md);
    background: transparent;
    color: var(--color-foreground-subtle, var(--app-muted));
    cursor: pointer;
  }
  .set-mnav-close:hover {
    background: var(--color-surface-hover, var(--app-raised));
    color: var(--color-foreground, var(--app-text));
  }
  .set-mnav-close:focus-visible {
    outline: 2px solid var(--color-foreground, var(--app-text));
    outline-offset: 2px;
  }
  .set-mnav-search {
    display: flex;
    align-items: center;
    gap: 8px;
    width: 100%;
    min-height: 44px;
    margin: 2px 0 4px;
    padding: 0 10px;
    border: 0;
    border-radius: var(--dcs-radius-md);
    background: transparent;
    color: var(--color-foreground-subtle, var(--app-muted));
    font: inherit;
    font-size: var(--dcs-font-lg);
    text-align: left;
    cursor: pointer;
  }
  .set-mnav-search:hover {
    background: var(--color-surface-hover, var(--app-raised));
    color: var(--color-foreground, var(--app-text));
  }
  .set-mnav-search:focus-visible {
    outline: 2px solid var(--color-foreground, var(--app-text));
    outline-offset: -2px;
  }
  .set-mnav-pg {
    padding: 12px 10px 4px;
    color: var(--color-foreground-subtlest, var(--app-faint));
    font-size: var(--dcs-font-xs);
  }
  .set-mnav-pitem {
    display: flex;
    align-items: center;
    width: 100%;
    min-height: 44px;
    padding: 0 10px;
    border: 0;
    border-radius: var(--dcs-radius-md);
    background: transparent;
    color: var(--color-foreground-subtle, var(--app-muted));
    font: inherit;
    font-size: var(--dcs-font-lg);
    text-align: left;
    cursor: pointer;
  }
  .set-mnav-pitem:hover {
    background: var(--color-surface-hover, var(--app-raised));
    color: var(--color-foreground, var(--app-text));
  }
  .set-mnav-pitem:focus-visible {
    outline: 2px solid var(--color-foreground, var(--app-text));
    outline-offset: -2px;
  }
  .set-mnav-pitem.on {
    background: var(--color-selected, var(--app-active));
    color: var(--color-foreground, var(--app-text));
    font-weight: 500;
  }
  .set-mnav-pitem-hint {
    margin-left: 8px;
    color: var(--color-foreground-subtlest, var(--app-faint));
    font-size: 12px;
    font-weight: 400;
  }
  .set-nav {
    display: none;
  }
  .set-main {
    margin: 0;
    padding: 0;
    border: 0;
    border-radius: var(--dcs-radius-xs);
    background: var(--color-background, var(--app-ground));
  }
  .set-sheet {
    border-radius: var(--dcs-radius-xs);
  }

  /* 搜索弹层（沿用现有居中弹层）：输入 16px 防 iOS 聚焦放大；结果行 ≥44；手机无键盘提示底栏 */
  .ss-mask {
    padding: 112px 12px 12px;
  }
  .ss-dialog {
    width: 100%;
    max-height: min(70dvh, 520px);
    border-radius: var(--dcs-radius-lg);
  }
  .ss-bar {
    height: 48px;
    padding: 0 10px;
    gap: 8px;
    border-bottom-color: var(--color-border, var(--app-border));
  }
  .ss-input {
    height: 36px;
    font-size: calc(var(--dcs-font-base) + 3px);
    line-height: 22px;
  }
  .ss-esc {
    position: relative;
    height: 32px;
    min-width: 32px;
    border-radius: var(--dcs-radius-md);
  }
  /* 视觉 32px 保持弹层原样，热区四周各外扩 6px 到 44px */
  .ss-esc::after {
    content: '';
    position: absolute;
    inset: -6px;
  }
  .ss-list {
    padding: 6px;
  }
  .ss-it {
    min-height: 44px;
    padding: 9px 10px;
    gap: 2px;
    border-radius: var(--dcs-radius-md);
  }
  .ss-it.on {
    background: var(--color-selected, var(--app-active));
  }
  .ss-it-top {
    font-size: var(--dcs-font-lg);
  }
  .ss-it-top b {
    font-weight: 500;
  }
  .ss-desc {
    font-size: var(--dcs-font-xs);
    line-height: 1.55;
    color: var(--color-foreground-subtle, var(--app-muted));
  }
  .ss-empty {
    font-size: var(--dcs-font-base);
  }
  .ss-foot {
    display: none;
  }
  /* 2026-12-26 五套主题补全 C5：外观 5 张主题卡在 390 手机档两列，不横向溢出 */
  .ws-theme-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 10px;
    padding: 12px;
  }
}

</style>
