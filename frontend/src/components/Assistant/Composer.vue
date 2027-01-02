<template>
  <div ref="rootEl" class="dcs-comp" :class="{ full, blocked: !!blocked }" :data-folder-menu-open="agentWorkspace && folderPickerOpen ? '' : undefined" :aria-hidden="blocked || undefined" :inert="blocked || undefined">
    <!-- Q11-3 状态胶囊：只画有真实数据源的那一颗（会话 TODO）；Git/后台活动当前没有数据源，
         按口径整颗不画，也不画 0。胶囊是信息条，不假装可点。 -->
    <div v-if="!hideCaps && todoCapsule" class="status-caps" aria-live="polite">
      <StatusCapsule :done="todoCapsule.done" :total="todoCapsule.total" :current="todoCapsule.current" />
    </div>
    <!-- 建议芯片（身份化；开聊隐藏、空会话恢复；点选回填聚焦） -->
    <div v-if="showChips" class="chips" :class="{ used: !chipsVisible }">
      <button v-for="c in roleChips" :key="c.label" class="chip" @click="pickChip(c.prompt)">{{ c.label }}</button>
    </div>

    <!-- 我的常用（原型 favBar：⭐ 回答上收藏的问法，点=直接发问，✕=移除；上限 6 显 4） -->
    <div v-if="favs.length" class="favbar">
      <span class="flab"><IconSpan name="star" /> 常用</span>
      <!-- BN-5 原型 quickFav=quick()：点收藏=回填输入框（不直接发） -->
      <span v-for="f in favs.slice(0, 4)" :key="f" class="chip fchip" :title="f" @click="fillDraft(f)">
        {{ f.length > 10 ? f.slice(0, 10) : f
        }}<u title="从常用移除" role="button" tabindex="0" @click.stop="removeFav(f)" @keydown.enter.stop="removeFav(f)"><IconSpan name="x" /></u>
      </span>
    </div>

    <!-- 附件/资料胶囊条（Q13：选完文件立即显示等待会话/上传中%/就绪/失败重试/×移除） -->
    <div v-if="uploadCapsules.length || attachments.length || editAttachments.length" class="attbar" aria-label="待发送资料">
      <span class="flab"><IconSpan name="paperclip" /> 资料</span>
      <span
        v-for="c in uploadCapsules"
        :key="c.id"
        class="chip fchip att-cap"
        :class="['ph-' + c.phase, { failed: c.phase === 'failed' }]"
        :title="c.error || `${pastedTextChipLabel(c.name) || shortName(c.name)} · ${capsuleStatusText(c)}`"
      >
        {{ pastedTextChipLabel(c.name) || shortName(c.name) }}
        <em class="att-st">{{ capsuleStatusText(c) }}</em>
        <button
          v-if="c.phase === 'failed'"
          type="button"
          class="att-retry"
          title="重试上传"
          :aria-label="'重试上传 ' + c.name"
          @click="retryCapsule(c)"
        >
          重试
        </button>
        <button class="att-x" type="button" title="移除资料" :aria-label="'移除资料 ' + c.name" @click="removeCapsule(c)">
          <IconSpan name="x" :size="10" />
        </button>
      </span>
      <span v-for="a in attachments" :key="a.id" class="chip fchip" :title="attTitle(a)"
        >{{ shortName(a.fileName) }}<em class="att-st">{{ attStatus(a) }}</em
        ><button class="att-x" type="button" title="移除附件" :aria-label="'移除附件 ' + a.fileName" @click="removeAttachment(a)">
          <IconSpan name="x" :size="10" /></button
      ></span>
      <span v-for="(a, ai) in editAttachments" :key="'edit-' + a.name + '-' + ai" class="chip fchip" :title="a.name"
        >{{ shortName(a.name) }}<em class="att-st">原消息</em
        ><button class="att-x" type="button" title="移除原消息附件" :aria-label="'移除原消息附件 ' + a.name" @click="removeEditAttachment(ai)">
          <IconSpan name="x" :size="10" /></button
      ></span>
    </div>

    <!-- Q13：草稿态上传提示（会话行由首次上传自动创建，不进会话列表；首条消息发送后转正） -->
    <div v-if="state.draftMode && (uploadCapsules.length || attachments.length)" class="draft-hint">
      草稿会话：不进会话列表，发送首条消息后转正
    </div>
    <!-- 项目工作区：切走时选「保留草稿」存下的内容，回到空白新任务时恢复 / 丢弃 -->
    <div v-if="showKeptDraftHint" class="draft-hint kept-hint">
      <span>有未发送的内容已保留 · </span>
      <button type="button" class="kept-act" @click="restoreKeptDraft">恢复</button>
      <span> / </span>
      <button type="button" class="kept-act" @click="discardKeptDraft">丢弃</button>
    </div>

    <!-- Q5-B：队列面板贴在输入壳上沿（上圆角 + 负底边重叠，视觉上长在输入框上） -->
    <div v-if="(state.queue.length > 0 || state.queuePaused) && !disabled && !state.opening" class="queue-bar" aria-live="polite">
      <div class="qb-hd">
        <!-- BN-18 原型口径：头部带操作图例；「立即」= 不排队，停当前轮马上发（对齐 ZCode） -->
        <span>排队 {{ state.queue.length }} 条 · 答完自动逐条发送</span>
        <span class="qb-tip">✎ 改 · ↑↓ 调序 · 立即 插队 · ✕ 移除</span>
        <button v-if="state.queuePaused" class="qb-go" @click="emit('queue-resume')">继续发送</button>
      </div>
      <div v-if="state.queuePaused" class="qb-p">你中断了本轮回答，队列已暂停</div>
      <div v-for="(q, i) in state.queue" :key="q.pendingId" class="qb-it" :class="{ editing: isQueueEditing(q) }">
        <span class="q-n">{{ QN[i] ?? i + 1 }}</span>
        <!-- AU-33: 截 18 字必带 :title 全文（长问句悬停可读全文） -->
        <span class="q-t" :title="q.text">{{ q.text.length > 18 ? q.text.slice(0, 18) + '…' : q.text }}</span>
        <span v-if="isQueueEditing(q)" class="q-editing">正在下方编辑</span>
        <span v-else class="q-ops">
          <button
            title="上移"
            :aria-label="'上移第 ' + (i + 1) + ' 条'"
            :disabled="queueMoveDisabled(i, -1)"
            @click="emit('queue-move', i, -1)"
          >
            ↑
          </button>
          <button
            title="下移"
            :aria-label="'下移第 ' + (i + 1) + ' 条'"
            :disabled="queueMoveDisabled(i, 1)"
            @click="emit('queue-move', i, 1)"
          >
            ↓
          </button>
          <button
            title="编辑排队消息"
            :disabled="!!state.queueEditing"
            @click="emit('queue-edit', i)"
          >
            ✎
          </button>
          <button
            class="q-now"
            :title="sending ? '立即：停掉当前回答，马上发这条' : '立即发送'"
            @click="emit('queue-go', i)"
          >
            立即
          </button>
          <button title="移除" @click="emit('queue-drop', i)"><IconSpan name="x" /></button>
        </span>
      </div>
    </div>

    <div class="folder-card" :class="{ 'has-folder-bar': showFolderBar }">
      <ComposerFolderBar
        v-if="showFolderBar"
        ref="folderBarRef"
        :picker-open="folderPickerOpen"
        @open-picker="toggleFolderPicker"
        @view-files="emit('view-files')"
      />
      <div
        ref="boxEl"
        class="box"
      :class="{ focus: focused, dragover }"
      @dragover.prevent="dragover = true"
      @dragleave.prevent="dragover = false"
      @drop.prevent="onDrop"
    >
      <!-- Q8 消息编辑（板 20261227 Q8 ★ 方案 1，照 ZCode）：底栏编辑条——正在编辑上一条消息 +
           「同时重置文件」（默认不勾；后端说不能安全回退时禁用并把原因写在下面）+ 取消。
           Esc 不退出编辑，只能点「取消」；提交失败留在编辑态，原因也显示在这里 -->
      <div v-if="edit" class="edit-bar" role="status" aria-live="polite">
        <span class="eb-tx"><IconSpan name="pencil" :size="13" /> 正在编辑上一条消息</span>
        <span class="eb-ops">
          <label class="eb-rew" :class="{ off: rewindOpt.disabled }">
            <input v-model="rewindChecked" type="checkbox" :disabled="rewindOpt.disabled || edit.submitting" />
            同时重置文件
          </label>
          <button type="button" class="eb-cancel" :disabled="edit.submitting" title="取消" @click="emit('edit-cancel')">取消</button>
        </span>
        <span v-if="edit.submitError" class="eb-err" role="alert">{{ edit.submitError }}</span>
        <span v-if="rewindOpt.reason" class="eb-why">{{ rewindOpt.reason }}</span>
      </div>
      <!-- Q10-01：编辑排队消息——原草稿已暂存在编辑态里（不入队），取消 / 提交后恢复 -->
      <div v-if="state.queueEditing" class="edit-bar queue-edit-bar" role="status" aria-live="polite">
        <span class="eb-tx"><IconSpan name="pencil" :size="13" /> 正在编辑排队消息</span>
        <span class="eb-note">原草稿已暂存，取消后恢复</span>
        <span class="eb-ops">
          <button type="button" class="eb-cancel" title="取消编辑" @click="emit('queue-edit-cancel')">取消</button>
          <button
            type="button"
            class="eb-save"
            :disabled="!draft.trim()"
            title="保存并重发"
            @click="emit('queue-edit-submit')"
          >
            保存并重发
          </button>
        </span>
      </div>
      <!-- / 命令、@ 引用任务、$ 技能面板（Q12：全宽锚定输入区容器、默认向上 sideOffset=0，空间不足翻下、限高内滚） -->
      <div
        v-if="cmd.open"
        ref="cmdPopRef"
        class="cmdpop"
        :class="{ below: cmdBelow }"
        role="listbox"
        :aria-label="cmd.mode === 'slash' ? '命令菜单' : cmd.mode === 'skill' ? '技能面板' : '引用任务'"
        :style="cmdPanelStyle"
        @scroll="onCmdScroll"
      >
        <div class="cmd-tip">
          {{
            cmd.mode === 'slash'
              ? '命令 · ↑↓ 选择 · Tab 补全 · Enter 确认 · 支持拼音首字母（如 /sm→说明）'
              : cmd.mode === 'skill'
                ? '技能 · ↑↓ 选择 · Enter 插入本条消息 · Esc 关闭'
                : '引用任务 · ↑↓ 选择，Enter 回填'
          }}
        </div>
        <template v-for="(it, i) in cmd.items" :key="it.label">
          <div v-if="(i === 0 || cmd.items[i - 1].grp !== it.grp) && it.grp" class="cmd-grp">
            {{ it.grp === 'fn' ? '功能命令' : it.grp === 'skill' ? '技能（仅本条消息生效）' : '任务问句' }}
          </div>
          <button
            class="cmd-it"
            :class="{ on: i === cmd.active }"
            type="button"
            role="option"
            :aria-selected="cmd.active === i"
            @mouseenter="cmd.active = i"
            @click="cmdPick(i)"
          >
            <span class="ci"><IconSpan :name="it.icon" /></span>
            <b>{{ it.label.length > 18 ? it.label.slice(0, 18) + '…' : it.label }}</b>
            <span class="cs">{{ it.sub }}</span>
          </button>
        </template>
        <div v-if="cmd.items.length === 0" class="cmd-empty">{{ cmd.mode === 'skill' ? '没有可用技能' : '没有匹配项' }}</div>
      </div>
      <!-- 答案区板 Q5-1（2026-12-17）：文件引用条（从右侧文件/审查点「引用」带入；可逐条移除） -->
      <div v-if="fileQuotes.length" class="file-quotes" aria-label="本条消息引用的文件">
        <span v-for="(q, i) in fileQuotes" :key="q.path" class="fqchip" :title="q.path">
          <img class="fqicon" :src="fileIconUrl(q.path)" alt="" aria-hidden="true" />
          <span class="fqpath">{{ q.path }}</span>
          <em v-if="q.version" class="fqver">第 {{ q.version }} 版</em>
          <button type="button" :aria-label="'移除引用 ' + q.path" title="移除引用" @click.stop="removeFileQuote(i)">
            <IconSpan name="x" :size="10" />
          </button>
        </span>
      </div>
      <!-- Q15：消息级技能 chip（一条消息可带多个，可逐个删；发送后清空，下一条不继承） -->
      <div v-if="mentionChips.length" class="mention-chips" aria-label="本条消息提及的技能">
        <span v-for="sk in mentionChips" :key="sk.id" class="mchip" :title="`技能「${sk.name}」仅本条消息生效`">
          <IconSpan name="sparkles" :size="12" />
          <span>{{ sk.name }}</span>
          <button type="button" :aria-label="'移除技能 ' + sk.name" title="移除技能" @click.stop="removeMentionChip(sk.id)">
            <IconSpan name="x" :size="10" />
          </button>
        </span>
      </div>
      <!-- 工单 C：当前专家头像标签（输入区内容行左上角，占位文字之前）；
           只给智能体工作台宿主（agentWorkspace）——板上只授权了工作台输入框，业务页悬浮助手与旧抽屉不出 -->
      <textarea
        ref="taRef"
        v-model="draft"
        rows="1"
        :placeholder="disabled ? '管理员已暂停你的 AI 助手使用' : (ghostText ?? placeholder)"
        maxlength="16000"
        :aria-label="`向 ${assistantName} 提问`"
        :readonly="disabled"
        :class="{ 'ta-disabled': disabled }"
        @focus="focused = true"
        @blur="focused = false"
        @input="onInput"
        @paste="onPaste"
        @compositionstart="onCompositionStart"
        @compositionend="onCompositionEnd"
        @keydown="onKey"
      />
      <div class="brow" :class="{ 'workspace-tools': agentWorkspace }">
        <!-- Q12：+ 面板（资料/技能/快捷能力/引用，数据驱动分组） -->
        <button ref="addBtnRef" class="btool bicon" type="button" aria-label="添加" aria-haspopup="dialog" :aria-expanded="addOpen" title="添加资料与技能" @click="toggleAddPop()">
          <IconSpan name="plus" :size="15" />
        </button>

        <!-- 题9 案1（2026-10-31）：自主权档位=输入条常驻按钮（紧挨＋），不再藏进「＋」面板。
             档位真生效由后端权限规则执行（全自动放行动作类 / 同类只问一次按工具名记键），
             前端只负责把选择随请求上行；弹层锚在本钮上方（.modewrap 定位） -->
        <span class="modewrap">
          <button
            class="btool bmode"
            :class="{ warn: autoIdx === 3 }"
            aria-haspopup="dialog"
            :aria-expanded="autoPopOpen"
            :aria-label="`自主权：${autoCur.title}（${autoCur.desc}）`"
            :title="`${autoCur.title}：${autoCur.desc}`"
            @click="toggleAutoPop()"
          >
            <IconSpan :name="autoCur.icon" :size="14" />
            <span class="mlab">{{ autoCur.mch }}</span>
            <IconSpan name="chevron-down" :size="11" />
          </button>
          <div
            v-if="autoPopOpen"
            ref="autoPopRef"
            class="autopop"
            :class="{ below: autoBelow }"
            role="dialog"
            aria-label="自主权"
          >
            <button v-for="(a, i) in AUTO_LV" :key="a.key" class="apopt" :class="{ on: i === autoIdx }" @click="pickAuto(i)">
              <span class="apic"><IconSpan :name="a.icon" :size="15" /></span>
              <span class="aptx"
                ><b>{{ a.popT }}</b
                ><span>{{ a.popD }}</span></span
              >
              <span v-if="i === autoIdx" class="apck"><IconSpan name="check" :size="14" /></span>
            </button>
          </div>
        </span>

        <!-- 拍板 20261224-expert-entry-picker-board Q1-1 + Q2-1 + Q3-1 + Q4-1：
             工作台只挂一颗统一透明幽灵钮（ExpertTeamPicker），页签收在弹层内；
             锁定后由 ExpertTeamPicker 自隐藏，会话头接管角色只读展示 -->
        <ExpertTeamPicker v-if="agentWorkspace" :draft-mode="state.draftMode" />

        <!-- Q5-B：聊天框工具栏不放联网搜索按钮（ZCode 无搜索 UI，联网由模型/提示词自动触发） -->

        <!-- Q15（2026-12-15 拍板）：旧会话级蓝色技能胶囊已移除——改为本条消息内 $ 技能的 chip 行 -->

        <span class="spacer" />

        <!-- 会话状态合并环（批B B2 拍板 2026-10-11）：环主体=上下文已用%（正常主色 →
             超 75% 橙 → 超 90% 红）；额度不抢环色，剩<20%/用完只在环角亮哨兵点；
             悬停/点击出同款双段卡（触屏可点）；新会话无 token 记录=空环待测 -->
        <button
          ref="ctxRingEl"
          class="btool ring-btn"
          :class="{ 'ctx-open': ringCardOpen, 'ctx-dismissed': ctxDismissed }"
          :style="agentWorkspace ? ctxBounds : undefined"
          :aria-label="ringAria"
          :aria-expanded="ringCardOpen"
          title="会话状态（悬停或点击看明细）"
          @click="toggleRingCard"
          @mouseenter="previewRingCard"
          @focusin="previewRingCard"
        >
          <span class="ringwrap">
            <svg class="cring" viewBox="0 0 24 24" aria-hidden="true">
              <circle cx="12" cy="12" r="9" class="cr-bg" :style="agentWorkspace && ctxHasUsage ? { opacity: 0.35 } : undefined" />
              <circle cx="12" cy="12" r="9" class="cr-fg" :style="ringFgStyle" />
            </svg>
            <span v-if="quotaBadge" class="qdot" :class="quotaBadge" />
          </span>
          <!-- 批 A Q6（2026-11-14 拍板案1）：状态浮层照 ZCode 重做——上半=上下文构成
               （顶部容量行：真值 x/y·pct；堆叠条：整条=窗口、填充=已用、填充内色块=构成；
               每桶一行=分类色点 + 名称 + 估算占比，0 桶不出现），
               下半=余额（说「剩」、三行统一低饱和绿、重置时间挪进行内）+ 缓存（≥78% 才显）。
               2026-11-15 用户两条反馈：逐段子列表整块不要（ZCode/WorkBuddy 都只有桶行）；
               配色照参照改成彩色分类点 + 同色分段条，不再用灰墨。 -->
          <span
            ref="ctxPopEl"
            class="ctxpop"
            :class="{ up: ctxPopUp }"
            :style="ctxPopShiftX ? { transform: 'translateX(' + ctxPopShiftX + 'px)' } : undefined"
          >
            <template v-if="props.agentWorkspace">
              <span class="ctx-top">
                <b>上下文容量</b>
                <span class="ctx-cap" :title="ctxHeroTitle">
                  <template v-if="ctxShown"
                    >{{ ctxIsEstimate ? '约 ' : '' }}{{ fmtNum(ctxShownTokens) }} / {{ fmtNum(ctxWindowDisplay) }}
                    ({{ ctxPctText }}%)</template
                  >
                  <template v-else>待测</template>
                </span>
              </span>
              <span v-if="ctxShown && ctxWindowUnknown" class="ctx-fb">模型窗口未配置，分母按 20 万算</span>
              <span v-if="ctxHasUsage && ctxStackSegments.length" class="cstack" aria-hidden="true" :title="`整条=上下文窗口 · 填充=已用（${ctxPctText}%）· 填充里的色块=构成（估算）`">
                <i v-for="(s, i) in ctxStackSegments" :key="i" :style="s" />
              </span>
              <template v-if="ctxHasUsage && (ctxBreakdown?.buckets?.length ?? 0) > 0">
                <span
                  v-for="(b, i) in ctxBreakdown!.buckets"
                  :key="b.key"
                  class="ctx-bucket"
                  @click.stop
                >
                  <i class="dot" :style="{ background: bucketColor(i) }" />
                  <span class="bn">{{ b.label }}</span>
                  <span class="bp">约 {{ b.pct }}%</span>
                </span>
              </template>
              <span v-else-if="ctxHasUsage" class="ctxsub">{{ ctxEmptyHint }}</span>
              <!-- 平均缓存命中率（≥78% 才显，低于门槛不占位）——属于上下文区 -->
              <span
                v-if="ctxCachePct !== null"
                class="ctx-cache-row"
                title="缓存命中：模型不用重读前文的重复部分，直接用缓存结果——更快更省。这里显示今日平均（样本不足时退回本会话值），≥78% 才显示，低于门槛不占位。"
              >
                <span class="cl">平均缓存命中率</span>
                <span class="cv">{{ ctxCachePct }}%</span>
              </span>
              <span class="ctxdiv" />
              <!-- 计费关闭：只显示「计费已关闭」说明，不渲染额度行 -->
              <template v-if="billingClosed">
                <span class="ctxsec-hd"><b>计费</b><span class="ctx-tag tag-closed">已关闭</span></span>
                <span class="ctxsub" :title="BILLING_CLOSED_HINT">{{ BILLING_CLOSED_TEXT }}</span>
              </template>
              <template v-else-if="billingMode === 'credits'">
                <span class="ctxsec-hd"><b>今日积分</b><span class="ctx-tag tag-credit">积分订阅</span></span>
                <span
                  v-if="creditLimit != null"
                  class="ctxrow"
                  :title="
                    creditUnlimited
                      ? '今天不限积分（' + (creditSourceLabel || '个人设置') + '）；明早 0 点重置'
                      : creditUsedToday == null
                        ? '今日积分账本暂不可用'
                        : '今天已花 ' +
                          fmtCredit(creditUsedSafe) +
                          ' / ' +
                          fmtCredit(creditLimit) +
                          ' 积分（上限来自' +
                          (creditSourceLabel || '平台兜底') +
                          '）· 明早 0 点重置'
                  "
                >
                  <span class="cl">个人今日</span>
                  <span class="cbar"><i :style="{ width: creditPersonalPct + '%' }" /></span>
                  <span v-if="creditUnlimited" class="cv">不限</span>
                  <span v-else-if="creditUsedToday == null" class="cv">--</span>
                  <span v-else class="cv">剩 {{ fmtCredit(creditPersonalLeft ?? 0) }} / {{ fmtCredit(creditLimit) }} 积分</span>
                </span>
                <span v-if="creditLimit != null && !creditUnlimited && creditUsedToday != null && creditPersonalPct <= 20" class="ctxsub">
                  今日积分明早 0 点恢复
                </span>
                <span v-if="creditSummary && canSeeCompanyPool" class="mbrows">
                  <span
                    class="mbrow"
                    :class="{ warn: creditWindowLeft > 0 && creditWindowLeftPct <= 20, empty: creditWindowLeft <= 0 }"
                    :title="`近 5 小时滑动窗口：剩 ${fmtCredit(creditWindowLeft)} / ${fmtCredit(creditSummary.windowCap)} · 早期消耗随时间移出窗口自动回额（防刷护栏）`"
                  >
                    <span class="mn">5 小时防刷额度</span>
                    <span class="mtrack"><i :style="{ width: creditWindowLeftPct + '%' }" /></span>
                    <span class="mv"><span class="ml">剩</span><span class="mvn">{{ creditWindowLeftPct }}%</span></span>
                  </span>
                  <span
                    class="mbrow"
                    :class="{ warn: creditWeeklyLeft > 0 && creditWeeklyLeftPct <= 20, empty: creditWeeklyLeft <= 0 }"
                    :title="`本周积分池：剩 ${fmtCredit(creditWeeklyLeft)} / ${fmtCredit(creditSummary.weeklyCap)} · 每 7 天整池恢复 · 明细见「平台运营 → 套餐与加油包」`"
                  >
                    <span class="mn">本周积分额度</span>
                    <span class="mtrack"><i :style="{ width: creditWeeklyLeftPct + '%' }" /></span>
                    <span class="mv"><span class="ml">剩</span><span class="mvn">{{ creditWeeklyLeftPct }}%</span></span>
                  </span>
                  <span
                    v-if="creditTankShow"
                    class="mbrow"
                    :title="`加油包余额：剩 ${fmtCredit(creditSummary?.tankBalance)} · 自购买起 12 个月有效，过期未用失效`"
                  >
                    <span class="mn">加油包</span>
                    <span class="mtrack"><i style="width: 100%" /></span>
                    <span class="mv">{{ fmtCredit(creditSummary?.tankBalance ?? 0) }}</span>
                  </span>
                  <span class="mreset">5 小时窗滑动回额 · 周池每 7 天恢复</span>
                </span>
                <span v-else-if="canSeeCompanyPool" class="ctxsub">三本账待测</span>
              </template>
              <template v-else>
                <span class="ctxsec-hd"><b>今日额度</b><span class="ctx-tag tag-wallet">钱包按量</span></span>
                <span class="ctxrow" :title="`每人每天各有一份，互不影响 · 还能聊 ${remain} 个来回 · 明早 0 点恢复`">
                  <span class="cl">今日额度</span>
                  <span class="cbar"><i :style="{ width: remainPct + '%' }" /></span>
                  <span class="cv">剩 {{ remain }} / {{ limit }}</span>
                </span>
              </template>
            </template>
            <template v-else>
              <span class="ctx-top">
                <b>上下文容量</b>
                <span class="ctx-cap" :title="ctxHeroTitle">
                  <template v-if="ctxShown"
                    >{{ ctxIsEstimate ? '约 ' : '' }}{{ fmtNum(ctxShownTokens) }} / {{ fmtNum(ctxWindowDisplay) }}
                    ({{ ctxPctText }}%)</template
                  >
                  <template v-else>待测</template>
                </span>
              </span>
              <!-- 2026-11-15 三审席2 P1：分母兜底不能装成真值——窗口未配置时原先的
                   「（未配置，按 20 万算）」被删，读者会把 20 万当管理员配置。恢复成独立一行，
                   不跟容量行挤（300px 卡片里容量行已经快满）。
                   额度三级管控批 Q15=1：这句收进「展开全部」——它是管理员一次性问题，用户天天看到 -->
              <span v-if="ctxDetailOpen && ctxShown && ctxWindowUnknown" class="ctx-fb">模型窗口未配置，分母按 20 万算</span>
              <span v-if="ctxHasUsage && ctxStackSegments.length" class="cstack" aria-hidden="true" :title="`整条=上下文窗口 · 填充=已用（${ctxPctText}%）· 填充里的色块=构成（估算）`">
                <i v-for="(s, i) in ctxStackSegments" :key="i" :style="s" />
              </span>
              <!-- Q8-B：构成行常显（消息/其他/系统工具/技能/MCP 工具/系统提示词），估算值保留「约」；
                   used=0 时整段隐藏，不铺 0% 假数据 -->
              <template v-if="ctxHasUsage && (ctxBreakdown?.buckets?.length ?? 0) > 0">
                <span
                  v-for="(b, i) in ctxBreakdown!.buckets"
                  :key="b.key"
                  class="ctx-bucket"
                  @click.stop
                >
                  <i class="dot" :style="{ background: bucketColor(i) }" />
                  <span class="bn">{{ b.label }}</span>
                  <span class="bp">约 {{ b.pct }}%</span>
                </span>
              </template>
              <span v-else-if="ctxDetailOpen && ctxHasUsage" class="ctxsub">{{ ctxEmptyHint }}</span>
              <span class="ctxdiv" />
              <!-- 平台转向 §3.4.5（2026-12-14）：计费模块（账户与账单）关着——后端把回合上限下发成
                   1000000（=不限）、也不再下发 creditLimit，照画进度条会显示「0 / 1000000」。
                   两种计费模式下都在这一行改说「计费 已关闭」，不再报一套不生效的额度 -->
              <template v-if="billingClosed">
                <span class="ctxrow" :title="BILLING_CLOSED_HINT">
                  <span class="cl">计费</span>
                  <span class="ctx-tag tag-closed">已关闭</span>
                </span>
                <span v-if="ctxDetailOpen" class="ctxsub">{{ BILLING_CLOSED_TEXT }}</span>
              </template>
              <template v-else-if="billingMode === 'credits'">
                <!-- 额度三级管控批（Q8=3）：我的今日额度——成员也看得到（Q11=1：公司池那两行只给管理员）
                     Q15=1：这条是首屏两行之一（常看），所以永远显示；「消费方式」等收进展开层 -->
                <span
                  v-if="creditLimit != null"
                  class="ctxrow"
                  :title="
                    creditUnlimited
                      ? '今天不限积分（' + (creditSourceLabel || '个人设置') + '）；明早 0 点重置'
                      : '今天已花 ' +
                        fmtCredit(creditUsedToday ?? 0) +
                        ' / ' +
                        fmtCredit(creditLimit) +
                        ' 积分（上限来自' +
                        (creditSourceLabel || '平台兜底') +
                        '）· 明早 0 点重置'
                  "
                >
                  <span class="cl">我的今日</span>
                  <span class="cbar"><i :style="{ width: legacyCreditPersonalPct + '%' }" /></span>
                  <span v-if="creditUnlimited">不限</span>
                  <span v-else>剩 {{ fmtCredit(legacyCreditPersonalLeft ?? 0) }} / {{ fmtCredit(creditLimit) }}</span>
                </span>
                <!-- Q15=1：剩 ≤20% 才说恢复时间——平时不用占一行 -->
                <span v-if="creditLimit != null && !creditUnlimited && legacyCreditPersonalPct >= 80" class="ctxsub">
                  我的今日明早 0 点恢复
                </span>
                <!-- Q15=1：消费方式 / 公司池三行 / 三本账说明全收进「展开全部」 -->
                <template v-if="ctxDetailOpen">
                  <!-- 业务批(1015) Q8：常显消费方式徽标——演示/实测"池子不动"的困惑根因=不知这轮扣哪本账 -->
                  <span class="ctxrow" title="助手对话当前扣哪本账：有生效订阅=先扣周池/加油包，「自动扣余额」开启时缺口继续扣钱包；无订阅=扣钱包">
                    <span class="cl">消费方式</span>
                    <span class="ctx-tag tag-credit">积分订阅</span>
                  </span>
                  <!-- Q6 案1（2026-11-14）：三行微条改「剩」口径——三行统一低饱和绿（告急转赭），
                       重置时间从 hover 挪进行内（.mreset 一行说清两本账怎么回） -->
                  <span v-if="creditSummary && canSeeCompanyPool" class="mbrows">
                    <span
                      class="mbrow"
                      :class="{ warn: creditWindowLeft > 0 && creditWindowLeftPct <= 20, empty: creditWindowLeft <= 0 }"
                      :title="`近 5 小时滑动窗口：剩 ${fmtCredit(creditWindowLeft)} / ${fmtCredit(creditSummary.windowCap)} · 早期消耗随时间移出窗口自动回额（防刷护栏）`"
                    >
                      <span class="mn">5小时窗</span>
                      <span class="mtrack"><i :style="{ width: creditWindowLeftPct + '%' }" /></span>
                      <span class="mv"><span class="ml">剩</span><span class="mvn">{{ creditWindowLeftPct }}%</span></span>
                    </span>
                    <span
                      class="mbrow"
                      :class="{ warn: creditWeeklyLeft > 0 && creditWeeklyLeftPct <= 20, empty: creditWeeklyLeft <= 0 }"
                      :title="`本周积分池：剩 ${fmtCredit(creditWeeklyLeft)} / ${fmtCredit(creditSummary.weeklyCap)} · 每 7 天整池恢复 · 明细见「平台运营 → 套餐与加油包」`"
                    >
                      <span class="mn">周池</span>
                      <span class="mtrack"><i :style="{ width: creditWeeklyLeftPct + '%' }" /></span>
                      <span class="mv"><span class="ml">剩</span><span class="mvn">{{ creditWeeklyLeftPct }}%</span></span>
                    </span>
                    <span
                      v-if="creditTankShow"
                      class="mbrow"
                      :title="`加油包余额：剩 ${fmtCredit(creditSummary?.tankBalance)} · 自购买起 12 个月有效，过期未用失效`"
                    >
                      <span class="mn">加油包</span>
                      <span class="mtrack"><i style="width: 100%" /></span>
                      <span class="mv">{{ fmtCredit(creditSummary?.tankBalance ?? 0) }}</span>
                    </span>
                    <span class="mreset">5 小时窗滑动回额 · 周池每 7 天恢复</span>
                  </span>
                  <!-- dsflash P2-3：summary 未就绪时微条整组不渲染，避免 0 值误报「已用完」。
                       额度三级管控批（Q11=1）：成员看不到公司池，此处不摆「待测」占位（那是在说公司池） -->
                  <span v-else-if="canSeeCompanyPool" class="ctxsub">三本账待测</span>
                </template>
              </template>
              <template v-else>
                <span class="ctxrow" :title="`每人每天各有一份，互不影响 · 还能聊 ${legacyRemain} 个来回 · 明早 0 点恢复`">
                  <span class="cl">今日额度</span>
                  <span class="cbar"><i :style="{ width: usedPct * 100 + '%' }" /></span>
                  <span>{{ used }} / {{ limit }}</span>
                </span>
                <!-- Q15=1：钱包分支的「消费方式」同样收进展开层 -->
                <span v-if="ctxDetailOpen" class="ctxrow" title="助手对话当前扣哪本账：钱包按量=按实际用量扣租户钱包（元）；有生效套餐时先扣套餐积分（周池/加油包），用完是否扣钱包看「自动扣余额」">
                  <span class="cl">消费方式</span>
                  <span class="ctx-tag tag-wallet">钱包按量</span>
                </span>
              </template>
              <!-- Q15=1：分层开关——默认只留常看的两行；这里一次点击看明细，信息量与字数解耦 -->
              <button class="ctx-more" type="button" @click.stop="ctxDetailOpen = !ctxDetailOpen">
                {{ ctxDetailOpen ? '收起明细' : `展开全部 ${ctxDetailCount} 项` }}
                <span class="ctx-more-arrow" :class="{ open: ctxDetailOpen }">▸</span>
              </button>
              <span class="ctxdiv" />
              <!-- Q8-B：平均缓存命中率（≥78% 才显，低于门槛不占位） -->
              <span class="ctxfoot">
                <template v-if="ctxCachePct !== null">
                  <span class="ctx-cache" title="缓存命中：模型不用重读前文的重复部分，直接用缓存结果——更快更省。这里显示今日平均（样本不足时退回本会话值），≥78% 才显示，低于门槛不占位。">平均缓存命中率 {{ ctxCachePct }}%</span>
                </template>
                <!-- 平台转向 §3.4.5：计费关着时没有「消费方式」——卡片里已用「计费 已关闭」一行说明，脚注不再重复 -->
                <template v-if="!billingClosed">
                  <span v-if="ctxCachePct !== null" class="fs">·</span>
                  <span v-if="billingMode === 'credits'">积分订阅</span>
                  <span v-else>钱包按量</span>
                </template>
                <span class="fs">·</span>
                <span title="段内字符数占比（本地口径，非账单真值）——只回答「这轮大概花在哪」，不与账单对账">段内字符数 · 占比为估算</span>
              </span>
            </template>
          </span>
        </button>

        <!-- 批 A Q9（2026-11-14 拍板案1）+ 2026-12-09 Q2-1（ZCode 源码同构）：
             入口 pill 关闭=模型名·档位，打开=居中「选择模型」（源码 ModelConfigSelect:117-138）；
             面板 288px：厂商行＋子菜单（底部管理模型，仅管理员）→「模型」＋搜索（只搜当前厂商）
             → 模型列表（视觉徽标/✓，自适应最高 240px / ZCode max-h-60）→ 思考强度滑杆。
             自选关=模型段退只读组头（不渲染模型行），模型名/告警文案全部沿用原口径 -->
        <span class="combowrap">
        <button
          v-if="comboShow"
          ref="comboTriggerRef"
          type="button"
          class="btool bpill combo-pill mpill"
          :class="{ 'mpill-warn': choiceOn && defaultMissing, 'picker-open': comboPopOpen }"
          :style="comboTriggerStyle"
          :title="comboTitle"
          :aria-expanded="comboPopOpen"
          aria-label="模型选择器"
          @click="toggleComboPop()"
        >
          <i v-if="thinkSupported && !comboPopOpen" class="tprog"><i class="tfill" :style="{ height: ((thinkLevel + 1) / 3) * 100 + '%' }" /></i>
          <span class="tlabel">{{ pickerTriggerLabel(comboPopOpen, comboLabel) }}</span>
          <IconSpan name="chevron-down" :size="13" class="bchev" />
        </button>
        <!-- Q11（2026-12-15 拍板）：弹层移出触发 <button>，成为同级 sibling；触发钮去掉 transform 动画 -->
        <div
          v-if="comboShow && comboPopOpen"
          ref="pickerRef"
          class="autopop tpop mpop zpicker"
          :class="{ below: comboBelow }"
          :style="agentWorkspace ? { maxHeight: `${comboMaxHeight}px` } : undefined"
          role="dialog"
          aria-label="模型选择器"
          @click.stop
          @keydown.esc.stop.prevent="escClosePop"
          @keydown.down.stop.prevent="moveModel(1)"
          @keydown.up.stop.prevent="moveModel(-1)"
        >
          <div class="zpicker-main" :class="{ 'scroll-picker': agentWorkspace && comboMaxHeight < 240 }">
            <template v-if="choiceOn">
              <!-- ① 厂商行：hover/点击打开右栏供应商子栏（源码 ComposerProviderMenu；Q3 已拍 ZCode 同款） -->
              <button
                class="zprov"
                type="button"
                aria-haspopup="menu"
                :aria-expanded="providerMenuOpen"
                @click.stop="toggleProviderMenu()"
                @pointerenter="openProviderMenuOnHover"
                @keydown.right.stop.prevent="openProviderMenuFromKeyboard"
              >
                <ProviderLogo :provider="viewProvider || viewProviderLabel" :size="16" />
                <span class="pname" :title="viewProviderLabel">{{ viewProviderLabel || '厂商' }}</span>
                <span v-if="choiceLoading" class="zspin" aria-label="模型列表加载中" />
                <IconSpan v-else name="chevron-down" :size="13" class="pchev" />
              </button>
              <div class="zsep" />

              <!-- ②「模型」标题 + 搜索框（只搜当前厂商；空态「未找到匹配模型」） -->
              <div class="zsrow">
                <span class="zslabel">模型</span>
                <div class="sbox">
                  <IconSpan name="search" :size="13" class="sicon" />
                  <input
                    ref="pickerSearchRef"
                    v-model="pickerQuery"
                    type="text"
                    placeholder="搜索模型..."
                    aria-label="搜索当前厂商的模型"
                    @keydown.down.stop.prevent="focusFirstModel"
                  />
                  <button v-if="pickerQuery" type="button" class="sclr" aria-label="清除搜索" @click.stop="pickerQuery = ''">
                    <IconSpan name="x" :size="10" />
                  </button>
                </div>
              </div>
            </template>

            <!-- ③ 列表加载失败：红条 + 重试（不把整颗选择器藏掉，保留上次列表） -->
            <div v-if="choiceError" class="zalert" role="alert">
              <span>模型列表没拉到</span>
              <button type="button" @click.stop="retryChoice">重试</button>
            </div>

            <!-- ④ 模型列表（自适应最高 240px（ZCode max-h-60）；搜索只筛当前厂商，行尾不再常驻单价） -->
            <div class="zmlist" role="listbox" aria-label="模型列表" :aria-busy="choiceLoading">
              <!-- 自选关：模型段退一行只读组头（原 mlock 徽标口径，title 走 defaultBadgeTitle 四态文案） -->
              <div v-if="!choiceOn && defaultBadgeOn" class="zro">默认模型 · {{ defaultBadgeLabel }}</div>
              <!-- Q2-1（2026-12-31 拍板）：自选开着但可选清单为空（白名单模型都缺价/停用）→ 说明原因与下一步；
                   自选关（allowUserSwitch !== '1'）不显示本卡，只留上面的只读默认行 -->
              <div v-if="choiceEmpty" class="zemptycard">
                <b class="zetitle">暂时没有可选模型</b>
                <span class="zedesc">管理员设置的开放范围里没有可用模型（可能没配价或已停用）</span>
                <button v-if="canManageModels" type="button" class="zebtn" @click.stop="goModelSettings">去模型设置</button>
                <span v-else class="zecontact">请联系管理员</span>
              </div>
              <template v-if="choiceOn">
                <button
                  v-for="o in pickerModels"
                  :key="String(o.configId)"
                  type="button"
                  class="zmrow"
                  :class="{ on: isModelOn(o) }"
                  role="option"
                  :aria-selected="isModelOn(o)"
                  tabindex="-1"
                  data-model-row
                  @click.stop="pickModel(String(o.configId))"
                >
                  <span class="mn" :title="o.modelName">{{ o.modelName }}</span>
                  <span
                    v-if="rowTagOf(o)"
                    class="mtag"
                    :class="rowTagOf(o) === 'default' ? 'mtag-def' : 'mtag-last'"
                  >{{ modelRowTagLabel(rowTagOf(o)) }}</span>
                  <span v-if="visionOn(o)" class="vb">视觉</span>
                  <span class="mrate" data-model-rate>{{ formatFinalMultiplier(o) }}</span>
                  <span v-if="isModelOn(o)" class="ck2"><IconSpan name="check" :size="14" /></span>
                </button>
              </template>
              <div v-if="choiceOn && choiceLoading && !modelOptions.length" class="zempty">正在加载模型...</div>
              <div v-else-if="choiceOn && !pickerModels.length" class="zempty">
                <span>{{ pickerQuery ? '未找到匹配模型' : '这个供应商还没有可用模型' }}</span>
                <button v-if="pickerQuery" type="button" @click.stop="pickerQuery = ''">清除搜索</button>
              </div>
            </div>

            <div class="zsep" />

            <!-- ⑤ 思考强度（跟 ZCode 当前源码一致：绿色滑杆 + 三档圆点 + 白色圆钮 + 最深档气泡）
                 本仓只有后端真实三档 fast / balanced / deep，不画第四档，不造假档。 -->
            <div v-if="thinkSupported" class="zeff">
              <div class="eh"><span>思考强度</span><b>{{ THINK[thinkLevel].label }}</b></div>
              <div
                class="zslider"
                role="slider"
                tabindex="0"
                aria-label="思考强度"
                :aria-valuemin="1"
                :aria-valuemax="THINK.length"
                :aria-valuenow="thinkLevel + 1"
                :aria-valuetext="THINK[thinkLevel].label"
                @pointerdown="onEffortPointer"
                @pointermove="onEffortHover"
                @pointerup="effortHover = -1"
                @pointercancel="effortHover = -1"
                @pointerleave="effortHover = -1"
                @keydown.left.prevent="setThinkLevel(Math.max(0, thinkLevel - 1))"
                @keydown.right.prevent="setThinkLevel(Math.min(THINK.length - 1, thinkLevel + 1))"
              >
                <div class="track">
                  <div class="fill" :class="'g' + (thinkLevel + 1)" :data-max="thinkLevel === THINK.length - 1">
                    <span v-if="thinkLevel === THINK.length - 1" class="bubbles" aria-hidden="true">
                      <i v-for="b in EFFORT_BUBBLES" :key="b" />
                    </span>
                  </div>
                </div>
                <div class="stops">
                  <span v-for="(t, i) in THINK" :key="t.tier" class="stop" :class="{ on: i <= thinkLevel }" />
                </div>
                <div class="thumb" :style="{ left: `calc(14px + (100% - 28px) * ${thinkLevel / (THINK.length - 1)})` }" />
                <div v-if="effortHover >= 0" class="zhint" :style="{ left: effortHintLeft }">{{ THINK[effortHover].label }}</div>
              </div>
            </div>
          </div>

            <!-- Q4/Q5：选择器底部说明行——从 Q4 卡片进来只讲「切换不自动重发」；平时讲新任务沿用「上次使用」 -->
            <p v-if="pickerHintText" class="zpicker-hint" data-picker-hint>{{ pickerHintText }}</p>

          <!-- 供应商子栏（源码 side=right / collisionPadding=12；空间不够翻左侧；窄屏变成面板内二级页，顶部「‹ 返回」） -->
            <div
              v-if="providerMenuOpen && choiceOn"
              class="zsub"
              :class="providerSide === 'left' ? 'side-left' : 'side-right'"
              role="menu"
              aria-label="供应商列表"
              @keydown.down.stop.prevent="moveProvider(1)"
              @keydown.up.stop.prevent="moveProvider(-1)"
              @keydown.left.stop.prevent="closeProviderMenu(true)"
              @keydown.esc.stop.prevent="closeProviderMenu(true)"
            >
              <button type="button" class="zback" @click.stop="closeProviderMenu(true)">‹ 返回</button>
              <div class="zsep zback-sep" />
              <button
                v-for="g in groupedModelOptions"
                :key="g.provider"
                type="button"
                class="zprovrow"
                :class="{ on: g.provider === viewProvider }"
                tabindex="-1"
                data-provider-row
                @click.stop="selectProviderView(g.provider)"
              >
                <ProviderLogo :provider="g.provider" :size="16" />
                <span class="pn" :title="g.label">{{ g.label }}</span>
                <span class="pcount">{{ g.options.length }}</span>
                <span v-if="g.provider === viewProvider" class="ck2"><IconSpan name="check" :size="13" /></span>
              </button>
              <div class="zsep" />
              <button v-if="canManageModels" type="button" class="zmng" @click.stop="goManageModels">管理模型</button>
            </div>
        </div>
        </span>

        <!-- 单按钮状态机（Q14，对齐 ZCode）：生成中且输入框为空 = 停止；一开始打字就变回「排队 / 发送」。
             原先是「停止 + 发送」并排两个按钮：多一个热区、抢输入框宽度，且停止在块内还有第二个入口 -->
        <button
          class="round-btn"
          :class="stopMode ? 'stop show' : ['send', { dim: !canSend && !sending, busy: sending }]"
          :aria-label="stopMode ? '停止等待' : opening ? '会话加载中，暂不能发送' : sending ? '排队' : '发送'"
          :title="stopMode ? '停止等待：请求停下这一轮；正在跑的脚本可能继续跑完、结果稍后回（点错可点「继续说完」，Esc 同效）' : sendTitle"
          @click="stopMode ? emit('stop') : onSend()"
        >
          <svg v-if="stopMode" viewBox="0 0 24 24" width="13" height="13" fill="currentColor">
            <rect x="6" y="6" width="12" height="12" rx="2" />
          </svg>
          <template v-else>
            <svg
              viewBox="0 0 24 24"
              width="14"
              height="14"
              fill="none"
              stroke="currentColor"
              stroke-width="2.4"
              stroke-linecap="round"
              stroke-linejoin="round"
            >
              <path d="M12 19V5" />
              <path d="m5 12 7-7 7 7" />
            </svg>
            <span v-if="sending" class="qb" aria-hidden="true">＋</span>
          </template>
        </button>
      </div>

      <!-- ➕ 添加面板（Q12：锚到输入区容器全宽、side=top / sideOffset=0；空间不足翻下、视口限高内滚；
           数据驱动分组，空组不渲染；技能目录加载骨架/失败重试/空态；键盘 roving + Esc 回焦） -->
      <div
        v-if="addOpen"
        ref="addpopRef"
        class="addpop"
        :class="{ below: addBelow }"
        :style="addPopStyle"
        role="dialog"
        aria-label="添加资料与技能"
        @keydown.down.stop.prevent="moveAdd(1)"
        @keydown.up.stop.prevent="moveAdd(-1)"
        @keydown.esc.stop.prevent="closeAddPop(true)"
      >
        <div class="ah">添加资料与技能</div>
        <div class="alist">
          <template v-for="g in addGroups" :key="g.key">
            <div class="agrp">{{ g.label }}</div>
            <template v-for="row in g.rows" :key="row.id">
              <div v-if="row.kind === 'skeleton'" class="askel" aria-hidden="true"><span /><span /></div>
              <div v-else-if="row.kind === 'empty'" class="aempty">{{ row.label }}</div>
              <button
                v-else-if="row.kind === 'error'"
                type="button"
                class="arow aerr"
                data-add-row="skill-retry"
                @click="loadSkillCatalog()"
              >
                <IconSpan name="circle-x" /><b>技能目录加载失败</b><span>点此重试</span>
              </button>
              <button
                v-else
                type="button"
                class="arow"
                :class="{ on: row.on, soon: row.disabled }"
                :disabled="row.disabled"
                :title="row.title || row.sub"
                :data-add-row="row.id"
                :tabindex="addRowIndex(row.id) === addActive ? 0 : -1"
                @focus="addActive = addRowIndex(row.id)"
                @click="runAddRow(row)"
              >
                <i v-if="row.tile" class="atile" :class="row.tileCls">{{ row.tile }}</i>
                <IconSpan v-else :name="row.icon || 'plus'" />
                <b>{{ row.label }}</b>
                <span>{{ row.sub }}</span>
                <span v-if="row.tag" class="tagline" :class="{ on: row.tagOn }">{{ row.tag }}</span>
              </button>
            </template>
          </template>
        </div>
        <div class="afoot">
          <span><span class="akey">@</span>引用任务</span>
          <span><span class="akey">$</span>技能</span>
          <span><span class="akey">/</span>命令</span>
          <span class="ahint">↑↓ 选择 · Enter 确认 · Esc 关闭</span>
        </div>
      </div>
      </div>
    </div>
    <!-- 专家团（第三期）：新任务已选团、尚未开跑时的换团提示；开跑后不再显示 -->
    <p v-if="showTeamNewTaskHint" class="hint team-hint">新任务开始后不能中途换团；需要换团时新建一条任务即可。</p>
    <p class="hint">内容由 AI 生成，请注意核对</p>
    <!-- Q6-1（2026-12-31 拍板）：审慎专家的辅助参考灰字行（仅 cautious=true 显示；原顶部横幅改到此行，详情打开非模态提醒卡） -->
    <p v-if="cautiousHint" class="hint cautious-hint" data-cautious-hint>
      <span class="ch-tx">{{ cautiousHint }}</span>
      <button type="button" class="ch-detail" data-cautious-detail @click="emit('cautious-detail')">详情 ›</button>
    </p>
    <!-- 隐藏文件选择（ATTACH：Q13 accept 与白名单同源，去掉 .ppt） -->
    <input ref="fileInputRef" type="file" hidden multiple :accept="ATTACH_ACCEPT" @change="onFileChange" />
    <!-- 写文件总板 v1.2 Q13-1：会话文件夹上传（类型 / 10 MB / 50 MB 预检在 planFolderUpload，后端再核一遍） -->
    <input ref="wsFileInputRef" type="file" hidden multiple :accept="wsAccept" @change="onWsFilesChange" />
    <input ref="wsDirInputRef" type="file" hidden webkitdirectory multiple :accept="wsAccept" @change="onWsDirChange" />
    <!-- 项目工作区：选择项目菜单（Teleport 到 body，定位 / 键盘 / 搜索在子组件里） -->
    <FolderPickerMenu
      v-if="agentWorkspace"
      :visible="folderPickerOpen"
      :anchor="folderPickerAnchor"
      :folders="folderWorkspace.folders"
      :loaded="folderWorkspace.loaded"
      :loading="folderWorkspace.loading"
      :error="folderWorkspace.error"
      :draft-folder-id="folderWorkspace.draftFolderId"
      :query="folderPickerQuery"
      @update:query="folderPickerQuery = $event"
      @pick="onPickerPick"
      @upload="onPickerUpload"
      @close="closeFolderPicker"
      @retry="retryFolderList"
    />
    <!-- Q3-1（2026-12-10）：完全访问开启前必须勾风险（fixed 覆盖层，不受输入条裁剪影响） -->
    <div v-if="fullRiskOpen" class="fullrisk" role="dialog" aria-label="完全访问风险确认">
      <div class="frbox">
        <h4>开启「完全访问」前请确认</h4>
        <p>
          完全访问会让助手不再逐次确认，直接执行写操作、运行脚本、改文件。执行错了可能改坏或删掉重要文件，
          重要资料请先自行备份。
        </p>
        <label class="frchk">
          <input v-model="riskAck" type="checkbox" />
          <span>我了解风险，仍要开启「完全访问」</span>
        </label>
        <div class="fract">
          <button class="frbtn" @click="cancelFull">取消</button>
          <button class="frbtn primary" :disabled="!riskAck || confirmingFull" @click="confirmFull">{{ confirmingFull ? '确认中…' : '开启完全访问' }}</button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 输入区（批E → PROTO PARITY 批B 全家桶，原型 .box.btools 形态）：
 * Q12：➕ 添加资料与技能面板（数据驱动分组）+余量环（status 实值）
 * +自主权档位按钮（题9）+思考三档（forwardedProps 透传）+发送键状态机（dim/橙+角标/title 三态）+占位轮换（身份词典 5s）
 * +/命令与@引用 cmdPop（↑↓EnterEsc）+ArrowUp 召回上一问+IME 守卫+拖文件虚线高亮。
 */
import {
  createDraftConversation,
  getAssistantStatus,
  getAssistantContextBreakdown,
  getAssistantModelChoice,
  getAssistantSkillCatalog,
  type AssistantModelChoice,
  type ContextBreakdown
} from '@/api/smartdock/assistant';
import { getMyCreditSummary, type CreditSummaryVO } from '@/api/smartdock/ai-credit';
import { useMutationObserver } from '@vueuse/core';
import { checkPermi } from '@/utils/permission';
import { skillCatalog, applyRemoteCatalog, removeLegacySkillKeys, resetSkillCatalog } from './skillState';
import {
  addMentionId,
  applySkillMention,
  detectSkillTrigger,
  filterMentionSkills,
  isImeComposing,
  isSkillUsable,
  mentionFwd,
  type MentionSkill,
  type SkillTrigger
} from './skillMention';
import {
  ATTACH_ACCEPT,
  capsuleStatusText,
  claimAttachmentSlot,
  classifyUploadError,
  createCapsules,
  draftConversationSucceeded,
  isUploadsBusy,
  patchCapsule,
  UPLOAD_TIMEOUT_MS,
  xhrUpload,
  validateAttachmentFile,
  type UploadCapsule
} from './attachmentQueue';
import { buildPastedTextMeta, isLongPasteText, pastedTextChipLabel } from './pasteText';
import { PROMPT_HISTORY_MAX, appendPromptHistory, promptHistoryDown, promptHistoryUp, readPromptHistory } from './composerHistory';
import { conversationAddRows, fileAddRows } from './composerAddMenu';
import { cautiousHintText, type CautiousExpertLike } from './cautiousNotice';
import { choosePopupSide, clampOpenWidth, popupMaxHeight } from './popupGeometry';
import { formatFinalMultiplier } from '@/utils/modelRate';
import { matchAiCapability } from '@/api/smartdock/ai';
import { listConversations, mentionTasks, type AssistantConversation } from '@/api/smartdock/assistant';
import { useUserStore } from '@/store/modules/user';
import { useModuleStore } from '@/store/modules/module';
import { roleOf } from './assistantCtx';
import { composerChips, composerHints, slashAskCommands, slashPinyin, quickAbilities, missionModuleVisible } from './composerSuggestions';
import { pushToast } from './toastStore';
import { ensureFullAccessTicket } from './fullAccessTicket';
import { OPENING_BLOCKED_MSG, shouldBlockSendForOpening } from './assistantOpening';
import { canSubmitEdit, loadedConfigFields, workspaceRewindOption } from './editState';
import { assistantName } from './nameState';
import { useFavs, initFavsScope, reloadFavs } from './favStore';
import { ensureAssistantScope, identityFromUser } from './assistantScope';
import {
  buildScopeHeaders,
  currentScopeEpoch,
  getActiveScope,
  isScopeEpochCurrent,
  registerInflight,
  scopedAssistantKey,
  subscribeScopeChange,
  type ScopeIdentity,
  type ScopeKey
} from '@/utils/scopeContext';
import IconSpan from './IconSpan.vue';
import StatusCapsule from './StatusCapsule.vue';
import type { AssistantState } from './useAssistant';
import { unwrap } from './util';
import { readDraft, writeDraft, removeDraft, migrateDraft } from './draftStore';
import { composeSendTextWithQuotes, removeFileQuoteAt, splitLeadingFileQuotes, upsertFileQuote, type FileQuoteRef } from './fileQuote';
import {
  adoptLegacyModelPin,
  defaultOutsideScopeName,
  effortIndexFromPointer,
  filterPickerModels,
  healModelPin,
  modelPickerHint,
  modelRowTag,
  modelRowTagLabel,
  nextModelPin,
  pickerTriggerLabel,
  visionBadgeOn
} from './modelPicker';
import ProviderLogo from '@/components/ProviderLogo.vue';
import { BILLING_CLOSED_HINT, BILLING_CLOSED_TEXT } from '@/components/BillingClosedNotice/billingNotice';
import { CTX_POP_MARGIN, ctxPopShift } from './ctxPopGeometry';
import { getAgentPrefs } from './prefsStore';
import { globalHeaders } from '@/utils/request';
import { threadHeaders } from '@/api/smartdock/assistant/threadHeaders';
import { listAssistantAttachments, registerAssistantAttachment, removeAssistantAttachment, type AssistantAttachmentItem } from '@/api/smartdock/assistant';
import { uploadWorkspaceFile } from '@/api/smartdock/assistant/workspaceFile';
import { ElMessageBox } from 'element-plus';
import ComposerFolderBar from './ComposerFolderBar.vue';
import ExpertTeamPicker from './ExpertTeamPicker.vue';
import { selectedTeam, teamInConversation } from '@/views/smartdock/agent/bridge';
import FolderPickerMenu from './FolderPickerMenu.vue';
import { folderWorkspace, type DraftChangeKind } from './folderWorkspaceStore';
import {
  hasUnsavedDraft,
  mergeKeptDraft,
  setCarry,
  takeCarry,
  setKept,
  takeKept,
  peekKept,
  type DraftGuardSnapshot
} from './draftGuard';
import { filePanel } from './filePanel';
import { fileIconUrl } from './fileIcon';
import {
  SERVED_EXT,
  SESSION_MAX_BYTES,
  asFlatFile,
  flattenName,
  folderUploadSummary,
  formatSize,
  planFolderUpload,
  validateFolderUploadFile
} from './sessionFolderUpload';

const props = defineProps<{
  state: AssistantState;
  sending: boolean;
  active?: boolean;
  full?: boolean;
  /** 宿主（/agent 工作台）已在上方渲染完整状态胶囊行时，隐藏这里旧的单颗待办胶囊，避免重复 */
  hideCaps?: boolean;
  /** 有待确认操作时收起输入框（保持挂载，草稿不丢）——对齐母仓 Q21-A / ZCode 口径 */
  blocked?: boolean;
  /** 草稿作用域：草稿态传 'draft'，真实会话传 threadId；缺省用 state.threadId */
  draftScope?: string;
  /** 宿主显式钉死内容列宽（px）。工作台 Q5-1 纸墨紧凑版：草稿 720 / 有轮次 856；
   *  缺省沿用宿主宽档位（≥1380 → 1080，否则 900），业务会话页行为不变 */
  colMax?: number;
  /** 是否智能体工作台宿主：Q4 上下文浮层新结构/文案/剩余条只给工作台；
   *  旧 /ai/assistant 与旧后台抽屉保持原结构（默认 false） */
  agentWorkspace?: boolean;
  /** Q6-1（2026-12-31 拍板）：当前选中的审慎专家；仅 cautious=true 时输入框下方显示灰字行 */
  cautiousExpert?: CautiousExpertLike | null;
}>();
/* ===== 专家 / 专家团入口（统一 ExpertTeamPicker 接管选择与锁定隐藏，这里只保留新任务换团提示） ===== */
/** 新任务已选团、尚未开跑时的换团提示（开跑后不再显示） */
const showTeamNewTaskHint = computed(
  () => !!props.agentWorkspace && !!selectedTeam.value && !teamInConversation.value && !!props.state.draftMode
);
/** Q6-1：审慎专家灰字行文案（非审慎专家为空串，不渲染） */
const cautiousHint = computed(() => cautiousHintText(props.cautiousExpert));

/** Q11-3 状态胶囊：只有会话 TODO 有真实数据源；没有条目时整颗不画（不画 0 充数） */
const todoCapsule = computed(() => {
  const items = props.state.todoItems ?? [];
  if (!items.length) {
    return null;
  }
  return {
    done: items.filter((i) => i.status === 'completed').length,
    total: items.length,
    current: items.find((i) => i.status === 'in_progress')?.content ?? ''
  };
});
interface SentAttachmentCard {
  name: string;
  size?: number;
}
const emit = defineEmits<{
  send: [text: string, stamp: string, fwd: Record<string, unknown>, attachments?: SentAttachmentCard[]];
  stop: [];
  'queue-edit': [i: number];
  'queue-edit-submit': [];
  'queue-edit-cancel': [];
  'queue-move': [i: number, delta: number];
  'queue-go': [i: number];
  'queue-drop': [i: number];
  'queue-resume': [];
  /** Q3-1（2026-12-10）四项照 ZCode：先问 / 自主 / 计划 / 完全访问 */
  'auto-level': [level: 'ask' | 'self' | 'plan' | 'full'];
  'open-help': [];
  'new-session': [payload?: { folderId?: string | null }];
  /** 项目工作区：打开「上传文件夹」弹框（Composer 只发 null = 新建项目） */
  'folder-upload': [folderId: string | null];
  /** Q10-14：+ 面板「会话」段点击 → 宿主打开对应会话 */
  'open-conversation': [threadId: string];
  /** 顶行「查看文件」：打开右侧文件面板并切到文件页签 */
  'view-files': [];
  /** 自动压缩被检测到（上下文占用大幅回落）——宿主重拉会话消息，
   *  「已压缩」分隔条随历史重建出现 */
  compacted: [];
  /** 草稿变化（含恢复/清空）——宿主据此判断计划停靠区要不要让位给输入框 */
  'draft-change': [text: string];
  /** Q8 消息编辑：编辑态下点发送 = 提交编辑（宿主先让后端回退，成功再发）；参数与 send 同款 */
  'edit-submit': [text: string, stamp: string, fwd: Record<string, unknown>, attachments?: SentAttachmentCard[]];
  /** Q8 消息编辑：编辑条上的「取消」 */
  'edit-cancel': [];
  /** Q6-1：点输入框下方灰字「详情 ›」——宿主打开非模态审慎提醒卡 */
  'cautious-detail': [];
  /** Q4/Q5：把当前模型是否管理员默认 / 默认是否可用实时告知宿主（决定提示卡条件按钮） */
  'model-state': [state: { currentIsDefault: boolean; canUseDefault: boolean }];
}>();

const QN = '①②③④⑤⑥⑦⑧⑨';
/** Q10-01 / Q10-21：编辑态指示与调序边界（冻结项及其相邻项不可调序） */
function isQueueEditing(q: { pendingId: number }): boolean {
  return props.state.queueEditing?.pendingId === q.pendingId;
}
function queueMoveDisabled(i: number, delta: number): boolean {
  const cur = props.state.queue[i];
  const target = props.state.queue[i + delta];
  if (!cur || !target) {
    return true;
  }
  const editingId = props.state.queueEditing?.pendingId;
  return editingId === cur.pendingId || editingId === target.pendingId;
}

/* 作用域集成（Q2/Q3/Q7）：身份/偏好/草稿/技能/收藏按 tenantId:userId:scope 分格 */
const userStore = useUserStore();
const moduleStore = useModuleStore();
const scopeTick = ref(0);
const identity = computed(() => {
  scopeTick.value;
  return identityFromUser(userStore);
});
ensureAssistantScope(identity.value);
const prefs = computed(() => getAgentPrefs(identity.value, getActiveScope()));

/* 会话资料（Q13：附件/会话文件夹统一上传胶囊；未发送附件只在内存，不落 localStorage） */
const ATTACH_MAX_COUNT = 8;
const attachments = ref<AssistantAttachmentItem[]>([]);
const fileInputRef = ref<HTMLInputElement | null>(null);
/** 本次输入区选中的待发送资料胶囊（等待会话/上传中%/就绪/失败重试/×移除） */
const uploadCapsules = ref<UploadCapsule[]>([]);
const uploadBusy = computed(() => isUploadsBusy(uploadCapsules.value));
/** 答案区文件引用条（按会话保存在下方 convSlots 里；切换会话恢复，不再清空） */
const fileQuotes = ref<FileQuoteRef[]>([]);

/** Q8 审阅回修 D-03 / D-04 / D-05：底栏编辑缓冲。
 *  进入编辑时把输入区整套（草稿文本 / 附件 / 胶囊 / 引用 / 提及 / 思考档 / 模型 pin）暂存到 editStash，
 *  原会话槽保持原样（在途上传继续写回原槽）；编辑条里只显示原消息正文（引用拆回引用条）与原消息附件卡片。
 *  退出 / 切会话 / 提交成功后整套放回原处，字永远不丢；提交失败留在编辑态。 */
interface EditInputStash {
  slotKey: string;
  threadId: string;
  draftScope: string;
  identity: ScopeIdentity;
  scope: ScopeKey;
  text: string;
  attachments: AssistantAttachmentItem[];
  uploadCapsules: UploadCapsule[];
  fileQuotes: FileQuoteRef[];
  mentionChips: MentionSkill[];
  thinkLevel: number;
  modelPin: string | null;
}
const editAttachments = ref<SentAttachmentCard[]>([]);
let editStash: EditInputStash | null = null;
let editBufferActive = false;
let editSubmitPending = false;

/** Q10-05：输入区附件 / 上传胶囊 / 文件引用按会话分槽（内存态，未发送不落 localStorage）。
 *  切走先存旧槽、切回恢复旧槽；在途上传按胶囊所属槽位写状态，不串到当前打开的会话。 */
interface ComposerConvSlot {
  threadId: string;
  attachments: AssistantAttachmentItem[];
  uploadCapsules: UploadCapsule[];
  fileQuotes: FileQuoteRef[];
}
const convSlots = new Map<string, ComposerConvSlot>();
const capsuleOwners = new Map<string, string>();
const attSlotSeq = new Map<string, number>();
let currentConvSlotKey = '';

function convSlotKey(): string {
  return `${identity.value.tenantId}:${identity.value.userId}:${getActiveScope()}:${props.state.threadId || 'draft'}`;
}
function slotOf(key: string, threadId?: string): ComposerConvSlot {
  let slot = convSlots.get(key);
  if (!slot) {
    slot = { threadId: threadId ?? props.state.threadId ?? '', attachments: [], uploadCapsules: [], fileQuotes: [] };
    convSlots.set(key, slot);
  }
  return slot;
}
function saveCurrentSlot(): void {
  if (!currentConvSlotKey) {
    return;
  }
  const slot = slotOf(currentConvSlotKey, props.state.threadId);
  slot.attachments = attachments.value.slice();
  slot.uploadCapsules = uploadCapsules.value.slice();
  slot.fileQuotes = fileQuotes.value.slice();
}
function restoreSlot(key: string, threadId: string): void {
  const slot = slotOf(key, threadId);
  currentConvSlotKey = key;
  attachments.value = slot.attachments.slice();
  uploadCapsules.value = slot.uploadCapsules.slice();
  fileQuotes.value = slot.fileQuotes.slice();
}
function setSlotCapsules(key: string, list: UploadCapsule[]): void {
  slotOf(key).uploadCapsules = list.slice();
  if (key === currentConvSlotKey) {
    uploadCapsules.value = list.slice();
  }
}

function attStatus(a: AssistantAttachmentItem): string {
  switch (a.parseStatus) {
    case 'PARSED':
      return '已就绪';
    case 'TRUNCATED':
      return '过长已截';
    case 'FAILED':
      return '解析失败';
    default:
      return '解析中';
  }
}
function attTitle(a: AssistantAttachmentItem): string {
  const lines = a.lineCount ? `（${a.lineCount} 行）` : '';
  return a.parseStatus === 'FAILED' && a.parseError ? `${a.fileName}：${a.parseError}` : `${a.fileName}${lines}`;
}
function shortName(name: string): string {
  return name.length > 14 ? name.slice(0, 13) + '…' : name;
}

/** H9：active=false（抽屉隐身常驻形态）不发请求——双 Composer 并存时
 * 状态/附件接口不双打；抽屉打开（置活）时由 active 监听补拉。
 * ⚠️ Vue3 Boolean 断言坑（批B B2 E2E 实证）：布尔 prop 不传会被强制转成 false
 * 而非 undefined——调用方（会话页等非抽屉宿主）必须显式传 active，否则本守卫
 * 把常驻 composer 全部判死（状态/模型清单/上下文环全不刷新）。 */
function amActive(): boolean {
  return props.active !== false;
}

/** E-9（2026-11-06）：附件拉取代次——晚归的旧会话响应不得写进新会话的附件条 */
async function refreshAttachmentsForSlot(slotKey: string, tid: string) {
  if (!tid) {
    const slot = slotOf(slotKey, tid);
    slot.attachments = [];
    if (slotKey === currentConvSlotKey) {
      if (!editBufferActive) {
        attachments.value = [];
      }
      stopAttachPolling();
    }
    return;
  }
  const mySeq = (attSlotSeq.get(slotKey) ?? 0) + 1;
  attSlotSeq.set(slotKey, mySeq);
  try {
    const res: any = await listAssistantAttachments(tid);
    if (attSlotSeq.get(slotKey) !== mySeq) {
      return;
    }
    const list = unwrap<AssistantAttachmentItem[]>(res);
    const slot = slotOf(slotKey, tid);
    slot.attachments = list;
    if (slotKey === currentConvSlotKey && !editBufferActive) {
      attachments.value = list.slice();
    }
  } catch {
    /* 挂载时失败不打扰（发消息不受影响） */
  }
}
async function refreshAttachments() {
  const tid = props.state.threadId;
  const key = currentConvSlotKey || convSlotKey();
  if (!tid || !amActive()) {
    // 没有会话/不可见时清空当前展示——否则切到新任务后还挂着上一会话的附件 chips
    if (!editBufferActive) {
      attachments.value = [];
    }
    stopAttachPolling();
    slotOf(key, tid).attachments = [];
    return;
  }
  await refreshAttachmentsForSlot(key, tid);
}

/* 批E(AU-21 A)：解析异步化后有 PENDING 终态轮询——2s 一次，全到终态即停；
 * 回放挂载/上传完成都会经 refreshAttachments 触发，无 PENDING 不起表。
 * 批G G4：后端新增 PARSING（已开工）中间态，轮询条件同认（否则开工即停表） */
const ATT_ACTIVE_STATUSES = ['PENDING', 'PARSING'];
function isAttActive(a: AssistantAttachmentItem): boolean {
  return ATT_ACTIVE_STATUSES.includes(a.parseStatus);
}
let attachPollTimer: ReturnType<typeof setInterval> | null = null;
function stopAttachPolling() {
  if (attachPollTimer !== null) {
    clearInterval(attachPollTimer);
    attachPollTimer = null;
  }
}
function ensureAttachPolling() {
  if (attachPollTimer !== null) return;
  attachPollTimer = setInterval(async () => {
    await refreshAttachments();
    if (!attachments.value.some(isAttActive)) {
      stopAttachPolling();
    }
  }, 2000);
}
watch(attachments, (list) => {
  if (list.some(isAttActive)) {
    ensureAttachPolling();
  } else {
    stopAttachPolling();
  }
});

function pickFile() {
  fileInputRef.value?.click();
}

/** 移除附件（AU-05A）：软删腾挂载位，成功后刷新 chip 条 */
async function removeAttachment(a: AssistantAttachmentItem) {
  try {
    await removeAssistantAttachment(a.id, props.state.threadId);
    pushToast(`已移除 ${shortName(a.fileName)}`, 'ok');
    await refreshAttachments();
  } catch (err: any) {
    pushToast(err?.msg || '移除失败，请稍后再试', 'err');
  }
}

/** 项目工作区（契约 §6）：仅工作台草稿选了项目时带 folderId；旧壳 / 空白草稿返回 null */
function draftFolderIdForUpload(): string | null {
  if (!props.agentWorkspace || !folderWorkspace.draftMode) {
    return null;
  }
  return folderWorkspace.draftFolderId;
}

/** Q13：确保上传目标会话已落库。草稿态首次上传先建草稿会话行（避免会话文件夹 404），
 *  并发上传用同一个在途 Promise 合并，成功后 mark state.draftCreated。 */
let draftCreating: Promise<string> | null = null;
let draftCreatingTid = '';
async function ensureUploadThread(): Promise<string> {
  const tid = props.state.threadId;
  if (!tid) {
    throw { status: 409, msg: '草稿会话未创建：缺少会话标识' };
  }
  if (!props.state.draftMode || props.state.draftCreated) {
    return tid;
  }
  if (!draftCreating || draftCreatingTid !== tid) {
    draftCreatingTid = tid;
    draftCreating = (async () => {
      try {
        const draftFolderId = draftFolderIdForUpload();
        const res: any = draftFolderId
          ? await createDraftConversation(tid, draftFolderId)
          : await createDraftConversation(tid);
        if (!draftConversationSucceeded(res, tid)) {
          throw { status: res?.code && Number(res.code) !== 200 ? res.code : 409, msg: res?.msg || '接口未返回会话行' };
        }
        // eslint-disable-next-line vue/no-mutating-props
        if (props.state.threadId === tid && props.state.draftMode) {
          props.state.draftCreated = true;
        }
        return tid;
      } catch (err: any) {
        const st = err?.response?.status ?? err?.status;
        if (st === 401 || st === 403) {
          throw err;
        }
        throw { status: 404, msg: `草稿会话未创建：${err?.msg || err?.message || '接口未就绪'}` };
      } finally {
        draftCreating = null;
        draftCreatingTid = '';
      }
    })();
  }
  return draftCreating;
}

/** 带进度的 OSS 上传（fetch 拿不到上传进度；XHR 只用于本路径，仍走项目全局头） */
async function uploadOssWithProgress(
  file: File,
  onProgress: (pct: number) => void,
  signal?: AbortSignal
): Promise<number | string> {
  const headers = { ...globalHeaders(), ...buildScopeHeaders(getActiveScope(), identity.value.tenantId) } as Record<string, string>;
  const fd = new FormData();
  fd.append('file', file);
  fd.append('bizSource', 'ASSISTANT');
  const { status, responseText } = await xhrUpload({
    url: import.meta.env.VITE_APP_BASE_API + '/resource/oss/upload',
    headers,
    body: fd,
    timeoutMs: UPLOAD_TIMEOUT_MS,
    signal,
    onProgress
  });
  let json: any;
  try {
    json = JSON.parse(responseText || '{}');
  } catch {
    throw { status, msg: '上传返回异常，请重试' };
  }
  if (status >= 200 && status < 300 && json?.code === 200 && json?.data?.ossId != null) {
    return json.data.ossId;
  }
  throw { status, msg: json?.msg || '上传失败，请稍后重试' };
}

/** 带进度的会话文件夹上传（契约同 uploadWorkspaceFile，额外给上传中百分比） */
async function uploadWorkspaceWithProgress(
  threadId: string,
  file: File,
  onProgress: (pct: number) => void,
  signal?: AbortSignal,
  folderId?: string | null
): Promise<{ path?: string; name?: string }> {
  const headers = { ...globalHeaders(), ...threadHeaders(threadId), ...buildScopeHeaders(getActiveScope(), identity.value.tenantId) } as Record<string, string>;
  const fd = new FormData();
  fd.append('threadId', threadId);
  fd.append('file', file);
  if (folderId) {
    fd.append('folderId', String(folderId));
  }
  const { status, responseText } = await xhrUpload({
    url: import.meta.env.VITE_APP_BASE_API + '/assistant/workspace/file/upload',
    headers,
    body: fd,
    timeoutMs: UPLOAD_TIMEOUT_MS,
    signal,
    onProgress
  });
  let json: any;
  try {
    json = JSON.parse(responseText || '{}');
  } catch {
    throw { status, msg: '上传返回异常，请重试' };
  }
  if (status >= 200 && status < 300 && json?.code === 200) {
    return json.data ?? {};
  }
  throw { status, msg: json?.msg || '上传失败，请稍后重试' };
}

function patchCap(id: string, patch: Partial<UploadCapsule>) {
  const key = capsuleOwners.get(id) ?? (currentConvSlotKey || convSlotKey());
  if (key === currentConvSlotKey) {
    if (editBufferActive) {
      const slot = slotOf(key, props.state.threadId);
      slot.uploadCapsules = patchCapsule(slot.uploadCapsules, id, patch);
      return;
    }
    const next = patchCapsule(uploadCapsules.value, id, patch);
    uploadCapsules.value = next;
    slotOf(key).uploadCapsules = next.slice();
  } else {
    const slot = slotOf(key);
    slot.uploadCapsules = patchCapsule(slot.uploadCapsules, id, patch);
  }
}

/** 每个胶囊在途上传的取消句柄：移除胶囊时 abort，避免后台继续上传/登记 */
const uploadAborts = new Map<string, AbortController>();
function abortCapsuleUpload(id: string) {
  const ctrl = uploadAborts.get(id);
  if (ctrl) {
    ctrl.abort();
    uploadAborts.delete(id);
  }
}
function capsuleAlive(id: string): boolean {
  const key = capsuleOwners.get(id) ?? (currentConvSlotKey || convSlotKey());
  const list =
    key === currentConvSlotKey
      ? editBufferActive
        ? slotOf(key, props.state.threadId).uploadCapsules
        : uploadCapsules.value
      : slotOf(key).uploadCapsules;
  return list.some((x) => x.id === id);
}

/** 胶囊上传前校验：附件走附件白名单（docx/xlsx/pptx/pdf/txt），会话文件夹走 SERVED_EXT（md/csv/json/py/zip…） */
function validateCapsuleFile(c: UploadCapsule) {
  return c.kind === 'attachment'
    ? validateAttachmentFile({ name: c.name, size: c.size })
    : validateFolderUploadFile({ name: c.name, size: c.size });
}

/** 单个胶囊的完整上传链：校验→确保草稿会话→带进度上传→登记/入文件夹→就绪 */
async function runCapsule(c: UploadCapsule) {
  if (!c.file) {
    return;
  }
  // Q10-05：归属会话槽位在入队时锁定——切走后继续传完并写回原会话，不串到当前会话
  const ownerKey = capsuleOwners.get(c.id) ?? (currentConvSlotKey || convSlotKey());
  capsuleOwners.set(c.id, ownerKey);
  const valid = validateCapsuleFile(c);
  if (!valid.ok) {
    const bad = valid as { kind: 'type' | 'oversize'; message: string };
    patchCap(c.id, { phase: 'failed', error: bad.message, errorKind: bad.kind });
    return;
  }
  const draftFolderId = draftFolderIdForUpload();
  if (c.kind === 'attachment') {
    const slot = slotOf(ownerKey, props.state.threadId);
    const sameSlot = ownerKey === currentConvSlotKey;
    const baseList = sameSlot && !editBufferActive ? uploadCapsules.value : slot.uploadCapsules;
    const attCount = sameSlot && !editBufferActive ? attachments.value.length : slot.attachments.length;
    const claimed = claimAttachmentSlot(baseList, c.id, attCount, ATTACH_MAX_COUNT);
    if (sameSlot && !editBufferActive) {
      uploadCapsules.value = claimed.list;
      slot.uploadCapsules = claimed.list.slice();
    } else {
      slot.uploadCapsules = claimed.list.slice();
    }
    if (!claimed.ok) {
      patchCap(c.id, { phase: 'failed', error: `每个会话最多挂 ${ATTACH_MAX_COUNT} 个附件`, errorKind: 'oversize' });
      return;
    }
  }
  patchCap(c.id, { phase: 'waiting-session', error: undefined, errorKind: undefined, progress: 0 });
  const controller = new AbortController();
  uploadAborts.set(c.id, controller);
  try {
    let tid: string;
    try {
      tid = await ensureUploadThread();
    } catch (err) {
      if (!capsuleAlive(c.id)) {
        return;
      }
      const info = classifyUploadError(err);
      patchCap(c.id, { phase: 'failed', error: info.message, errorKind: info.kind });
      return;
    }
    if (!capsuleAlive(c.id)) {
      return; // 已移除
    }
    patchCap(c.id, { phase: 'uploading', progress: 0 });
    try {
      if (c.kind === 'attachment') {
        const ossId = await uploadOssWithProgress(
          c.file,
          (pct) => {
            if (capsuleAlive(c.id)) patchCap(c.id, { progress: pct });
          },
          controller.signal
        );
        if (!capsuleAlive(c.id)) {
          return;
        }
        const reg: any = await registerAssistantAttachment({ ossId, threadId: tid });
        const row = unwrap<AssistantAttachmentItem>(reg);
        if (!capsuleAlive(c.id)) {
          if (row?.id != null) {
            void removeAssistantAttachment(row.id, tid).catch(() => undefined);
          }
          return;
        }
        patchCap(c.id, { phase: 'ready', progress: 100, attachmentId: row?.id });
        await refreshAttachmentsForSlot(ownerKey, tid);
      } else {
        const vo = await uploadWorkspaceWithProgress(
          tid,
          c.file,
          (pct) => {
            if (capsuleAlive(c.id)) patchCap(c.id, { progress: pct });
          },
          controller.signal,
          draftFolderId
        );
        if (!capsuleAlive(c.id)) {
          return;
        }
        patchCap(c.id, { phase: 'ready', progress: 100, workspacePath: vo?.path });
        await filePanel.refreshList();
        if (filePanel.state.open && filePanel.state.mode !== 'list') {
          filePanel.openList();
        }
      }
    } catch (err) {
      if (!capsuleAlive(c.id)) {
        return;
      }
      const info = classifyUploadError(err);
      patchCap(c.id, { phase: 'failed', error: info.message, errorKind: info.kind });
    }
  } finally {
    if (uploadAborts.get(c.id) === controller) {
      uploadAborts.delete(c.id);
    }
  }
}

function enqueueCapsules(entries: Array<{ name: string; size: number; file: File }>, kind: UploadCapsule['kind']): Promise<void>[] {
  const needSession = props.state.draftMode && !props.state.draftCreated;
  const ownerKey = currentConvSlotKey || convSlotKey();
  const slot = slotOf(ownerKey, props.state.threadId);
  const created = createCapsules(entries, kind, { needSession });
  for (const c of created) {
    capsuleOwners.set(c.id, ownerKey);
  }
  if (editBufferActive && ownerKey === currentConvSlotKey) {
    // Q8 编辑缓冲期间：新上传的胶囊落回原会话槽，退出编辑后恢复可见
    slot.uploadCapsules = [...slot.uploadCapsules, ...created];
  } else {
    uploadCapsules.value = [...uploadCapsules.value, ...created];
    slot.uploadCapsules = uploadCapsules.value.slice();
  }
  // 前置类型/大小校验立即标失败（胶囊可见可移除/重试），不静默丢文件
  for (const c of created) {
    const v = validateCapsuleFile(c);
    if (!v.ok) {
      const bad = v as { kind: 'type' | 'oversize'; message: string };
      patchCap(c.id, { phase: 'failed', error: bad.message, errorKind: bad.kind });
    }
  }
  const jobs: Promise<void>[] = [];
  for (const c of created) {
    if (c.phase !== 'failed') {
      jobs.push(runCapsule(c));
    }
  }
  return jobs;
}

function retryCapsule(c: UploadCapsule) {
  const cur = uploadCapsules.value.find((x) => x.id === c.id);
  if (!cur || !cur.file) {
    return;
  }
  patchCap(c.id, { phase: props.state.draftMode && !props.state.draftCreated ? 'waiting-session' : 'uploading', progress: 0, error: undefined, errorKind: undefined });
  void runCapsule({ ...cur, phase: 'uploading' });
}

function removeCapsule(c: UploadCapsule) {
  abortCapsuleUpload(c.id);
  const ownerKey = capsuleOwners.get(c.id) ?? (currentConvSlotKey || convSlotKey());
  capsuleOwners.delete(c.id);
  if (ownerKey === currentConvSlotKey) {
    if (editBufferActive) {
      slotOf(ownerKey).uploadCapsules = slotOf(ownerKey).uploadCapsules.filter((x) => x.id !== c.id);
      return;
    }
    uploadCapsules.value = uploadCapsules.value.filter((x) => x.id !== c.id);
    slotOf(ownerKey).uploadCapsules = uploadCapsules.value.slice();
  } else {
    slotOf(ownerKey).uploadCapsules = slotOf(ownerKey).uploadCapsules.filter((x) => x.id !== c.id);
  }
}

/** 多选文件并发入队（不再串行链；每个胶囊独立进度/重试/移除） */
function onFileChange(e: Event) {
  const input = e.target as HTMLInputElement;
  const files = Array.from(input.files ?? []);
  input.value = '';
  if (!files.length) {
    return;
  }
  enqueueCapsules(
    files.map((f) => ({ name: f.name, size: f.size, file: f })),
    'attachment'
  );
}

/** 写文件总板 v1.2 Q13-1 + Q13：传到会话文件夹（只传副本；选文件夹时拍平成文件名，不建子目录） */
const wsAccept = SERVED_EXT.map((e) => `.${e}`).join(',');
const wsFileInputRef = ref<HTMLInputElement | null>(null);
const wsDirInputRef = ref<HTMLInputElement | null>(null);

function pickWorkspaceFile() {
  wsFileInputRef.value?.click();
}

function pickWorkspaceFolder() {
  if (props.agentWorkspace) {
    // 项目工作区：文件夹上传走项目上传弹框（新建项目 + 第一条任务），不再传当前会话
    emit('folder-upload', null);
    return;
  }
  wsDirInputRef.value?.click();
}

function onWsFilesChange(e: Event) {
  const input = e.target as HTMLInputElement;
  const files = Array.from(input.files ?? []);
  input.value = '';
  if (files.length === 0) {
    return;
  }
  void uploadWorkspaceBatch(files);
}

function onWsDirChange(e: Event) {
  const input = e.target as HTMLInputElement;
  const files = Array.from(input.files ?? []);
  input.value = '';
  if (props.agentWorkspace) {
    // 项目工作区：目录选择不再走「只传当前会话」旧路径，交给工作台的项目上传弹框
    emit('folder-upload', null);
    return;
  }
  if (files.length === 0) {
    return;
  }
  void uploadWorkspaceBatch(files);
}

/** 配额先摆出来：这个会话已放了多少（清单没加载成功时先拉一次；拉不到就按 0 算，后端仍会兜底） */
async function uploadWorkspaceBatch(files: File[]) {
  const tid = props.state.threadId;
  if (!tid) {
    pushToast('先打开或新建一个会话，再传文件到会话文件夹', 'err');
    return;
  }
  const canCount = !props.state.draftMode || props.state.draftCreated;
  if (canCount && !filePanel.state.listLoaded) {
    await filePanel.refreshList();
  }
  const used =
    canCount && filePanel.state.listLoaded
      ? filePanel.state.files.reduce((sum, f) => sum + (f.bytes || 0), 0)
      : 0;
  const remaining = Math.max(0, SESSION_MAX_BYTES - used);
  const entries = files.map((f) => ({
    relPath: (f as File & { webkitRelativePath?: string }).webkitRelativePath || f.name,
    size: f.size,
    file: f
  }));
  const plan = planFolderUpload(entries, remaining);
  if (plan.files.length === 0) {
    pushToast(folderUploadSummary(plan), plan.rejected.length > 0 ? 'err' : 'ok');
    return;
  }
  // Q13：上传前先摆清单（数量/总大小/会跳过几项），失败项胶囊上给原因可重试
  pushToast(
    `将上传 ${plan.accepted.length} 个文件（共 ${formatSize(plan.totalBytes)}）到会话文件夹${plan.rejected.length ? `，跳过 ${plan.rejected.length} 个` : ''}`,
    'info'
  );
  const beforeIds = new Set(uploadCapsules.value.map((c) => c.id));
  const jobs = enqueueCapsules(
    plan.accepted.map((item) => ({ name: flattenName(item.relPath), size: item.file.size, file: asFlatFile(item.file, item.relPath) })),
    'folder'
  );
  await Promise.all(jobs);
  // 只统计本批新建胶囊的失败，历史批次的失败不混进本次汇总
  const failedCaps = uploadCapsules.value.filter(
    (c) => c.kind === 'folder' && c.phase === 'failed' && !beforeIds.has(c.id)
  );
  if (failedCaps.length === 0 && plan.rejected.length === 0) {
    pushToast(folderUploadSummary(plan), 'ok');
  } else if (plan.rejected.length > 0 || failedCaps.length > 0) {
    const failText = failedCaps.slice(0, 2).map((c) => `${c.name}：${c.error || '上传失败'}`);
    pushToast(
      `已处理 ${plan.files.length} 个到会话文件夹${plan.rejected.length ? `，跳过 ${plan.rejected.length} 个（${plan.rejected[0].reason}）` : ''}${failText.length ? `；失败：${failText.join('；')}` : ''}`,
      'err'
    );
  } else {
    pushToast(folderUploadSummary(plan), 'ok');
  }
}

/** 发送时把就绪附件副本存入会话文件夹（Q13「发送带附件卡片并保存到会话文件夹」；失败不阻塞消息发送） */
function persistReadyCapsulesToFolder() {
  const tid = props.state.threadId;
  if (!tid) {
    return;
  }
  const ready = uploadCapsules.value.filter((c) => c.phase === 'ready' && c.kind === 'attachment' && c.file);
  const draftFolderId = draftFolderIdForUpload();
  for (const c of ready) {
    const saved = draftFolderId
      ? uploadWorkspaceFile(tid, c.file as File, draftFolderId)
      : uploadWorkspaceFile(tid, c.file as File);
    void saved
      .then(() => filePanel.refreshList())
      .catch(() => undefined);
  }
}

/** Q8 审阅回修 D-03：退出编辑缓冲——把进入编辑前暂存的整套放回它所属的会话槽与草稿格。
 *  restoreActive=true 时同时把当前输入区恢复成暂存值（取消编辑 / 提交成功 / 外部清掉编辑态）；
 *  false 时只写回原草稿格（切会话 / 切作用域由随后的 restoreSlot 恢复目标会话）。
 *  编辑期间原会话槽一直保持实时（在途上传继续写回原槽），这里用槽的当前值而不是旧快照。 */
function dropEditBufferToOrigin(restoreActive: boolean): void {
  const s = editStash;
  editStash = null;
  editBufferActive = false;
  editSubmitPending = false;
  editAttachments.value = [];
  if (!s) {
    return;
  }
  writeDraft(s.identity, s.draftScope, s.text, s.scope);
  const slot = slotOf(s.slotKey, s.threadId);
  if (restoreActive && s.slotKey === currentConvSlotKey) {
    draft.value = s.text;
    attachments.value = slot.attachments.slice();
    uploadCapsules.value = slot.uploadCapsules.slice();
    fileQuotes.value = slot.fileQuotes.slice();
    mentionChips.value = s.mentionChips.slice();
    thinkLevel.value = s.thinkLevel;
    modelPin.value = s.modelPin;
    nextTick(autoGrow);
  }
}
function restoreEditStashToOrigin(): void {
  dropEditBufferToOrigin(true);
}
/** Q8 审阅回修 D-03 / D-04 / D-05：进入编辑缓冲——暂存当前整套输入（只在首次进入时存，重复进入不覆盖），
 *  再把原消息正文拆回「引用条 + 正文」、原消息附件载入卡片，按回合记录恢复配置（有记录才改）。 */
function beginEditInput(text: string, originAttachments?: SentAttachmentCard[]): void {
  if (!editBufferActive) {
    const slotKey = currentConvSlotKey || convSlotKey();
    const slot = slotOf(slotKey, props.state.threadId);
    slot.attachments = attachments.value.slice();
    slot.uploadCapsules = uploadCapsules.value.slice();
    slot.fileQuotes = fileQuotes.value.slice();
    editStash = {
      slotKey,
      threadId: props.state.threadId,
      draftScope,
      identity: draftCell.identity,
      scope: draftCell.scope,
      text: draft.value,
      attachments: attachments.value.slice(),
      uploadCapsules: uploadCapsules.value.slice(),
      fileQuotes: fileQuotes.value.slice(),
      mentionChips: mentionChips.value.slice(),
      thinkLevel: thinkLevel.value,
      modelPin: modelPin.value
    };
  }
  editBufferActive = true;
  editSubmitPending = false;
  const parsed = splitLeadingFileQuotes(text);
  draft.value = parsed.text;
  fileQuotes.value = parsed.quotes;
  uploadCapsules.value = [];
  attachments.value = [];
  mentionChips.value = [];
  editAttachments.value = (originAttachments ?? []).map((a) => ({ name: a.name, size: a.size }));
  skillTrigger.value = null;
  closeCmd();
  const cfg = loadedConfigFields(props.state.editing?.loadedConfig);
  if (cfg.thinkTier) {
    const idx = THINK.findIndex((t) => t.tier === cfg.thinkTier);
    if (idx >= 0) {
      thinkLevel.value = idx;
    }
  }
  if (cfg.modelName && choiceOn.value) {
    const hit = modelOptions.value.find((o) => String(o.modelName) === cfg.modelName);
    if (hit) {
      modelPin.value = String(hit.configId);
    }
  }
  // cfg.autoLevel / cfg.planEnabled 当前后端没有列落库，暂不应用（待后端落列后接入）
  nextTick(autoGrow);
}
function removeEditAttachment(i: number): void {
  editAttachments.value = editAttachments.value.filter((_, idx) => idx !== i);
}

/* Q10-05：切会话不再清空附件 / 胶囊 / 引用——先存旧会话槽，再恢复目标会话槽（切走再回来还在）；
   在途上传继续写到它所属会话的槽位，不中止也不串会话 */
watch(
  () => props.state.threadId,
  (tid, prev) => {
    // Q8 审阅回修 D-03：编辑态切会话 = 退出编辑，暂存整套写回进入编辑时所属会话槽与草稿格（不丢字）
    let editStashText: string | null = null;
    if (editBufferActive) {
      editStashText = editStash?.text ?? null;
      dropEditBufferToOrigin(false);
    } else if (prev !== undefined && prev !== tid) {
      saveCurrentSlot();
    }
    const key = convSlotKey();
    restoreSlot(key, tid);
    if (editStashText !== null) {
      draft.value = editStashText;
    }
    stopAttachPolling();
    if (attachments.value.some(isAttActive)) {
      ensureAttachPolling();
    }
    void refreshAttachments();
  },
  { immediate: true }
);
/** 附件 / 引用变动即时落回当前槽位，切走时 saveCurrentSlot 再兜底一次 */
watch(attachments, (list) => {
  if (editBufferActive) return;
  if (currentConvSlotKey) {
    slotOf(currentConvSlotKey, props.state.threadId).attachments = list.slice();
  }
});
watch(uploadCapsules, (list) => {
  if (editBufferActive) return;
  if (currentConvSlotKey) {
    slotOf(currentConvSlotKey, props.state.threadId).uploadCapsules = list.slice();
  }
});
watch(fileQuotes, (list) => {
  if (editBufferActive) return;
  if (currentConvSlotKey) {
    slotOf(currentConvSlotKey, props.state.threadId).fileQuotes = list.slice();
  }
});
/** Q8 审阅回修 D-03：编辑态退出（取消 / 切会话重建）——非提交成功路径把暂存整套恢复回输入区 */
watch(
  () => props.state.editing,
  (ed) => {
    if (ed) {
      editSubmitPending = false;
      return;
    }
    if (editBufferActive && !editSubmitPending) {
      dropEditBufferToOrigin(true);
    }
  }
);
watch(
  () => props.state.editing?.submitting,
  (sub, prev) => {
    if (prev && !sub && props.state.editing) {
      editSubmitPending = false;
    }
  }
);

/* 我的常用（⭐ 收藏；点击直接发问，✕ 移除） */
const { favs, remove: removeFav } = useFavs(identity.value, getActiveScope());
/** 思考三档（批I-1 图标名化 → 批I-3 BN-8 弹层化：主钮恒 brain+tprog，icon 供弹层行用） */
const THINK = [
  // 副句对齐原型 thinkPop 三行原文（L1813：简单查询秒答 · 最省 token / 日常查数与操作（默认） / 多步推理 · 口径排查 · 略慢但准）
  { icon: 'zap', label: '快速', title: '简单查询秒答 · 最省 token', tier: 'fast' },
  { icon: 'scale', label: '平衡', title: '日常查数与操作（默认）', tier: 'balanced' },
  { icon: 'microscope', label: '深入', title: '多步推理 · 口径排查 · 略慢但准', tier: 'deep' }
];
/** 思考强度最深档的气泡（仅 CSS 视觉，对齐 ZCode；不参与档位语义） */
const EFFORT_BUBBLES = [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12];

/** 输入区四处问法唯一清单（Q2-1）：通用问句固定给，任务问句只在后台真的打开任务演示模块时追加 */
const missionOn = computed(() => missionModuleVisible({ loaded: moduleStore.loaded, enabled: moduleStore.isEnabled('mission') }));
onMounted(() => {
  if (!moduleStore.loaded) void moduleStore.fetch();
});
/** / 命令词典（批17 Q3 重组：功能命令=动作，快捷问句=替你说话）。
 *  act 系命令在 cmdPick 走本地动作分支（压缩/模型/用量/说明/新会话），不回填输入框；
 *  CMD_PINYIN=首字母缩写表——/sm 也能筛出 /说明（cherry-studio 同款思路，中文输入刚需）。 */
const CMD_PINYIN: Record<string, string> = {
  '/说明': 'sm',
  '/新会话': 'xhh',
  '/模型': 'mx',
  '/用量': 'yl'
};
const cmdPinyin = computed(() => ({ ...CMD_PINYIN, ...slashPinyin(missionOn.value) }));
const matchCmd = (label: string, kw: string) =>
  !kw || label.slice(1).startsWith(kw) || label.slice(1).includes(kw) || (cmdPinyin.value[label] ?? '').startsWith(kw);
const SLASH_CMDS = computed(() => {
  const fn = [
    { icon: 'sparkles', label: '/新会话', sub: '清空重开一段对话', text: '__NEW__' },
    { icon: 'package', label: '/模型', sub: '切换本次对话用的模型', text: '__MODEL__' },
    { icon: 'receipt', label: '/用量', sub: '额度·次数·缓存明细', text: '__USAGE__' },
    { icon: 'file', label: '/说明', sub: '打开使用说明', text: '__HELP__' }
  ];
  const ask = slashAskCommands(missionOn.value).map((c) => ({ icon: c.icon, label: c.label, sub: c.sub, text: c.text }));
  // Q15（2026-12-15 拍板）：/ 面板技能段复用 $ 面板同一目录与同一动作——选中插入本条消息的技能 chip，
  // 只列 available && enabled，不再挂会话级
  const skill = mentionSkillCatalog.value.map((sk) => ({
    icon: 'sparkles',
    label: '/' + sk.name,
    sub: '技能 · 仅本条消息生效',
    text: '__MENTION__:' + sk.id
  }));
  // fn 组在前、技能居中、任务问句在后——syncCmd 过滤保序，模板按 grp 变化插组头
  return [
    ...fn.map((c) => ({ ...c, grp: 'fn' as const })),
    ...skill.map((c) => ({ ...c, grp: 'skill' as const })),
    ...ask.map((c) => ({ ...c, grp: 'ask' as const }))
  ];
});

const roleKey = computed(() => roleOf(userStore.roles, userStore.permissions));
const roleChips = computed(() => composerChips(missionOn.value));

const draft = ref('');
/* Q10-13：↑↓ 多步提问历史（按身份 / 作用域 / 项目工作区分格存 localStorage；连续重复只留一条，最多 30 条） */
let historyNav: { index: number; savedDraft: string } = { index: -1, savedDraft: '' };
let promptHistoryCache: string[] = [];
let promptHistoryCacheKey = '';
function promptHistoryStorageKey(): string {
  const workspace = props.agentWorkspace
    ? String(folderWorkspace.currentFolderId ?? folderWorkspace.draftFolderId ?? '')
    : '';
  return scopedAssistantKey('promptHistory', identity.value, getActiveScope(), workspace);
}
function resetHistoryNav(): void {
  historyNav = { index: -1, savedDraft: '' };
}
function loadPromptHistory(): string[] {
  try {
    return readPromptHistory(localStorage.getItem(promptHistoryStorageKey()));
  } catch {
    return [];
  }
}
function currentPromptHistory(): string[] {
  const key = promptHistoryStorageKey();
  if (key !== promptHistoryCacheKey) {
    promptHistoryCacheKey = key;
    promptHistoryCache = loadPromptHistory();
  }
  return promptHistoryCache;
}
function rememberPrompt(text: string): void {
  const key = promptHistoryStorageKey();
  const list = currentPromptHistory();
  const next = appendPromptHistory(list, text);
  if (next === list) return;
  promptHistoryCache = next;
  try {
    localStorage.setItem(key, JSON.stringify(next));
  } catch {
    /* 存储不可用忽略 */
  }
}
function promptHistoryEntries(): string[] {
  const stored = currentPromptHistory();
  if (stored.length) return stored;
  // 本地暂无历史（换设备 / 首次升级）：用当前会话已问过的问题兜底（仍是多步，不只最后一条）
  return (props.state.turns ?? [])
    .map((t) => String(t.question ?? '').trim())
    .filter(Boolean)
    .slice(-PROMPT_HISTORY_MAX);
}
function addFileQuote(ref: FileQuoteRef) {
  fileQuotes.value = upsertFileQuote(fileQuotes.value, ref);
  nextTick(() => taRef.value?.focus());
}
function removeFileQuote(index: number) {
  fileQuotes.value = removeFileQuoteAt(fileQuotes.value, index);
}
const focused = ref(false);
/** 计划停靠区用：草稿为空才占输入框，有字时只出细条（Q6-A） */
watch(draft, (v) => emit('draft-change', v), { immediate: true });

/* 草稿按身份 + 作用域 + 会话作用域各存一份：切作用域各存各的，旧格数据保留 */
const draftScopeOf = () => props.draftScope || props.state.threadId || 'draft';
let draftScope = draftScopeOf();
let draftCell = { identity: identity.value, scope: getActiveScope() };
{
  const saved = readDraft(draftCell.identity, draftScope, draftCell.scope);
  if (saved) {
    draft.value = saved;
  }
}
watch(draft, (v) => writeDraft(draftCell.identity, draftScope, draftTextForCell(v), draftCell.scope));
/** Q8 审阅回修 D-03：编辑缓冲期间草稿格保持进编辑前的原文，不把编辑条里的文字写进草稿格 */
function draftTextForCell(v: string): string {
  if (editBufferActive) return editStash?.text ?? v;
  return v;
}
watch(
  () => [props.draftScope, props.state.threadId] as const,
  () => {
    // Q10-03：切会话 / 切换草稿作用域先关掉输入区全部弹层（添加 / @ / 自主权 / 上下文环 / 风险确认等）
    closeAllPops();
    resetHistoryNav();
    // Q8 审阅回修 D-03：编辑态切草稿格 = 退出编辑，暂存整套写回原格（不丢字）
    const hadEditBuffer = editBufferActive;
    let stashText: string | null = null;
    if (hadEditBuffer) {
      stashText = editStash?.text ?? null;
      dropEditBufferToOrigin(false);
    }
    const next = draftScopeOf();
    if (next === draftScope) {
      if (stashText !== null) {
        draft.value = stashText;
        nextTick(autoGrow);
      }
      return;
    }
    if (!hadEditBuffer) {
      writeDraft(draftCell.identity, draftScope, draft.value, draftCell.scope);
    }
    const prev = draftScope;
    draftScope = next;
    if (prev === 'draft' && next !== 'draft') {
      migrateDraft(draftCell.identity, prev, next, draftCell.scope);
    }
    draft.value = readDraft(draftCell.identity, next, draftCell.scope);
  }
);
const taRef = ref<HTMLTextAreaElement>();
/** 待确认时输入框收起——先收焦点与弹层，防移动端键盘顶住停靠区、也防隐藏后仍能 Enter 发送 */
watch(
  () => props.blocked,
  (b) => {
    if (b) {
      taRef.value?.blur();
      addOpen.value = false;
    }
  }
);
/** 思考档位持久化（Q9 拍板）：按 tenantId:userId:scope 分键，刷新不回「平衡」；坏值/越界回默认 1 */
function thinkLevelKey(): string {
  return scopedAssistantKey('thinkLevel', identity.value, getActiveScope());
}
function readThinkLevel(): number {
  try {
    const saved = Number(localStorage.getItem(thinkLevelKey()));
    return Number.isInteger(saved) && saved >= 0 && saved < THINK.length ? saved : 1;
  } catch {
    return 1;
  }
}
const thinkLevel = ref(readThinkLevel());
const addOpen = ref(false);
/** Q10-14：+ 面板「会话」段候选（打开面板时拉最近会话；60s 缓存；失败静默隐藏该段） */
const addConvRows = ref<AssistantConversation[]>([]);
let addConvLoading = false;
let addConvFetchedAt = 0;
const ADD_CONV_TTL_MS = 60_000;
async function loadAddConversations(force = false): Promise<void> {
  if (addConvLoading) return;
  if (!force && addConvFetchedAt > 0 && Date.now() - addConvFetchedAt < ADD_CONV_TTL_MS) return;
  addConvLoading = true;
  try {
    const res = (await listConversations({ pageNum: 1, pageSize: 20, status: 'ACTIVE' })) as unknown as {
      rows?: AssistantConversation[];
    };
    addConvRows.value = Array.isArray(res?.rows) ? res.rows : [];
    addConvFetchedAt = Date.now();
  } catch {
    /* 拉不到候选就隐藏「会话」段，不打断 + 面板 */
  } finally {
    addConvLoading = false;
  }
}
/** Q13：会话文件夹子菜单（顶层只两项，文件夹入口收在二级，不算独立顶层入口） */
const wsSub = ref(false);
const dragover = ref(false);
/**
 * 三档自主权（批I-2，原型 autoPop/syncAutoBtn 词典原样）：状态源=props.state.autoLevel
 * 单一真源（此前本地 ref 与全局双源，勾选确认卡后面板不同步——AP-2 修复）。
 */
const AUTO_LV = [
  {
    key: 'ask',
    icon: 'help',
    title: '先问',
    mch: '先问',
    desc: '写操作前先经我确认',
    popT: '先问',
    popD: '默认。写操作每次出确认卡'
  },
  {
    // Q3-1：自主 = 旧「同类只问一次」＋「自动改文件」并成的一档——写 / 改文件直接执行（自动留底、
    // 可撤回），其它写操作同类问过一次就不再问。后端 autoAllows 同源（self 档）。
    key: 'self',
    icon: 'pen',
    title: '自主',
    mch: '自主',
    desc: '写文件直接执行，其它操作先确认',
    popT: '自主',
    popD: '写 / 改文件不弹卡（自动留底、可撤回）；其它写操作同类问过一次就不再问'
  },
  {
    key: 'plan',
    icon: 'map',
    title: '计划',
    mch: '计划',
    desc: '先出计划，确认后才动手',
    popT: '计划',
    popD: '先交计划；你确认前不执行写操作，只读照常'
  },
  {
    key: 'full',
    icon: 'rocket',
    title: '完全访问',
    mch: '完全访问',
    desc: '所有写操作不再确认（开启前要勾风险）',
    popT: '完全访问',
    popD: '不再弹确认，直接执行；开启前必须勾选风险确认'
  }
] as const;
const autoIdx = computed(() => AUTO_LV.findIndex((a) => a.key === props.state.autoLevel));
const autoCur = computed(() => AUTO_LV[autoIdx.value] ?? AUTO_LV[0]);
const autoPopOpen = ref(false);
let autoPopTimer: ReturnType<typeof setTimeout> | null = null;
/** 思考三档弹层（批I-3 BN-8，与自主权弹层同款 700ms 自动收口径） */
/** 批 A Q9：合成弹层开关（原 modelPopOpen/thinkPopOpen 两套合一） */
const comboPopOpen = ref(false);
const addpopRef = ref<HTMLDivElement>();
const boxEl = ref<HTMLElement | null>(null);
const addBtnRef = ref<HTMLElement | null>(null);
const addBelow = ref(false);
const addMaxHeight = ref<number | null>(null);
const addActive = ref(0);
const addPopStyle = computed<Record<string, string>>(() =>
  addMaxHeight.value != null ? { maxHeight: `${addMaxHeight.value}px` } : {}
);
/** 题9：档位弹层已移出 addpop，点外关闭要单独认它（否则 mousedown 先收、click 落空） */
const autoPopRef = ref<HTMLDivElement>();

/** 回填输入框（BN-5 收藏/B 快捷问句共用：原型 quick()=回填+聚焦，不直接发） */
function fillDraft(t: string) {
  draft.value = t;
  nextTick(() => taRef.value?.focus());
}

/** 完全访问的风险确认弹层（Q3-1：和「全自动」区分开——开启前必须勾风险） */
const fullRiskOpen = ref(false);
const riskAck = ref(false);
const confirmingFull = ref(false);

function applyAuto(i: number) {
  emit('auto-level', AUTO_LV[i].key);
  pushToast('运行模式已切换：' + AUTO_LV[i].popT, 'ok');
  // 原型口径：选中后 700ms 自动收（对勾切换可见后再合上）
  if (autoPopTimer) clearTimeout(autoPopTimer);
  autoPopTimer = setTimeout(() => {
    autoPopOpen.value = false;
    autoPopTimer = null;
  }, 700);
}

function pickAuto(i: number) {
  if (AUTO_LV[i].key === 'full') {
    // 先问风险：勾了才让开（每次切到这一档都要重新确认，不记住上次的勾）
    riskAck.value = false;
    fullRiskOpen.value = true;
    autoPopOpen.value = false;
    return;
  }
  applyAuto(i);
}

function cancelFull() {
  fullRiskOpen.value = false;
  riskAck.value = false;
}

async function confirmFull() {
  if (!riskAck.value || confirmingFull.value) {
    return;
  }
  confirmingFull.value = true;
  try {
    // Q7 D3：先拿到服务端绑定当前用户+租户的风险确认回执，再切「完全访问」档；
    // 拿不到就不切（避免界面显示完全访问、后端实际按逐项确认跑的错觉）
    const ticket = await ensureFullAccessTicket();
    if (!ticket) {
      pushToast('完全访问确认暂不可用，请稍后重试', 'err');
      return;
    }
    const i = AUTO_LV.findIndex((a) => a.key === 'full');
    fullRiskOpen.value = false;
    riskAck.value = false;
    if (i >= 0) {
      applyAuto(i);
    }
  } finally {
    confirmingFull.value = false;
  }
}

/** 余量环数据（status 实值；挂载+每轮答完刷新） */
const limit = ref(50);
const used = ref(0);
const remain = computed(() => (limit.value > 0 ? Math.min(limit.value, Math.max(0, limit.value - used.value)) : 0));
const remainPct = computed(() => (limit.value > 0 ? Math.max(0, Math.min(100, Math.round((remain.value / limit.value) * 100))) : 0));
/** 旧页兼容：保持「已用 / 上限」口径与不夹取的原 remain，旧宿主不因 Q4 改算法 */
const legacyRemain = computed(() => Math.max(0, limit.value - used.value));
const usedPct = computed(() => (limit.value > 0 ? Math.min(1, used.value / limit.value) : 0));

/* ---- 批B B2 会话状态合并环（拍板 2026-10-11 Q1 定稿细则×4） ---- */
/** 上下文占用分子：本会话末次模型调用 tokens（status 带 threadId 返回；null=空态） */
const ctxTokens = ref<number | null>(null);
/** 分母：当前生效模型（用户 pin > 助手默认）的 contextWindow——自选关时 options 空，
 *  回退 model-choice.defaultContextWindow（step5 P1-1：默认租户环分母不悬空）；<=0 视 null */
const ctxWindow = computed(() => {
  const rowWin = effectiveRow.value?.contextWindow;
  if (rowWin && rowWin > 0) {
    return rowWin;
  }
  const defWin = modelChoice.value?.defaultContextWindow;
  return defWin && defWin > 0 ? defWin : null;
});
/** 空态守卫（Review Focus ②）：分子分母任一缺失/非正 → 环不画弧、卡内解释待测；
 *  题5 甲（旧板 20261106）：空态（本会话还没有任何一轮）一律不显示读数——
 *  恢复上次会话 id 但正文还是欢迎页时，不能把那个会话的 10K 挂出来。 */
const ctxKnown = computed(
  () => props.state.turns.length > 0 && (ctxTokens.value ?? 0) > 0 && (ctxWindow.value ?? 0) > 0
);
/* ---- Q2 甲（2026-11-09 拍板）：首轮那几秒先给估算 ----
 * 真值来自「本会话最新一条带 tokens 的回答」，本轮没落库就没有；运行中前端也不问后端
 * （refreshStatus 只在 sending 变 false 时跑）。所以先按已渲染文本推个量级：
 * 中文 ≈ 1 字 1 token、英文数字 ≈ 4 字符 1 token，再加一个固定底座
 * （系统提示词 + 工具 schema；实测本仓 8 轮闲聊读数 20K ≈ 底座 1 万 + 内容）。
 * 展示时强制带「约 / 估算」，答完由真值替换——估算不装真值。 */
const CTX_EST_BASE = 8000;
function roughTokens(s: string): number {
  if (!s) {
    return 0;
  }
  let cjk = 0;
  let other = 0;
  for (const ch of s) {
    if ((ch.codePointAt(0) ?? 0) >= 0x2e80) {
      cjk += 1;
    } else {
      other += 1;
    }
  }
  return cjk + Math.round(other / 4);
}
const ctxEstimate = computed<number | null>(() => {
  if (ctxKnown.value || !((ctxWindow.value ?? 0) > 0)) {
    return null;
  }
  const turns = props.state.turns;
  if (!turns.length) {
    return null; // 还没发出去=不估（空会话只该显示「待测」）
  }
  let n = 0;
  for (const t of turns) {
    n += roughTokens(t.question) + roughTokens(t.thinkText) + roughTokens(t.bufText);
    for (const s of t.steps) {
      n += roughTokens(s.argsText || '');
      n += roughTokens((s.resultFull || s.brief || '').slice(0, 4000));
    }
  }
  return CTX_EST_BASE + n;
});
/** 展示用：真值优先，没真值用估算（估算在场时模板上加「约 / 估算」标记） */
const ctxShownTokens = computed<number | null>(() => ctxTokens.value ?? ctxEstimate.value);
const ctxIsEstimate = computed(() => !ctxKnown.value && ctxEstimate.value !== null);
const ctxShown = computed(() => ctxKnown.value || ctxIsEstimate.value);
const ctxPct = computed(() =>
  ctxShown.value ? Math.min(1, (ctxShownTokens.value as number) / (ctxWindow.value as number)) : 0
);
/** Q8-B：used=0 时不铺进度条/构成行（不显示 0% 假数据） */
const ctxHasUsage = computed(() => ctxShown.value && (ctxShownTokens.value ?? 0) > 0);
/** 容量占比保留 1 位小数（ZCode 口径：30.4万 / 35万 (86.8%)） */
const ctxPctText = computed(() => ctxShown.value ? (ctxPct.value * 100).toFixed(1) : '0.0');
/** 自动压缩触发线（批A-1 水位三值）：与后端 AssistantCompactionPolicy 同公式——
 *  窗口 − min(模型输出额度, 21000) − 13000，下限 4000。后端按会话生效模型实算并随
 *  /status 下发（compactionTriggerTokens），前端优先采信后端实算值；拿不到时才按
 *  当前生效行本地复算兜底；窗口未配置时与后端同口径按 20 万兜底。 */
const serverTriggerTokens = ref<number | null>(null);
const CTX_FALLBACK_WINDOW = 200_000;
const ctxWindowUnknown = computed(() => !(ctxWindow.value && ctxWindow.value > 0));
const ctxWindowDisplay = computed(() => (ctxWindowUnknown.value ? CTX_FALLBACK_WINDOW : (ctxWindow.value as number)));
const ctxTrigger = computed(() => {
  if (serverTriggerTokens.value && serverTriggerTokens.value > 0) {
    return serverTriggerTokens.value;
  }
  const win = ctxWindowDisplay.value;
  const maxOut = Number(effectiveRow.value?.maxTokens ?? 0);
  const reserve = Math.min(maxOut > 0 ? maxOut : 32000, 21000);
  return Math.max(4000, win - reserve - 13000);
});
/** 离自动压缩还有多远（环色只用它：>75% 橙 / >90% 红）——估算值也参与，首轮环就该有颜色 */
const ctxNearPct = computed(() => {
  if (!ctxShown.value) {
    return 0;
  }
  const t = ctxTrigger.value;
  const used = ctxShownTokens.value as number;
  return t && t > 0 ? Math.min(1, used / t) : ctxPct.value;
});
/** 阈值变色（LibreChat 严格同档 >75 黄/>90 红；step5 P2-2：等号边界对齐不含） */
const ringColor = computed(() =>
  ctxNearPct.value > 0.9 ? 'var(--el-color-danger)' : ctxNearPct.value > 0.75 ? 'var(--el-color-warning)' : 'var(--el-color-primary)'
);
/** SVG 铁律：样式一律 :style CSS 对象（stroke 数值不被错误缩放）；空态弧透明只留底环 */
const ringFgStyle = computed(() => ({
  strokeDasharray: '56.5 56.5',
  strokeDashoffset: String(56.5 * (1 - ctxPct.value)),
  stroke: ctxShown.value ? ringColor.value : 'transparent'
}));
/** 额度哨兵点（不抢环色）：剩 <20% 橙 / 用完红（横幅照旧由抽屉弹）；
 *  业务批7 Q1：订阅租户回合不限次（used/limit 恒 100 万无意义），哨兵点改看积分余量 */
const quotaBadge = computed(() => {
  if (billingMode.value === 'credits') {
    /* 业务批7 Q2 终版：环点跟随最紧张的池——三池全空才红，任一池 <20% 橙 */
    const tank = creditSummary.value?.tankBalance ?? 0;
    const cap = creditSummary.value?.weeklyCap ?? 0;
    const winCap = creditSummary.value?.windowCap ?? 0;
    if (cap + tank + winCap > 0 && creditWeeklyLeft.value + tank + creditWindowLeft.value <= 0) {
      return 'red';
    }
    // k3 P2-1：单池耗尽(worst=0)也要亮橙——用户正被该池拦住，环点不能沉默；边界与
    // 卡片 warn 的 <=20 对齐；summary 未就绪不出哨兵（全 0 假值，dsflash P2-3 同源）
    const worst = Math.min(creditWeeklyLeftPct.value, creditWindowLeftPct.value);
    if (creditSummary.value && worst <= 20) {
      return 'orange';
    }
    return null;
  }
  if (limit.value > 0 && used.value >= limit.value) {
    return 'red';
  }
  if (limit.value > 0 && remain.value / limit.value < 0.2) {
    return 'orange';
  }
  return null;
});
/** 业务批7 Q2：环钮 aria 精简分叉（积分制/次数制各一句话）；
 *  批A-1 回修：百分比与环色同分母（离自动压缩线的进度，ctxNearPct），不再一个看窗口一个看触发线 */
const ringAria = computed(() => {
  const ctx = ctxKnown.value ? `上下文已用到自动压缩线的${Math.round(ctxNearPct.value * 100)}%` : '上下文待测';
  if (billingMode.value === 'credits') {
    return `会话状态：${ctx}，本周积分剩 ${fmtCredit(creditWeeklyLeft.value)}${quotaBadge.value === 'red' ? '（积分已用完）' : quotaBadge.value === 'orange' ? '（积分将尽）' : ''}`;
  }
  return `会话状态：${ctx}，今天还能聊 ${remain.value} 个来回${quotaBadge.value === 'red' ? '（今日额度已用完）' : quotaBadge.value === 'orange' ? '（今日额度将尽）' : ''}`;
});
/** 点击=悬停同款卡（细则④：触屏无 hover 也能看） */
const ringCardOpen = ref(false);
/** 平台转向 §3.4.5（2026-12-14）：计费模块（账户与账单）关着 = true——用量照记、不扣费；
 *  计费类限额（回合/日预算/积分）不生效，联网搜索每日限额仍生效。
 *  只认后端 billingEnabled === false（旧后端不下发按开着算）；关着时后端仍按租户配置下发 billingMode，
 *  所以状态卡先看它、再看模式 */
const billingClosed = ref(false);
/**
 * 旧页（/ai/assistant、旧后台抽屉）的分层开关：Q4 只改工作台，旧页继续保留「展开全部 N 项」。
 */
const ctxDetailOpen = ref(false);
/** 「展开全部 N 项」的 N（旧页口径，按实际会渲染的行数算） */
const ctxDetailCount = computed(() => {
  let n = 0;
  if (ctxShown.value) n += 1;
  if (ctxShown.value && ctxWindowUnknown.value) n += 1;
  if (billingClosed.value) {
    n += 1;
  } else if (billingMode.value === 'credits') {
    n += 1;
    if (creditSummary.value && canSeeCompanyPool.value) {
      n += 2;
      if (creditTankShow.value) n += 1;
    }
  } else {
    n += 1;
  }
  return n;
});


/* ---- 批 A Q6（2026-11-14 拍板案1）：上下文构成——七桶占比全部为估算（行内「约」+脚注常驻），
       0 桶后端已剔除；2026-11-15 按用户对质参照删掉逐段子列表（ZCode/WorkBuddy 只有桶行），
       后端 subs/lowConfidence 字段保留、前端不再渲染；拉不到=只显示容量行不显示构成段。 */
const ctxBreakdown = ref<ContextBreakdown | null>(null);
/* 拉取失败标记（三审席2 E-1）：失败 ≠ 空会话——不能对已有轮次的会话说「这一轮还没开始」。 */
const ctxBreakdownFailed = ref(false);
/* 构成分类色（2026-11-15 拍板 Q1-3）：五彩加深一档——白底对比全部 ≥3.1、两两差异 ≥24；
   2026-11-15 七段+记忆单列后最多 7 行，再补橄榄绿/青/石板灰三色（同一门槛：
   白底对比 ≥3.09、与既有五色最小差异 ≥24；第 8 色为将来 MCP 段预留）。按桶序依次发色，
   第 8 桶以后沿用末色。 */
const CTX_BUCKET_COLORS = ['#7c3aed', '#0f9d8a', '#d97706', '#3b82f6', '#db2777', '#65a30d', '#0891b2', '#64748b'];
/** 暗底（#131416）上同色相提亮一档：对比 ≥6.7、两两差异 ≥24，明暗两档都能分清 */
const CTX_BUCKET_COLORS_DARK = ['#a78bfa', '#2ec4b6', '#f4b545', '#6ea0ff', '#f472b6', '#a3c94a', '#38bdf8', '#94a3b8'];
/** ZCode 工作台：上下文堆叠条/分项色点用同一色相（--color-usage-chart-1）的 5 档透明度，不沿用旧页 8 色相 */
const ZCODE_CTX_TONES = [
  'var(--color-usage-chart-1)',
  'color-mix(in oklab, var(--color-usage-chart-1) 78%, var(--color-surface))',
  'color-mix(in oklab, var(--color-usage-chart-1) 58%, var(--color-surface))',
  'color-mix(in oklab, var(--color-usage-chart-1) 42%, var(--color-surface))',
  'color-mix(in oklab, var(--color-usage-chart-1) 28%, var(--color-surface))'
];
const htmlDark = ref(typeof document !== 'undefined' && document.documentElement.classList.contains('dark'));
if (typeof document !== 'undefined') {
  // html.dark 由 theme.ts 搬类名（不触发渲染）——挂成响应式，切明暗时构成条/色点即时换色板
  useMutationObserver(
    document.documentElement,
    () => { htmlDark.value = document.documentElement.classList.contains('dark'); },
    { attributes: true, attributeFilter: ['class'] }
  );
}
function bucketColor(i: number) {
  if (props.agentWorkspace && typeof document !== 'undefined' && document.documentElement.getAttribute('data-palette') === 'zcode') {
    return ZCODE_CTX_TONES[Math.min(i, ZCODE_CTX_TONES.length - 1)];
  }
  const arr = htmlDark.value ? CTX_BUCKET_COLORS_DARK : CTX_BUCKET_COLORS;
  return arr[Math.min(i, arr.length - 1)];
}
/* 堆叠条三层：整条=窗口（浅底）、填充=已用、填充里的色块=构成（宽=该桶 pct × 已用宽）。
   2026-11-15 用户「进度条怪异」：用量很小时（<10%），五段构成色只剩 1px 发丝、读起来像
   渲染故障——低用量改用首桶色整段铺满，用量够了再按桶分段显示。 */
const ctxStackSegments = computed(() => {
  const bs = ctxBreakdown.value?.buckets ?? [];
  if (!bs.length || !ctxShown.value) {
    return [];
  }
  const usedPct = Math.min(100, Math.round(ctxPct.value * 100));
  // 2026-11-15 三审席2 C-1：门槛用原始占比判（<10%），先舍入再比会把 9.5%~9.9% 漏进多段，
  // 小桶仍被挤成半像素发丝——正是本段注释要修的现象。
  if (ctxPct.value < 0.1) {
    return [{ width: usedPct.toFixed(2) + '%', background: bucketColor(0) }];
  }
  // 2026-11-15 三审席3 P2-4：段宽用原始 chars 求和，不用显示用的 0.1 精度 pct——
  // 七段各自舍入后相加可能偏离 100%，色块与行内「约 x%」对不上；占比列仍按 pct 显示。
  const totalChars = bs.reduce((n, b) => n + (b.chars > 0 ? b.chars : 0), 0);
  if (totalChars <= 0) {
    return [{ width: usedPct.toFixed(2) + '%', background: bucketColor(0) }];
  }
  return bs.map((b, i) => ({
    width: ((b.chars / totalChars) * usedPct).toFixed(2) + '%',
    background: bucketColor(i)
  }));
});
/* 缓存行门槛（ZCode 同款）：≥78% 才显示，低于门槛整段不占位；口径同 cacheHitText——今日平均优先、本会话兜底 */
const ctxCachePct = computed<number | null>(() => {
  const v = cacheHitRateToday.value ?? sessionCacheHitRate.value;
  return typeof v === 'number' && v >= 78 ? Math.round(v * 10) / 10 : null;
});
/* 方向自适应（实测坐实两布局）：标题页输入框在页面中部，向下弹才不压 H1（板上病根）；
   会话页输入框沉底，向下弹 84% 掉出屏幕（修后取证 top845/bottom1162@900 视口）——
   而会话页没有 H1 可压，向上弹正合适。谁够用用谁，都不够选宽的一侧。 */
const ctxPopUp = ref(false);
const ctxBounds = ref<Record<string, string>>({});
const ctxDismissed = ref(false);

function previewRingCard() {
  ctxDismissed.value = false;
  primeCtxBreakdown();
}

function ringPreviewVisible() {
  return props.agentWorkspace && !ctxDismissed.value && !!ctxRingEl.value?.matches(':hover, :focus-visible');
}
/** 状态浮层的横向位移（px）；0 = 不动。手机档圆环贴近屏幕左缘时右移，见 syncCtxPopDir */
const ctxPopShiftX = ref(0);
function syncCtxPopDir() {
  // 2026-11-15 实测坐实：原写法从弹层 ref 往上找按钮，弹层没打开时 ref 为 null →
  // 方向永远沿用上一次的值（进门页也会向上弹）。改成直接量按钮自身。
  const btn = ctxRingEl.value;
  if (!btn) {
    return;
  }
  const r = btn.getBoundingClientRect();
  const viewport = props.agentWorkspace ? window.visualViewport : null;
  const top = viewport?.offsetTop ?? 0;
  const bottom = top + (viewport?.height ?? window.innerHeight);
  const clip = props.agentWorkspace ? nearestClipBox(btn) : { top: 0, bottom };
  // 附件条在输入框上方，上翻时要为整块待发内容留出空间。
  const anchorEl = props.agentWorkspace ? rootEl.value?.querySelector('.attbar') ?? btn.closest('.box') : null;
  const anchor = anchorEl?.getBoundingClientRect().top ?? r.top;
  const below = Math.min(bottom, clip.bottom) - r.bottom - 8;
  const above = anchor - Math.max(top, clip.top) - 8;
  const need = 390; // 实测满配 339px（七段+记忆单列后最多再加一行 ≈363），留余量
  ctxPopUp.value = below >= need ? false : above >= need ? true : above > below;
  if (props.agentWorkspace) {
    ctxBounds.value = {
      '--ctx-above-input': `${r.bottom - anchor + 8}px`,
      '--ctx-room': `${Math.max(0, ctxPopUp.value ? above : below)}px`
    };
  }
  ctxPopShiftX.value = ctxPopShift(r.right, window.innerWidth);
  // 窄屏工作台的卡片会缩到视口内，两侧各留 12px，不能按原宽继续右移。
  if (props.agentWorkspace) {
    const maxShift = Math.round(window.innerWidth - CTX_POP_MARGIN - r.right);
    ctxPopShiftX.value = Math.min(ctxPopShiftX.value, maxShift);
  }
}
/* 悬停也开浮层（纯 CSS），mouseenter 先行拉数；点击常开态再触发也无妨（有缓存守卫） */
const ctxPrimeLoading = ref(false);
function primeCtxBreakdown() {
  syncCtxPopDir();
  if (ctxBreakdown.value || ctxPrimeLoading.value || !props.state.threadId) {
    return;
  }
  const tid = props.state.threadId;
  ctxPrimeLoading.value = true;
  ctxBreakdownFailed.value = false;
  getAssistantContextBreakdown(tid)
    .finally(() => { ctxPrimeLoading.value = false; })
    .then((res: unknown) => {
      if (props.state.threadId !== tid) {
        return; // 拉取期间换了会话：丢给旧会话的数据不要
      }
      ctxBreakdown.value = (res as { data?: ContextBreakdown })?.data ?? (res as ContextBreakdown) ?? null;
    })
    .catch(() => {
      // 拉不到=只显示容量行与余额段；标记失败让空态文案说真话（不是「还没开始」）
      if (props.state.threadId === tid) {
        ctxBreakdownFailed.value = true;
      }
    });
}
watch(ringCardOpen, (open) => {
  if (open) {
    syncCtxPopDir();
    primeCtxBreakdown();
  }
});
/** 2026-11-15 三审席2 P1：构成是「这一轮大概花在哪」的快照，答完一轮必须作废——
 *  否则容量行每轮换真值、桶行还停在第一次打开时的旧比例（会话越长偏差越大）。
 *  常开态立即重拉；没开就等下次悬停/点击再拉（缓存守卫认 null）。 */
function invalidateCtxBreakdown() {
  ctxBreakdown.value = null;
  ctxBreakdownFailed.value = false;
  if (ringCardOpen.value) {
    primeCtxBreakdown();
  }
}
/* 换会话=另一份构成，旧数据清掉待重拉 */
watch(
  () => props.state.threadId,
  () => {
    ctxBreakdown.value = null;
  }
);
const ctxPopEl = ref<HTMLElement | null>(null);
const ctxRingEl = ref<HTMLElement | null>(null);
/** 最近一个会裁切子元素的祖先（抽屉 / 消息列），没有就按视口 */
function nearestClipBox(el: HTMLElement) {
  let p = el.parentElement;
  while (p && p !== document.body) {
    const cs = getComputedStyle(p);
    if (cs.overflowX !== 'visible' || cs.overflowY !== 'visible') {
      const r = p.getBoundingClientRect();
      if (r.width > 0) {
        return r;
      }
    }
    p = p.parentElement;
  }
  return { left: 0, right: window.innerWidth, top: 0, bottom: window.innerHeight };
}
// 键盘可能只缩小 visualViewport。只在编辑或选型号时移动当前工作台，不滚动外层页面。
watch(taRef, (ta, _, onCleanup) => {
  const main = ta?.closest<HTMLElement>('.main');
  if (!props.agentWorkspace || !ta || !main) return;
  const viewport = window.visualViewport;
  function syncToolVisibility() {
    if (!ta || !main || !main.offsetHeight) return;
    const bottom = (viewport?.offsetTop ?? 0) + (viewport?.height ?? window.innerHeight);
    const editing = focused.value || comboPopOpen.value;
    const inset = editing && viewport?.scale === 1 ? Math.max(0, window.innerHeight - bottom) : 0;
    // 会话页底部固定，空白新任务则能在主栏内滚动。
    main.style.maxHeight = inset && main.classList.contains('ag-has-turns') ? `${bottom - main.getBoundingClientRect().top}px` : '';
    const row = ta.nextElementSibling;
    if (editing && row && main.classList.contains('ag-empty')) {
      const overflow = row.getBoundingClientRect().bottom + 13 - Math.min(bottom, main.getBoundingClientRect().bottom);
      if (overflow > 0) main.scrollTop += overflow;
    }
    if (ringCardOpen.value || ringPreviewVisible()) syncCtxPopDir();
  }
  const unwatch = watch([focused, draft, comboPopOpen], syncToolVisibility, { flush: 'post' });
  window.addEventListener('resize', syncToolVisibility);
  viewport?.addEventListener('resize', syncToolVisibility);
  viewport?.addEventListener('scroll', syncToolVisibility);
  onCleanup(() => {
    unwatch();
    window.removeEventListener('resize', syncToolVisibility);
    viewport?.removeEventListener('resize', syncToolVisibility);
    viewport?.removeEventListener('scroll', syncToolVisibility);
    main.style.maxHeight = '';
  });
});

function toggleRingCard() {
  ringCardOpen.value = !ringCardOpen.value;
  ctxDismissed.value = props.agentWorkspace && !ringCardOpen.value;
  if (ringCardOpen.value) {
    // 旧页 Q15=1：每次打开都从「首屏两行」起——上次展开过的明细不该自己又冒出来
    ctxDetailOpen.value = false;
    // 手机档（2026-11-09 实拍）：250px 的卡右锚在圆环上，390 宽会把左半截顶出屏。
    // 打开后量一次，只往右推「超出量 + 8px 边距」，不猜容器宽度。
    // 2026-12-11 批2 二轮活体复核：业务抽屉 .dcs-dw 自身 overflow:visible（不裁切），
    // 300px 卡完整可见；这里仍按「最近一个会裁切的祖先」夹紧，遇到真正裁切的窄容器
    // （消息列 / 未来加的 overflow:hidden 壳）不会把卡推到裁切边界外。
    // 2026-12-14 F2：补偿量统一并进 ctxPopShiftX（模板 :style 的唯一来源），不再直接写
    // el.style.transform——两处写同一个内联属性会互相覆盖（点击后 12px 被压回 8px，重渲染又跳回）。
    nextTick(() => {
      const el = ctxPopEl.value;
      if (!el) return;
      const r = el.getBoundingClientRect();
      const clip = nearestClipBox(el);
      let dx = 0;
      if (r.left < clip.left + 8) {
        dx = clip.left + 8 - r.left;
      } else if (r.right > clip.right - 8) {
        dx = clip.right - 8 - r.right;
      }
      if (dx) ctxPopShiftX.value = Math.round(ctxPopShiftX.value + dx);
    });
  }
}
/** Q3 甲（2026-11-09 拍板）：数字一律走中文习惯的「万/亿」——只认千的 fmtK 会把
 *  一百万写成 1000K。一万以下给原数（千分位），全站读数只此一处口径。 */
function fmtNum(n?: number | null): string {
  if (!n || n <= 0) {
    return '—';
  }
  if (n >= 1e8) {
    return (n / 1e8).toFixed(1).replace(/\.0$/, '') + '亿';
  }
  if (n >= 1e4) {
    const v = n / 1e4;
    return (v >= 100 ? v.toFixed(0) : v.toFixed(1)).replace(/\.0$/, '') + '万';
  }
  return n.toLocaleString('zh-CN');
}
/** 空态文案双分支（step5 P2-1）：缺分母（模型窗口未知）≠ 缺分子（会话无记录），
 *  老会话（改造前历史行无 tokens）与未配置窗口各自归因，不再一律「没有 token 记录」误导 */
const ctxEmptyHint = computed(() =>
  ctxBreakdownFailed.value
    ? '构成暂时取不到（容量与余额照常显示）· 再开一次试试'
    : (ctxWindow.value ?? 0) <= 0
      ? '模型上下文窗口未知（待管理员在模型配置补全后可测量）'
      : '这一轮还没开始（发一句话就有数：先估算，答完换成真值）'
);
/** 上下文块标题（Q4 甲 2026-11-09）：触发线不再当数字摆出来——刻度元素本批已删，标题只讲环色 */
const ctxHeroTitle = computed(() => {
  if (!ctxShown.value) {
    return ctxEmptyHint.value;
  }
  const head = ctxIsEstimate.value
    ? `本会话上下文估算 ${fmtNum(ctxShownTokens.value)} / ${fmtNum(ctxWindowDisplay.value)} tokens（首轮还没落库，答完换真值）`
    : `本会话上下文占用 ${fmtNum(ctxShownTokens.value)} / ${fmtNum(ctxWindowDisplay.value)} tokens`;
  const tail = props.agentWorkspace ? ' · 段内字符数 · 占比为估算' : '';
  return `${head} · 环变橙=接近压缩线 · 变红=即将压缩${tail}`;
});

/* ---- 业务批7 Q1/Q7：计费模式（订阅=credits）；Q9 缓存命中（status 返回） ---- */
const billingMode = ref<'credits' | 'wallet'>('wallet');
/** Q9（2026-10-15 拍板A）：本会话缓存命中（运行时逐回合累计，换会话即重置）——
 *  状态卡显示口径只取本会话；今日口径（cacheHitRateToday）不再参与显示（三席审查 P1：
 *  会话无样本时回退今日值与「只算这根对话」文案矛盾，且换会话看着像没重置）。
 *  业务批(1015) Q7 复核：更名「上下文加速」+空态「—」——后端 AssistantCacheHitHolder.ratePct
 *  在首轮真实回传后即返回数值（无缓存=0%），仅 requests=0 时为 null，故「—」只出现在
 *  新会话答完第一轮之前，首轮即出真实值（用户测试需求） */
const sessionCacheHitRate = ref<number | null>(null);
const sessionCacheHitRequests = ref(0);
/** 业务反馈批1015b Q11：今日平均缓存命中率（后端 LiteLLM 口径，样本<3 为 null） */
const cacheHitRateToday = ref<number | null>(null);
/** R1：用户级禁用闸（抽屉 banner='disabled' 传导）——输入只读+置灰，发送在 onSend 拦截 */
const disabled = computed(() => props.state.banner === 'disabled');
/* ---- Q15（2026-12-15 拍板）：消息级技能提及——$ 面板与 / 面板技能段共用，发送后清空不继承 ---- */
const mentionChips = ref<MentionSkill[]>([]);
const skillTrigger = ref<SkillTrigger | null>(null);
const skillLoading = ref(false);
const skillLoadError = ref(false);
/** 发布人级技能可见闸——与后端 ToolIdentity.from 同口径（菜单权限含 edit/audit 或超管
 *  通配才算发布人级），不按 role key 猜：dev 库存在 test1/多租户 student 等 role key
 *  与实际权限不一致的账号，按 key 裁会与后端目录分叉（前端勾选、后端不注入=勾了白勾） */
const skillPublisherLevel = computed(() => {
  const p = userStore.permissions ?? [];
  return (
    roleKey.value === 'admin' ||
    p.includes('*:*:*') ||
    // E-12（2026-11-06）：与后端 ToolIdentity.from 的发布人串**逐条对齐**——
    // 原来只认 smartdock:task:edit/smartdock:audit:audit，只持 smartdock:mission:edit 的发布人目录里看得见技能、
    // 却在 ➕ 面板被裁掉（看得见选不了）；任何一侧加串必须同时改 ToolIdentity
    p.includes('smartdock:mission:edit') ||
    p.includes('smartdock:mission:audit') ||
    p.includes('smartdock:task:add') ||
    p.includes('smartdock:task:edit') ||
    p.includes('smartdock:audit:audit')
  );
});
/** 目录裁剪：无发布人级权限只留全员技能（与后端 SkillAssets 目录同口径） */
const skillCatalogForRole = computed(() =>
  skillPublisherLevel.value ? skillCatalog.value : skillCatalog.value.filter((s) => s.minRole === 'member')
);
/** Q15：$ 面板 / / 技能段只列 available && enabled（标灰技能只在 + 面板可见） */
const mentionSkillCatalog = computed(() => skillCatalogForRole.value.filter((s) => isSkillUsable(s)));
/** 技能瓦片配色：复用语义色（建=主蓝/板·读=绿/催=琥珀），不新增调色板 */
function skillTileCls(id: string): string {
  return { 'create-mission': 'todo', 'create-template': 'cast', 'data-reading': 'cast', 'urge-wording': 'urge' }[id] ?? 'todo';
}
let skillCatalogSeq = 0;
async function loadSkillCatalog() {
  const seq = ++skillCatalogSeq;
  const epoch = currentScopeEpoch();
  let cancelled = false;
  const unregister = registerInflight(getActiveScope(), {
    cancel: () => {
      cancelled = true;
    }
  });
  const stale = () => cancelled || seq !== skillCatalogSeq || !isScopeEpochCurrent(epoch);
  skillLoading.value = true;
  skillLoadError.value = false;
  try {
    const res: any = await getAssistantSkillCatalog();
    if (stale()) return;
    const rows =
      res?.rows ??
      res?.data?.rows ??
      (Array.isArray(res?.data) ? res.data : Array.isArray(res) ? res : null);
    if (!Array.isArray(rows)) {
      throw new Error('bad catalog payload');
    }
    // 空数组：保留静态兜底目录（不闪空）；非空按后端（含 available/disabledReason/enabled）
    applyRemoteCatalog(rows as Parameters<typeof applyRemoteCatalog>[0]);
  } catch {
    if (!stale()) skillLoadError.value = true;
  } finally {
    if (seq === skillCatalogSeq) skillLoading.value = false;
    unregister();
  }
}
function selectMentionSkill(id: string) {
  const sk = skillCatalog.value.find((s) => s.id === id);
  if (!sk || !isSkillUsable(sk)) {
    pushToast(sk && !sk.available && sk.disabledReason ? `「${sk.name}」暂不可用：${sk.disabledReason}` : '该技能已停用，不能用于本条消息', 'info');
    closeCmd();
    return;
  }
  const ids = mentionChips.value.map((x) => x.id);
  if (!ids.includes(id) && ids.length >= 5) {
    pushToast('一条消息最多提及 5 个技能', 'info');
    return;
  }
  if (skillTrigger.value) {
    const applied = applySkillMention(draft.value, skillTrigger.value);
    draft.value = applied.text;
    nextTick(() => {
      const ta = taRef.value;
      if (ta) {
        ta.focus();
        ta.setSelectionRange(applied.caret, applied.caret);
        autoGrow();
      }
    });
  } else if (cmd.mode === 'slash') {
    draft.value = '';
    nextTick(() => {
      taRef.value?.focus();
      autoGrow();
    });
  }
  // 去重保序
  const nextIds = addMentionId(ids, id);
  mentionChips.value = nextIds
    .map((x) => mentionChips.value.find((c) => c.id === x) ?? mentionSkillCatalog.value.find((c) => c.id === x))
    .filter(Boolean) as MentionSkill[];
  closeCmd();
  nextTick(autoGrow);
}
function removeMentionChip(id: string) {
  mentionChips.value = mentionChips.value.filter((s) => s.id !== id);
}

/* ---- 项目工作区（契约 §9 / §10）：输入卡顶行、选择项目菜单、草稿保护 ---- */
const folderPickerOpen = ref(false);
const folderPickerAnchor = ref<HTMLElement | null>(null);
const folderPickerQuery = ref('');
/** 顶行项目栏实例：关菜单后回焦要拿它现在的选择按钮（选完项目顶行会换一种样子重渲染，打开时记下的按钮已经不在页面上） */
const folderBarRef = ref<{ currentTrigger?: HTMLButtonElement | null } | null>(null);
let skipNextPickerPick = false;
let carryTarget: string | null = null;
let carryPending = false;
const keptTick = ref(0);

const showFolderBar = computed(
  () => props.agentWorkspace && (folderWorkspace.draftMode || folderWorkspace.currentFolderId !== null)
);
const showKeptDraftHint = computed(() => {
  keptTick.value;
  // 只认当前登录的人保留的草稿：同一个标签页换了账号，看不到上一个账号留下的内容
  return props.agentWorkspace && folderWorkspace.draftMode && !folderWorkspace.draftFolderId && peekKept(identity.value) !== null;
});

function toggleFolderPicker(anchor: HTMLElement | null): void {
  if (!props.agentWorkspace || !folderWorkspace.draftMode) {
    return;
  }
  if (folderPickerOpen.value) {
    folderPickerOpen.value = false;
    return;
  }
  folderPickerAnchor.value = anchor ?? taRef.value ?? null;
  folderPickerQuery.value = '';
  skipNextPickerPick = false;
  folderPickerOpen.value = true;
  if (!folderWorkspace.loaded && !folderWorkspace.loading) {
    void folderWorkspace.load();
  }
}

function closeFolderPicker(): void {
  folderPickerOpen.value = false;
}

function retryFolderList(): void {
  void folderWorkspace.load(true);
}

function snapshotCurrentDraft(): DraftGuardSnapshot {
  return {
    text: draft.value,
    attachments: attachments.value.slice(),
    capsules: uploadCapsules.value.slice()
  };
}

function clearInputDraft(): void {
  for (const c of uploadCapsules.value) {
    abortCapsuleUpload(c.id);
  }
  uploadCapsules.value = [];
  attachments.value = [];
  draft.value = '';
  mentionChips.value = [];
  fileQuotes.value = [];
  skillTrigger.value = null;
  closeCmd();
  nextTick(autoGrow);
}

function applyDraftSnapshot(snap: DraftGuardSnapshot): void {
  draft.value = snap.text ?? '';
  attachments.value = (snap.attachments as AssistantAttachmentItem[]).slice();
  for (const c of uploadCapsules.value) {
    abortCapsuleUpload(c.id);
  }
  uploadCapsules.value = (snap.capsules as UploadCapsule[]).slice();
  for (const c of uploadCapsules.value) {
    if ((c.phase === 'waiting-session' || c.phase === 'uploading') && c.file) {
      patchCap(c.id, {
        phase: props.state.draftMode && !props.state.draftCreated ? 'waiting-session' : 'uploading',
        progress: 0,
        error: undefined,
        errorKind: undefined
      });
      void runCapsule({ ...c, phase: 'uploading' });
    }
  }
  nextTick(autoGrow);
}

/** 草稿保护三选一：确认=保留草稿；取消=丢弃；关闭 / Esc=取消本次切换（false 不动任何东西） */
async function handleDraftGuard(_kind: DraftChangeKind): Promise<boolean> {
  if (!props.agentWorkspace) {
    return true;
  }
  if (!hasUnsavedDraft({ text: draft.value, attachments: attachments.value, capsules: uploadCapsules.value })) {
    return true;
  }
  try {
    await ElMessageBox.confirm(
      '当前草稿里还有未发送的内容。保留后，回到空白新任务时可以恢复。',
      '有未发送的内容',
      {
        confirmButtonText: '保留草稿',
        cancelButtonText: '丢弃',
        distinguishCancelAndClose: true,
        type: 'warning',
        closeOnClickModal: false
      }
    );
    setKept(snapshotCurrentDraft(), identity.value);
    keptTick.value += 1;
    clearInputDraft();
    return true;
  } catch (action) {
    if (action === 'cancel') {
      clearInputDraft();
      return true;
    }
    return false;
  }
}

let unregisterDraftGuard: (() => void) | null = null;
function installDraftGuard(): void {
  if (unregisterDraftGuard || !props.agentWorkspace) {
    return;
  }
  unregisterDraftGuard = folderWorkspace.registerDraftGuard(handleDraftGuard);
}
function uninstallDraftGuard(): void {
  if (unregisterDraftGuard) {
    unregisterDraftGuard();
    unregisterDraftGuard = null;
  }
}

function restoreKeptDraft(): void {
  const snap = takeKept(identity.value);
  keptTick.value += 1;
  if (!snap) {
    return;
  }
  const current = { text: draft.value, attachments: attachments.value, capsules: uploadCapsules.value };
  if (!hasUnsavedDraft(current)) {
    applyDraftSnapshot(snap);
    return;
  }
  // 输入区里已经有新写的内容：保留的和新写的都留下（文字保留的在前、空一行接新写的；附件 / 胶囊合并），
  // 不许拿保留的盖掉新写的；现有的胶囊正在传就不打断，只把保留里没传完的重传
  const keptAtts = (snap.attachments as AssistantAttachmentItem[]).slice();
  const keptCaps = (snap.capsules as UploadCapsule[]).slice();
  const curCaps = uploadCapsules.value.slice();
  const merged = mergeKeptDraft(snap, current);
  uploadCapsules.value = [...keptCaps, ...curCaps];
  attachments.value = [...keptAtts, ...attachments.value];
  draft.value = merged.text;
  for (const c of keptCaps) {
    if ((c.phase === 'waiting-session' || c.phase === 'uploading') && c.file) {
      patchCap(c.id, {
        phase: 'uploading',
        progress: 0,
        error: undefined,
        errorKind: undefined
      });
      void runCapsule({ ...c, phase: 'uploading' });
    }
  }
  nextTick(autoGrow);
}

function discardKeptDraft(): void {
  takeKept(identity.value);
  keptTick.value += 1;
}

/** 菜单因为选中而关闭后，把焦点交还顶行现在的选择按钮；顶行没了（已打开项目任务）就回输入框 */
function focusFolderTrigger(): void {
  const el = folderBarRef.value?.currentTrigger ?? null;
  if (el && typeof document !== 'undefined' && document.contains(el)) {
    el.focus();
    return;
  }
  taRef.value?.focus();
}

/** 草稿里已有上传好的附件：已落库草稿 / 已有附件 / 任一就绪胶囊（换项目后它们不在项目目录里） */
function hasUploadedDraftAttachments(): boolean {
  if (props.state.draftCreated) {
    return true;
  }
  if (attachments.value.length > 0) {
    return true;
  }
  return uploadCapsules.value.some((c) => c.phase === 'ready');
}

async function confirmSwitchFolder(target: string | null): Promise<void> {
  try {
    await ElMessageBox.confirm(
      '草稿里已有上传好的附件。换到项目后，这些附件需要重新添加。',
      '更换项目',
      {
        confirmButtonText: '换项目并清空附件',
        cancelButtonText: '取消',
        distinguishCancelAndClose: true,
        type: 'warning',
        closeOnClickModal: false
      }
    );
  } catch {
    return;
  }
  carryTarget = target;
  carryPending = true;
  setCarry({ text: draft.value, attachments: [], capsules: [] }, identity.value);
  clearInputDraft();
  emit('new-session', { folderId: target });
}

function onPickerPick(id: string | null): void {
  if (!props.agentWorkspace) {
    return;
  }
  if (skipNextPickerPick) {
    skipNextPickerPick = false;
    return;
  }
  closeFolderPicker();
  // 选中后菜单关闭、焦点原本在搜索框里（搜索框随菜单卸载）：交还顶行的选择按钮
  void nextTick(focusFolderTrigger);
  if (!folderWorkspace.draftMode) {
    return;
  }
  const target = id === null ? null : String(id);
  if (target === folderWorkspace.draftFolderId) {
    return;
  }
  if (!hasUploadedDraftAttachments()) {
    folderWorkspace.setDraftFolder(target);
    return;
  }
  void confirmSwitchFolder(target);
}

function onPickerUpload(): void {
  if (!props.agentWorkspace) {
    return;
  }
  skipNextPickerPick = true;
  closeFolderPicker();
  emit('folder-upload', null);
}

// 换项目确认后：等新任务草稿（draftMode 且 draftFolderId 目标一致）就绪，把一次性暂存的文字放回输入框
watch(
  () => [props.state.draftMode, folderWorkspace.draftMode, folderWorkspace.draftFolderId, folderWorkspace.threadId] as const,
  () => {
    if (!carryPending) {
      return;
    }
    if (!props.state.draftMode || !folderWorkspace.draftMode) {
      return;
    }
    if (folderWorkspace.draftFolderId !== carryTarget) {
      return;
    }
    const snap = takeCarry(identity.value);
    carryPending = false;
    carryTarget = null;
    if (snap) {
      applyDraftSnapshot(snap);
    }
    // 换项目走的是「确认弹窗 → 新任务」：结束时焦点掉在页面上（顶行的按钮已经换了一个）→ 回到输入框接着写
    if (typeof document !== 'undefined' && document.activeElement === document.body) {
      void nextTick(() => taRef.value?.focus());
    }
  }
);

watch(
  () => props.agentWorkspace,
  (on) => {
    if (on) {
      installDraftGuard();
    } else {
      uninstallDraftGuard();
    }
  }
);

onMounted(() => {
  installDraftGuard();
});

/* ---- Q12（2026-12-15 拍板）：+ 菜单数据驱动两态（新会话空草稿 / 聊天中）动态分组 ---- */
type AddRow = {
  id: string;
  kind: 'action' | 'skeleton' | 'empty' | 'error';
  label?: string;
  sub?: string;
  icon?: string;
  tile?: string;
  tileCls?: string;
  tag?: string;
  tagOn?: boolean;
  title?: string;
  disabled?: boolean;
  on?: boolean;
  run?: () => void;
};
type AddGroup = { key: string; label: string; rows: AddRow[] };
/** Q10-14：+ 面板「文件 / 会话」段候选（文件取当前会话文件清单；会话取最近会话） */
const addFileRows = computed(() => fileAddRows(filePanel.state.files ?? []));
const addConversationRows = computed(() => conversationAddRows(addConvRows.value, props.state.threadId));
const addGroups = computed<AddGroup[]>(() => {
  const groups: AddGroup[] = [];
  // Q13-1：顶层只留两项（给对话用附件 / 上传到会话文件夹）；文件夹不单独占入口，进二级选择
  const dataRows: AddRow[] = wsSub.value
    ? [
        {
          id: 'ws-back',
          kind: 'action',
          icon: 'chevron-left',
          label: '返回添加资料',
          sub: '回到资料与技能',
          run: () => undefined
        },
        {
          id: 'ws-file',
          kind: 'action',
          icon: 'file',
          label: '选择文件',
          sub: '文件副本存入会话文件夹，助手可读能另存',
          tag: '副本',
          run: () => pickWorkspaceFile()
        },
        {
          id: 'ws-dir',
          kind: 'action',
          icon: 'layers',
          // 项目工作区里这一项弹的是「上传文件夹并新建项目」（计划 F2-6），文字要说实话；
          // 说明只有一行、放不下会截尾：项目限额这句必须完整显示，预检细则（隐藏/超 3 层/同名跳过）在弹框里看
          label: props.agentWorkspace ? '选择文件夹（新建项目）' : '选择文件夹',
          sub: props.agentWorkspace ? '只传副本，每个项目最多 50 MB' : '只上传副本（隐藏/超 3 层/同名跳过），每会话最多 50 MB',
          tag: '副本',
          run: () => pickWorkspaceFolder()
        }
      ]
    : [
        {
          id: 'attach',
          kind: 'action',
          icon: 'paperclip',
          label: '给对话用（附件）',
          sub: '表格/文档，助手可读取问答',
          tag: '附件',
          tagOn: true,
          title: '上传附件（docx/xlsx/pptx/pdf/txt，单个 ≤10MB）',
          run: () => pickFile()
        },
        {
          id: 'ws-entry',
          kind: 'action',
          icon: 'folder',
          label: '上传到会话文件夹',
          sub: '文件或整个文件夹，只传副本',
          tag: '副本',
          run: () => undefined
        }
      ];
  groups.push({ key: 'data', label: wsSub.value ? '上传到会话文件夹' : '资料', rows: dataRows });
  if (!wsSub.value) {
    const fileRows: AddRow[] = addFileRows.value.map((f) => ({
      id: 'add-file-' + f.path,
      kind: 'action',
      icon: 'file',
      label: f.label,
      sub: f.path,
      title: `引用文件：${f.path}`,
      run: () => addFileQuote({ path: f.path, version: f.version })
    }));
    if (fileRows.length) groups.push({ key: 'file', label: '文件', rows: fileRows });
    const convRows: AddRow[] = addConversationRows.value.map((c) => ({
      id: 'add-conv-' + c.threadId,
      kind: 'action',
      icon: 'message-circle-plus',
      label: c.title,
      sub: '打开会话',
      title: `打开会话：${c.title}`,
      run: () => emit('open-conversation', c.threadId)
    }));
    if (convRows.length) groups.push({ key: 'conversation', label: '会话', rows: convRows });
  }
  const skillRows: AddRow[] = [];
  if (skillLoading.value) {
    for (let i = 0; i < 4; i += 1) {
      skillRows.push({ id: `skel-${i}`, kind: 'skeleton' });
    }
  } else if (skillLoadError.value) {
    skillRows.push({ id: 'skill-retry', kind: 'error', label: '技能目录加载失败', sub: '点此重试' });
  } else if (!skillCatalogForRole.value.length) {
    skillRows.push({ id: 'skill-empty', kind: 'empty', label: '还没有可用技能' });
  } else {
    for (const s of skillCatalogForRole.value) {
      const usable = isSkillUsable(s);
      const reason = !s.available ? s.disabledReason || '依赖模块未开启' : !s.enabled ? '技能已停用' : '';
      skillRows.push({
        id: `skill-${s.id}`,
        kind: 'action',
        tile: s.tile,
        tileCls: skillTileCls(s.id),
        label: s.name,
        sub: usable ? s.desc : reason,
        tag: usable ? '本条生效' : s.available ? '已停用' : '不可用',
        title: usable ? `插入技能「${s.name}」：仅本条消息生效` : `${s.name} 暂不可用：${reason}`,
        disabled: !usable,
        run: () => selectMentionSkill(s.id)
      });
    }
  }
  groups.push({ key: 'skill', label: '技能', rows: skillRows });
  // 两态：输入区为空时展示快捷能力；聊天中已输入文字则收起（动态分组，空组不渲染）
  if (!draft.value.trim()) {
    groups.push({
      key: 'quick',
      label: '快捷能力',
      rows: quickAbilities(missionOn.value).map((q) => ({
        id: 'quick-' + q.id,
        kind: 'action' as const,
        tile: q.tile,
        tileCls: q.tileCls,
        label: q.label,
        sub: q.sub,
        run: () => quickSend(q.send)
      }))
    });
  }
  groups.push({
    key: 'ref',
    label: '引用',
    rows: [
      {
        id: 'ref-task',
        kind: 'action',
        icon: 'target',
        label: '引用任务',
        sub: '输入 @ 选择要聊的任务',
        run: () => startAt()
      }
    ]
  });
  return groups.filter((g) => g.rows.length > 0);
});
function flatAddRows(): AddRow[] {
  return addGroups.value.flatMap((g) => g.rows);
}
function addRowIndex(id: string): number {
  return flatAddRows().findIndex((r) => r.id === id);
}
function runAddRow(row: AddRow) {
  if (row.disabled || !row.run) {
    return;
  }
  if (row.id === 'ws-entry') {
    wsSub.value = true;
    addActive.value = 0;
    return;
  }
  if (row.id === 'ws-back') {
    wsSub.value = false;
    addActive.value = 0;
    return;
  }
  addOpen.value = false;
  addActive.value = 0;
  wsSub.value = false;
  row.run();
}
function addRowNodes(): HTMLElement[] {
  return Array.from(addpopRef.value?.querySelectorAll<HTMLElement>('[data-add-row]:not([disabled])') ?? []);
}
function moveAdd(delta: number) {
  const nodes = addRowNodes();
  if (!nodes.length) {
    return;
  }
  const activeEl = document.activeElement as HTMLElement | null;
  let idx = activeEl ? nodes.indexOf(activeEl) : -1;
  if (idx === -1) {
    idx = delta > 0 ? 0 : nodes.length - 1;
  } else {
    idx = Math.min(nodes.length - 1, Math.max(0, idx + delta));
  }
  const rowId = nodes[idx]?.getAttribute('data-add-row') ?? '';
  addActive.value = Math.max(0, addRowIndex(rowId));
  nodes[idx]?.focus();
}
function closeAddPop(refocus = false) {
  addOpen.value = false;
  addActive.value = 0;
  wsSub.value = false;
  if (refocus) {
    nextTick(() => addBtnRef.value?.focus());
  }
}
/** Q12：按输入区真实位置计算上下翻转与视口限高（side=top / sideOffset=0） */
function syncAddPosition() {
  const rect = boxEl.value?.getBoundingClientRect();
  if (!rect) {
    return;
  }
  const spaceAbove = Math.max(0, rect.top - 8);
  const spaceBelow = Math.max(0, window.innerHeight - rect.bottom - 8);
  const side = choosePopupSide(spaceAbove, spaceBelow);
  addBelow.value = side === 'below';
  addMaxHeight.value = popupMaxHeight(side === 'below' ? spaceBelow : spaceAbove);
}
function syncCmdPosition() {
  const rect = boxEl.value?.getBoundingClientRect();
  if (!rect) {
    return;
  }
  const spaceAbove = Math.max(0, rect.top - 8);
  const spaceBelow = Math.max(0, window.innerHeight - rect.bottom - 8);
  const side = choosePopupSide(spaceAbove, spaceBelow);
  cmdBelow.value = side === 'below';
  cmdMaxHeight.value = popupMaxHeight(side === 'below' ? spaceBelow : spaceAbove);
}

/* 业务批7 Q2：积分并入会话状态卡（独立胶囊下线）——订阅租户状态卡首行切「本周积分」 */
const creditSummary = ref<CreditSummaryVO | null>(null);
const creditSub = computed(() => creditSummary.value?.subscribed === true);
const creditWeeklyLeft = computed(() => Math.max(0, (creditSummary.value?.weeklyCap ?? 0) - (creditSummary.value?.weeklyUsed ?? 0)));
const creditWindowLeft = computed(() => Math.max(0, (creditSummary.value?.windowCap ?? 0) - (creditSummary.value?.windowUsed ?? 0)));
/** 业务批7 Q2 终版（2026-10-14 拍板）：迷你卡剩余%与加油包显隐——5小时窗→周池→加油包（有余额才显示） */
const creditWeeklyLeftPct = computed(() => {
  const cap = creditSummary.value?.weeklyCap ?? 0;
  return cap > 0 ? Math.min(100, Math.round((creditWeeklyLeft.value / cap) * 100)) : 0;
});
const creditWindowLeftPct = computed(() => {
  const cap = creditSummary.value?.windowCap ?? 0;
  return cap > 0 ? Math.min(100, Math.round((creditWindowLeft.value / cap) * 100)) : 0;
});
const creditTankShow = computed(() => (creditSummary.value?.tankBalance ?? 0) > 0);

/* 额度三级管控批（2026-11-26 / Q8=3 + Q11=1）：个人今日积分额度
   —— 后端只在积分模式下下发这四个字段；-1 = 不限（越过套餐档，Q20=1） */
const creditLimit = ref<number | null>(null);
const creditLimitSource = ref<string | null>(null);
const creditUsedToday = ref<number | null>(null);
/** 今日积分上限是否「不限」 */
const creditUnlimited = computed(() => (creditLimit.value ?? 0) < 0);
/** 旧页「我的今日 剩 X / 上限」：保持旧口径，不被 Q4 夹取/剩余百分比影响 */
const legacyCreditPersonalLeft = computed(() => {
  if (creditLimit.value == null || creditUsedToday.value == null) return null;
  if (creditUnlimited.value) return null;
  return Math.max(0, creditLimit.value - creditUsedToday.value);
});
/** 「我的今日 剩 X / 上限」——只剩百分比也行，但 Q8 明确要求写「剩多少」 */
const creditUsedSafe = computed(() => {
  const used = creditUsedToday.value;
  const cap = creditLimit.value;
  if (used == null || cap == null || creditUnlimited.value) return used;
  // 账本异常（负数 / 超过上限）时只展示夹取后的值，避免「剩 110 / 100」「已花 -10」
  return Math.min(cap, Math.max(0, used));
});
const creditPersonalLeft = computed(() => {
  if (creditLimit.value == null || creditUsedToday.value == null) return null;
  if (creditUnlimited.value) return null;
  return Math.max(0, creditLimit.value - (creditUsedSafe.value ?? 0));
});
/** 上限哪来的（Q8 补条件：不写，管理员第一句就是「为什么他是 50，我设的是 100」） */
const creditSourceLabel = computed(() => {
  switch (creditLimitSource.value) {
    case 'personal':
      return '个人单独设的';
    case 'tenant':
      return '企业默认';
    case 'plan':
      return '套餐建议值';
    case 'platform':
      return '平台兜底';
    default:
      return '';
  }
});
/** 旧页今日积分进度条百分比：保持「已用」口径（不限时 0） */
const legacyCreditPersonalPct = computed(() => {
  const cap = creditLimit.value ?? 0;
  if (cap <= 0 || creditUsedToday.value == null) return 0;
  return Math.min(100, Math.round((creditUsedToday.value / cap) * 100));
});
/** 工作台今日积分进度条百分比：与公司池一致按「剩余」画（null 账本显示 --、条留空） */
const creditPersonalPct = computed(() => {
  if (creditUnlimited.value) return 100;
  const cap = creditLimit.value ?? 0;
  const used = creditUsedSafe.value;
  if (cap <= 0 || used == null) return 0;
  const left = Math.max(0, cap - used);
  return Math.min(100, Math.max(0, Math.round((left / cap) * 100)));
});
/** 管理员才看得到公司池那两条（Q11=1）——成员只看得到自己的今日额度 */
const canSeeCompanyPool = computed(() => checkPermi(['smartdock:aicredit:list']));
/** 明细入口直达「租户管理→积分套餐」流水页（学 WorkBuddy 的明细入口） */
const router = useRouter();
/** k3 P1-2：明细页菜单(menu 11940)只授租户管理员/超管——订阅租户普通成员没有该路由，
 * 无权限不渲染死入口（点了落 catch-all 404）；P2-6：role=button+tabindex 键盘可达 */
const creditLedgerPerm = checkPermi(['smartdock:aicredit:list']);
function goCreditLedger() {
  void router.push('/tenant/ai-credit');
}
const fmtCredit = (n?: number | null) => Number(n || 0).toLocaleString('zh-CN');
// 扣费口径（三审 dspro P2-3）：徽标/池条/哨兵点一律按 billingMode（status 权威值=真在扣哪本账）。
// 旧 billingCredits（billingMode==='credits' || creditSub）在「已切 WALLET 但订阅仍在有效期内」
// 时仍亮"积分订阅"徽标+冻结池条——与积分套餐页 Q8 引导条「当前按钱包扣费」当场互相打脸。
// creditSub（订阅仍有效）保留给"订阅资格"类判断，不再当扣费事实用。
async function refreshCredit() {
  try {
    const res = (await getMyCreditSummary()) as unknown as { data?: { summary?: CreditSummaryVO } };
    const d = (unwrap<Record<string, unknown>>(res) || {}) as unknown as { summary?: CreditSummaryVO };
    creditSummary.value = d.summary ?? null;
  } catch {
    /* 未订阅/接口不可达：状态卡保持非积分分支 */
  }
}
/**
 * R5：积分落账补偿刷——后端 DEDUCT 在 RUN_FINISHED 后 ~2-4s 才提交（record 走流
 * doFinally+enricher 收尾链），环的 1.8s 补刷实测仍读旧值，积分行再加一档 5.5s
 * 兜底；句柄清理与 ringRefetchTimer 同族（登出后回调 401 幽灵框）。
 */
let creditRefetchTimer: ReturnType<typeof setTimeout> | null = null;
function scheduleCreditRefetch() {
  if (creditRefetchTimer) {
    clearTimeout(creditRefetchTimer);
  }
  creditRefetchTimer = setTimeout(() => {
    creditRefetchTimer = null;
    if (amActive() && !billingClosed.value && creditSub.value) {
      void refreshCredit();
    }
  }, 5500);
}

let statusSeq = 0;
async function refreshStatus() {
  // 批A-1 回修：请求序号 + 会话守卫——慢响应回来时若已切会话或被更新一轮覆盖，
  // 整包丢弃（环读数/触发线不得挂到别的会话头上，与 refreshChoice 的 choiceSeq 同款）
  const seq = ++statusSeq;
  const threadAtCall = props.state.threadId;
  try {
    const res = (await getAssistantStatus(threadAtCall || undefined)) as unknown as {
      data?: {
        dailyRoundLimitPerUser?: number;
        turnsUsedToday?: number;
        remainingTurnsToday?: number;
        contextTokens?: number | null;
        compactionTriggerTokens?: number | null;
        quotaDisabled?: boolean;
        billingEnabled?: boolean;
        billingMode?: 'credits' | 'wallet';
        sessionCacheHitRate?: number | null;
        sessionCacheHitRequests?: number;
        cacheHitRateToday?: number | null;
        compactionBeforeTokens?: number | null;
        compactionAfterTokens?: number | null;
        compactionAtMs?: number | null;
        compactionCount?: number;
      };
    };
    if (seq !== statusSeq || props.state.threadId !== threadAtCall) {
      return;
    }
    const d = unwrap<Record<string, unknown>>(res);
    // 平台转向 §3.4.5：计费模块关着（缺字段 = 旧后端 / 开着）
    billingClosed.value = d?.billingEnabled === false;
    // R5：积分快照与状态同轮拉取（未订阅静默隐藏 pill；失败不影响环）。
    // 平台转向：计费关着时不发 /ai-credit/my-summary（billing 模块接口会回 403，被全局空态误盖）
    if (amActive() && !billingClosed.value) void refreshCredit();
    // 业务批7 Q1：计费模式；Q9：缓存命中只显本会话（今日口径字段后端仍下发，仅排错参考不进 UI）
    billingMode.value = d?.billingMode === 'credits' ? 'credits' : 'wallet';
    sessionCacheHitRate.value = typeof d?.sessionCacheHitRate === 'number' ? d.sessionCacheHitRate : null;
    sessionCacheHitRequests.value = typeof d?.sessionCacheHitRequests === 'number' ? d.sessionCacheHitRequests : 0;
    // Q11：今日平均（样本<3 后端 null → 显示层退本会话值）
    cacheHitRateToday.value = typeof d?.cacheHitRateToday === 'number' ? d.cacheHitRateToday : null;
    if (d?.dailyRoundLimitPerUser) {
      limit.value = Number(d.dailyRoundLimitPerUser);
    }
    if (typeof d?.turnsUsedToday === 'number') {
      used.value = d.turnsUsedToday;
    } else if (typeof d?.remainingTurnsToday === 'number') {
      used.value = Math.max(0, limit.value - d.remainingTurnsToday);
    }
    // 额度三级管控批（2026-11-26 / Q8=3）：个人今日积分额度——只在积分模式下后端才下发。
    // 缺字段一律置 null（不是 0：「--」比谎报「今天花了 0」诚实）
    creditLimit.value = typeof d?.creditLimit === 'number' ? d.creditLimit : null;
    creditLimitSource.value = typeof d?.creditLimitSource === 'string' ? d.creditLimitSource : null;
    creditUsedToday.value = typeof d?.creditsUsedToday === 'number' ? d.creditsUsedToday : null;
    const prevCtx = ctxTokens.value;
    ctxTokens.value = typeof d?.contextTokens === 'number' ? d.contextTokens : null;
    // 批A-1 回修：后端实算触发线优先（本地公式仅兜底；旧后端未下发时字段缺省）
    serverTriggerTokens.value = typeof d?.compactionTriggerTokens === 'number' ? d.compactionTriggerTokens : null;
    // 批A-1：自动压缩检测——同一会话上下文占用大幅回落（>4000 且不足原值 7 成）
    // 几乎只可能是压缩发生。通知宿主重拉历史，「已压缩」分隔条随历史重建出现。
    if (prevCtx !== null && ctxTokens.value !== null
        && prevCtx - ctxTokens.value > 4000 && ctxTokens.value < prevCtx * 0.7) {
      emit('compacted');
    }
    // R1（回修 P1-2/dsflash P2）：禁用态在此统一置/清——refreshStatus 在抽屉/全屏/会话页
    // 三宿主的挂载、active 激活、发送收尾三时机都会跑，管理员恢复后 banner 能被真正清掉。
    // state 是 getAssistant() 池化的共享响应式单例（有意架构，抽屉/会话页同源），定点豁免
    // no-mutating-props：横幅语义本就属于会话单例而非组件私有
    if (d?.quotaDisabled) {
      // eslint-disable-next-line vue/no-mutating-props
      props.state.banner = 'disabled';
    } else if (props.state.banner === 'disabled') {
      // eslint-disable-next-line vue/no-mutating-props
      props.state.banner = '';
    }
  } catch {
    /* 状态不可达：环保持上次值 */
  }
}

/* ===== 作用域集成（Q2/Q3/Q7）：切换作用域/身份时保存旧格草稿、切新格重读草稿/思考档/模型 pin，
 * 清旧格技能提及并重载技能目录、状态、配额与模型选择；旧在途响应由 epoch 丢弃 ===== */
function handleScopeChange() {
  // Q10-05：换作用域前先把当前会话的附件 / 胶囊 / 引用存回原格槽位，再切到新身份对应槽位
  const hadEditBuffer = editBufferActive;
  if (hadEditBuffer) {
    // Q8 审阅回修 D-03：编辑态换作用域 = 退出编辑，暂存整套写回原格（不丢字）
    dropEditBufferToOrigin(false);
  } else {
    saveCurrentSlot();
  }
  scopeTick.value += 1;
  restoreSlot(convSlotKey(), props.state.threadId);
  const nextIdentity = identityFromUser(userStore);
  const nextScope = getActiveScope();
  if (!hadEditBuffer) {
    try {
      writeDraft(draftCell.identity, draftScope, draft.value, draftCell.scope);
    } catch {
      /* 草稿落盘失败不阻断切换 */
    }
  }
  draftCell = { identity: nextIdentity, scope: nextScope };
  draft.value = readDraft(nextIdentity, draftScope, nextScope);
  resetHistoryNav();
  promptHistoryCacheKey = '';
  addConvRows.value = [];
  addConvFetchedAt = 0;
  thinkLevel.value = readThinkLevel();
  mentionChips.value = [];
  skillTrigger.value = null;
  resetSkillCatalog();
  initFavsScope(nextIdentity, nextScope);
  reloadFavs();
  readPin();
  void loadSkillCatalog();
  if (amActive()) void refreshStatus();
  void refreshChoice();
  void refreshCredit();
}
const offScopeChange = subscribeScopeChange(handleScopeChange);

/* ===== 批A-1（2026-10-22 拍板 Q2-A）：手动压缩通道整体删除 =====
 * 原「打包前文」按钮与 /压缩 命令已下线——压缩只由后端中间件按模型窗口派生阈值自动触发。
 * 前端只读展示「已用 / 窗口」两个数（2026-11-09 Q4 甲：自动压缩位置只在条上给一道刻度），
 * 压缩后由上下文回落自动感知。 */
onMounted(() => {
  // Q15：旧会话级技能 localStorage 键一次性清理（迁移到消息级提及）
  try {
    removeLegacySkillKeys(localStorage);
  } catch {
    /* 存储不可用忽略 */
  }
  if (amActive()) void refreshStatus();
  // Q12：目录异步加载（4 行骨架 / 空态 / 失败重试由模板态呈现）
  void loadSkillCatalog();
});
/** step5 P1-2：1.8s 补刷定时器须存句柄+卸载清理——不清理时登出后回调仍发请求，
 *  命中 request.ts 401 全局处理弹「登录状态已过期」幽灵确认框 */
let ringRefetchTimer: ReturnType<typeof setTimeout> | null = null;
watch(
  () => props.state.sending,
  (v, old) => {
    if (old && !v && amActive()) {
      refreshStatus();
      invalidateCtxBreakdown();
      // 业务批7 Q10：答完随状态一起重拉模型选择——管理端改默认模型后，输入条显示不再
      // 要整页强刷才更新（modelChoice 原本只在挂载/抽屉重开时拉取）
      void refreshChoice();
      // R5：积分胶囊的独立补偿档（环 1.8s + 积分 5.5s，见 scheduleCreditRefetch 注释）
      scheduleCreditRefetch();
      // 批B B2：答完即刷+1.8s 补刷——消息落库（含 total_tokens）在 RUN_FINISHED 后异步，
      // 首刷可能读到旧值（批5 追问侧车同款时序坑）；重触发先清旧定时器防叠加
      if (ringRefetchTimer) {
        clearTimeout(ringRefetchTimer);
      }
      ringRefetchTimer = setTimeout(() => {
        ringRefetchTimer = null;
        if (amActive()) {
          void refreshStatus();
          invalidateCtxBreakdown();
        }
      }, 1800);
    }
  }
);
// 批B B2：切会话即按新 threadId 重拉上下文占用（环分子换会话）；
// step5 P2-4：进入即清旧值——响应回来前的 1 个 RTT 窗口不再闪现旧会话读数，
// 失败时旧值也不会永久挂在新会话上
watch(
  () => props.state.threadId,
  () => {
    ctxTokens.value = null;
    serverTriggerTokens.value = null; // 批A-1 回修：旧会话的后端触发线不带入新会话（响应回来前的窗口也不闪旧线）
    // Q15：技能是消息级 chip，切会话/新会话清空未发送提及（不继承上一轮/上一会话）
    mentionChips.value = [];
    skillTrigger.value = null;
    // 业务批7 Q10：切会话/新会话重拉模型选择——新开对话显示的默认模型不再停留旧快照
    void refreshChoice();
    if (amActive()) {
      void refreshStatus();
    }
  }
);
// H9：隐身抽屉转可见（打开/转全屏）补拉一次余量+附件，打开即见最新态
watch(
  () => props.active,
  (v) => {
    if (v !== false) {
      void refreshStatus();
      void refreshAttachments();
    }
  }
);

/** 占位轮换（5s；有字/生成中停） */
const phIdx = ref(Math.floor(Math.random() * 3));
let phTimer: ReturnType<typeof setInterval> | null = null;
onMounted(() => {
  phTimer = setInterval(() => {
    if (draft.value === '' && !props.sending) {
      phIdx.value += 1;
    }
  }, 5000);
});
onBeforeUnmount(() => {
  uninstallDraftGuard();
  offScopeChange();
  stopAttachPolling();
  if (phTimer) {
    clearInterval(phTimer);
  }
  if (autoPopTimer) {
    clearTimeout(autoPopTimer);
  }
  // 批4回修（glm53 P2-3）：零命中回查 timer 同族清理——不清则卸载后 400ms 内仍发一次
  // mentionTasks，token 已失效时命中 request.ts 401 弹「登录状态已过期」幽灵框（step5 P1-2 同族）
  cancelKwFallback();
  if (ringRefetchTimer) {
    clearTimeout(ringRefetchTimer);
  }
  if (creditRefetchTimer) {
    clearTimeout(creditRefetchTimer);
  }
  document.removeEventListener('mousedown', onDocMdown);
});

/** ➕面板/自主权弹层/思考弹层/模型弹层点外关闭（原型 addPopToggle/autoPop/thinkPop 的 document mousedown 口径） */
function onDocMdown(e: MouseEvent) {
  const t = e.target as HTMLElement;
  const host = addpopRef.value;
  // 点在面板外且不在 ➕/🧠 钮上（钮自身的 click 会 toggle，先关再开会闪）→ 全收
  if ((addOpen.value || autoPopOpen.value) && !host?.contains(t) && !autoPopRef.value?.contains(t) && !t.closest('.bicon')
      && !t.closest('.modewrap')) {
    addOpen.value = false;
    autoPopOpen.value = false;
  }
  if (comboPopOpen.value && !t.closest('.combowrap')) {
    comboPopOpen.value = false;
    comboLockedWidth.value = null;
  }
  // step5 P2-5：环卡同口径点外收（钮自身 click 会 toggle，只拦外部点击）
  if (ringCardOpen.value && !t.closest('.ring-btn')) {
    ringCardOpen.value = false;
  }
}
onMounted(() => {
  document.addEventListener('mousedown', onDocMdown);
});

/**
 * 宿主列宽档位（2026-10-11 用户拍板：宽屏空白优化，答案区+聊天框同步加宽）。
 * 单一真源：本组件常驻所有宿主（会话页/抽屉全屏/抽屉），根的父层即 StatPanel
 * 认定的同一宿主——在此观测宿主宽并写 `--dcs-col-max`，五处 max-width 消费者
 * （本组件 .box+四条卡片行、MsgFlow 内容块）全部读变量，同步是结构保证。
 * · 单档：宿主 ≥1380 才把帽从 900 提到 1080（1380=24+1080+14+248+14，面板展开态
 *   最坏 248 也放得下不叠列，预览注入实测）；中屏/抽屉窄宿主完全不动。
 * · 抽屉（非 full）样式不引用本变量，写了也无消费者，天然豁免。
 * · 抽屉↔全屏是不同 v-if 子树=重挂载，onMounted 重新接新宿主，无观测残影。
 */
const rootEl = ref<HTMLElement | null>(null);
const COL_STEP_HOST_W = 1380;
let colHostObserver: ResizeObserver | null = null;
let colHostEl: HTMLElement | null = null;
/** 列宽唯一写入口：colMax 显式值优先（工作台草稿 720 / 有轮次 856），否则按宿主宽爬档 */
function applyColMax(host: HTMLElement, w: number) {
  if (props.colMax) {
    host.style.setProperty('--dcs-col-max', `${props.colMax}px`);
    return;
  }
  if (w >= COL_STEP_HOST_W) {
    host.style.setProperty('--dcs-col-max', '1080px');
  } else {
    host.style.removeProperty('--dcs-col-max');
  }
}
onMounted(() => {
  const host = rootEl.value?.parentElement ?? null;
  if (!host) {
    return;
  }
  colHostEl = host;
  // 首帧就写：colMax 是显式值，不依赖宿主宽；观测器首回调之前的空白期不能先按 900 渲染
  applyColMax(host, 0);
  if (typeof ResizeObserver === 'undefined') {
    return;
  }
  colHostObserver = new ResizeObserver((entries) => {
    // borderBox 口径（同 StatPanel：宿主 padding 变化不算宽变，防让位反馈环）
    const b = entries[0]?.borderBoxSize;
    const single = Array.isArray(b) ? b[0] : b;
    const w = single?.inlineSize ?? entries[0]?.contentRect.width ?? 0;
    applyColMax(host, w);
  });
  colHostObserver.observe(host, { box: 'border-box' });
});
// 宿主可能原地切换形态（同一实例 v-show 保活）：colMax 变化时立即重写/归还
watch(
  () => props.colMax,
  () => {
    if (colHostEl) {
      applyColMax(colHostEl, colHostEl.getBoundingClientRect().width);
    }
  }
);
onBeforeUnmount(() => {
  colHostObserver?.disconnect();
  colHostEl?.style.removeProperty('--dcs-col-max');
  colHostEl = null;
});

/** BN-1 原型口径反转：欢迎卡在场时隐藏，开聊后显示（原实现空会话显示=反了） */
/** Q5-B：建议 chips 只在空会话出现；一开聊（有轮次或队列）就隐藏，不常驻占位 */
const chipsVisible = computed(() => props.state.turns.length === 0 && props.state.queue.length === 0);
const showChips = computed(() => chipsVisible.value);
/** B2（2026-12-16）：会话加载历史期间禁发（状态由宿主的 opening 守卫维护） */
const opening = computed(() => props.state.opening === true);
/** Q13：资料上传中禁发（避免首条消息与草稿会话创建/附件登记并发抢跑）；按钮 title 说明原因 */
/* ===== Q8 消息编辑（板 20261227 Q8 ★ 方案 1）：底栏编辑条 ===== */
const edit = computed(() => props.state.editing ?? null);
const editSending = computed(() => !!props.state.editing?.submitting);
/** 「同时重置文件」能不能勾：后端声明支持且没有不安全文件才放行；禁用时带一句原因 */
const rewindOpt = computed(() =>
  workspaceRewindOption({
    preflight: props.state.editing?.preflight ?? null,
    loading: props.state.editing?.preflightLoading,
    error: props.state.editing?.preflightError
  })
);
/** 默认不勾；勾选框禁用时勾不上 */
const rewindChecked = computed({
  get: () => props.state.editing?.workspaceMode === 'rewind',
  set: (v: boolean) => {
    const e = props.state.editing;
    if (e && !rewindOpt.value.disabled) {
      e.workspaceMode = v ? 'rewind' : 'preserve';
    }
  }
});
const editCanSend = computed(() => {
  if (!props.state.editing) return true;
  return !editSending.value && canSubmitEdit({
    text: draft.value.trim(),
    attachmentCount: uploadCapsules.value.filter((c) => c.phase === 'ready').length + attachments.value.length + editAttachments.value.length,
    quoteCount: fileQuotes.value.length
  });
});
const canSend = computed(() => !opening.value && !props.blocked && !uploadBusy.value && (props.state.editing ? editCanSend.value : draft.value.trim().length > 0));
/** Q14 单按钮：生成中且没在打字才显示「停止」；一打字立刻变回排队——不然想排队却把回答停了 */
const stopMode = computed(() => !opening.value && props.sending && draft.value.trim() === '');
const phPool = computed(() => composerHints(missionOn.value));
const placeholder = computed(() => {
  if (opening.value) {
    return OPENING_BLOCKED_MSG;
  }
  if (props.sending) {
    return '想接着问？先存这儿，不会丢…';
  }
  return phPool.value[phIdx.value % phPool.value.length];
});
/**
 * 悬停预填的「灰字幽灵」层（2026-11-04 用户反馈：学 WorkBuddy 的灰色半透明感觉）：
 * 悬停技能卡时把整句写进 placeholder——天然半透明灰、真值仍为空（发不出去），
 * 点卡片才 setDraft 变真文本。占位层不碰 value，也就不存在"冲掉用户输入"。
 */
const ghostText = ref<string | null>(null);
function setGhostText(t: string | null) {
  ghostText.value = t;
}
// 原型 syncThinkBtn：title=思考程度：{档名}（换 THINK 副句后保持按钮 title 口径不变）
const thinkTitle = computed(() => `思考程度：${THINK[thinkLevel.value].label}`);
const sendTitle = computed(() =>
  opening.value
    ? OPENING_BLOCKED_MSG
    : uploadBusy.value
      ? '资料还在上传，完成后可发送'
      : props.sending
        ? '排队——答完自动发出'
        : canSend.value
          ? `发送（${prefs.value.sendKey === 'ctrl-enter' ? 'Ctrl+Enter' : 'Enter'}）`
          : '先输入内容'
);

function pickChip(p: string) {
  draft.value = p;
  taRef.value?.focus();
}
function quickSend(q: string) {
  // B2：加载历史期间快捷发送同样拦截（不给旧 threadId 发出去的机会）
  if (shouldBlockSendForOpening(props.state.opening)) {
    pushToast(OPENING_BLOCKED_MSG, 'info');
    return;
  }
  addOpen.value = false;
  const fwd = fwdProps();
  mentionChips.value = [];
  skillTrigger.value = null;
  closeCmd();
  emit('send', q, '', fwd);
}
function startAt() {
  addOpen.value = false;
  draft.value = '@';
  nextTick(() => {
    taRef.value?.focus();
    syncCmd();
  });
}

/** 请求级标记（forwardedProps 通道：思考档位/模型自选/本条消息技能） */
function fwdProps(): Record<string, unknown> {
  const fwd: Record<string, unknown> = { thinkTier: THINK[thinkLevel.value].tier };
  // 批7 Q12-④：本会话 pin 了模型就逐请求上行（后端 resolver 链第一优先级；开关关/行失效自动回退）
  if (choiceOn.value && modelPin.value) {
    fwd.modelConfigId = modelPin.value;
  }
  // Q15：技能只随本条消息上行 mentionedSkillIds；发送后清空，下一条不继承
  Object.assign(fwd, mentionFwd(mentionChips.value.map((s) => s.id)));
  return fwd;
}

/** Q15：IME 组合态标记——组合输入中的 $ / ￥ 半成品不触发技能面板，组合结束再同步 */
let composing = false;
function onCompositionStart() {
  composing = true;
}
function onCompositionEnd() {
  composing = false;
  syncCmd();
}
function onInput() {
  autoGrow();
  if (historyNav.index >= 0) resetHistoryNav();
  if (composing) {
    return;
  }
  syncCmd();
}
function autoGrow() {
  const ta = taRef.value;
  if (ta) {
    ta.style.height = 'auto';
    ta.style.height = Math.min(ta.scrollHeight, 160) + 'px';
  }
}
/**
 * Q11-1（2026-12-15 拍板）：三段文字按钮选档——选完保持面板打开；不弹逐档 toast（改了会烦），
 * 只落盘 + 高亮/说明行同步变化。
 */
function setThinkLevel(i: number) {
  if (i === thinkLevel.value) {
    return;
  }
  const next = Math.max(0, Math.min(THINK.length - 1, i));
  thinkLevel.value = next;
  try {
    localStorage.setItem(thinkLevelKey(), String(next));
  } catch {
    /* 存储不可用忽略 */
  }
}

/* ---- 批7 Q5 消费端+Q12-④：用户侧模型自选（按会话记住）+思考档按能力显隐 ---- */
const modelChoice = ref<AssistantModelChoice | null>(null);

const choiceOn = computed(() => modelChoice.value?.allowUserSwitch === '1' && (modelChoice.value?.options?.length ?? 0) > 0);
/** Q2-1（2026-12-31 拍板）：允许自选但可选清单为空（白名单里的模型都缺价/停用）→ 显示空态卡；自选关不显示 */
const choiceEmpty = computed(() => modelChoice.value?.allowUserSwitch === '1' && (modelChoice.value?.options?.length ?? 0) === 0);
/** G2 问题② + Q3-A：自选关时只读徽标；默认缺失但用过模型 → 显示「上次使用」。 */
const lastUsedConfigId = computed(() => {
  const v = modelChoice.value?.lastUsedConfigId;
  return v == null || v === '' ? null : String(v);
});
const lastUsedModelName = computed(() => modelChoice.value?.lastUsedModelName ?? '');
const defaultBadgeOn = computed(
  () => !choiceOn.value && !!(modelChoice.value?.defaultModelName || lastUsedModelName.value)
);
const defaultBadgeLabel = computed(() => modelChoice.value?.defaultModelName || lastUsedModelName.value || '');
/** 三审回修（dspro P2-④）+ Q3-A：title 四态——默认行不可用 / 未设置默认沿用上次 /
 *  无设置行（平台默认兜底）/ 管理员真设置过，各自成话，不再一律归因「管理员设置」误导排障 */
const defaultBadgeTitle = computed(() => {
  const name = defaultBadgeLabel.value;
  if (modelChoice.value?.defaultSelectable === false) {
    return `管理员设置的默认模型当前不可用，实际使用 ${name}，请联系管理员处理`;
  }
  if (!modelChoice.value?.assistantDefaultConfigId) {
    if (lastUsedModelName.value) {
      return `未设置默认模型，当前沿用上次使用的模型（${name}）；首次使用请先选择一个模型`;
    }
    return `当前跟随平台默认模型（${name}），如需更换请联系管理员设置默认模型`;
  }
  return `当前使用管理员设置的默认模型（${name}），更换请联系管理员`;
});
const modelOptions = computed(() => modelChoice.value?.options ?? []);
/**
 * 批B 三审 P1：模型选项按厂商 find-or-create 累积分组（同 admin 页算法）。
 * 原相邻比较法要求数据源按 provider 排序，options 实际按 is_default/更新时间排——
 * 厂商交错时会重复组头；组头模板里已移出按钮独立成行，点组名不再误选组首模型。
 */
const groupedModelOptions = computed(() => {
  const groups: Array<{ provider: string; label: string; options: Array<(typeof modelOptions.value)[number]> }> = [];
  for (const o of modelOptions.value) {
    let g = groups.find((x) => x.provider === String(o.provider));
    if (!g) {
      g = { provider: String(o.provider), label: o.providerName || String(o.provider), options: [] };
      groups.push(g);
    }
    g.options.push(o);
  }
  return groups;
});

/* ---- 2026-12-09 Q2-1（ZCode 源码同构）：厂商行/子菜单 + 模型搜索 + 视觉徽标 ----
   面板顺序与词条照源码 ModelConfigSelect / ComposerProviderMenu / ComposerModelMenu；
   本仓差异：① 无 Ctrl+T（浏览器保留键，不画假快捷键）；② 不显示单价/钥匙轮播（后端不再下发价格行，
   连接钥匙由运行时自己轮询）。 */
const pickerQuery = ref('');
const providerMenuOpen = ref(false);
const viewProvider = ref('');
const pickerRef = ref<HTMLElement | null>(null);
const pickerSearchRef = ref<HTMLInputElement | null>(null);
const comboTriggerRef = ref<HTMLElement | null>(null);
const providerSide = ref<'right' | 'left'>('right');
const effortHover = ref(-1);
/** Q10/Q11：打开前测量触发钮宽度并锁死（max(原宽, 8rem)），防文案切换引发布局跳动 */
const comboLockedWidth = ref<number | null>(null);
const comboTriggerStyle = computed<Record<string, string> | undefined>(() =>
  comboLockedWidth.value != null ? { width: `${comboLockedWidth.value}px` } : undefined
);
const choiceLoading = ref(false);
const choiceError = ref(false);
let providerHoverOpened = false;
const viewProviderLabel = computed(
  () => groupedModelOptions.value.find((g) => g.provider === viewProvider.value)?.label || ''
);
/** 当前视图厂商的模型；搜索只筛当前厂商（Q3 拍板「只搜当前供应商」），空态「未找到匹配模型」 */
const pickerModels = computed(() => filterPickerModels(modelOptions.value, pickerQuery.value, viewProvider.value));
/** 视觉徽标：只认能力目录（match 接口 supportsImage），目录没数据/失败一律不显示（不猜） */
const visionMap = reactive<Record<string, 'yes' | 'no'>>({});
function visionKeyOf(o: { provider?: unknown; modelName?: unknown }): string {
  return `${o.provider}|${o.modelName}`;
}
function visionOn(o: { provider?: unknown; modelName?: unknown }): boolean {
  return visionBadgeOn(visionMap[visionKeyOf(o)]);
}
async function ensureVision(o: { provider?: unknown; modelName?: unknown }) {
  const key = visionKeyOf(o);
  if (!o.provider || !o.modelName || visionMap[key]) {
    return;
  }
  visionMap[key] = 'no';
  try {
    const res: any = await matchAiCapability({ provider: String(o.provider), model: String(o.modelName) });
    const d = res?.data ?? res;
    if (d?.supportsImage === true) {
      visionMap[key] = 'yes';
    }
  } catch {
    /* 能力目录无数据=不显示 */
  }
}
watch(
  [comboPopOpen, viewProvider, pickerQuery],
  () => {
    if (!comboPopOpen.value) {
      return;
    }
    for (const o of pickerModels.value.slice(0, 40)) {
      void ensureVision(o);
    }
  },
  { immediate: false }
);
/** 子栏优先开右侧；右侧不足 276px（256 栏 + 8 间距 + 12 边距）翻左侧 */
function positionProviderMenu() {
  const rect = pickerRef.value?.getBoundingClientRect();
  const spaceRight = rect ? window.innerWidth - rect.right : window.innerWidth;
  providerSide.value = spaceRight >= 276 ? 'right' : 'left';
}
function focusProviderHeader() {
  pickerRef.value?.querySelector<HTMLElement>('.zprov')?.focus();
}
function providerRows(): HTMLElement[] {
  return Array.from(pickerRef.value?.querySelectorAll<HTMLElement>('[data-provider-row]') ?? []);
}
function focusFirstProvider() {
  providerRows()[0]?.focus();
}
function moveProvider(delta: number) {
  const rows = providerRows();
  if (!rows.length) {
    return;
  }
  const idx = rows.indexOf(document.activeElement as HTMLElement);
  rows[Math.min(rows.length - 1, Math.max(0, idx + delta))]?.focus();
}
function closeProviderMenu(restoreFocus = false) {
  providerMenuOpen.value = false;
  providerHoverOpened = false;
  if (restoreFocus) {
    focusProviderHeader();
  }
}
function openProviderMenuOnHover(event: PointerEvent) {
  // 触摸会补发鼠标事件。提前展开会让随后的点击落在二级页的返回按钮上。
  if (event.pointerType !== 'mouse' || providerMenuOpen.value || choiceLoading.value || !groupedModelOptions.value.length) {
    return;
  }
  positionProviderMenu();
  providerMenuOpen.value = true;
  providerHoverOpened = true;
}
function toggleProviderMenu() {
  if (providerMenuOpen.value) {
    // hover 已开时点击=把焦点送进列表，不再把用户刚看到的子栏关掉
    if (providerHoverOpened) {
      providerHoverOpened = false;
      focusFirstProvider();
      return;
    }
    closeProviderMenu(true);
    return;
  }
  positionProviderMenu();
  providerMenuOpen.value = true;
  providerHoverOpened = false;
  void nextTick(() => focusFirstProvider());
}
function openProviderMenuFromKeyboard() {
  if (!groupedModelOptions.value.length) {
    return;
  }
  if (!providerMenuOpen.value) {
    positionProviderMenu();
    providerMenuOpen.value = true;
  }
  void nextTick(() => focusFirstProvider());
}
function selectProviderView(provider: string) {
  viewProvider.value = provider;
  providerMenuOpen.value = false;
  providerHoverOpened = false;
  pickerQuery.value = '';
  focusProviderHeader();
}
const canManageModels = checkPermi(['smartdock:ai:add', 'smartdock:ai:edit']);
function goManageModels() {
  comboPopOpen.value = false;
  comboLockedWidth.value = null;
  pickerHintMode.value = 'normal';
  void router.push('/tenant/ai-config');
}
/** Q2-1：空态卡「去模型设置」——先关弹层，再跳设置页模型分节 */
function goModelSettings() {
  closeComboPop();
  void router.push('/agent/settings?s=model');
}
/** 滑杆点按/拖动：按 x 位置取最近档位（三档=三个圆点） */
function onEffortPointer(e: PointerEvent) {
  const rect = (e.currentTarget as HTMLElement).getBoundingClientRect();
  setThinkLevel(effortIndexFromPointer(e.clientX, rect.left, rect.width, THINK.length));
}
/** 悬停高亮档位 + 档位气泡（ZCode stop-tip 同款；触摸拖动不显示悬停气泡） */
function onEffortHover(e: PointerEvent) {
  if (e.pointerType === 'touch') {
    return;
  }
  const rect = (e.currentTarget as HTMLElement).getBoundingClientRect();
  effortHover.value = effortIndexFromPointer(e.clientX, rect.left, rect.width, THINK.length);
}
const effortHintLeft = computed(() => {
  const n = Math.max(1, THINK.length - 1);
  const ratio = effortHover.value < 0 ? 0 : effortHover.value / n;
  return `calc(14px + (100% - 28px) * ${ratio})`;
});
/** Q5-1：手选模型 pin——localStorage 按 租户+账号+范围 分键（无 threadId），新任务与刷新都沿用 */
const modelPin = ref<string | null>(null);
const defaultConfigId = computed(() => {
  const id = modelChoice.value?.assistantDefaultConfigId;
  return id != null ? String(id) : null;
});
/** Q4：当前生效模型是否就是管理员默认 / 默认模型是否可用（默认信息未拉到时不冒充可用） */
const currentIsDefaultModel = computed(() => {
  if (!defaultConfigId.value) {
    return false;
  }
  return !modelPin.value || modelPin.value === defaultConfigId.value;
});
const canUseDefaultModel = computed(() => {
  const mc = modelChoice.value;
  if (!mc || !defaultConfigId.value) {
    return false;
  }
  return mc.defaultSelectable !== false;
});
watch(
  [currentIsDefaultModel, canUseDefaultModel],
  () => {
    emit('model-state', {
      currentIsDefault: currentIsDefaultModel.value,
      canUseDefault: canUseDefaultModel.value
    });
  },
  { immediate: true }
);
/** Q4/Q5：选择器底部说明行模式与默认厂商名（拿不到就留空走通用指路，不编造） */
const pickerHintMode = ref<'normal' | 'switch'>('normal');
const defaultProviderLabel = computed(() => {
  const id = defaultConfigId.value;
  if (!id) {
    return '';
  }
  const hit = modelOptions.value.find((o) => String(o.configId) === id);
  return hit ? String(hit.providerName || hit.provider || '') : '';
});
const defaultInViewProvider = computed(() => {
  const id = defaultConfigId.value;
  if (!id || !viewProvider.value) {
    return false;
  }
  return modelOptions.value.some(
    (o) => String(o.configId) === id && String(o.provider ?? '') === viewProvider.value
  );
});
const pickerHintText = computed(() =>
  modelPickerHint({
    mode: pickerHintMode.value,
    hasPin: !!modelPin.value && modelPin.value !== defaultConfigId.value,
    defaultProviderLabel: defaultProviderLabel.value,
    defaultInView: defaultInViewProvider.value,
    viewProviderLabel: viewProviderLabel.value
  })
);
function rowTagOf(o: { configId: string | number }): ReturnType<typeof modelRowTag> {
  return modelRowTag(o.configId, defaultConfigId.value, modelPin.value);
}
/** 选中态（2026-12-17 去掉「跟随默认」行）：有 pin 认 pin；没 pin 认默认行，默认缺失时认生效兜底行 */
function isModelOn(o: { configId: string | number }) {
  if (modelPin.value) {
    return String(o.configId) === modelPin.value;
  }
  if (defaultConfigId.value) {
    return String(o.configId) === defaultConfigId.value;
  }
  return effectiveRow.value ? String(o.configId) === String(effectiveRow.value.configId) : false;
}
function modelPinKey(): string {
  return scopedAssistantKey('modelPin', identity.value, getActiveScope());
}
function readPin() {
  try {
    let raw = localStorage.getItem(modelPinKey());
    if (!raw) {
      const legacy = adoptLegacyModelPin(modelPinKey(), localStorage);
      if (legacy) {
        raw = legacy.pin;
        localStorage.setItem(modelPinKey(), legacy.pin);
        for (const key of legacy.legacyKeys) {
          localStorage.removeItem(key);
        }
      }
    }
    modelPin.value = raw;
  } catch {
    modelPin.value = null;
  }
  // pin 自愈：选中行已不在可用清单（停用/下架）→ 清除回跟随默认。
  // options 未加载（挂载早于 choice 请求返回）时 healModelPin 原样保留——refreshChoice 拉到清单后会再校验，
  // 防误删合法 pin（E2E 实证：threadId watch 的 readPin 先跑、options 仍空 → 合法 pin 被清）
  const healed = healModelPin(
    modelPin.value,
    modelOptions.value.map((o) => String(o.configId))
  );
  if (healed !== modelPin.value) {
    try {
      if (healed) {
        localStorage.setItem(modelPinKey(), healed);
      } else {
        localStorage.removeItem(modelPinKey());
      }
    } catch {
      /* 忽略 */
    }
    modelPin.value = healed;
  }
}
function pickModel(cid: string | null) {
  // 管理员关掉自选后列表是只读组头；这里再挡一道，避免旧渲染/键盘路径写 pin 和假切换提示
  if (!choiceOn.value) {
    return;
  }
  // 点默认模型这一行＝回到跟随默认（不再单独渲染「跟随默认」行，点默认行即可取消 pin）
  if (cid && defaultConfigId.value && cid === defaultConfigId.value) {
    cid = null;
  }
  const nextPin = nextModelPin(cid, defaultConfigId.value);
  modelPin.value = nextPin;
  try {
    if (nextPin) {
      localStorage.setItem(modelPinKey(), nextPin);
    } else {
      localStorage.removeItem(modelPinKey());
    }
  } catch {
    /* 忽略 */
  }
  const hit = nextPin ? modelOptions.value.find((o) => String(o.configId) === nextPin) : null;
  pushToast(hit ? `已切换：${hit.modelName}，新任务将沿用` : '已恢复跟随默认模型', 'ok');
  comboPopOpen.value = false;
  comboLockedWidth.value = null;
  providerMenuOpen.value = false;
  providerHoverOpened = false;
  pickerHintMode.value = 'normal';
  comboTriggerRef.value?.focus();
  void refreshCapability();
}
/** Q4：卡片「用默认模型再问一次」——清 pin 回到跟随管理员默认（不自行重发，由宿主接着发原问题） */
function switchToDefault() {
  pickModel(null);
}
/** 输入条弹层互斥（视觉席实证：档位弹层与＋面板能同时展开、叠层露半截） */
function closePops(keep: 'add' | 'auto' | 'combo' | null) {
  if (keep !== 'add') addOpen.value = false;
  if (keep !== 'auto') autoPopOpen.value = false;
  if (keep !== 'combo') {
    comboPopOpen.value = false;
    comboLockedWidth.value = null;
    pickerHintMode.value = 'normal';
  }
}
function toggleAddPop() {
  addOpen.value = !addOpen.value;
  if (addOpen.value) {
    closePops('add');
    addActive.value = 0;
    wsSub.value = false;
    void loadAddConversations();
    if (props.state.threadId && !filePanel.state.listLoaded && !filePanel.state.listError) {
      void filePanel.refreshList();
    }
    nextTick(() => {
      syncAddPosition();
    });
  }
}
/** 四项菜单约 260px 高：上方（滚动容器内）空间不够就向下弹——390 宽时按钮离顶只有 250px，会切掉「先问」 */
const autoBelow = ref(false);
function syncAutoDir() {
  nextTick(() => {
    const pop = autoPopRef.value;
    if (!pop) return;
    let box: HTMLElement | null = pop.parentElement;
    while (box) {
      const ov = getComputedStyle(box).overflowY;
      if (ov === 'auto' || ov === 'scroll' || ov === 'hidden') break;
      box = box.parentElement;
    }
    const top = box ? box.getBoundingClientRect().top : 0;
    autoBelow.value = pop.getBoundingClientRect().top < top + 4;
  });
}
function toggleAutoPop() {
  autoPopOpen.value = !autoPopOpen.value;
  if (autoPopOpen.value) {
    closePops('auto');
    autoBelow.value = false;
    syncAutoDir();
  }
}
/** 批 A Q9：合成键唯一入口；Q12 用真实空间判断上下翻转 */
const comboBelow = ref(false);
const comboMaxHeight = ref(0);
function syncComboDir() {
  const pill = comboTriggerRef.value;
  if (!pill) return;
  const rect = pill.getBoundingClientRect();
  if (!props.agentWorkspace) {
    comboBelow.value = choosePopupSide(rect.top, window.innerHeight - rect.bottom) === 'below';
    return;
  }
  // 工作台长型号会换行。优先向上放三行型号和档位，空间不够再取较宽裕的一侧。
  const clip = nearestClipBox(pill);
  const viewport = window.visualViewport;
  const top = viewport?.offsetTop ?? 0;
  const bottom = top + (viewport?.height ?? window.innerHeight);
  const header = pill.closest('.main')?.querySelector('.ag-main-hd:not(.is-draft)');
  const above = rect.top - Math.max(top, clip.top, header?.getBoundingClientRect().bottom ?? 0);
  const below = Math.min(bottom, clip.bottom) - rect.bottom;
  comboBelow.value = above < 300 && below > above;
  comboMaxHeight.value = Math.max(0, (comboBelow.value ? below : above) - 8);
}
watch(comboPopOpen, (open, _, onCleanup) => {
  if (!open || !props.agentWorkspace) return;
  const main = comboTriggerRef.value?.closest('.main');
  const viewport = window.visualViewport;
  main?.addEventListener('scroll', syncComboDir);
  window.addEventListener('resize', syncComboDir);
  viewport?.addEventListener('resize', syncComboDir);
  viewport?.addEventListener('scroll', syncComboDir);
  onCleanup(() => {
    main?.removeEventListener('scroll', syncComboDir);
    window.removeEventListener('resize', syncComboDir);
    viewport?.removeEventListener('resize', syncComboDir);
    viewport?.removeEventListener('scroll', syncComboDir);
  });
});
function openComboPop(mode: 'normal' | 'switch' = 'normal') {
  // Q10/Q11：打开前先量宽并锁死（max(原宽, 8rem)），弹层移出触发钮后布局不抖
  const triggerRect = comboTriggerRef.value?.getBoundingClientRect();
  comboLockedWidth.value = clampOpenWidth(triggerRect?.width ?? 0);
  syncComboDir();
  // 每次打开：视图厂商对齐当前生效行（pin/默认/上次），搜索与子菜单复位
  const fallback = String(effectiveRow.value?.provider || groupedModelOptions.value[0]?.provider || '');
  if (!groupedModelOptions.value.some((g) => g.provider === viewProvider.value)) {
    viewProvider.value = fallback;
  }
  pickerQuery.value = '';
  providerMenuOpen.value = false;
  providerHoverOpened = false;
  pickerHintMode.value = mode;
  comboPopOpen.value = true;
  closePops('combo');
  // ZCode 打开即把焦点送进搜索框；关闭回入口 pill
  window.setTimeout(() => pickerSearchRef.value?.focus(), 0);
  for (const o of pickerModels.value.slice(0, 40)) {
    void ensureVision(o);
  }
}
/** Q4：从当天免费额度用完提示卡「换一个模型」打开选择器——只切模型不自动重发 */
function openModelPicker(_mode: 'normal' | 'switch' = 'switch') {
  if (!choiceOn.value) {
    return;
  }
  openComboPop('switch');
}
function closeComboPop() {
  if (!comboPopOpen.value) {
    return;
  }
  comboPopOpen.value = false;
  comboLockedWidth.value = null;
  providerMenuOpen.value = false;
  providerHoverOpened = false;
  pickerHintMode.value = 'normal';
  comboTriggerRef.value?.focus();
}
function toggleComboPop() {
  if (comboPopOpen.value) {
    closeComboPop();
    return;
  }
  openComboPop();
}
/** 模型行方向键 / roving tabindex：↑↓ 在可用模型行之间移动，搜索框 ↓ 进第一行；Esc 回焦触发钮 */
function modelRows(): HTMLElement[] {
  return Array.from(pickerRef.value?.querySelectorAll<HTMLElement>('[data-model-row]') ?? []);
}
function focusModelAt(idx: number) {
  const rows = modelRows();
  if (!rows.length) {
    return;
  }
  rows[Math.min(rows.length - 1, Math.max(0, idx))]?.focus();
}
function focusFirstModel() {
  focusModelAt(0);
}
function moveModel(delta: number) {
  if (!comboPopOpen.value) {
    return;
  }
  const rows = modelRows();
  if (!rows.length) {
    return;
  }
  const idx = rows.indexOf(document.activeElement as HTMLElement);
  if (idx === -1) {
    focusModelAt(delta > 0 ? 0 : rows.length - 1);
    return;
  }
  focusModelAt(idx + delta);
}
/** 当前生效模型行（思考能力判定用）：用户 pin > 助手默认 > ★接口默认（options[0]）。
 *  业务批5 Q3-A ③：末段 opts[0] 回退只是能力判定/环分母的近似兜底，显示层见 defaultMissing——
 *  默认行被 CNY 闸滤掉时 pill 不再拿首行顶包冒充默认（"显示 ds 实际调 free"两本账现场） */
const effectiveRow = computed(() => {
  const opts = modelOptions.value;
  if (!opts.length) {
    return null;
  }
  if (modelPin.value) {
    const hit = opts.find((o) => String(o.configId) === modelPin.value);
    if (hit) {
      return hit;
    }
  }
  const defId = modelChoice.value?.assistantDefaultConfigId;
  const defHit = opts.find((o) => String(o.configId) === String(defId ?? ''));
  if (defHit) {
    return defHit;
  }
  // Q3-A：默认模型缺失/被关 → 沿用上次成功使用的模型（从未用过才回退首行）
  const last = lastUsedConfigId.value;
  if (last) {
    const used = opts.find((o) => String(o.configId) === last);
    if (used) {
      return used;
    }
  }
  return opts[0];
});
/** Q3-A：当前生效行是否来自「上次使用」兜底（标签与提示区分默认/上次） */
const effectiveIsLastUsed = computed(() => {
  if (modelPin.value || !modelOptions.value.length) {
    return false;
  }
  const defId = modelChoice.value?.assistantDefaultConfigId;
  if (defId != null && modelOptions.value.some((o) => String(o.configId) === String(defId))) {
    return false;
  }
  const last = lastUsedConfigId.value;
  return !!last && modelOptions.value.some((o) => String(o.configId) === last);
});
/** 业务批5 Q3-A ③：默认行诚实化——管理员默认指向的行真的不可用（没配人民币价格被 CNY 闸
 *  滤掉/被停用）时明示。回修（dspro P1-1）：判定改读后端下发的 defaultSelectable（按未过滤
 *  usable 判真伪）——管理员把默认行裁出自选白名单时 options 不含它但调用链直通正常，
 *  凭 options 判会常驻假告警；旧后端无该字段=不告警（向后兼容）。有 pin 不判 */
const defaultMissing = computed(() => {
  if (!modelOptions.value.length || modelPin.value) {
    return false;
  }
  const defId = modelChoice.value?.assistantDefaultConfigId;
  return !!defId && modelChoice.value?.defaultSelectable === false;
});
/** 思考档按能力显隐：生效模型 tierKind=NONE → 隐藏思考档钮；拿不到能力（未加载/失败）保显示不丢功能 */
const thinkSupported = ref(true);
async function refreshCapability() {
  const row = effectiveRow.value;
  if (!row) {
    thinkSupported.value = true;
    return;
  }
  try {
    const res: any = await matchAiCapability({ provider: row.provider, model: row.modelName });
    const d = res?.data ?? res;
    thinkSupported.value = d?.tierKind !== 'NONE';
  } catch {
    thinkSupported.value = true;
  }
}
/** 三审回修（dspro P2-1）：请求序号——切线程/答完/重开抽屉可能并发拉取，旧响应后到
 *  不得覆盖新响应（否则徽标/药丸回退到更旧的配置快照） */
let choiceSeq = 0;
async function refreshChoice() {
  if (!amActive()) {
    return;
  }
  const seq = ++choiceSeq;
  choiceLoading.value = true;
  choiceError.value = false;
  try {
    const d = unwrap<AssistantModelChoice>((await getAssistantModelChoice()) as any);
    if (seq !== choiceSeq) {
      return; // 过期响应丢弃
    }
    modelChoice.value = {
      // Q1-1：未设置过默认开，字段缺失也按开（与后端 view() 缺省 "1" 同口径）
      allowUserSwitch: d?.allowUserSwitch ?? '1',
      assistantDefaultConfigId: d?.assistantDefaultConfigId ?? null,
      // step5 P1-1：默认模型窗口一并存（后端 -1 哨兵折回 null）
      defaultContextWindow: typeof d?.defaultContextWindow === 'number' && d.defaultContextWindow > 0 ? d.defaultContextWindow : undefined,
      // G2 问题②：默认模型名（自选关时徽标展示用；旧后端无此字段=不显示徽标，向后兼容）
      defaultModelName: typeof d?.defaultModelName === 'string' && d.defaultModelName ? d.defaultModelName : undefined,
      defaultSelectable: d?.defaultSelectable,
      lastUsedConfigId: d?.lastUsedConfigId ?? null,
      lastUsedModelName: typeof d?.lastUsedModelName === 'string' && d.lastUsedModelName ? d.lastUsedModelName : undefined,
      options: Array.isArray(d?.options) ? d.options : []
    };
    // 2027-01-01 审查回修：子栏打开期间刷新返回空清单（choiceOn 变 false）时收起子栏与搜索，
    // 不能把只剩「管理模型」的空子栏留在屏幕上
    if (!choiceOn.value) {
      closeProviderMenu();
      pickerQuery.value = '';
    }
    // P2 修复（2026-10-09 Q7）：管理员关掉「允许自选」→ 本会话 pin 即刻清除——
    // 否则 runTurn 出口仍按残留 pin 上行 modelConfigId（后端双闸会拒，但 pill/上行不诚实）
    if (modelChoice.value.allowUserSwitch !== '1') {
      try {
        localStorage.removeItem(modelPinKey());
      } catch {
        /* 忽略 */
      }
      modelPin.value = null;
    }
    readPin();
    void refreshCapability();
  } catch {
    /* 拉不到=不显示选择器，维持现状（思考档保显示）；失败不清旧值但也不新写——
       下次触发（重开抽屉/答完/切线程）自愈，避免无限期把过期名字当事实展示。
       Q3：同时点亮面板内「模型列表没拉到 + 重试」，用户不必猜为什么列表空 */
    if (seq === choiceSeq) {
      choiceError.value = true;
    }
  } finally {
    if (seq === choiceSeq) {
      choiceLoading.value = false;
    }
  }
}
function retryChoice() {
  void refreshChoice();
}
watch(
  () => props.state.threadId,
  () => {
    readPin();
    // 批8-3 回修（k3 P1-4）：换会话 pin 变了 → effectiveRow 变 → 思考档按新模型能力显隐须重判
    // （旧漏：从 pin 思考盲区模型的会话切回默认会话，思考档按钮留在旧状态）
    void refreshCapability();
  },
  { immediate: true }
);
onMounted(() => {
  void refreshChoice();
});
// H9：隐身抽屉转可见补拉（对齐余量环模式）
watch(
  () => props.active,
  (v) => {
    if (v !== false) {
      void refreshChoice();
    }
  }
);
/** 默认行被裁出自选白名单但调用链仍直通（switch_scope 不含默认 id）：药丸必须写默认真名，
 *  否则 effectiveRow 落到首行/上次，显示与实际调用的不是同一个模型（WP4 活体发现） */
const outsideScopeName = computed(() =>
  defaultOutsideScopeName({
    hasPin: !!modelPin.value,
    defId: modelChoice.value?.assistantDefaultConfigId ? String(modelChoice.value.assistantDefaultConfigId) : null,
    optionIds: modelOptions.value.map((o) => String(o.configId)),
    defaultSelectable: modelChoice.value?.defaultSelectable,
    defaultModelName: modelChoice.value?.defaultModelName ?? ''
  })
);
const modelBtnLabel = computed(() => {
  const hit = modelPin.value ? modelOptions.value.find((o) => String(o.configId) === modelPin.value) : null;
  // 批8-3 回修（k3 P2-5）：跟随默认时实指默认模型名（前缀「默认·」区分自选态），
  // 拿不到行名（options 未回）退「默认模型」
  // 业务批5 Q3-A ③：默认行被滤（无价/停用）→ 明示暂不可用，不再顶包首行（诚实显示）
  if (hit) {
    return hit.modelName;
  }
  if (defaultMissing.value) {
    return '默认模型不可用';
  }
  if (outsideScopeName.value) {
    return `默认·${outsideScopeName.value}`;
  }
  if (effectiveIsLastUsed.value && effectiveRow.value) {
    return `上次·${effectiveRow.value.modelName}`;
  }
  return effectiveRow.value ? `默认·${effectiveRow.value.modelName}` : '请先选一个模型';
});

/* ---- 批 A Q9（2026-11-14 拍板案1）：模型+档位合成一键的标签/提示/可见性 ----
     标签照板不带「默认·」前缀（前缀的区分信息挪进 title）；档位部分一个字不动。 */
const comboShow = computed(() => choiceOn.value || defaultBadgeOn.value || thinkSupported.value);
/** 模型段纯名（前缀语义进 title；「默认模型不可用/请先选一个模型」两种诚实态保留） */
const comboModelLabel = computed(() => {
  if (choiceOn.value) {
    if (defaultMissing.value) {
      return '默认模型不可用';
    }
    if (outsideScopeName.value) {
      return outsideScopeName.value;
    }
    return effectiveRow.value ? effectiveRow.value.modelName : '请先选一个模型';
  }
  return defaultBadgeOn.value ? defaultBadgeLabel.value : '';
});
const comboLabel = computed(() =>
  [comboModelLabel.value, thinkSupported.value ? THINK[thinkLevel.value].label : ''].filter(Boolean).join(' · ')
);
const comboTitle = computed(() => {
  const parts: string[] = [];
  if (choiceOn.value) {
    parts.push(defaultMissing.value ? '管理员设置的默认模型当前不在可用清单（可能没配人民币价格或已停用），请联系管理员到「AI 配置」处理' : `本会话模型：${modelBtnLabel.value}`);
  } else if (defaultBadgeOn.value) {
    parts.push(defaultBadgeTitle.value);
  }
  if (thinkSupported.value) {
    parts.push(thinkTitle.value);
  }
  return parts.join('\n');
});
function onSend() {
  // B2：加载期禁发——回车/按钮/快捷发送统一在这里兜底
  if (shouldBlockSendForOpening(props.state.opening)) {
    pushToast(OPENING_BLOCKED_MSG, 'info');
    return;
  }
  // Q13：资料上传中禁发（并发窗口不抢跑，胶囊就绪后可发）
  if (uploadBusy.value) {
    pushToast('资料还在上传，请稍候再发送', 'info');
    return;
  }
  // Q10-01 / GLM54 P2-2：队列编辑态下回车 / 发送键 = 保存并重发这条排队消息，不是发新消息
  if (props.state.queueEditing) {
    if (draft.value.trim()) {
      emit('queue-edit-submit');
    }
    return;
  }
  const q0 = draft.value.trim();
  const editAttachmentCount = props.state.editing
    ? editAttachments.value.length + attachments.value.length + uploadCapsules.value.filter((c) => c.kind === 'attachment' && c.phase === 'ready').length
    : 0;
  if (!q0 && !fileQuotes.value.length && editAttachmentCount === 0) {
    // BN-9 原型口径：空点发送键=续发暂停的队列（键永不 disabled）
    if (props.state.queuePaused && props.state.queue.length > 0) {
      emit('queue-resume');
    }
    return;
  }
  const q = composeSendTextWithQuotes(q0, fileQuotes.value);
  // 档位 stamp（原型 aiSay 同款：⚡快速/🧠深入；平衡不带章）
  const stampMap: Record<string, string> = { fast: '⚡ 快速', deep: '🧠 深入' };
  // Q13：发送时带附件卡片（编辑态 = 原消息附件卡片 + 本次新上传就绪附件，按名字去重；普通态同旧逻辑）
  const readyCaps: SentAttachmentCard[] = uploadCapsules.value
    .filter((c) => c.kind === 'attachment' && c.phase === 'ready')
    .map((c) => ({ name: c.name, size: c.size }));
  let sentAttachments: SentAttachmentCard[];
  if (props.state.editing) {
    sentAttachments = [];
    const seen = new Set<string>();
    const pushAtt = (a: SentAttachmentCard) => {
      if (a?.name && !seen.has(a.name)) {
        seen.add(a.name);
        sentAttachments.push({ name: a.name, size: a.size });
      }
    };
    for (const a of editAttachments.value) pushAtt(a);
    for (const c of readyCaps) pushAtt(c);
    for (const a of attachments.value) pushAtt({ name: a.fileName });
  } else {
    sentAttachments = readyCaps;
    if (!sentAttachments.length && attachments.value.length) {
      for (const a of attachments.value) {
        if (!sentAttachments.some((x) => x.name === a.fileName)) {
          sentAttachments.push({ name: a.fileName });
        }
      }
    }
  }
  // Q8：编辑态下发送 = 提交编辑——只把整句交给宿主（宿主先让后端回退、成功再发）。这里先不清草稿：
  // 回退失败时用户改的字还在输入框里
  if (props.state.editing) {
    editSubmitPending = true;
    emit('edit-submit', q, stampMap[THINK[thinkLevel.value].tier] ?? '', fwdProps(), sentAttachments.length ? sentAttachments : undefined);
    return;
  }
  emit('send', q, stampMap[THINK[thinkLevel.value].tier] ?? '', fwdProps(), sentAttachments.length ? sentAttachments : undefined);
  // 须知门挂起（2026-12-25 设计板 Q7 方案二「草稿保留」）：宿主把消息放进 gatePendQ 没发出去——
  // 输入框草稿 / 引用 / 附件胶囊全部原位保留；点「继续发送」由宿主调 clearGateHeld() 再清，取消则原样可改
  if (!props.state.gateDone && !!props.state.gatePendQ) {
    closeCmd();
    return;
  }
  rememberPrompt(q0);
  clearSentDraft();
}
/** 发送成功后的清理（也供须知门放行后宿主调用：清掉挂起时保留的那份草稿/引用/胶囊） */
function clearSentDraft() {
  // Q13：发送时把就绪附件副本存入会话文件夹；胶囊与技能 chip 随本条消息消费后清空
  persistReadyCapsulesToFolder();
  uploadCapsules.value = [];
  // H6：归档会话宿主会拦下发并提示——草稿必须保留（旧代码无条件清空=白打的整段字直接没了）
  if (!props.state.curConvArchived) {
    draft.value = '';
    mentionChips.value = [];
    fileQuotes.value = [];
  }
  resetHistoryNav();
  skillTrigger.value = null;
  closeCmd();
  nextTick(autoGrow);
}
/** 须知门同意后调用：只有输入框里仍是挂起那句时才清草稿，避免误删用户新打的内容。
 *  挂起发送的是带文件引用前缀的整句（send 时的 composeSendTextWithQuotes 结果），
 *  这里必须用同一套拼法再比——只比裸草稿会把带引用未改动的草稿误判成「已改」，草稿留在框里发第二遍。 */
function clearGateHeld(pendingText?: string) {
  const current = composeSendTextWithQuotes(draft.value.trim(), fileQuotes.value).trim();
  if (pendingText && current !== pendingText.trim()) {
    uploadCapsules.value = [];
    fileQuotes.value = [];
    return;
  }
  rememberPrompt(draft.value);
  clearSentDraft();
  // Q8 审阅回修 D-03：编辑态提交经须知门挂起后放行——清掉挂起消息，把编辑缓冲暂存的整套草稿放回输入框
  if (editStash) restoreEditStashToOrigin();
}

/** / 与 @ 命令菜单（cmdPop） */
const cmd = reactive({
  open: false,
  mode: 'slash' as 'slash' | 'at' | 'skill',
  items: [] as Array<{ icon: string; label: string; sub: string; text: string; grp?: 'fn' | 'skill' | 'ask' }>,
  active: 0
});
/** Q12：命令/技能面板同样锚定输入区容器、默认向上、空间不够翻下、按视口限高 */
const cmdBelow = ref(false);
const cmdMaxHeight = ref<number | null>(null);

/**
 * 面板滚动（拍板 2026-11-04 题五甲，学 ZCode）：
 * ① 选中项自动滚进视野——否则按 ↓ 走到第 6 条以后，高亮就在可视区外，Enter 成了盲选；
 * ② 上下 24px 渐隐提示"还能滚"——高度保持 240px（ZCode 224px，同一档，不靠拉高解决）。
 */
const cmdPopRef = ref<HTMLElement | null>(null);
const cmdFade = reactive({ top: false, bottom: false });
const CMD_FADE_PX = 24;
/** 渐隐用 mask-image；只在该侧还有内容时才压边 */
const cmdFadeStyle = computed(() => {
  if (!cmdFade.top && !cmdFade.bottom) return {};
  const topStop = cmdFade.top ? `transparent 0px, black ${CMD_FADE_PX}px` : `black 0px, black ${CMD_FADE_PX}px`;
  const bottomStop = cmdFade.bottom ? `black calc(100% - ${CMD_FADE_PX}px), transparent 100%` : `black calc(100% - ${CMD_FADE_PX}px), black 100%`;
  const mask = `linear-gradient(to bottom, ${topStop}, ${bottomStop})`;
  return { maskImage: mask, WebkitMaskImage: mask };
});
const cmdPanelStyle = computed(() => ({
  ...cmdFadeStyle.value,
  ...(cmdMaxHeight.value != null ? { maxHeight: `${cmdMaxHeight.value}px` } : {})
}));
function updateCmdFade() {
  const el = cmdPopRef.value;
  if (!el) {
    cmdFade.top = false;
    cmdFade.bottom = false;
    return;
  }
  const maxScrollTop = el.scrollHeight - el.clientHeight;
  cmdFade.top = maxScrollTop > 1 && el.scrollTop > 1;
  cmdFade.bottom = maxScrollTop > 1 && el.scrollTop < maxScrollTop - 1;
}
function onCmdScroll() {
  updateCmdFade();
}
/** 选中项滚进视野：block:'nearest' 只在出界时动，已经在视野内就不滚（不闪）。
 *  最后一条要顶到底：nearest 会留出 6px 内边距，底部渐隐就永远不退，像"下面还有"。 */
function scrollActiveCmdIntoView() {
  void nextTick(() => {
    const pop = cmdPopRef.value;
    const el = pop?.querySelector<HTMLElement>('.cmd-it.on');
    if (!pop || !el) return;
    el.scrollIntoView({ block: 'nearest' });
    const all = pop.querySelectorAll<HTMLElement>('.cmd-it');
    if (all.length && all[all.length - 1] === el) pop.scrollTop = pop.scrollHeight;
    updateCmdFade();
  });
}
/** 键盘选中变化 → 跟随滚动（↑↓ 走到哪，高亮就在哪） */
watch(
  () => cmd.active,
  () => {
    if (cmd.open) scrollActiveCmdIntoView();
  }
);
/** 面板开合 / 过滤结果变化 → 重算渐隐（列表长短变了，底部提示也要跟着变） */
watch(
  () => [cmd.open, cmd.items.length] as const,
  () => {
    if (cmd.open) scrollActiveCmdIntoView();
  }
);
/** @ 引用任务数据（业务批4 Q1：切 mention-tasks 专用端点——七路可见+relation 标注，
 *  治「成员 @ 一辈子空」；60s TTL 缓存防回环（#24 教训），服务端已限 100 行（业务批4 Q2-A） */
let taskPool: Array<{ icon: string; label: string; sub: string; text: string }> = [];
let taskLoading = false;
let taskFetchedAt = 0;
const TASK_POOL_TTL_MS = 60_000;
/** 业务批4 Q2-A：已带词回查过的关键词（防同词重复回查风暴；主池 TTL 刷新时清空，新任务可再查到） */
const kwFetched = new Set<string>();
let kwFetchTimer: ReturnType<typeof setTimeout> | null = null;
async function loadTasks(): Promise<boolean> {
  // 拉取在途或 60s 缓存未过期直接返回。返回值=本次是否真发起过请求——dsflash P0 回修：
  // 池空时 syncCmd 的 .then 重同步只允许在"真拉过一轮"后发生，否则 TTL 命中的立即返回
  // 会让 syncCmd↔loadTasks 互递归成纯微任务自旋（无渲染无输入让路，标签页卡死到 TTL 过期）。
  // step5 FE-1 回修：去掉 taskPool.length>0 前置短路——它让 TTL 在池非空后永不生效，
  // @ 任务池整个组件生命周期不刷新（新收任务要刷新页面才 @ 得到）
  if (taskLoading || Date.now() - taskFetchedAt < TASK_POOL_TTL_MS) {
    return false;
  }
  taskLoading = true;
  taskFetchedAt = Date.now();
  try {
    // 业务批4 Q11-A：端点契约恒 R.data 数组形态（Controller 直返 List），去掉分页 rows 死分支
    const res = (await mentionTasks()) as unknown as { data?: unknown };
    const raw = Array.isArray(res?.data) ? res.data : [];
    const rows = raw as Array<{ missionId: string | number; missionName: string; relation?: string }>;
    taskPool = rows.slice(0, 100).map((m) => {
      const full = String(m.missionName ?? '');
      return {
        icon: 'clipboard',
        // 过滤按全名，展示截断（截断 label 会漏匹配后缀关键词——E2E 实证 @v14 查空）
        label: full,
        sub: m.relation || '',
        text: '@' + full + ' '
      };
    });
    kwFetched.clear();
  } catch {
    taskPool = [];
  } finally {
    taskLoading = false;
  }
  return true;
}
/** 业务批4 Q2-A（2026-10-13 拍板）：本地零命中回查——池有数据但过滤为空且已输入≥2字时，
 *  400ms 防抖带词查服务端补候选（@ 服务端排序 100 名之外的冷门任务的兜底）。
 *  防死循环三闸：同词只查一次（失败也记账）/回查前校验关键词未变/主池在拉时放弃本轮 */
/** 批4回修（glm53 P2-2）：撤销挂起的零命中回查——有命中/菜单关闭/组件卸载时调用。
 *  原清 timer 逻辑藏在 scheduleKwFallback 头部，有命中路径根本不进来=旧词挂起的回查照发 */
function cancelKwFallback() {
  if (kwFetchTimer) {
    clearTimeout(kwFetchTimer);
    kwFetchTimer = null;
  }
}
function scheduleKwFallback(kw: string) {
  cancelKwFallback();
  if (kw.length < 2 || kwFetched.has(kw)) {
    return;
  }
  kwFetchTimer = setTimeout(async () => {
    kwFetchTimer = null;
    // 批4回修（glm53 P2-1）：进回调即记账——原放 finally，回查结果全重复时 syncCmd 重入
    // 会再排一个同词 timer（尚未记账拦不住）=同词白查两次；提前后失败路径同样覆盖
    kwFetched.add(kw);
    if (taskLoading) {
      return; // 主池刷新在途，本轮放弃（TTL 刷新成功会清 kwFetched，下个键击自然重试）
    }
    try {
      const res = (await mentionTasks(kw)) as unknown as { data?: unknown };
      const rows = (Array.isArray(res?.data) ? res.data : []) as Array<{
        missionId: string | number;
        missionName: string;
        relation?: string;
      }>;
      if (rows.length > 0) {
        const have = new Set(taskPool.map((t) => t.label));
        for (const m of rows) {
          const full = String(m.missionName ?? '');
          if (!full || have.has(full)) {
            continue;
          }
          have.add(full);
          taskPool.push({ icon: 'clipboard', label: full, sub: m.relation || '', text: '@' + full + ' ' });
        }
        if (draft.value.startsWith('@') && draft.value.slice(1) === kw) {
          syncCmd();
        }
      }
    } catch {
      /* 回查失败静默——用户按词搜不到时行为与旧版一致 */
    }
  }, 400);
}
function syncCmd() {
  const v = draft.value;
  if (v.startsWith('/')) {
    const kw = v.slice(1);
    cmd.mode = 'slash';
    // 批17 Q3：前缀/包含/拼音首字母三路匹配（保序过滤，fn→ask 分组不乱）
    cmd.items = SLASH_CMDS.value.filter((c) => matchCmd(c.label, kw));
    cmd.active = 0;
    cmd.open = cmd.items.length > 0;
    skillTrigger.value = null;
    if (cmd.open) nextTick(syncCmdPosition);
  } else if (v.startsWith('@')) {
    const kw = v.slice(1);
    cmd.mode = 'at';
    cmd.items = taskPool.filter((t) => t.label.includes(kw));
    cmd.active = 0;
    skillTrigger.value = null;
    // 业务批4 Q5 根治「空菜单死等」：池空（拉过仍无数据）不弹空弹层——@ 退化为普通
    // 文本；池有数据按过滤结果开合（无匹配也收起）。
    // dsflash P0 回修：仅"本轮真发起过请求"才重同步一次（拉完仍空 → 下轮 loadTasks
    // 返 false 终止；TTL 命中直接返 false 不再进 .then），杜绝微任务自旋。
    // step5 FE-1：TTL 过期也触发刷新（池非空但超 60s 时更新任务池，新任务可 @ 到）
    cmd.open = taskPool.length > 0 && cmd.items.length > 0;
    if (cmd.open) nextTick(syncCmdPosition);
    // 业务批4 Q2-A：本地池零命中且≥2字 → 防抖带词回查服务端；有命中/未到2字时撤销挂起的
    // 回查（批4回修 glm53 P2-2：撤销须无条件调 cancel——原靠 scheduleKwFallback 头部清 timer，
    // 有命中路径不进来，旧词挂起的回查照发一次白请求）
    cancelKwFallback();
    if (cmd.items.length === 0 && taskPool.length > 0) {
      scheduleKwFallback(kw);
    }
    const poolStale = taskPool.length === 0 || Date.now() - taskFetchedAt >= TASK_POOL_TTL_MS;
    if (poolStale) {
      void loadTasks().then((fetched) => {
        if (fetched && draft.value.startsWith('@')) {
          syncCmd();
        }
      });
    }
  } else {
    // Q15：$ / ¥ / ￥ 在行首或空白后触发全宽技能面板；只列 available && enabled
    const caret = taRef.value?.selectionStart ?? v.length;
    const trig = detectSkillTrigger(v, caret);
    if (trig) {
      skillTrigger.value = trig;
      cmd.mode = 'skill';
      cmd.items = filterMentionSkills(mentionSkillCatalog.value, trig.query).map((sk) => ({
        icon: 'sparkles',
        label: sk.name,
        sub: sk.desc || '技能 · 仅本条消息生效',
        text: '__MENTION__:' + sk.id,
        grp: 'skill'
      }));
      cmd.active = 0;
      cmd.open = true;
      cancelKwFallback();
      nextTick(syncCmdPosition);
    } else {
      closeCmd();
    }
  }
}
function closeCmd() {
  cmd.open = false;
  cmd.items = [];
  cmd.active = 0;
  skillTrigger.value = null;
  // 批4回修（glm53 P2-3/dspro P2-1）：@ 菜单关闭即撤销挂起的零命中回查（400ms 内关菜单/
  // 挑中候选后不再发白请求；卸载清理在 onBeforeUnmount 同款）
  cancelKwFallback();
}
function cmdPick(i?: number) {
  const idx = i ?? cmd.active;
  const it = cmd.items[idx];
  if (!it) {
    return;
  }
  if (it.text === '__HELP__') {
    draft.value = '';
    closeCmd();
    emit('open-help');
    return;
  }
  if (it.text === '__NEW__') {
    draft.value = '';
    closeCmd();
    emit('new-session');
    return;
  }
  // 批17 Q3 功能命令（动作型，不回填输入框）
  if (it.text === '__MODEL__') {
    draft.value = '';
    closeCmd();
    if (!choiceOn.value) {
      pushToast('管理员未开放模型自选，当前用助手默认模型');
      return;
    }
    openComboPop();
    return;
  }
  if (it.text === '__USAGE__') {
    draft.value = '';
    closeCmd();
    ringCardOpen.value = true;
    return;
  }
  // Q15：/ 面板与 $ 面板技能段复用同一动作——插入本条消息技能 chip（不再挂会话）
  if (it.text.startsWith('__MENTION__:')) {
    const id = it.text.slice('__MENTION__:'.length);
    selectMentionSkill(id);
    nextTick(() => taRef.value?.focus());
    return;
  }
  draft.value = it.text;
  closeCmd();
  nextTick(() => {
    taRef.value?.focus();
    autoGrow();
  });
}

function onKey(e: KeyboardEvent) {
  // 输入法组合态不触发命令/技能面板与发送（Q15 IME 误触防护）
  if (isImeComposing(e)) {
    return;
  }
  if (cmd.open && ['ArrowDown', 'ArrowUp', 'Escape'].includes(e.key)) {
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      cmd.active = (cmd.active + 1) % Math.max(1, cmd.items.length);
    } else if (e.key === 'ArrowUp') {
      e.preventDefault();
      cmd.active = (cmd.active - 1 + Math.max(1, cmd.items.length)) % Math.max(1, cmd.items.length);
    } else if (e.key === 'Escape') {
      // B3：命令弹层只用 Esc 关它自己，不能冒泡到宿主的「生成中 Esc=停止」
      e.preventDefault();
      e.stopPropagation();
      closeCmd();
      // Q15：Esc 关闭后回焦输入框
      nextTick(() => taRef.value?.focus());
    }
    return;
  }
  if (e.key === 'Enter' && cmd.open) {
    e.preventDefault();
    cmdPick();
    return;
  }
  // Q15：技能面板 Tab / Space 也可插入（面板开着且有候选项时；IME 组合态已在函数头拦截）
  if ((e.key === 'Tab' || e.key === ' ') && cmd.open && cmd.mode === 'skill' && cmd.items.length > 0) {
    e.preventDefault();
    cmdPick();
    return;
  }
  // 批17 Q1：Tab 补全——slash 模式把选中命令名补进输入框（不执行，Enter 才确认）
  if (e.key === 'Tab' && cmd.open && cmd.mode === 'slash') {
    e.preventDefault();
    const it = cmd.items[cmd.active];
    if (it) {
      draft.value = it.label;
      nextTick(() => {
        syncCmd();
        autoGrow();
      });
    }
    return;
  }
  if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) {
    // 常规 · 发送键：Enter 发送 / Ctrl+Enter（Mac ⌘+Enter）发送；另一种组合始终换行
    const combo = prefs.value.sendKey === 'ctrl-enter' ? e.ctrlKey || e.metaKey : !e.ctrlKey && !e.metaKey;
    if (combo) {
      e.preventDefault();
      if (opening.value || canSend.value || props.sending) {
        onSend();
      }
    }
  } else if ((e.key === 'ArrowUp' || e.key === 'ArrowDown') && !e.isComposing && !e.shiftKey && !e.ctrlKey && !e.metaKey && !e.altKey) {
    // Q10-13：↑↓ 多步提问历史——只在空输入或已进入历史浏览态接管（不破坏非空草稿的光标移动）
    const browsing = historyNav.index >= 0;
    if (e.key === 'ArrowUp' && (draft.value === '' || browsing)) {
      const res = promptHistoryUp(promptHistoryEntries(), historyNav, draft.value);
      if (res.text !== null) {
        historyNav = res.nav;
        draft.value = res.text;
        e.preventDefault();
        nextTick(() => {
          autoGrow();
          const ta = taRef.value;
          if (ta) {
            const pos = ta.value.length;
            ta.setSelectionRange?.(pos, pos);
          }
        });
      }
    } else if (e.key === 'ArrowDown' && browsing) {
      const res = promptHistoryDown(promptHistoryEntries(), historyNav, draft.value);
      if (res.text !== null) {
        historyNav = res.nav;
        draft.value = res.text;
        e.preventDefault();
        nextTick(() => {
          autoGrow();
          const ta = taRef.value;
          if (ta) {
            const pos = ta.value.length;
            ta.setSelectionRange?.(pos, pos);
          }
        });
      }
    }
  }
}
/** 拖入文件夹时的指路提示。项目工作区里这条路弹的是「上传文件夹并新建项目」，提示里要说清楚（旧壳还是传当前会话） */
function folderDropHint(): string {
  return props.agentWorkspace
    ? '拖入的文件夹请用「+ → 上传到会话文件夹 → 选择文件夹」上传副本（会新建项目）'
    : '拖入的文件夹请用「+ → 上传到会话文件夹 → 选择文件夹」上传副本';
}
/** Q10-12：长文本粘贴转附件（>=5120 UTF-16 code units；剪贴板带文件时文件优先；不改输入框草稿） */
function onPaste(e: ClipboardEvent) {
  const cd = e.clipboardData;
  if (!cd) return;
  const files = Array.from(cd.files ?? []);
  if (files.length > 0) {
    e.preventDefault();
    enqueueCapsules(
      files.map((f) => ({ name: f.name, size: f.size, file: f })),
      'attachment'
    );
    return;
  }
  const text = cd.getData('text/plain') ?? '';
  if (!isLongPasteText(text, false)) return;
  // 命中长文本：先拦截默认粘贴，后面任何失败都不回退把长文本塞进正文
  e.preventDefault();
  try {
    const meta = buildPastedTextMeta(text, new Date());
    const file = new File([text], meta.name, { type: 'text/plain' });
    enqueueCapsules([{ name: file.name, size: file.size, file }], 'attachment');
  } catch {
    pushToast('长文本转附件失败，请重试或缩短内容后再粘贴', 'err');
  }
}
function onDrop(e: DragEvent) {
  dragover.value = false;
  // Q13：拖入文件=入附件胶囊队列（前置校验/错误归类显示在胶囊上）；拖入文件夹给明确提示，不静默吞
  const items = Array.from(e.dataTransfer?.items ?? []);
  const hasDir = items.some((it) => {
    if (it.kind !== 'file') return false;
    const entry = (it as DataTransferItem & { webkitGetAsEntry?: () => { isDirectory?: boolean } | null }).webkitGetAsEntry?.();
    return !!entry?.isDirectory;
  });
  if (hasDir) {
    pushToast(folderDropHint(), 'info');
    return;
  }
  const files = Array.from(e.dataTransfer?.files ?? []);
  if (files.length) {
    enqueueCapsules(
      files.map((f) => ({ name: f.name, size: f.size, file: f })),
      'attachment'
    );
  }
}

function setDraft(text: string) {
  draft.value = text;
  nextTick(autoGrow);
}
function clearDraft() {
  draft.value = '';
  removeDraft(userStore.userId, draftScope);
  nextTick(autoGrow);
}
/** AU-29 Esc 链：宿主（抽屉/会话页）全局 Esc 先问这里——命令/输入区弹层任一开着就收它并吞掉事件
 *  （优先级高于「停止生成/收面板」），返回 false=没有弹层，宿主继续自己的 Esc 分层 */
/** Q10-03：切会话时把输入区打开的弹层一次性关干净（不回焦、不弹 toast） */
function closeAllPops() {
  if (folderPickerOpen.value) {
    closeFolderPicker();
  }
  if (cmd.open) {
    closeCmd();
  } else {
    skillTrigger.value = null;
  }
  if (addOpen.value) {
    closeAddPop(false);
  } else {
    wsSub.value = false;
  }
  if (autoPopTimer) {
    clearTimeout(autoPopTimer);
    autoPopTimer = null;
  }
  autoPopOpen.value = false;
  if (comboPopOpen.value) {
    closeComboPop();
  } else {
    providerMenuOpen.value = false;
    providerHoverOpened = false;
  }
  if (providerMenuOpen.value) {
    closeProviderMenu(false);
  }
  fullRiskOpen.value = false;
  riskAck.value = false;
  ringCardOpen.value = false;
  ctxDetailOpen.value = false;
}

function hasOpenPop(): boolean {
  return (
    folderPickerOpen.value ||
    cmd.open ||
    addOpen.value ||
    autoPopOpen.value ||
    comboPopOpen.value ||
    providerMenuOpen.value ||
    fullRiskOpen.value ||
    ringCardOpen.value ||
    ringPreviewVisible() ||
    // DSFlash D-20：上下文明细展开也是输入区弹层（closeAllPops 已含），不能由 hasOpenPop 漏项隐式决定
    ctxDetailOpen.value
  );
}
function escClosePop(): boolean {
  if (folderPickerOpen.value) {
    closeFolderPicker();
    nextTick(() => folderPickerAnchor.value?.focus?.());
    return true;
  }
  if (cmd.open) {
    closeCmd();
    nextTick(() => taRef.value?.focus());
    return true;
  }
  if (addOpen.value) {
    closeAddPop(true);
    return true;
  }
  if (autoPopOpen.value) {
    autoPopOpen.value = false;
    return true;
  }
  if (providerMenuOpen.value) {
    closeProviderMenu(true);
    return true;
  }
  if (comboPopOpen.value) {
    closeComboPop();
    return true;
  }
  if (fullRiskOpen.value) {
    fullRiskOpen.value = false;
    return true;
  }
  // DSFlash D-20：明细展开在环卡内层——Esc 先收起明细，再按一次才关整张环卡
  if (ctxDetailOpen.value) {
    ctxDetailOpen.value = false;
    return true;
  }
  // 五审回修（step5 P1-4）：上下文环卡进 Esc 链
  if (ringCardOpen.value) {
    ringCardOpen.value = false;
    ctxDismissed.value = props.agentWorkspace;
    return true;
  }
  if (ringPreviewVisible()) {
    ctxDismissed.value = true;
    return true;
  }
  return false;
}

defineExpose({
  draftText: computed(() => draft.value),
  setDraft,
  clearDraft,
  clearGateHeld,
  setGhostText,
  addFileQuote,
  /** 2026-12-28 拍板 Q1 案 1：右栏文件面板空态「上传附件」→ 宿主调这里打开现有文件选择器（复用现有上传通道） */
  pickFile,
  focus: () => taRef.value?.focus(),
  closeAllPops,
  hasOpenPop,
  escClosePop,
  /** Q4：宿主从提示卡「换一个模型」打开模型选择器（只切模型不自动重发） */
  openModelPicker,
  /** Q4：宿主从提示卡「用默认模型再问一次」切回管理员默认模型 */
  switchToDefault,
  /** Q8：编辑提交成功、新消息已发出后由宿主调用——清掉刚发出去的那句，再把进入编辑时暂存的整套草稿放回输入框 */
  finishEditSend: (stash: string) => {
    clearSentDraft();
    editSubmitPending = false;
    if (editStash) {
      dropEditBufferToOrigin(true);
    } else if (stash) {
      draft.value = stash;
      nextTick(autoGrow);
    }
  },
  /** Q8 审阅回修 D-03 / D-04：进入编辑缓冲（原消息正文拆回引用条 + 原消息附件卡片 + 记录里的配置） */
  beginEditInput,
  /** Q8 审阅回修 D-03：取消编辑 / 外部退出编辑——把暂存整套草稿放回输入框 */
  restoreEditInput: () => {
    dropEditBufferToOrigin(true);
    nextTick(autoGrow);
  },
  /** Q8 审阅回修 D-03：编辑提交失败——留在编辑态（暂存不丢）；若编辑态已被外部清掉则恢复草稿 */
  editSubmitFailed: () => {
    editSubmitPending = false;
    if (!props.state.editing && editBufferActive) {
      dropEditBufferToOrigin(true);
    }
  }
});
</script>

<style lang="scss" scoped>
/* Q2/Q4 的 ZCode 度量令牌：只在工作台色板下生效；旧页 /ai/assistant 走各属性的旧值回退，保持原样 */
html[data-palette='zcode'] .dcs-comp {
  --composer-send-radius: 999px;
  --composer-send-hover-opacity: 0.9;
  --composer-stop-border: none;
  --composer-warn-hover-bg: color-mix(in srgb, var(--color-warning) 20%, transparent);
  --composer-warn-border: color-mix(in srgb, var(--color-warning) 35%, transparent);
  --composer-ask-hover-bg: color-mix(in srgb, var(--color-ask-foreground) 18%, transparent);
  --composer-ask-hover-bg-strong: color-mix(in srgb, var(--color-ask-foreground) 14%, transparent);
  --shadow-popover: var(--shadow-status-panel);
  --ctxpop-pad: 12px 14px;
  --ctxpop-radius: 12px;
  --ctxpop-title-size: 14px;
  --ctxpop-title-weight: 500;
  --ctxpop-cap-size: 12px;
  --ctxpop-fb-size: 12px;
  --ctxpop-sub-size: 12px;
  --ctxpop-sub-margin: 0 0 4px;
  --ctxpop-mreset-size: 12px;
  --ctxpop-mbrow-size: 12px;
  --ctxpop-mn-width: 84px;
  --ctxpop-cl-min: 56px;
  --ctxpop-cl-w: auto;
  --ctxpop-tag-pad: 1px 8px;
  --ctxpop-tag-size: 12px;
  --ctxpop-tag-credit-border: color-mix(in srgb, var(--color-success) 30%, transparent);
  --ctxpop-tag-wallet-border: color-mix(in srgb, var(--color-ask-foreground) 30%, transparent);
}
.dcs-comp {
  /* 旧页 /ai/assistant 的圆角默认值；工作台色板在文件顶部 html[data-palette='zcode'] .dcs-comp 覆盖 */
  --composer-send-radius: 8px;
  --ctxpop-radius: 10px;
  flex: none;
  /* Q37（2026-10-30 用户红圈：滚动到中间时「用量卡上半截不见了」）：
     输入区的弹层（用量 / 模型 / 思考档）是 `bottom: calc(100% + 8px)` 向上伸的，
     会压在消息区身上。Q36 为了让滚动条盖过让位带，给 .dcs-flow 加了 `z-index: 1`——
     于是消息区那层不透明底色反过来盖住了弹层上半截（实测被切 87px，切口正好是 flow 底边）。
     这里把输入区整体抬到消息区之上（弹层是它的子层，跟着一起上来）；两者在 flex 列里不重叠，
     抬层不改任何布局。谁再动 .dcs-flow 的 z-index，记得同步这一行。 */
  position: relative;
  z-index: 2;
  /* 待确认期间收起（保持挂载，draft/附件/弹层状态不丢） */
  &.blocked {
    display: none;
  }
  /* 原型 .dw-input：transparent 无边框，padding 8px 14px 12px（批J-2 对齐） */
  padding: 8px 14px 12px;
  background: transparent;
  /* Q8（拍板 2026-10-10）：全屏/会话页与消息列共用同一条宽度公式（原型 #fullComposer 与
     #msgFlow 同为 max-width:900 + 24 横向 padding）——输入卡与答案卡完全同宽同位、
     一起被父层廊位推让；抽屉窄形态（384px）不受 900 帽影响，保持原口径。
     三反馈①（2026-10-10）：消息画布是 #f5f7fa，输入条自身透明坐在白色父层上会透出一条白带——
     full 态铺同款灰底与画布连成一体（原型 fp-foot bg2 同构） */
  &.full {
    padding: 8px 24px 12px;
    background: var(--color-background, var(--el-fill-color-light, #f5f7fa));

    /* Q5（ZCode 对齐，2026-10-10）：主列与消息列同一条几何；
       Q29（2026-10-30 对质 ZCode 源码）：由「贴左」改回**居中**——ZCode 的列容器是
       `mx-auto`（ConversationTimeline.tsx:1804/1820/1866/1887），`-translate-x-42`
       只是把居中的列挪到「左缘~面板左缘」之间。贴左会让宽屏正文挤在左缘
       （1920 实测左 25 / 右 403），展开时也就无法满足「左缝 = 到面板的缝」。
       max-width 帽不动，窄容器自然撑满 */
    /* k3 P1-3 回修（2026-10-11）：列共线——输入列与消息列同在 padding 24 轨上
       （Q29 起两列同为居中，共线由同一条 max-width + auto margin 保证） */
    /* 宽屏加宽（2026-10-11 用户拍板）：帽改读宿主变量（单一真源由本组件 onMounted
       观测宿主写入，默认 900 不变；宿主 ≥1380 时 1080）。答案区/卡片行同步=同一变量 */
    .box {
      max-width: var(--dcs-col-max, 900px);
      margin: 0 auto;
      position: relative;
      z-index: 1;
    }
    /* 项目工作区输入卡两层：外层灰底圆角卡放顶行项目栏，内层白卡（.box）放输入区与底栏。
       外层底色用 --el-fill-color（工作台色板里是比页面底色深一档的 raised 层）：
       --dcs-bg-fill-light 在工作台色板里就是页面底色本身（纸墨暖白 #f6f4ef），用它灰卡等于没画 */
    .folder-card.has-folder-bar {
      box-sizing: border-box;
      max-width: var(--dcs-col-max, 900px);
      margin: 0 auto;
      padding: 8px;
      background: var(--el-fill-color);
      border-radius: var(--dcs-radius-squircle);
      corner-shape: squircle;
      position: relative;
      z-index: 1;
    }
    .folder-card.has-folder-bar .box {
      max-width: 100%;
    }

    /* Q6（用户反馈「卡片挤在左侧不与聊天框齐头」，2026-10-10）：chips/常用/附件条
       与输入卡同宽同起点（ZCode ConversationSuggestedPrompts 同构——建议行与
       输入框共用一条列几何），不再各自满宽左漂。k3 P2-3 回修：queue-bar（排队条）
       一并纳入同列口径——漏网时队列条满宽左漂。
       间距回修（2026-10-11 用户反馈「四卡与常用上下拥挤」）：原简写 margin:0 auto 0 0
       把基础样式的 margin-bottom 8px 清零——常用/快捷/附件/排队四行全部贴死输入卡
       上沿（实测 DOM 间隙 0）；改三值简写保留 8px 底距，四行与输入卡恢复呼吸 */
    .chips,
    .favbar,
    .attbar {
      max-width: var(--dcs-col-max, 900px);
      margin: 0 auto 8px;
    }
    /* Q5-B：队列与输入壳粘成一块（上圆角 + 负底边 28px 被输入壳压住） */
    .queue-bar {
      max-width: var(--dcs-col-max, 900px);
      margin: 0 auto -28px;
      padding-bottom: 28px;
    }
    /* 项目工作区「有未发送的内容已保留 · 恢复 / 丢弃」：跟输入卡同一条列，左缘对齐卡片
       （.draft-hint 基线不带列宽，全屏形态下会贴到整块输入区的最左边，离卡片 240px） */
    .kept-hint {
      max-width: var(--dcs-col-max, 900px);
      margin-left: auto;
      margin-right: auto;
    }
  }
}
.chips {
  display: flex;
  gap: 6px;
  margin-bottom: 8px;
  flex-wrap: wrap;

  .chip {
    height: 26px;
    padding: 0 12px;
    border: 1px solid var(--color-chip-border, var(--dcs-border-color-light));
    background: var(--color-chip-bg, var(--el-bg-color));
    border-radius: 13px;
    font-size: 12px;
    color: var(--color-chip-fg, var(--dcs-text-regular));
    cursor: pointer;
    transition: all 0.15s;

    &:hover {
      color: var(--color-chip-hover-fg, var(--el-color-primary));
      border-color: var(--color-chip-hover-border, var(--el-color-primary));
      background: var(--color-chip-hover-bg, var(--el-color-primary-light-9));
    }
  }
}

/* 我的常用条（原型 favbar：⭐ 常用 + chips，✕ 移除） */
.favbar {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
  margin-bottom: 8px;
  align-items: center;

  .flab {
    font-size: 11px;
    color: var(--dcs-text-placeholder);
    flex: none;
  }
  .fchip {
    border: 1px solid var(--color-fchip-border, var(--dcs-border-color-light));
    background: var(--color-fchip-bg, var(--el-bg-color));
    border-radius: 10px;
    padding: 1px 8px;
    font-size: 11px;
    color: var(--color-fchip-fg, var(--dcs-text-secondary));
    cursor: pointer;
    user-select: none;

    &:hover {
      color: var(--color-fchip-hover-fg, var(--el-color-primary));
      border-color: var(--color-fchip-hover-border, var(--el-color-primary-light-5));
      background: var(--color-fchip-hover-bg, transparent);
    }
    u {
      margin-left: 5px;
      color: var(--dcs-text-placeholder);
      text-decoration: none;
      cursor: pointer;

      &:hover {
        color: var(--dcs-color-danger);
      }
    }
  }
}
/* 会话附件条（ATTACH：favbar 同构；em=状态小签，不可点） */
.attbar {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
  margin-bottom: 8px;
  align-items: center;

  .flab {
    font-size: 11px;
    color: var(--dcs-text-placeholder);
    flex: none;
  }
  .fchip {
    border: 1px solid var(--color-fchip-border, var(--dcs-border-color-light));
    background: var(--color-fchip-bg, var(--el-bg-color));
    border-radius: 10px;
    padding: 1px 8px;
    font-size: 11px;
    color: var(--dcs-text-secondary);
    user-select: none;
    display: inline-flex;
    align-items: center;

    .att-st {
      font-style: normal;
      margin-left: 5px;
      color: var(--dcs-text-placeholder);
    }
    /* AU-32: 上传中占位 chip（呼吸闪烁，完成后被真实 chip 顶替） */
    &.uploading {
      border-style: dashed;
      animation: dcs-att-pulse 1.2s ease-in-out infinite;

      .att-st {
        margin-left: 0;
        color: var(--el-color-primary);
      }
    }
    /* 移除钮（AU-05A）：chip 内小 ✕，hover 才显——不抢阅读注意力 */
    .att-x {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      margin-left: 4px;
      width: 14px;
      height: 14px;
      border: none;
      border-radius: 50%;
      background: none;
      color: var(--dcs-text-placeholder);
      cursor: pointer;
      opacity: 0;
      transition: opacity 0.15s;

      &:hover {
        background: var(--el-fill-color);
        color: var(--dcs-color-danger);
      }
    }
    &:hover .att-x {
      opacity: 1;
    }
    /* Q13：胶囊四态——状态用文字（capsuleStatusText），颜色只做辅助，暗色自动跟随令牌 */
    &.att-cap {
      max-width: min(100%, 320px);
      overflow: hidden;
      white-space: nowrap;
      .att-st {
        margin-left: 5px;
        max-width: 150px;
        overflow: hidden;
        text-overflow: ellipsis;
      }
      .att-retry {
        margin-left: 5px;
        padding: 0 6px;
        height: 16px;
        line-height: 16px;
        border: 1px solid var(--el-color-primary-light-5);
        border-radius: 999px;
        background: transparent;
        color: var(--el-color-primary);
        font: inherit;
        font-size: 12px;
        cursor: pointer;
      }
      &.ph-waiting-session .att-st,
      &.ph-uploading .att-st {
        color: var(--el-color-primary);
      }
      &.ph-ready .att-st {
        color: var(--color-success-surface-foreground, var(--el-color-success));
      }
      &.ph-failed {
        border-color: var(--el-color-danger-light-5, var(--dcs-color-danger));
        .att-st {
          color: var(--el-color-danger);
        }
      }
    }
    .att-x {
      opacity: 0.7;
    }
  }
}
/* 答案区板 Q5-1：文件引用条（输入壳内、文本框上方；可逐条删） */
.file-quotes {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 6px;
  min-width: 0;

  .fqchip {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    max-width: 100%;
    padding: 2px 6px 2px 8px;
    border: 1px solid var(--el-color-primary-light-7);
    border-radius: var(--dcs-radius-sm);
    background: var(--el-color-primary-light-9);
    color: var(--el-color-primary);
    font-size: var(--dcs-font-xs);
    min-width: 0;
  }
  /* 图标接线板 Q8：引用胶囊路径前 13px 文件图标（路径、版本、移除按钮与高度不动） */
  .fqicon {
    flex: none;
    width: 13px;
    height: 13px;
    display: block;
    object-fit: contain;
  }
  .fqpath {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .fqver {
    flex: none;
    font-style: normal;
    opacity: 0.75;
  }
  button {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: 16px;
    height: 16px;
    padding: 0;
    border: none;
    border-radius: 999px;
    background: transparent;
    color: inherit;
    cursor: pointer;
    flex: none;
    &:hover {
      background: var(--el-color-primary-light-8);
    }
  }
}
/* Q15：消息级技能 chip 行（输入壳内、文本框上方；可逐个删） */
.mention-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 6px;

  .mchip {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    max-width: 100%;
    height: 24px;
    padding: 0 6px 0 8px;
    border: 1px solid var(--el-color-primary-light-7);
    border-radius: 999px;
    background: var(--el-color-primary-light-9);
    color: var(--el-color-primary);
    font-size: 12px;
    min-width: 0;

    > span {
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    button {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      width: 16px;
      height: 16px;
      padding: 0;
      border: none;
      border-radius: 999px;
      background: transparent;
      color: inherit;
      cursor: pointer;
      &:hover {
        background: var(--el-color-primary-light-8);
      }
    }
  }
}
/* Q8 消息编辑：输入壳内第一行的编辑条（照 ZCode：左边一句说明，右边 勾选 + 取消） */
.edit-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 8px;
  padding: 8px 12px 0;
  font-size: 13px;
  color: var(--dcs-text-secondary);

  .eb-tx {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    flex: 1 1 auto;
    min-width: 0;
  }
  .eb-ops {
    display: inline-flex;
    align-items: center;
    gap: 8px;
    flex: none;
  }
  .eb-rew {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    font-size: 12px;
    cursor: pointer;

    input {
      margin: 0;
      accent-color: var(--el-color-primary);
    }
    &.off {
      color: var(--dcs-text-placeholder);
      cursor: not-allowed;
    }
  }
  .eb-cancel {
    height: 22px;
    padding: 0 8px;
    border: 1px solid var(--dcs-border-color-light);
    border-radius: var(--dcs-radius-sm);
    background: var(--el-fill-color-light);
    color: var(--dcs-text-regular);
    font-family: inherit;
    font-size: 12px;
    cursor: pointer;

    &:hover:not(:disabled) {
      color: var(--el-color-primary);
      border-color: var(--el-color-primary-light-5);
    }
    &:disabled {
      cursor: not-allowed;
      opacity: 0.6;
    }
  }
  .eb-why,
  .eb-err {
    flex-basis: 100%;
    font-size: 12px;
    line-height: 18px;
    color: var(--dcs-text-placeholder);
  }
  .eb-err {
    color: var(--el-color-danger);
  }
}
/* Q10-01：编辑排队消息的编辑条（暂存说明 + 取消 / 保存并重发） */
.queue-edit-bar {
  margin: 0 0 8px;
  padding: 6px 10px;
  border: 1px solid var(--el-color-warning-light-5);
  border-radius: var(--dcs-radius-sm);
  background: color-mix(in srgb, var(--el-color-warning) 8%, transparent);
  color: var(--el-color-warning);
  .eb-note {
    font-size: 12px;
    color: var(--dcs-text-secondary);
  }
  .eb-save {
    height: 22px;
    padding: 0 10px;
    border: 1px solid var(--el-color-primary);
    border-radius: var(--dcs-radius-sm);
    background: var(--el-color-primary);
    color: var(--el-color-white);
    font-family: inherit;
    font-size: 12px;
    cursor: pointer;
    &:hover:not(:disabled) {
      background: var(--el-color-primary-light-3);
    }
    &:disabled {
      cursor: not-allowed;
      opacity: 0.6;
    }
  }
}
.draft-hint {
  margin: 0 2px 6px;
  font-size: 12px;
  line-height: 18px;
  color: var(--el-color-success);
}
.kept-hint {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
}
.kept-act {
  padding: 0;
  border: 0;
  background: transparent;
  color: inherit;
  font: inherit;
  line-height: inherit;
  text-decoration: underline;
  cursor: pointer;
}
.status-caps {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 6px;
}
.queue-bar {
  /* Q5-B（ZCode ConversationQueuePanel）：上圆角面板贴在输入壳上沿，底边被输入壳压住 28px */
  position: relative;
  z-index: 0;
  border: 0.5px solid var(--dcs-border-color-light);
  border-bottom: 0;
  border-top-left-radius: var(--dcs-radius-squircle);
  border-top-right-radius: var(--dcs-radius-squircle);
  padding: 4px 6px 28px;
  margin-bottom: -28px;
  background: var(--el-bg-color);
  font-size: 12px;

  .qb-hd {
    display: flex;
    align-items: center;
    justify-content: space-between;
    color: var(--dcs-text-secondary);
    margin-bottom: 4px;
  }
  .qb-go {
    border: 1px solid var(--el-color-primary-light-5);
    background: var(--el-color-primary-light-9);
    color: var(--el-color-primary);
    border-radius: 999px;
    font-size: 12px;
    padding: 2px 9px;
    cursor: pointer;
  }
  .qb-p {
    color: var(--dcs-color-warning);
    font-size: 12px;
    margin-bottom: 4px;
  }
  .qb-it {
    display: flex;
    align-items: center;
    gap: 6px;
    padding: 3px 0;
    color: var(--dcs-text-regular);

    .q-n {
      color: var(--dcs-text-placeholder);
    }
    .q-t {
      flex: 1;
      min-width: 0;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    .q-ops {
      display: flex;
      gap: 2px;

      button {
        border: none;
        background: none;
        cursor: pointer;
        color: var(--dcs-text-secondary);
        font-size: 12px;
        padding: 2px 5px;
        border-radius: 5px;

        &:hover:not(:disabled) {
          color: var(--el-color-primary);
          background: var(--el-color-primary-light-9);
        }
        &:disabled {
          cursor: not-allowed;
          opacity: 0.35;
        }

        /* 「立即」是这条的主操作：给它一圈细边，别和 ✎/✕ 混成一个图标组 */
        &.q-now {
          padding: 1px 7px;
          border: 1px solid var(--dcs-border-color-light);
          border-radius: 999px;
          font-size: 11px;
          line-height: 16px;
          color: var(--dcs-text-primary);

          &:hover {
            border-color: var(--el-color-primary);
          }
        }
      }
    }
    .q-editing {
      flex: none;
      font-size: 12px;
      color: var(--el-color-warning);
    }
  }
}
/* / 与 @ 命令菜单（批J-2：absolute 悬浮输入盒上方——原型 .slash，不再文档流下推） */
.cmdpop {
  position: absolute;
  /* Q12：锚定输入区容器：左右边与输入区对齐、side=top/sideOffset=0；空间不够翻下 */
  left: 0;
  right: 0;
  bottom: 100%;
  z-index: 30;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: 10px;
  background: var(--el-bg-color);
  box-shadow: 0 6px 24px rgba(16, 24, 40, 0.08);
  padding: 6px;
  max-height: 240px;
  overflow-y: auto;
  transform-origin: bottom left;

  &.below {
    top: 100%;
    bottom: auto;
    transform-origin: top left;
  }

  .cmd-tip {
    font-size: 11px;
    color: var(--dcs-text-placeholder);
    padding: 2px 6px 4px;
  }
  /* 批17 Q3：双分组组头（功能命令/快捷问句） */
  .cmd-grp {
    font-size: 11px;
    color: var(--dcs-text-placeholder);
    padding: 4px 6px 2px;
    border-top: 1px dashed var(--dcs-border, #e4e7ed);
    margin-top: 2px;
    &:first-of-type {
      border-top: none;
    }
  }
  .cmd-it {
    display: flex;
    align-items: baseline;
    gap: 10px;
    width: 100%;
    border: none;
    background: none;
    padding: 8px 12px;
    border-radius: 8px;
    cursor: pointer;
    text-align: left;

    .ci {
      flex: none;
      font-size: 13px;
    }
    b {
      /* 原型 .slash b：Consolas 等宽 600 定宽（命令名列对齐） */
      font-family: Consolas, Monaco, monospace;
      font-size: 12px;
      font-weight: 600;
      min-width: 56px;
      color: var(--dcs-text-primary);
      white-space: nowrap;
    }
    .cs {
      flex: 1;
      min-width: 0;
      font-size: 12px;
      color: var(--dcs-text-secondary);
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    &.on,
    &:hover {
      color: var(--el-color-primary);
      background: var(--el-color-primary-light-9);

      b {
        color: var(--el-color-primary);
      }
      /* 视觉席 U3 存疑项：选中高亮底上灰字 relation 对比度偏低（未复现丢失，模板恒渲染）——
         选中态提一档主色透明度，保证"我发布的/与我相关"在蓝底上可读 */
      .cs {
        color: var(--el-color-primary);
        opacity: 0.75;
      }
    }
  }
  .cmd-empty {
    padding: 8px;
    font-size: 12px;
    color: var(--dcs-text-placeholder);
    text-align: center;
  }
}
.folder-card {
  display: contents;
}
.folder-card.has-folder-bar {
  display: block;
  box-sizing: border-box;
  padding: 8px;
  background: var(--el-fill-color);
  border-radius: var(--dcs-radius-squircle);
  corner-shape: squircle;
  position: relative;
  z-index: 1;
}
/* 项目栏热区在第 2 层，只在模型面板展开时让输入卡盖过它。 */
.folder-card.has-folder-bar .box:has(.mpop) {
  z-index: 3;
}
/* 项目选择菜单打开时，输入卡上方的空态欢迎文字让位（隐藏但保留布局，菜单锚点不跳） */
:global(.main.ag-empty:has(.dcs-comp[data-folder-menu-open]) > .ag-dcol:has(.ag-h1)) {
  visibility: hidden;
}
.box {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 12px;
  container-type: inline-size;
  border: var(--composer-border-w, 1px) solid var(--color-border, var(--dcs-border-color-light));
  background: var(--color-input, var(--el-bg-color));
  /* Q2-1：ZCode 输入壳 32px squircle + 0.5px 边框 + 双层阴影（暗色无阴影） */
  border-radius: var(--dcs-radius-squircle);
  corner-shape: squircle;
  padding: 12px;
  box-shadow: var(--shadow-composer-soft, 0 1px 2px rgba(16, 24, 40, 0.04));
  transition:
    border-color 0.15s,
    box-shadow 0.15s,
    background 0.15s;

  &:hover {
    border-color: var(--color-border-hover, var(--dcs-border-color));
  }
  &.focus {
    border-color: var(--color-border-hover, var(--dcs-border-color));
  }
  &.dragover {
    border: 1px dashed var(--color-ask-foreground, var(--el-color-primary));
    background: var(--color-ask-surface, var(--el-color-primary-light-9));
  }
  textarea {
    width: 100%;
    /* 2026-12-07（02B，照 ZCode LexicalChatInput.tsx:1828）：min-h-10 max-h-40 = 40 / 160px，
       text-ui-base leading-5 = 14px / 20px。旧值 44px / 15px / 21px 比 ZCode 大一档，
       输入框看着比旁边的 28px 控件「胖」一点。 */
    min-height: 40px;
    max-height: 160px;
    border: none;
    outline: none;
    resize: none;
    font: inherit;
    font-size: 14px;
    line-height: 20px;
    padding: 10px 2px;
    color: var(--dcs-text-primary);
    background: transparent;

    &::placeholder {
      color: var(--dcs-text-placeholder);
      /* 原型：占位符单行省略（长轮换文案不折行） */
      text-overflow: ellipsis;
      overflow: hidden;
      white-space: nowrap;
    }
  }
}
.brow {
  display: flex;
  align-items: center;
  /* AU-13(1007拍板Q8)：4px 视觉实测过挤（余量环/思考档/发送互相贴住），放宽到 8px；
     窄容器档(@container)仍收 3px 保全小屏单行 */
  gap: 8px;

  .spacer {
    flex: 1;
  }
  /* 原型 v2.0 .btool 幽灵钮：无边框透明底/t3 字/13px/28px 高（批J-2 对齐） */
  .btool {
    display: flex;
    align-items: center;
    gap: 5px;
    border: 0;
    background: transparent;
    border-radius: 8px;
    height: 28px;
    padding: 0 8px;
    font-size: 13px;
    white-space: nowrap;
    flex: none;
    color: var(--dcs-text-secondary);
    cursor: pointer;
    position: relative;
    /* Q11：触发钮不再做 transform/transition:all，打开弹层时不移动热区/不让上下文位置抖 */
    transition: background-color 0.15s ease, color 0.15s ease, border-color 0.15s ease;

    &:hover {
      background: var(--color-hover, var(--el-fill-color-light));
      color: var(--color-foreground, var(--dcs-text-regular));
    }
  }
  /* Q10/Q11：模型触发钮与弹层同挂一个定位壳（弹层不再嵌在 button 里） */
  .combowrap {
    position: relative;
    display: inline-flex;
    align-items: center;
    flex: 0 1 auto;
    min-width: 0;
    max-width: 100%;
  }
  /* ➕ 钮（原型 .btools .bicon：28×28 无边框，hover 灰底） */
  .btool.bicon {
    width: 28px;
    height: 28px;
    padding: 0;
    justify-content: center;

    &:hover {
      background: var(--color-hover, var(--el-fill-color-light));
      color: var(--color-foreground, var(--dcs-text-regular));
    }
  }
  .bpill .tlabel {
    font-size: 13px;
  }
  /* Q5-1（2026-12-11）：模型 pill 的文字档现在一直显示（含 390），绿色充能条只剩重复信息；
     旧规则只对「非模型 pill」隐藏 tprog，模型 pill 补上后桌面会多出一根绿竖条 */
  .bpill.mpill .tprog {
    display: none;
  }
  /* 题9 案1：自主权档位常驻按钮（紧挨＋，图标+档名+下拉箭头）——弹层锚在按钮上方 */
  .modewrap {
    position: relative;
    display: inline-flex;
    flex: none;
  }
  .btool.bmode {
    gap: 4px;
    font-size: 12px;
    font-weight: 600;
    color: var(--dcs-text-regular);
    background: var(--el-fill-color-light);
    padding: 0 7px;

    .mlab {
      font-size: 12px;
      white-space: nowrap;
    }
    /* 全自动档=黄字警示（ZCode 对危险档同款），不是装饰 */
    &.warn {
      background: var(--color-warning-surface, #fff4e5);
      color: var(--color-warning-surface-foreground, #8a5a12);

      &:hover {
        background: var(--composer-warn-hover-bg, #ffefd9);
        color: var(--color-warning-surface-foreground, #74490c);
      }
    }
  }
  .modewrap .autopop {
    width: min(268px, 78vw);
  }
  /* R1 技能胶囊：蓝底亮态=正在生效；× 内钮独立 hover（点主体开 ➕ 面板，点 × 停用） */
  .bpill.spill {
    background: var(--color-ask-surface, #e8f3ff);
    color: var(--color-ask-foreground, var(--el-color-primary, #409eff));
    gap: 5px;

    .tlabel {
      max-width: 84px;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    .sx {
      flex: none;
      width: 16px;
      height: 16px;
      padding: 0;
      border: none;
      border-radius: 50%;
      background: transparent;
      color: inherit;
      cursor: pointer;
      display: inline-flex;
      align-items: center;
      justify-content: center;

      &:hover {
        background: var(--composer-ask-hover-bg, rgba(64, 158, 255, 0.18));
      }
    }
  }
  /* 批7 模型选择 pill：模型名截断防撑爆输入条（弹层里有全名） */
  .bpill.mpill .tlabel {
    max-width: 96px;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  /* 业务批5 Q3-A ③：默认行被滤（无价/停用）的警示态——暖橙底一眼可辨"默认出问题了"，
     与 title 的处理指引配套（点开弹层仍可手动选可用模型继续用） */
  .bpill.mpill.mpill-warn {
    background: var(--color-warning-surface, #fdf6ec);
    border-color: var(--composer-warn-border, #f3d19e);
    color: var(--color-warning-surface-foreground, #b88230);
  }
  /* G2 问题②：默认模型只读徽标——非交互态：去 hover 上浮、灰字弱化但可见。
     三审回修（dspro P1-1）：可收缩让位——带技能胶囊时窄屏行宽超内容盒，flex:none
     会把发送键挤出视口；徽标优先让位（文字收缩到 ellipsis），title 保底全名 */
  .bpill.mpill.mlock {
    cursor: default;
    color: var(--dcs-text-secondary, #909399);
    flex: 0 1 auto;
    min-width: 0;
  }
  .bpill.mpill.mlock:hover {
    transform: none;
    background: transparent;
    color: var(--dcs-text-secondary, #909399);
  }
  /* 会话状态合并环（批B B2：环=上下文已用%；14×14 / stroke 3.2 / 底环 .35） */
  .ring-btn {
    /* 批 A Q9：热区 20→28（ZCode ContextTrigger size-7）——环视觉仍 14px，横向 padding 补宽 */
    padding: 3px 7px;
    border-radius: 8px;

    /* 悬停变淡只落在环图标上——.ctxpop 是本按钮的子节点，按钮自身 opacity<1 会把整张悬停弹层
       一起变透明（2026-12-14 平台转向活体取证：悬停态有效不透明度 0.8，页面标题从弹层里透出来；
       下面的 .ctx-open 守卫只管点击常开态，管不到纯 CSS 的悬停展开态） */
    &:hover .ringwrap {
      opacity: 0.8;
    }
    /* 弹层展开时必须不透明——ctxpop 是本按钮子节点，按钮透明会连带弹层透底（视觉审查 2026-10-15 实锤） */
    &.ctx-open,
    &.ctx-open:hover {
      opacity: 1;
    }
    .ringwrap {
      position: relative;
      display: block;
      width: 14px;
      height: 14px;
      transition: opacity 0.15s;
    }
    .cring {
      width: 14px;
      height: 14px;
      display: block;

      .cr-bg {
        fill: none;
        stroke: var(--dcs-border-color-light);
        stroke-width: 3.2;
        opacity: 0.35;
      }
      .cr-fg {
        fill: none;
        stroke: var(--el-color-primary); /* 兜底；实际色由 :style CSS 对象按阈值覆盖（SVG 铁律） */
        stroke-width: 3.2;
        stroke-linecap: round;
        transform: rotate(-90deg);
        transform-origin: center;
        transition: stroke-dashoffset 0.3s;
      }
    }
    /* 额度哨兵点（不抢环色）：剩<20% 橙 / 用完红 */
    .qdot {
      position: absolute;
      top: -2px;
      right: -2px;
      width: 6px;
      height: 6px;
      border-radius: 50%;
      border: 1.5px solid var(--color-background, var(--dcs-bg, #fff));
      background: var(--color-background, var(--dcs-bg, #fff));

      &.orange {
        background: var(--el-color-warning);
      }
      &.red {
        background: var(--el-color-danger);
      }
    }
    /* 悬停明细（ctxpop；原型 L687-694：right:0 右锚防溢出；批B B2 双段卡+点击常开态）。
       ⚠️ 必须重置 white-space：.btool 的 nowrap 被卡片继承，长副文案（超 75% 变橙…）
       单行溢出 250px 卡片压到卡片外背景（5.3fh 视觉 P1 实证，2026-10-12 修） */
    .ctxpop {
      display: none;
      position: absolute;
      /* Q8-B：浮层宽 320px（ZCode 手机档同款 320 容量面板） */
      top: calc(100% + 8px);
      right: 0;
      width: 320px;
      /* 批A Q6 方向自适应：会话页输入框沉底、下方放不下时向上弹（会话页无 H1 可压） */
      &.up {
        top: auto;
        bottom: calc(100% + 8px);
      }
      padding: var(--ctxpop-pad, 11px 13px);
      border-radius: var(--ctxpop-radius);
      background: var(--color-popover, var(--el-bg-color-overlay, var(--el-bg-color)));
      border: 1px solid var(--color-border, var(--dcs-border-color-lighter));
      box-shadow: var(--shadow-status-panel, 0 6px 24px rgb(16 24 40 / 10%));
      flex-direction: column;
      gap: 5px;
      white-space: normal;
      /* 2026-11-15 用户实拍「行名和色点分家」：弹层是圆环 <button> 的子节点，
         UA 的 button{text-align:center} 被整卡继承（.bn flex:1 于是居中、52px 列里的
         「周池」也被居中顶偏）。弹层内一律左对齐，只让 .mv 等显式右对齐的规则生效。 */
      text-align: left;
      z-index: 20;
      cursor: default;

      b {
        font-size: var(--ctxpop-title-size, 12px);
        font-weight: var(--ctxpop-title-weight, 600);
        color: var(--color-foreground, var(--dcs-text-primary));
        margin-bottom: 0;
      }
      /* ---- 批 A Q6（2026-11-14 拍板案1）：上半=上下文构成 ---- */
      .ctx-top {
        display: flex;
        align-items: baseline;
        justify-content: space-between;
        gap: 8px;

        b {
          font-size: var(--ctxpop-title-size, 12px);
          font-weight: var(--ctxpop-title-weight, 600);
          color: var(--color-foreground, var(--dcs-text-primary));
        }
        .ctx-cap {
          font-size: var(--ctxpop-cap-size, 11px);
          color: var(--color-foreground-subtle, var(--dcs-text-placeholder));
          font-variant-numeric: tabular-nums;
          white-space: nowrap;
        }
      }
      /* 窗口未配置时的一行小字（兜底分母不能装成真值，见模板注释） */
      .ctx-fb {
        font-size: var(--ctxpop-fb-size, 10px);
        line-height: 1.5;
        color: var(--color-foreground-subtlest, var(--dcs-text-placeholder));
      }
      /* 堆叠条：整条=窗口（浅底）、填充=已用（分类色块依次铺开）、剩余=浅底。
         2026-11-15 微调：10px 太厚像药丸，收到 8px（参照 ZCode/WorkBuddy 的细条） */
      .cstack {
        display: flex;
        height: 8px;
        border-radius: 4px;
        background: var(--color-surface, var(--el-fill-color-light));
        overflow: hidden;
        margin-bottom: 2px;

        i {
          display: block;
          height: 100%;
        }
      }
      .ctx-bucket {
        display: flex;
        align-items: center;
        flex-wrap: wrap;
        gap: 6px;
        font-size: 12px;
        line-height: 1.6;
        color: var(--color-foreground, var(--dcs-text-primary));

        .dot {
          flex: none;
          width: 8px;
          height: 8px;
          border-radius: 2px;
        }
        .bn {
          flex: 1;
          min-width: 0;
        }
        .bp {
          flex: none;
          color: var(--color-foreground-subtle, var(--dcs-text-placeholder));
          font-variant-numeric: tabular-nums;
        }
      }
      .ctx-cache-row {
        display: flex;
        align-items: center;
        justify-content: space-between;
        gap: 8px;
        font-size: 12px;
        color: var(--color-foreground-subtle, var(--dcs-text-regular));
        .cv {
          color: var(--color-foreground, var(--dcs-text-primary));
          font-variant-numeric: tabular-nums;
        }
      }
      .ctxsec-hd {
        display: flex;
        align-items: center;
        gap: 6px;
        b {
          font-size: 14px;
          font-weight: 500;
          color: var(--color-foreground, var(--dcs-text-primary));
        }
      }
      .ctxrow {
        display: flex;
        align-items: center;
        gap: 7px;
        font-size: 12px;
        color: var(--color-foreground-subtle, var(--dcs-text-secondary));

        .cl {
          flex: none;
          min-width: var(--ctxpop-cl-min, 0);
          width: var(--ctxpop-cl-w, 52px);
          color: var(--color-foreground-subtle, var(--dcs-text-secondary));
        }
        .cv {
          flex: none;
          margin-left: auto;
          color: var(--color-foreground, var(--dcs-text-primary));
          font-variant-numeric: tabular-nums;
          white-space: nowrap;
        }
        .cbar {
          flex: 1;
          position: relative;
          height: 6px;
          border-radius: 3px;
          background: var(--color-surface, var(--el-fill-color-light));
          overflow: hidden;

          i {
            display: block;
            height: 100%;
            background: var(--color-success, var(--el-color-primary));
          }
        }
      }
      .ctxsub {
        font-size: var(--ctxpop-sub-size, 11px);
        color: var(--color-foreground-subtlest, var(--dcs-text-placeholder));
        line-height: 1.5;
        margin: var(--ctxpop-sub-margin, 0 0 5px 59px);
      }
      /* 业务批7 Q15 方案A（2026-10-14 拍板）：积分三池=三行微条（名字+6px条+%，对齐额度行列宽），
         恢复时间/精确值进 title hover；低于 20% 整行橙、耗尽红——替代 Q2 三迷你卡 */
      .mbrows {
        display: flex;
        flex-direction: column;
        gap: 5px;
        margin: 3px 0 1px;
      }
      /* 批A Q6：恢复时间从 title 挪进行内——一行小字说清两本账怎么回 */
      .mreset {
        font-size: var(--ctxpop-mreset-size, 10px);
        line-height: 1.5;
        color: var(--color-foreground-subtlest, var(--dcs-text-placeholder));
      }
      .mbrow {
        display: flex;
        align-items: center;
        gap: 7px;
        font-size: var(--ctxpop-mbrow-size, 11px);
        color: var(--color-foreground-subtle, var(--dcs-text-secondary));

        .mn {
          flex: none;
          width: var(--ctxpop-mn-width, 52px);
          color: var(--color-foreground-subtle, var(--dcs-text-placeholder));
        }
        .mtrack {
          flex: 1;
          height: 4px;
          border-radius: 2px;
          background: var(--color-surface, var(--el-fill-color-light));
          overflow: hidden;

          i {
            display: block;
            height: 100%;
            background: var(--color-success, #2f7a55);
          }
        }
        &.warn .mtrack i {
          background: var(--color-warning, #a8453c);
        }
        html[data-palette='zcode'] & .empty .mtrack i {
          background: var(--color-destructive, var(--dcs-color-danger));
        }
        .mv {
          flex: none;
          /* 2026-11-15 用户实拍「剩 100% 和剩 99% 没对齐」：min-width 会让列宽随文字变，
             「剩 100%」42px /「剩 99%」36px → 两行左端错位，mtrack 也被挤成一长一短
             （99% 的条反而更长）。改为固定列宽 + 两段式：「剩」靠左、数字靠右——
             两行列宽一致 ⇒ 微条等长；「剩」与数字各自对齐，整数位不同也不歪。 */
          width: 44px;
          display: flex;
          justify-content: flex-end;
          align-items: center;
          font-variant-numeric: tabular-nums;
          font-weight: 500;
          color: var(--color-foreground, var(--dcs-text-primary));

          /* 「剩」固定宽、数字固定占满余量并右对齐——两行左端/右端同时对齐；
             不用 auto margin / flex:1（实测在该容器里都不吃剩余空间，仍会左右差几像素） */
          .ml {
            flex: none;
            width: 13px;
          }
          .mvn {
            flex: none;
            width: 31px;
            text-align: right;
            font-variant-numeric: tabular-nums;
          }
        }
        &.warn .mv,
        &.warn .mn {
          color: var(--color-warning-surface-foreground, var(--el-color-warning));
        }
        &.empty .mv,
        &.empty .mn {
          color: var(--color-destructive-surface-foreground, var(--el-color-danger));
        }
      }
      /* 明细入口（学 WorkBuddy）：直达「租户管理→积分套餐」流水页 */
      .qlink {
        color: var(--color-ask-foreground, var(--el-color-primary));
        cursor: pointer;

        &:hover {
          text-decoration: underline;
        }
      }
      /* 批B B2：上下文段与额度段的分隔线 */
      .ctxdiv {
        height: 1px;
        background: var(--color-border, var(--dcs-border-color-lighter));
        margin: 4px 0;
      }
    /* Q4-1：消费方式徽标（积分订阅/钱包按量/已关闭） */
    .ctx-tag {
      flex: none;
      border-radius: 999px;
      padding: var(--ctxpop-tag-pad, 1px 9px);
      font-size: var(--ctxpop-tag-size, 11px);
      line-height: 1.6;

      &.tag-credit {
        background: var(--color-success-surface, var(--el-color-success-light-9, #f0f9eb));
        border: 1px solid var(--ctxpop-tag-credit-border, var(--el-color-success-light-5, #b3e19d));
        color: var(--color-success-surface-foreground, var(--el-color-success, #67c23a));
      }
      &.tag-wallet {
        background: var(--color-ask-surface, var(--el-color-primary-light-9, #ecf5ff));
        border: 1px solid var(--ctxpop-tag-wallet-border, var(--el-color-primary-light-5, #a0cfff));
        color: var(--color-ask-foreground, var(--el-color-primary, #409eff));
      }
      &.tag-closed {
        background: var(--color-surface, var(--el-fill-color-light));
        border: 1px solid var(--color-border, var(--el-border-color));
        color: var(--color-foreground-subtle, var(--el-text-color-secondary));
      }
    }
    }
    &:hover .ctxpop,
    &:focus-visible .ctxpop,
    &.ctx-open .ctxpop {
      display: flex;
    }
  }
  /* 发送/停止键族（原型 L255-256/672-673：8px 方圆角） */
  .round-btn {
    width: 28px;
    height: 28px;
    font-size: 13px;
    border-radius: var(--composer-send-radius);
    border: none;
    display: flex;
    align-items: center;
    justify-content: center;
    cursor: pointer;
    color: var(--color-primary-foreground, #fff);
    background: var(--color-primary, #1f2937);
    flex: none;
    position: relative;
    transition: all 0.15s;

    &.send:hover {
      background: var(--color-primary, #111827);
      opacity: var(--composer-send-hover-opacity, 1);
    }
    &.stop {
      background: var(--color-secondary, var(--el-bg-color));
      color: var(--color-foreground-subtle, var(--dcs-text-secondary));
      border: var(--composer-stop-border, 1px solid var(--dcs-border-color-light));
      display: none;

      &.show {
        display: flex;
      }
      &:hover {
        color: var(--color-destructive, var(--dcs-color-danger));
        border-color: var(--color-destructive, var(--dcs-color-danger));
      }
    }
    &.send.dim {
      background: var(--color-primary, #1f2937);
      opacity: 0.45;
      cursor: default;
    }
    /* 排队角标（原型 .qb：琥珀底+白描边+穿透禁用；挂 send 恒可显，不依赖 busy 换色） */
    .qb {
      position: absolute;
      top: -5px;
      right: -5px;
      width: 15px;
      height: 15px;
      border-radius: 50%;
      background: var(--color-warning, var(--dcs-color-warning, #e6a23c));
      border: 1.5px solid var(--color-background, #fff);
      color: var(--color-warning-foreground, #fff);
      font-size: 10px;
      font-weight: 700;
      line-height: 12px;
      text-align: center;
      pointer-events: none;
    }
  }
}
/* 弹层族（原型 .autopop v2.0 L807-810+L867：268px/12px 圆角/默认左锚；tpop 右锚） */
/* 批A三审回修：合成弹层上方空间不够时向下弹（与 ctxpop 同思路；仅 combo 挂 below） */
.combo-pill.below .autopop {
  top: calc(100% + 8px);
  bottom: auto;
  transform-origin: top left;
}
/* Q11：打开态文案居中；宽度由打开前测量锁死（inline style），不再用 CSS 改宽引发布局跳 */
.combo-pill.picker-open {
  justify-content: center;
  background: var(--el-fill-color-light);
  border-color: transparent;
}
.combo-pill.picker-open .tlabel {
  font-weight: 500;
  color: var(--dcs-text-regular);
}
.autopop.below {
  top: calc(100% + 8px);
  bottom: auto;
  transform-origin: top left;
}
.autopop {
  position: absolute;
  bottom: calc(100% + 8px);
  left: 0;
  width: min(268px, 92cqw);
  background: var(--color-popover, var(--el-bg-color));
  border: 1px solid var(--color-border, var(--dcs-border-color-light));
  border-radius: 12px;
  box-shadow: var(--shadow-popover, 0 10px 28px rgba(0, 0, 0, 0.14));
  padding: 4px 4px 6px;
  z-index: 40;
  animation: apopIn 0.12s cubic-bezier(0.2, 0.8, 0.3, 1);
  transform-origin: bottom left;

  &.tpop {
    left: auto;
    right: 0;
    transform-origin: bottom right;
  }
  /* 原型 autoPop(btn,1)→.autopop.alignend：自主权弹层右锚（用户反馈：左侧弹出与原型不符） */
  &.alignend {
    left: auto;
    right: 0;
    transform-origin: bottom right;
  }
  /* 批7 模型弹层：右锚已由 tpop 提供，这里只放宽行高容纳双行（模型名+厂商/徽标副句） */
  &.mpop {
    .apopt .aptx {
      b {
        display: block;
        max-width: 168px;
        overflow: hidden;
        text-overflow: ellipsis;
        white-space: nowrap;
      }
      span {
        font-size: 11px;
        color: var(--dcs-text-placeholder);
      }
    }
  }
  .apopt {
    display: flex;
    align-items: center;
    gap: 9px;
    width: 100%;
    padding: 7px 9px;
    border: none;
    background: none;
    border-radius: 8px;
    cursor: pointer;
    text-align: left;
    font: inherit;
    color: var(--dcs-text-secondary);

    &:hover {
      background: var(--el-fill-color-light);
    }
    /* 原型 v2.0 选中态：仅图标+标题变蓝，无整行底色 */
    &.on {
      color: var(--dcs-text-regular);
      background: transparent;
    }
    .apic {
      display: flex;
      flex: none;
    }
    &.on .apic {
      color: var(--el-color-primary);
    }
    .aptx {
      display: flex;
      flex-direction: column;
      gap: 1px;
      flex: 1;
      min-width: 0;

      b {
        font-size: 13px;
        font-weight: 500;
        color: var(--dcs-text-primary);
      }
      span {
        font-size: 11px;
        color: var(--dcs-text-placeholder);
        font-weight: 400;
      }
    }
    &.on .aptx b {
      color: var(--el-color-primary);
    }
    .apck {
      flex: none;
      color: var(--el-color-primary);
    }
  }
  /* ===== Q2-1 + Q3（2026-12-13 拍板）：ZCode 同构选择器（288px 模型栏；右开 256px 供应商子栏） ===== */
  &.zpicker {
    width: min(288px, 92cqw);
    padding: 6px;
  }
  .zprov {
    display: flex;
    align-items: center;
    gap: 6px;
    width: 100%;
    min-height: 30px;
    padding: 4px 6px;
    border: none;
    border-radius: var(--dcs-radius-md);
    background: transparent;
    color: var(--dcs-text-regular);
    font: inherit;
    text-align: left;
    cursor: pointer;

    &:hover,
    &[aria-expanded='true'] {
      background: var(--el-fill-color-light);
    }
    &:focus-visible {
      outline: none;
      box-shadow: inset 0 0 0 2px var(--el-color-primary-light-7);
    }
  }
  .zprov .pname {
    min-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
    font-size: 12px;
    font-weight: 600;
  }
  .zprov .pchev {
    margin-left: auto;
    flex: none;
    color: var(--dcs-text-placeholder);
    transform: rotate(-90deg);
  }
  .zspin {
    margin-left: auto;
    flex: none;
    width: 12px;
    height: 12px;
    border: 2px solid var(--el-border-color-lighter);
    border-top-color: var(--dcs-text-secondary);
    border-radius: var(--el-border-radius-circle);
    animation: zspin 0.7s linear infinite;
  }
  @keyframes zspin {
    to {
      transform: rotate(360deg);
    }
  }
  .zsep {
    height: 1px;
    background: var(--dcs-border-color-light-7, #e4e7ed);
    margin: 4px -6px;
  }
  .zsrow {
    display: flex;
    align-items: center;
    gap: 8px;
    margin: 4px 2px;
    padding-left: 6px;
  }
  .zsrow .zslabel {
    flex: none;
    font-size: 12px;
    color: var(--dcs-text-subtle, var(--dcs-text-secondary));
    white-space: nowrap;
  }
  .zsrow .sbox {
    position: relative;
    flex: 1;
    min-width: 0;
    display: flex;
    align-items: center;
  }
  .zsrow .sicon {
    position: absolute;
    left: 9px;
    color: var(--dcs-text-placeholder);
    pointer-events: none;
  }
  .zsrow input {
    width: 100%;
    height: 30px;
    border: 1px solid transparent;
    border-radius: 999px;
    background: transparent;
    padding: 0 28px 0 28px;
    font: inherit;
    font-size: 12px;
    color: var(--dcs-text-primary);
    outline: none;
    box-sizing: border-box;
    transition: border-color 0.15s ease;
  }
  .zsrow .sbox:hover input {
    border-color: var(--dcs-border-color-light);
  }
  .zsrow .sbox:focus-within input {
    border-color: var(--dcs-border-color-light);
    background: transparent;
    box-shadow: none;
  }
  .zsrow input::placeholder {
    color: var(--dcs-text-placeholder);
  }
  .zsrow .sclr {
    position: absolute;
    right: 7px;
    width: 16px;
    height: 16px;
    padding: 0;
    border: none;
    border-radius: var(--el-border-radius-circle);
    background: var(--el-fill-color-dark);
    color: var(--dcs-text-secondary);
    display: flex;
    align-items: center;
    justify-content: center;
    cursor: pointer;
  }
  .zmlist {
    max-height: 240px;
    overflow-y: auto;
    overscroll-behavior: contain;
    padding: 2px;
  }
  .zmrow {
    display: flex;
    align-items: center;
    gap: 6px;
    width: 100%;
    min-height: 32px;
    padding: 4px 7px;
    border: none;
    border-radius: var(--dcs-radius-md);
    background: transparent;
    color: var(--color-foreground, var(--dcs-text-regular));
    font: inherit;
    text-align: left;
    cursor: pointer;

    &:hover {
      background: var(--color-menu-hover, var(--el-fill-color-light));
    }
    &.on {
      background: var(--color-surface-hover, var(--el-fill-color));
    }
    &:focus-visible {
      outline: none;
      box-shadow: inset 0 0 0 2px var(--el-color-primary-light-7);
    }
    .apic {
      flex: none;
      display: flex;
      color: var(--dcs-text-placeholder);
    }
    .mn {
      flex: 1;
      min-width: 0;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
      font-size: 13px;
    }
    .msub {
      flex: none;
      font-size: 12px;
      color: var(--dcs-text-placeholder);
    }
    .vb {
      flex: none;
      border: none;
      border-radius: 999px;
      font-size: 12px;
      line-height: 16px;
      padding: 0 6px;
      background: var(--el-fill-color-light);
      color: var(--dcs-text-secondary);
    }
    .mrate {
      flex: none;
      font-size: 12px;
      color: var(--dcs-text-secondary);
      font-variant-numeric: tabular-nums;
      white-space: nowrap;
    }
    /* Q4/Q5：默认行绿色「默认」、手选非默认行灰色「上次使用」——不挤占名称/倍率/勾选布局 */
    .mtag {
      flex: none;
      display: inline-flex;
      align-items: center;
      padding: 0 5px;
      border-radius: 4px;
      font-size: 12px;
      line-height: 16px;
      white-space: nowrap;
    }
    .mtag-def {
      color: var(--dcs-color-success);
      background: var(--dcs-color-success-light-9);
    }
    .mtag-last {
      color: var(--dcs-text-secondary);
      background: var(--el-fill-color-light);
    }
    .ck2 {
      flex: none;
      display: flex;
      color: var(--dcs-text-secondary);
      visibility: hidden;
    }
    &.on .ck2 {
      visibility: visible;
    }
    &.on .mrate {
      color: var(--dcs-text-primary);
      font-weight: 600;
    }
  }
  /* Q4/Q5：选择器底部说明行——图内折行，窄屏不横向溢出 */
  .zpicker-hint {
    margin: 4px 6px 2px;
    padding-top: 6px;
    border-top: 1px solid var(--color-border, var(--dcs-border-color-light-7, var(--el-border-color-lighter)));
    font-size: 12px;
    line-height: 1.5;
    color: var(--dcs-text-secondary);
    overflow-wrap: anywhere;
  }
  .zempty {
    padding: 18px 8px;
    text-align: center;
    font-size: 12px;
    color: var(--dcs-text-placeholder);
    button {
      margin-top: 6px;
      border: none;
      background: transparent;
      color: var(--el-color-primary);
      font-size: 12px;
      cursor: pointer;
    }
  }
  .zro {
    padding: 6px 8px;
    font-size: 12px;
    color: var(--dcs-text-secondary);
  }
  /* Q2-1（2026-12-31 拍板）：自选开着但可选清单为空 → 空态卡（原因 + 下一步；管理员给按钮，成员给联系文案） */
  .zemptycard {
    display: flex;
    flex-direction: column;
    gap: 4px;
    margin: 4px 2px 2px;
    padding: 8px 9px;
    border-radius: var(--dcs-radius-md);
    background: var(--color-warning-surface, var(--dcs-color-warning-light-9));
    color: var(--color-warning-surface-foreground, var(--dcs-color-warning));
    line-height: 1.5;

    .zetitle {
      font-size: 13px;
      font-weight: 600;
    }
    .zedesc {
      min-width: 0;
      font-size: 12px;
      overflow-wrap: anywhere;
    }
    .zebtn {
      align-self: flex-start;
      margin-top: 2px;
      padding: 3px 10px;
      border: 1px solid var(--el-color-primary-light-5);
      border-radius: 999px;
      background: var(--el-color-primary-light-9);
      color: var(--el-color-primary);
      font: inherit;
      font-size: 12px;
      font-weight: 600;
      cursor: pointer;

      &:hover {
        background: var(--el-color-primary-light-8);
      }
    }
    .zecontact {
      font-size: 12px;
      font-weight: 600;
    }
  }
  .zeff {
    border-top: 1px solid var(--color-border, var(--dcs-border-color-light-7, #e4e7ed));
    margin-top: 4px;
    padding: 7px 6px 4px;

    .eh {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 8px;
      font-size: 12px;
      color: var(--dcs-text-secondary);

      b {
        font-size: 12px;
        font-weight: 600;
        color: var(--dcs-text-primary);
      }
    }
  }
  /* 思考强度滑杆（对齐 ZCode composer-thought-slider：绿轨 + 白钮 + 三档白点 + 最深档气泡） */
  .zslider {
    position: relative;
    height: 32px;
    margin-top: 4px;
    cursor: pointer;
    outline: none;
    touch-action: none;

    &:focus-visible {
      outline: 2px solid var(--el-color-primary-light-5);
      outline-offset: 2px;
      border-radius: 999px;
    }
    .track {
      position: absolute;
      left: 0;
      right: 0;
      top: 4px;
      height: 24px;
      border-radius: 999px;
      background: var(--el-fill-color);
      box-shadow: inset 0 0 0 1px var(--dcs-border-color-light-7, #e4e7ed);
      overflow: hidden;
    }
    .fill {
      position: absolute;
      inset: 0 auto 0 0;
      border-radius: 999px;
      background: var(--el-color-success, #22c55e);
      transition: width 0.12s ease-out;

      &.g1 {
        width: 14px;
      }
      &.g2 {
        width: calc(14px + (100% - 28px) * 0.5);
      }
      &.g3 {
        width: 100%;
      }
      &::before {
        content: '';
        position: absolute;
        inset: 0;
        border-radius: inherit;
        opacity: 0;
        transition: opacity 0.2s ease-out;
        background: linear-gradient(270deg, #3b82f6 0%, #22c55e 100%);
      }
      &[data-max='true']::before {
        opacity: 1;
      }
    }
    .bubbles {
      position: absolute;
      inset: 0;
      overflow: hidden;
      border-radius: inherit;
      pointer-events: none;

      i {
        position: absolute;
        display: block;
        width: 2px;
        height: 2px;
        border-radius: 999px;
        background: #fff;
        opacity: 0;
        animation: zsliderBubble linear infinite;
      }
      i:nth-child(1) { top: 4px; width: 2px; height: 2px; animation-duration: 2.6s; animation-delay: -0.4s; }
      i:nth-child(2) { top: 13px; width: 3px; height: 3px; animation-duration: 3.2s; animation-delay: -2.1s; }
      i:nth-child(3) { top: 7px; width: 4px; height: 4px; animation-duration: 2.8s; animation-delay: -1.1s; }
      i:nth-child(4) { top: 17px; width: 2px; height: 2px; animation-duration: 3.6s; animation-delay: -0.8s; }
      i:nth-child(5) { top: 2px; width: 3px; height: 3px; animation-duration: 3s; animation-delay: -2.5s; }
      i:nth-child(6) { top: 11px; width: 2px; height: 2px; animation-duration: 3.4s; animation-delay: -1.7s; }
      i:nth-child(7) { top: 5px; width: 3px; height: 3px; animation-duration: 3.1s; animation-delay: -0.9s; }
      i:nth-child(8) { top: 16px; width: 4px; height: 4px; animation-duration: 2.9s; animation-delay: -2.3s; }
      i:nth-child(9) { top: 9px; width: 2px; height: 2px; animation-duration: 3.5s; animation-delay: -0.2s; }
      i:nth-child(10) { top: 1px; width: 2px; height: 2px; animation-duration: 2.7s; animation-delay: -1.8s; }
      i:nth-child(11) { top: 14px; width: 3px; height: 3px; animation-duration: 3.3s; animation-delay: -1.2s; }
      i:nth-child(12) { top: 6px; width: 4px; height: 4px; animation-duration: 2.9s; animation-delay: -3.1s; }
    }
    .stops {
      position: absolute;
      left: 14px;
      right: 14px;
      top: 0;
      bottom: 0;
      display: flex;
      align-items: center;
      justify-content: space-between;
      pointer-events: none;

      .stop {
        width: 4px;
        height: 4px;
        border-radius: var(--el-border-radius-circle);
        background: var(--dcs-text-placeholder);
        opacity: 0.6;

        &.on {
          background: #fff;
          opacity: 0.6;
        }
      }
    }
    .thumb {
      position: absolute;
      top: 2px;
      width: 28px;
      height: 28px;
      box-sizing: border-box;
      border-radius: var(--el-border-radius-circle);
      background: #fff;
      border: 1px solid #cfd6df;
      box-shadow: 0 1px 4px rgba(15, 23, 42, 0.18);
      transform: translateX(-50%);
      pointer-events: none;
      transition: left 0.12s ease-out;
    }
    .zhint {
      position: absolute;
      bottom: calc(100% + 2px);
      transform: translateX(-50%);
      background: #111827;
      color: #fff;
      font-size: 12px;
      line-height: 1.4;
      padding: 2px 5px;
      border-radius: var(--dcs-radius-sm);
      white-space: nowrap;
      pointer-events: none;
      z-index: 1;
    }
  }
  @keyframes zsliderBubble {
    0% {
      transform: translateX(104%);
      opacity: 0;
    }
    15%,
    80% {
      opacity: 0.4;
    }
    100% {
      transform: translateX(-4%);
      opacity: 0;
    }
  }
  @media (prefers-reduced-motion: reduce) {
    .zslider .bubbles {
      display: none;
    }
    .zslider .fill,
    .zslider .thumb {
      transition: none;
    }
  }
  .zalert {
    display: flex;
    align-items: center;
    gap: 6px;
    margin: 4px 2px;
    padding: 5px 7px;
    border-radius: var(--dcs-radius-md);
    background: var(--color-destructive-surface, var(--el-color-danger-light-9));
    color: var(--color-destructive-surface-foreground, var(--el-color-danger-dark-2));
    font-size: 12px;
    line-height: 1.4;

    button {
      margin-left: auto;
      padding: 0;
      border: none;
      background: transparent;
      color: inherit;
      font-size: 12px;
      text-decoration: underline;
      cursor: pointer;
    }
  }
  .zsub {
    position: absolute;
    top: 0;
    width: 256px;
    max-height: 430px;
    overflow-y: auto;
    overscroll-behavior: contain;
    padding: 6px;
    background: var(--color-menu, var(--el-bg-color));
    border: 1px solid var(--color-border, var(--dcs-border-color-light));
    border-radius: var(--dcs-radius-lg);
    box-shadow: var(--shadow-popover, 0 16px 40px rgba(15, 23, 42, 0.16));
    z-index: 2;

    &.side-right {
      left: calc(100% + 8px);
      right: auto;
    }
    &.side-left {
      right: calc(100% + 8px);
      left: auto;
    }
  }
  .zsub .zback {
    display: none;
  }
  .zprovrow {
    display: flex;
    align-items: center;
    gap: 6px;
    width: 100%;
    min-height: 30px;
    padding: 4px 6px;
    border: none;
    border-radius: var(--dcs-radius-md);
    background: transparent;
    color: var(--color-foreground, var(--dcs-text-regular));
    font: inherit;
    text-align: left;
    cursor: pointer;

    &:hover {
      background: var(--color-menu-hover, var(--el-fill-color-light));
    }
    &.on {
      background: var(--color-surface-hover, var(--el-fill-color));
    }
    &:focus-visible {
      outline: none;
      box-shadow: inset 0 0 0 2px var(--el-color-primary-light-7);
    }
    .pn {
      flex: 1;
      min-width: 0;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
      font-size: 12px;
    }
    .pcount {
      flex: none;
      font-size: 12px;
      color: var(--color-foreground-subtlest, var(--dcs-text-placeholder));
    }
    .ck2 {
      flex: none;
      display: flex;
      color: var(--el-color-primary);
      visibility: hidden;
    }
    &.on .ck2 {
      visibility: visible;
    }
  }
  .zmng {
    display: block;
    width: 100%;
    min-height: 28px;
    padding: 4px 7px;
    border: none;
    border-radius: var(--dcs-radius-md);
    background: transparent;
    text-align: left;
    font: inherit;
    font-size: 12px;
    color: var(--el-color-primary);
    cursor: pointer;

    &:hover {
      background: var(--color-menu-hover, var(--el-fill-color-light));
    }
  }
  /* 窄屏（ZCode <640px 两级导航）：子菜单变成面板内二级页，顶部「‹ 返回」 */
  @media (max-width: 640px) {
    .zsub.side-right,
    .zsub.side-left {
      position: absolute;
      inset: 0;
      width: auto;
      max-height: none;
      border: none;
      box-shadow: none;
      background: var(--color-menu, var(--el-bg-color));
      z-index: 2;
    }
    .zsub .zback {
      display: block;
      width: 100%;
      padding: 6px;
      border: none;
      background: transparent;
      text-align: left;
      font: inherit;
      font-size: 12px;
      color: var(--el-color-primary);
      cursor: pointer;
    }
  }
}
/* 思考充能条（原型 .tprog：3×13 竖条，tfill 高度=(档位+1)/3） */
.tprog {
  width: 3px;
  height: 13px;
  border-radius: 2px;
  background: rgb(0 0 0 / 10%);
  position: relative;
  overflow: hidden;
  flex: none;

  .tfill {
    position: absolute;
    left: 0;
    bottom: 0;
    width: 100%;
    background: var(--dcs-color-success);
    border-radius: 2px;
    /* Q3：ZCode 同款 spring 曲线（cubic-bezier 0.34,1.56,0.64,1) 300ms——档位切换有回弹感 */
    transition: height 0.3s cubic-bezier(0.34, 1.56, 0.64, 1);
  }
}
/* ➕ 添加面板（原型 addpop） */
.addpop {
  position: absolute;
  /* Q12：宽度取输入区容器实际宽度（left/right 对齐），side=top / sideOffset=0；空间不足翻下 */
  bottom: 100%;
  left: 0;
  right: 0;
  width: 100%;
  box-sizing: border-box;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: 16px;
  background: var(--el-bg-color);
  box-shadow: 0 6px 24px rgba(16, 24, 40, 0.08);
  padding: 6px;
  z-index: 40;
  max-height: min(420px, 48vh);
  display: flex;
  flex-direction: column;
  line-height: 1.45;
  transform-origin: bottom center;

  &.below {
    top: 100%;
    bottom: auto;
    transform-origin: top center;
  }

  /* Q12：技能加载 4 行骨架 / 空态 / 错误重试，避免异步目录闪空 */
  .askel {
    display: flex;
    flex-direction: column;
    gap: 4px;
    padding: 7px 10px;
    span {
      display: block;
      height: 12px;
      border-radius: var(--dcs-radius-sm);
      background: var(--el-fill-color-light);
      &.last {
        width: 60%;
      }
    }
  }
  .aempty {
    padding: 10px 10px;
    font-size: 12px;
    color: var(--dcs-text-placeholder);
  }

  .alist {
    flex: 1 1 auto;
    min-height: 0;
    overflow-y: auto;
    scrollbar-width: thin;
  }

  /* 标题/行/分组/底条全按原型 L642-651 字号与间距（批J-1 塌样修复）；行高显式钉死防继承 */
  .ah {
    font-size: 12px;
    line-height: 18px;
    color: var(--dcs-text-placeholder);
    padding: 6px 10px 4px;
    flex: none;
  }
  .arow {
    display: flex;
    align-items: center;
    gap: 10px;
    width: 100%;
    border: none;
    background: none;
    padding: 7px 10px;
    border-radius: 8px;
    cursor: pointer;
    text-align: left;
    font: inherit;
    font-size: 13px;
    line-height: 20px;
    color: var(--color-foreground, var(--dcs-text-primary));

    /* 图标容器（IconSpan 根）：绝不能吃 flex:1——旧版 span 通配误伤 iswap 撑到 287px 整行网格断裂（视觉塌样根因） */
    > .iswap {
      flex: none;
      color: var(--dcs-text-secondary);
    }
    > b {
      font-weight: 500;
      white-space: nowrap;
    }
    /* 说明文字：自然宽度+省略（原型 L647 无 flex:1，胶囊靠自身 margin-left:auto 推右） */
    > span:not(.mch):not(.tagline):not(.iswap) {
      font-size: 12px;
      color: var(--dcs-text-placeholder);
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    .mch {
      margin-left: auto;
      flex: none;
      display: inline-flex;
      align-items: center;
      gap: 2px;
      font-size: 11px;
      color: var(--dcs-text-secondary);
      border: 1px solid var(--color-border, var(--dcs-border-color-light));
      border-radius: 6px;
      padding: 1px 8px;
      line-height: 18px;
      background: var(--color-card, var(--el-bg-color));
      white-space: nowrap;
      &.hot {
        color: var(--color-warning-surface-foreground, var(--dcs-color-warning, #e6a23c));
        border-color: var(--composer-warn-border, #f3d19e);
      }
    }
    .tagline {
      margin-left: auto;
      flex: none;
      font-size: 11px;
      color: var(--dcs-text-placeholder);
      border: 1px solid var(--color-border, var(--dcs-border-color-light));
      border-radius: 8px;
      padding: 0 6px;
      line-height: 16px;
      &.on {
        color: var(--color-success-surface-foreground, var(--el-color-success, #67c23a));
        border-color: var(--ctxpop-tag-credit-border, var(--el-color-success-light-8, #b3e19d));
      }
    }
    &.soon {
      cursor: default;
      opacity: 0.75;
    }
    &:disabled {
      cursor: not-allowed;
    }
    &:not(.soon):hover {
      background: var(--color-menu-hover, var(--el-fill-color-light));
    }
    &.aerr > span {
      color: var(--dcs-text-placeholder);
    }
    &:focus-visible {
      outline: none;
      box-shadow: inset 0 0 0 2px var(--el-color-primary-light-7);
    }
  }
  .agrp {
    font-size: 11px;
    line-height: 16px;
    color: var(--dcs-text-placeholder);
    padding: 10px 10px 4px;
  }
  /* R1 技能行选中态：浅蓝底+主色名（与 .apopt.on 弹层选项同语义，克制企业风） */
  .arow.on {
    background: var(--el-color-primary-light-9);

    > b {
      color: var(--el-color-primary);
    }
  }
  .atile {
    flex: none;
    width: 20px;
    height: 20px;
    border-radius: 6px;
    color: var(--app-primary-ink);
    font-size: 11px;
    font-style: normal;
    display: flex;
    align-items: center;
    justify-content: center;

    &.todo {
      background: var(--el-color-primary);
    }
    &.urge {
      background: var(--dcs-color-warning);
    }
    &.cast {
      background: var(--dcs-color-success);
    }
  }
  .afoot {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 6px 12px;
    padding: 8px 10px 6px;
    margin-top: 6px;
    border-top: 1px solid var(--dcs-border-color-light);
    font-size: 12px;
    line-height: 18px;
    color: var(--dcs-text-placeholder);
    flex: none;

    /* Q12：底栏只留真实快捷键；右侧操作提示自然折行，窄屏不溢出 */
    .ahint {
      margin-left: auto;
      display: inline-flex;
      align-items: center;
      gap: 4px;
      white-space: nowrap;
    }

    /* 原型 .akey 键帽（L651）：16px 见方灰底描边居中 */
    .akey {
      min-width: 16px;
      height: 16px;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      border: 1px solid var(--dcs-border-color-light);
      border-radius: 4px;
      background: var(--el-fill-color-light);
      font-size: 11px;
      color: var(--dcs-text-secondary);
      padding: 0 3px;
      margin-right: 4px;
    }
  }
}
.hint {
  margin: 6px 2px 0;
  font-size: 11px;
  color: var(--dcs-text-placeholder);
  text-align: center;
}
/* 专家团（第三期）：新任务提示行复用 .hint 字号档（不新写字号）；文字比免责提示亮一档 */
.team-hint {
  color: var(--dcs-text-secondary);
  max-width: var(--dcs-col-max, 900px);
  margin-left: auto;
  margin-right: auto;
}
.zpicker-main {
  display: contents;
}
/* 工作台由模型名让出空间，主按钮和模式、专家入口保持原尺寸。 */
.brow.workspace-tools {
  .combo-pill {
    min-width: 0;
    max-width: 100%;
  }
  .ring-btn {
    background: var(--color-surface-hover, var(--el-fill-color-light));

    .cring .cr-bg {
      stroke: var(--color-foreground-subtle, var(--dcs-text-secondary));
      opacity: 1;
    }
    .ctxpop {
      max-width: calc(100vw - 24px);
      max-height: var(--ctx-room);
      overflow-y: auto;
      overscroll-behavior: contain;

      &.up {
        bottom: var(--ctx-above-input);
      }
      > * {
        flex-shrink: 0;
      }
    }
    &.ctx-dismissed .ctxpop {
      display: none;
    }
  }
  .zpicker {
    display: flex;
    flex-direction: column;
  }
  .zpicker-main {
    min-height: 0;
    display: flex;
    flex-direction: column;

    > :not(.zmlist) {
      flex-shrink: 0;
    }
    /* 矮屏滚动整个主栏。厂商子栏独立定位，打开时也不能让滑杆溢出。 */
    &.scroll-picker {
      display: block;
      overflow-y: auto;
      overscroll-behavior: contain;

      .zmlist {
        max-height: none;
      }
    }
  }
  /* 工具行可以省略，打开后须能辨认仅尾码不同的型号。 */
  .zmrow .mn,
  .zro {
    white-space: normal;
    overflow-wrap: anywhere;
  }
}
/* 320 宽选中四字专家时，给型号首字和省略号留出空间。 */
@container (max-width: 300px) {
  .brow.workspace-tools .combo-pill {
    padding-inline: 1px;
    gap: 1px;
  }
}
/* 文件栏收紧规则切换前后都给图标首字和省略号留足宽度。 */
@container (max-width: 324px) {
  .has-fp .brow.workspace-tools {
    gap: 1px;
  }
}
@container (max-width: 300px) {
  .brow.workspace-tools {
    gap: 1px;
  }
}
/* 桌面专家名仍保留原来的宽度，极窄时只收紧两颗按钮内部的留白。 */
@media (min-width: 641px) {
  @container (max-width: 300px) {
    .brow.workspace-tools {
      :deep(.etp-btn) {
        padding-inline: 2px;
        gap: 1px;
      }
      .btool.bmode {
        padding-inline: 5px;
      }
    }
  }
}
/* 右侧文件栏拉满时，桌面专家名比手机更宽，型号需要多留一字。 */
@container (max-width: 320px) {
  .has-fp .brow.workspace-tools .combo-pill {
    padding-inline: 1px;
    gap: 1px;
  }
}
/* Q6-1（2026-12-31 拍板）：审慎专家辅助参考灰字行——1440 一行约 18px、390 自动换行约 42px，不横向溢出 */
.cautious-hint {
  margin: 6px auto 0;
  max-width: var(--dcs-col-max, 900px);
  padding: 0 10px;
  box-sizing: border-box;
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  color: var(--dcs-text-secondary);
  text-align: center;
  overflow-wrap: anywhere;

  .ch-tx {
    overflow-wrap: anywhere;
  }

  .ch-detail {
    margin-left: 4px;
    padding: 0;
    border: 0;
    background: none;
    color: var(--dcs-text-secondary);
    font-family: inherit;
    font-size: var(--dcs-font-xs);
    line-height: 1.5;
    text-decoration: underline;
    text-underline-offset: 2px;
    cursor: pointer;

    &:hover {
      color: var(--dcs-text-primary);
    }

    &:focus-visible {
      outline: 2px solid var(--el-color-primary);
      outline-offset: 2px;
      border-radius: var(--dcs-radius-sm);
    }
  }
}
/* Q4-1（2026-12-24）：390 窄屏下专家名省略号优先，模型胶囊不收缩以免模型名被截成残词；
   Q6-1：窄屏灰字行按两行约 42px（12px × 1.75 × 2）留出行高 */
@media (max-width: 640px) {
  .brow:not(.workspace-tools) .combowrap {
    flex-shrink: 0;
  }
  .brow .combowrap .mpill .tlabel {
    max-width: 124px;
  }
  .cautious-hint {
    line-height: 1.75;
  }
  .cautious-hint .ch-detail {
    line-height: 1.75;
  }
}
/* AU-32: 上传中 chip 呼吸闪烁 */
@keyframes dcs-att-pulse {
  0%,
  100% {
    opacity: 1;
  }
  50% {
    opacity: 0.45;
  }
}

/* 三档弹层入场（原型 @keyframes popIn 同款） */
@keyframes apopIn {
  from {
    opacity: 0;
    transform: translateY(6px) scale(0.95);
  }
}
/* 原型 .box.btools 容器查询（L861-863）：窄容器下思考档名隐藏、只留图标+充能条。
   批8-4 回修（5.3fh 视觉席实证）：模型 pill(.mpill) 豁免——模型名是主信息（用户须知道
   当前用谁，抽屉 384px 命中本档时曾被连坐隐藏成图标-only），96px+ellipsis 已兜底长名 */
@container (max-width: 559px) {
  .brow {
    gap: 3px;

    .bpill:not(.mpill) .tlabel,
    .bpill:not(.mpill) .bchev {
      display: none;
    }

    /* 题9 三席 P2：档位按钮窄档只留图标（≈95px 会挤发送键；256px 内容盒必溢出） */
    .modewrap .bmode .mlab {
      display: none;
    }
  }
}
/* 批2-1 Q1（拍板 2026-10-10）：宽容器档模型名放宽 96→200px——窄档 96px 是防撑爆兜底（面板内容宽仅
   308px，注入实测塞档位词会挤出发送键），但全屏 944px 还截断是反模式；业界硬指标 ZCode 288 /
   cherry 208 / open-webui 208 / LobeChat 200px，取 LobeChat 同值档，ellipsis+title 悬停兜底不变 */
@container (min-width: 560px) {
  /* 链上 .brow 对齐基础规则特异性（.brow .bpill.mpill .tlabel 同权 0,4,0），本块在文件尾部后写者胜 */
  .brow .bpill.mpill .tlabel {
    max-width: 200px;
  }
  /* Q3（ZCode 对齐，2026-10-10）：充能条只在文字隐藏的窄档出现（ZCode @sm~@xl 只显条、
     @xl 起文字常显无条）——宽档「🧠 快速 ▮▮ + 文字」三份冗余被用户点名，条退场 */
  .brow .bpill:not(.mpill) .tprog {
    display: none;
  }
}
/* Q5-1 手机档（板 图 Q5-2 / STEP 2 验收）：模型名必须完整可见。
   390 实测模型名 143px，行内 312/316 放得下，不挤发送键。
   2026-12-11 批2 审查 P1：业务抽屉内容盒恒约 330px 也会命中 430/340 两档——
   额度环（/用量 唯一入口）和自主权档位曾被一起隐藏，抽屉里静默失效。改为：
   430 档额度环与模型名保留；
   340 档自主权只收文字不收按钮。 */
@container (max-width: 430px) {
  .brow {
    gap: 2px;

    /* 320–360 小屏：四个 28px 钮 + 胶囊天然宽 299，比 320 的行盒 246 还宽；
       .btool 是 flex:none，会把发送键顶出输入框。胶囊允许收缩，模型名走 ellipsis，
       390 有余量时仍完整显示 143px（不收缩） */
    .bpill.mpill {
      flex: 0 1 auto;
      min-width: 0;
    }
    .bpill.mpill .tlabel {
      display: inline;
      max-width: 160px;
      min-width: 0;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
      font-size: 12px;
    }
    /* 模型胶囊要看起来可点：chevron 在窄档始终保留 */
    .bpill.mpill .bchev {
      display: inline-flex;
    }
  }
}
/* 360 级真窄屏：自主权档位（autoLevel 随请求上行，弹层是唯一入口）不能整块藏，
   只收文字与 chevron、留图标按钮 */
@container (max-width: 340px) {
  .brow {
    .modewrap .mlab,
    .modewrap .btool > .iswap:last-child {
      display: none;
    }
  }
}
/* G2 问题②：mlock 徽标豁免批4 Q7 折叠——锁定的模型名是徽标唯一信息，收成图标
   则用户无从得知在用哪个模型；64px 截断 + title 全名，宽度靠 spacer 吸收（实测
   行 259px 可放、桌面内容盒 280px 尚有 21px 余量）。注意容器查询量的是内容盒：
   阈值 265px 放行桌面 280px/手机≥375px，真窄手机（≤360px→256px）仍图标态防溢出 */
@container (min-width: 265px) {
  .brow .bpill.mpill.mlock .tlabel {
    display: inline;
    max-width: 64px;
    /* 三审回修（dspro P1-1）：允许收缩——窄屏+技能胶囊组合下行满时文字让位
       到 ellipsis 乃至 0（回到图标态），发送键永不被挤出去 */
    min-width: 0;
  }
}
/* R1：被禁用户输入置灰（发送在 useAssistant.assertUsable+onSend 双层拦截+toast；
   须放顶层——textarea 是 .box 直接子节点、.brow 的兄弟，嵌进 .brow 会编译成
   .brow textarea 永不命中（dspro P1-1） */
textarea.ta-disabled {
  cursor: not-allowed;
  opacity: 0.55;
}

@media (prefers-reduced-motion: reduce) {
  .autopop {
    animation: none !important;
  }
}

/* Q3-1（2026-12-10）：完全访问开启前的风险确认（fixed 覆盖层，输入条裁剪管不到） */
.fullrisk {
  position: fixed;
  inset: 0;
  z-index: 3000;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 24px;
  background: rgba(0, 0, 0, 0.32);
}
.frbox {
  width: min(420px, 100%);
  padding: 18px 18px 14px;
  border: 1px solid var(--color-border, var(--dcs-border-color));
  border-radius: 12px;
  background: var(--color-card, var(--dcs-bg-card));
  box-shadow: 0 12px 32px rgba(0, 0, 0, 0.18);
}
.frbox h4 {
  margin: 0 0 8px;
  font-size: var(--dcs-font-lg);
  font-weight: 600;
}
.frbox p {
  margin: 0 0 12px;
  font-size: var(--dcs-font-sm);
  line-height: 1.7;
  color: var(--dcs-text-regular);
}
.frchk {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  font-size: var(--dcs-font-sm);
  line-height: 1.6;
  cursor: pointer;
}
.frchk input {
  margin-top: 2px;
  flex: none;
}
.fract {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 14px;
}
.frbtn {
  height: 30px;
  padding: 0 12px;
  border: 1px solid var(--color-border, var(--dcs-border-color));
  border-radius: var(--dcs-radius-sm);
  background: var(--color-card, var(--dcs-bg-card));
  font-size: var(--dcs-font-sm);
  cursor: pointer;
}
.frbtn.primary {
  border-color: var(--color-primary, var(--el-color-primary));
  background: var(--color-primary, var(--el-color-primary));
  color: var(--color-primary-foreground, #fff);
}
.frbtn.primary:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
html[data-palette='zcode'] .ctx-bucket .dot {
  border: 1px solid var(--color-border);
  box-sizing: border-box;
}
</style>
