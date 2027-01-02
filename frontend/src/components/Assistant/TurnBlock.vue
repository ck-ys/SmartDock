<template>
  <div
    ref="rootEl"
    class="dcs-turn"
    :data-phase="turn.phase"
    :data-folded="folded ? '1' : '0'"
    @dcs-expand-fold="onExpandFold"
    @dcs-expand-steps="expandAllSteps"
    @dcs-expand-row="onExpandRow"
  >
    <!-- 回合状态条（tstat）：动词/终态/等你确认/耗时；点它=整轮收起/放出过程行（正文保留）
         Q9：只有真有过程（运行中或时间线含非正文项）时状态条才是按钮；空过程降级为普通状态行 -->
    <component
      :is="hasProcess ? 'button' : 'div'"
      class="tstat"
      :class="[statCls, { 'tstat-empty': !hasProcess }]"
      :type="hasProcess ? 'button' : undefined"
      :aria-expanded="hasProcess ? !folded : undefined"
      :title="hasProcess ? (folded ? '展开过程明细' : '收起过程明细') : undefined"
      @click="onStatClick"
    >
      <IconSpan v-if="awaitingAsk" name="help" />
      <span v-else-if="live" class="px" aria-hidden="true"><i v-for="n in 9" :key="n" /></span>
      <IconSpan v-else-if="turn.phase === 'error'" name="circle-x" cls="fail-ic" />
      <IconSpan v-else-if="emptyFail" name="circle-x" cls="fail-ic" />
      <IconSpan v-else-if="turn.phase === 'stopped'" name="square" />
      <IconSpan v-else-if="turn.phase !== 'waiting'" name="check-circle" cls="ok-ic" />
      <span v-if="turn.phase === 'waiting'" :key="statText" class="ts-w8" v-html="emoToSvgHtml(statText)"></span>
      <span
        v-else
        :key="statText"
        class="ts-t"
        :class="{ run: live, 'fin-warn': !live && turn.phase === 'stopped' && failCount > 0 }"
        v-html="emoToSvgHtml(statText)"
      ></span>
      <span v-if="failCount > 0" class="ts-f"><IconSpan name="ban" :size="12" /> ×{{ failCount }}</span>
      <span v-if="turn.toolCalls > 0 && live" class="ts-x">×{{ turn.toolCalls }}</span>
      <span v-if="durText" class="ts-d">{{ durText }}</span>
      <span v-if="hasProcess" class="ts-fold"><IconSpan name="chevron-down" :size="12" /></span>
    </component>

    <!-- 2026-12-31 Q1：系统先查知识库状态行（回答上方）；仅 knowledgePreSearch 回合显示，BLOCKED 走阻断拒绝卡 -->
    <template v-if="turn.knowledgePreSearch">
      <div v-if="turn.knowledgeStatus === 'BLOCKED'" class="ecard kb-notice blocked" role="alert">
        <IconSpan name="ban" :size="14" />
        <span>{{ KNOWLEDGE_BLOCKED_TEXT }}</span>
      </div>
      <div v-else-if="turn.knowledgeStatus === 'DEGRADED'" class="ecard kb-notice degraded" role="status">
        <IconSpan name="warn" :size="14" />
        <span>{{ preSearchStatusLine }}</span>
      </div>
      <div v-else-if="preSearchStatusLine" class="kb-presearch" role="status">{{ preSearchStatusLine }}</div>
    </template>

    <!-- 过程行时间线（2026-12-20 拍板 Q1–Q7）：正文段、思考段、待办、子智能体、合并过程行、单步行
         全部按事件 seq 交错；整轮收起（点状态条）只藏过程行，正文与子智能体摘要保留 -->
    <div class="tl">
      <template v-for="it in timeline" :key="itemKey(it)">
        <!-- 正文段（Q1-1）：完成段走 md，流式段按本段可见字数走 renderStream -->
        <div
          v-if="it.kind === 'text'"
          class="bub"
          :class="{ 'g-ok': turn.phase === 'done' && turn.toolCalls > 0 }"
        >
          <!-- eslint-disable-next-line vue/no-v-html —— md.ts 先转义后白名单替换，无注入面 -->
          <div
            v-if="textViewOf(it.seg)?.full"
            class="md"
            v-html="segHtml(it.seg)"
            @click="onMdClick"
            @keydown.enter="onMdClick"
          />
          <div v-else class="stream" @click="onMdClick" @keydown.enter="onMdClick">
            <!-- eslint-disable-next-line vue/no-v-html —— renderStream 先转义后白名单替换，与 .md 同链路 -->
            <span v-if="textViewOf(it.seg)?.visible > 0" class="sh" v-html="segStreamHtml(it.seg)"></span
            ><span v-else class="dots"><i /><i /><i /></span><span class="cursor" />
          </div>
          <div v-if="textViewOf(it.seg)?.isLast && turn.interrupted" class="cut-mark">
            回答被中断 · 以上是已生成的部分，内容可能不完整
          </div>
        </div>

        <!-- 思考段（Q2-1 单独一行，两边工具不合并）：进行中=呼吸胶囊+流式摘要小窗；完成=自动收
             「思考 · N 秒」；点开=限高 300px 滚动区；停止时灰态「思考中断」 -->
        <div v-else-if="it.kind === 'think' && !folded" class="think">
          <div
            class="tk-h"
            role="button"
            tabindex="0"
            :aria-expanded="segIsOpen(it.seg)"
            @click="onSegToggle(it.seg)"
            @keydown.enter.prevent="onSegToggle(it.seg)"
            @keydown.space.prevent="onSegToggle(it.seg)"
          >
            <span class="tk-t" :class="{ run: !it.seg.done, cut: segCut(it.seg) }">{{ segLabel(it.seg) }}</span>
            <span class="tk-r">
              <span class="tk-c" :class="{ on: segIsOpen(it.seg) }"><IconSpan :name="segIsOpen(it.seg) ? 'chevron-up' : 'chevron-down'" :size="12" /></span>
            </span>
          </div>
          <!-- Q9-14：收起态只显示最新一行摘要（不再 90px 多行滚动窗跳动） -->
          <div
            v-if="!it.seg.done && !segIsOpen(it.seg) && it.seg.text"
            class="tk-live"
            :title="thinkLatestLine(it.seg.text)"
            @click="onSegToggle(it.seg)"
          >
            {{ thinkLatestLine(it.seg.text) }}
          </div>
          <div
            v-if="segIsOpen(it.seg)"
            :ref="setTkB"
            class="tk-b"
            :class="{ 'fade-t': !tkbAtTop, 'fade-b': !tkbAtBottom }"
            @scroll.passive="onTkBScroll"
          >{{ it.seg.text }}</div>
        </div>

        <!-- 待办行（Q4-1）：每次更新留一行，点开看整张清单；颜色翻转（待办深、当前项浅） -->
        <todo-trace
          v-else-if="it.kind === 'todo' && !folded"
          :step="it.step"
          :data-step-id="it.step.id"
          :open="isRowOpen(it.step.id)"
          @toggle="toggleRow(it.step.id)"
        />

        <!-- 子智能体摘要行：按 seq 进时间线，不参与合并、不断开两边工具（整轮收起时也保留） -->
        <subagent-summary-row
          v-else-if="it.kind === 'subagent'"
          v-bind="dispatchRowOf(it.step)"
          :step-status="it.step.status"
          :data-step-id="it.step.id"
          @open-subagent="(id) => emit('open-subagent', id)"
        />

        <!-- 合并过程行（Q1-1/Q3-1/Q5-1/Q6-1/Q7-1；Q9-04 连续思考 + 普通工具并组）：点一行原地展开限高明细 -->
        <div v-else-if="it.kind === 'group' && !folded" class="titem">
          <button
            type="button"
            class="prow"
            :class="{ 'is-open': isRowOpen(it.gid), running: !isGroupClosed(it) && !!groupRunningStep(it) }"
            :aria-expanded="isRowOpen(it.gid)"
            @click="toggleRow(it.gid)"
          >
            <IconSpan :name="groupIconName(it)" :size="16" class="prow-ic" />
            <span class="prow-txt">
              <template v-if="!isGroupClosed(it) && groupRunningStep(it) && !isRowOpen(it.gid)">
                <span class="shimmer prow-main">{{ runningStepText(groupRunningStep(it)!) }}</span>
                <span v-if="fileRowDiff(groupRunningStep(it)!)" class="kdiff">
                  <b class="add">+{{ fileRowDiff(groupRunningStep(it)!)?.added }}</b>
                  <b class="del">−{{ fileRowDiff(groupRunningStep(it)!)?.removed }}</b>
                </span>
              </template>
              <!-- 非直播相位（停止/报错/等确认/历史回放）里 status 仍为 run：不扫光不转圈，静态显示状态 + 当前步骤 -->
              <template v-else-if="groupPausedStep(it)">
                <span class="prow-main">{{ runningStepText(groupPausedStep(it)!) }}</span>
                <span v-if="fileRowDiff(groupPausedStep(it)!)" class="kdiff">
                  <b class="add">+{{ fileRowDiff(groupPausedStep(it)!)?.added }}</b>
                  <b class="del">−{{ fileRowDiff(groupPausedStep(it)!)?.removed }}</b>
                </span>
                <span v-if="pausedStepWord(groupPausedStep(it)!)" class="prow-state">{{ pausedStepWord(groupPausedStep(it)!) }}</span>
              </template>
              <template v-else>
                <span class="prow-main">{{ groupStatsText(it) }}</span>
              </template>
            </span>
            <span
              v-if="fileChips(it).shown.length && isPureFileGroup(it.steps) && !(groupRunningStep(it) && !isRowOpen(it.gid)) && !groupPausedStep(it)"
              class="chips"
            >
              <span v-for="p in fileChips(it).shown" :key="p" class="fchip" :title="p">
                <img class="fchip-ic" :src="fileIconUrl(p)" alt="" aria-hidden="true" />
                <span
                  class="fchip-n"
                  :class="{ clickable: !isNarrow }"
                  :role="isNarrow ? undefined : 'link'"
                  :tabindex="isNarrow ? undefined : 0"
                  @click="onChipClick($event, p)"
                  @keydown.enter="onChipClick($event, p)"
                >{{ leafName(p) }}</span>
              </span>
              <span v-if="fileChips(it).rest > 0" class="fchip-more">+{{ fileChips(it).rest }}</span>
            </span>
            <span class="prow-chev"
              ><IconSpan :name="isRowOpen(it.gid) ? 'chevron-up' : 'chevron-right'" :size="16"
            /></span>
          </button>
          <div v-if="isRowOpen(it.gid)" class="prow-detail">
            <template v-for="entry in it.items" :key="entry.kind === 'think' ? 'th-' + entry.seg.id : entry.step.id">
              <!-- Q9-04：组内思考项——一行「思考 持续了 N 秒」，点开看全文 -->
              <template v-if="entry.kind === 'think'">
                <button
                  type="button"
                  class="kid kthink"
                  :class="{ clickable: !!entry.seg.text }"
                  :data-think-id="entry.seg.id"
                  :aria-expanded="entry.seg.text ? openSteps.has(entry.seg.id) : undefined"
                  @click="entry.seg.text && toggleStep(entry.seg.id)"
                >
                  <IconSpan name="brain" :size="16" class="kic" />
                  <span class="kv">{{ segLabel(entry.seg) }}</span>
                  <span v-if="!entry.seg.done" class="ksum">{{ thinkLatestLine(entry.seg.text) }}</span>
                </button>
                <div v-if="openSteps.has(entry.seg.id) && entry.seg.text" class="s-det kid-det" @click.stop>
                  <div class="sd">
                    <div class="sd-h">思考</div>
                    <div class="sd-t">{{ entry.seg.text }}</div>
                  </div>
                </div>
              </template>
              <template v-else>
                <div
                  class="kid"
                  :class="['st-' + entry.step.status, { kfail: entry.step.status === 'err', clickable: canOpenStep(entry.step) }]"
                  :data-step-id="entry.step.id"
                  role="button"
                  tabindex="0"
                  :aria-expanded="canOpenStep(entry.step) ? openSteps.has(entry.step.id) : undefined"
                  :aria-disabled="canOpenStep(entry.step) ? undefined : 'true'"
                  @click="onKidClick(entry.step)"
                  @keydown.enter.prevent="onKidClick(entry.step)"
                  @keydown.space.prevent="onKidClick(entry.step)"
                >
                  <template v-if="isFileRowStep(entry.step)">
                    <IconSpan
                      :name="isStepRunning(entry.step) ? 'loader-circle' : kidIconName(entry.step)"
                      :cls="isStepRunning(entry.step) ? 'spin mini' : ''"
                      :size="16"
                      class="kic"
                    />
                    <span class="kv">{{ kidVerbText(entry.step) }}</span>
                    <span v-if="filePathOfStep(entry.step)" class="fchip" :title="filePathOfStep(entry.step)">
                      <img class="fchip-ic" :src="fileIconUrl(filePathOfStep(entry.step))" alt="" aria-hidden="true" />
                      <span class="fchip-n">{{ leafName(filePathOfStep(entry.step)) }}</span>
                    </span>
                    <span v-if="fileRowDiff(entry.step)" class="kdiff">
                      <b class="add">+{{ fileRowDiff(entry.step)?.added }}</b>
                      <b class="del">−{{ fileRowDiff(entry.step)?.removed }}</b>
                    </span>
                  </template>
                  <template v-else>
                    <IconSpan
                      :name="isStepRunning(entry.step) ? 'loader-circle' : kidIconName(entry.step)"
                      :cls="isStepRunning(entry.step) ? 'spin mini' : ''"
                      :size="16"
                      class="kic"
                    />
                    <span class="kv">{{ kidVerbText(entry.step) }}</span>
                    <code v-if="toolCategory(entry.step.name) === 'exec'" class="kc" :title="stepTargetText(entry.step)">{{ stepTargetText(entry.step) }}</code>
                    <span v-else class="kn" :title="stepTargetText(entry.step)">{{ stepTargetText(entry.step) }}</span>
                  </template>
                  <!-- Q9-03/15：失败 / 已停止 / 已拒绝 / 进行中 用文字标识，不仅靠颜色 -->
                  <template v-if="entry.step.status === 'err'">
                    <span class="kv">失败</span>
                    <span class="kerr" :title="stepErrReason(entry.step)">{{ shortErrReason(entry.step) }}</span>
                  </template>
                  <template v-else-if="isStoppedStep(entry.step)">
                    <span class="kv kstate">已停止</span>
                  </template>
                  <template v-else-if="entry.step.status === 'denied'">
                    <span class="kv kstate">已拒绝</span>
                  </template>
                  <template v-else-if="isStepRunning(entry.step)">
                    <span class="kv kstate krun">进行中</span>
                  </template>
                </div>
                <div v-if="openSteps.has(entry.step.id)" class="s-det kid-det" :class="{ 'has-dc': isRowsStep(entry.step) }" @click.stop>
                  <div v-if="entry.step.name !== 'ask_user' && toolParams(entry.step).length" class="sd">
                    <div class="sd-h">参数</div>
                    <div class="sd-kv">
                      <span v-for="p in toolParams(entry.step)" :key="p.raw" class="sd-p"><i>{{ p.k }}</i>{{ p.v }}</span>
                    </div>
                  </div>
                  <!-- Q9-06：编辑 / 写入行内 diff（带行号 + 文件名可点） -->
                  <div v-if="inlineDiffOf(entry.step)" class="kdiff-card">
                    <div class="kdc-h">
                      <button
                        v-if="inlineDiffOf(entry.step)!.path && !isNarrow"
                        type="button"
                        class="kdc-file"
                        :title="inlineDiffOf(entry.step)!.path"
                        @click.stop="openTurnFile(inlineDiffOf(entry.step)!.path)"
                      >
                        <img class="fchip-ic" :src="fileIconUrl(inlineDiffOf(entry.step)!.path)" alt="" aria-hidden="true" />
                        <span>{{ leafName(inlineDiffOf(entry.step)!.path) }}</span>
                      </button>
                      <span v-else class="kdc-file">{{ leafName(inlineDiffOf(entry.step)!.path) || '改动' }}</span>
                      <span class="kdiff">
                        <b class="add">+{{ inlineDiffOf(entry.step)!.added }}</b>
                        <b class="del">−{{ inlineDiffOf(entry.step)!.removed }}</b>
                      </span>
                      <button
                        v-if="inlineDiffOf(entry.step)!.path && !isNarrow"
                        type="button"
                        class="kdc-full"
                        @click.stop="openTurnFile(inlineDiffOf(entry.step)!.path)"
                      >查看完整差异</button>
                    </div>
                    <div class="kdc-rows">
                      <div v-for="(r, ri) in inlineDiffOf(entry.step)!.rows" :key="ri" class="kdc-row" :class="'kdc-' + r.type">
                        <span class="kdc-ln">{{ r.oldNo ?? '' }}</span>
                        <span class="kdc-ln">{{ r.newNo ?? '' }}</span>
                        <span class="kdc-sign">{{ r.type === 'add' ? '+' : r.type === 'del' ? '−' : ' ' }}</span>
                        <span class="kdc-tx">{{ r.text }}</span>
                      </div>
                      <div v-if="inlineDiffOf(entry.step)!.truncated" class="kdc-more">仅显示前 400 行，查看完整差异看全文</div>
                    </div>
                  </div>
                  <div v-if="entry.step.status === 'err'" class="sd sd-err">
                    <div class="sd-h">错误</div>
                    <div class="sd-t">{{ toolErrorText(entry.step) }}</div>
                    <button type="button" class="sd-copy" @click.stop="copyFail(entry.step)">复制错误</button>
                  </div>
                  <div v-else-if="entry.step.status === 'denied' || isStoppedStep(entry.step)" class="sd">
                    <div class="sd-h">{{ entry.step.status === 'denied' ? '已拒绝' : '已停止' }}</div>
                    <div class="sd-t">{{ toolResultFull(entry.step) || '这一步没有返回结果' }}</div>
                  </div>
                  <div v-else-if="isExecStep(entry.step)" class="sd sd-exec">
                    <div class="sd-h">输出</div>
                    <div v-if="execOutput(entry.step).noOutput" class="sd-t sd-empty">
                      {{ isStepRunning(entry.step) ? '等待结果…' : '无输出' }}
                    </div>
                    <template v-else>
                      <pre class="sd-out">{{ execOutput(entry.step).text }}</pre>
                      <div class="sd-foot">
                        <span v-if="execOutput(entry.step).exitCode !== null" class="sd-meta">退出码 {{ execOutput(entry.step).exitCode }}</span>
                        <button type="button" class="sd-copy" @click.stop="copyResult(entry.step)">复制输出</button>
                      </div>
                    </template>
                  </div>
                  <div v-else-if="hasResult(entry.step)" class="sd">
                    <div class="sd-h">{{ isRowsStep(entry.step) ? '数据结果' : '结果' }}</div>
                    <data-card v-if="isRowsStep(entry.step)" :step="entry.step" @pgoto="(p) => emit('pgoto', p)" />
                    <template v-else>
                      <div class="sd-t sd-full">{{ toolResultFull(entry.step) }}</div>
                      <div v-if="!isStepRunning(entry.step)" class="sd-foot">
                        <button type="button" class="sd-copy" @click.stop="copyResult(entry.step)">复制结果</button>
                      </div>
                    </template>
                  </div>
                  <div v-else-if="isStepRunning(entry.step)" class="sd">
                    <div class="sd-h">结果</div>
                    <div class="sd-t sd-empty">等待结果…</div>
                  </div>
                  <div v-else class="sd">
                    <div class="sd-h">结果</div>
                    <div class="sd-t sd-empty">暂无结果</div>
                  </div>
                  <details v-if="entry.step.argsText || entry.step.resultFull" class="sd-raw">
                    <summary>查看调用详情</summary>
                    <pre>{{ toolRaw(entry.step) }}</pre>
                  </details>
                </div>
              </template>
            </template>
          </div>
        </div>

        <!-- 单步行（Q7-1 / Q9-01）：文件行「已读取/已写入/已编辑 + 文件名」；非文件行保留目标；
             点一行 1 次点击展开明细（Q9-17 运行中也可展开） -->
        <template v-else-if="it.kind === 'single' && !folded">
          <blocked-capability-card
            v-if="blockedCardOf(it.step)"
            :block="blockedCardOf(it.step)"
            :thread-id="props.threadId ?? ''"
            :need="blockedNeedOf(it.step)"
            :data-step-id="it.step.id"
          />
          <skill-install-confirm-card
            v-else-if="skillInstallCardOf(it.step)"
            :card="skillInstallCardOf(it.step)"
            :step-id="it.step.id"
            :thread-id="props.threadId ?? ''"
            :data-step-id="it.step.id"
          />
          <mcp-trace
            v-else-if="mcpServerFor(it.step)"
            :step="it.step"
            :server="mcpServerFor(it.step)"
            :data-step-id="it.step.id"
            :open="isRowOpen(it.step.id)"
            :duration="stepDur(it.step)"
            :params="toolParams(it.step)"
            :brief="toolResultFull(it.step)"
            :raw="toolRaw(it.step)"
            :error-text="toolErrorText(it.step)"
            :state-word="pausedStepWord(it.step)"
            @toggle="toggleRow(it.step.id)"
          />
          <div
            v-else
            class="tool prow-single"
            :class="['st-' + it.step.status, { 'is-open': isRowOpen(it.step.id) }]"
            :data-step-id="it.step.id"
          >
            <button
              type="button"
              class="prow"
              :class="{ 'is-open': isRowOpen(it.step.id), clickable: canOpenStep(it.step) }"
              :aria-expanded="canOpenStep(it.step) ? isRowOpen(it.step.id) : undefined"
              @click="canOpenStep(it.step) && toggleRow(it.step.id)"
            >
              <template v-if="isFileRowStep(it.step)">
                <IconSpan
                  :name="it.step.name === 'read_file' || isDocToolboxReadAction(it.step) ? 'search' : 'pencil'"
                  :size="16"
                  class="prow-ic"
                />
                <span class="prow-txt">
                  <template v-if="isStepRunning(it.step)">
                    <span class="shimmer prow-main">{{ runningStepText(it.step) }}</span>
                    <span v-if="fileRowDiff(it.step)" class="kdiff">
                      <b class="add">+{{ fileRowDiff(it.step)?.added }}</b>
                      <b class="del">−{{ fileRowDiff(it.step)?.removed }}</b>
                    </span>
                  </template>
                  <template v-else-if="it.step.status === 'run'">
                    <span class="prow-main">{{ runningStepText(it.step) }}</span>
                    <span v-if="fileRowDiff(it.step)" class="kdiff">
                      <b class="add">+{{ fileRowDiff(it.step)?.added }}</b>
                      <b class="del">−{{ fileRowDiff(it.step)?.removed }}</b>
                    </span>
                    <span v-if="pausedStepWord(it.step)" class="prow-state">{{ pausedStepWord(it.step) }}</span>
                  </template>
                  <template v-else>
                    <span class="prow-main">{{ singleSummaryText(it.step) }}</span>
                    <span v-if="filePathOfStep(it.step)" class="fchip" :title="filePathOfStep(it.step)">
                      <img class="fchip-ic" :src="fileIconUrl(filePathOfStep(it.step))" alt="" aria-hidden="true" />
                      <span
                        class="fchip-n"
                        :class="{ clickable: !isNarrow }"
                        :role="isNarrow ? undefined : 'link'"
                        :tabindex="isNarrow ? undefined : 0"
                        @click.stop="onChipClick($event, filePathOfStep(it.step))"
                        @keydown.enter.stop="onChipClick($event, filePathOfStep(it.step))"
                      >{{ leafName(filePathOfStep(it.step)) }}</span>
                    </span>
                    <span v-if="fileRowDiff(it.step)" class="kdiff">
                      <b class="add">+{{ fileRowDiff(it.step)?.added }}</b>
                      <b class="del">−{{ fileRowDiff(it.step)?.removed }}</b>
                    </span>
                  </template>
                </span>
                <template v-if="it.step.status === 'err'">
                  <span
                    class="failword"
                    :title="stepErrReason(it.step)"
                    role="button"
                    tabindex="0"
                    @click.stop="copyFail(it.step)"
                    @keydown.enter.stop="copyFail(it.step)"
                    >失败</span
                  >
                  <span class="s-why" :title="stepErrReason(it.step)">{{ shortErrReason(it.step) }}</span>
                </template>
                <template v-else-if="isStoppedStep(it.step)">
                  <span class="prow-state">已停止</span>
                </template>
                <template v-else-if="it.step.status === 'denied'">
                  <span class="prow-state">已拒绝</span>
                </template>
              </template>
              <template v-else>
                <IconSpan v-if="isStepRunning(it.step)" name="loader-circle" cls="spin mini" :size="16" />
                <IconSpan v-else :name="singleIconName(it.step)" :size="16" class="prow-ic" />
                <span class="prow-txt">
                  <template v-if="isStepRunning(it.step)">
                    <span class="shimmer prow-main">{{ runningStepText(it.step) }}</span>
                  </template>
                  <template v-else-if="it.step.status === 'run'">
                    <span class="prow-main">{{ runningStepText(it.step) }}</span>
                    <span v-if="pausedStepWord(it.step)" class="prow-state">{{ pausedStepWord(it.step) }}</span>
                  </template>
                  <template v-else>
                    <span class="prow-main">{{ singleSummaryText(it.step) }}</span>
                    <span v-if="it.step.name === 'ask_user' && askedCount(it.step)" class="s-dur">· {{ askedCount(it.step) }} 个问题</span>
                    <span v-if="stepDur(it.step)" class="s-dur">· {{ stepDur(it.step) }}</span>
                  </template>
                </span>
                <template v-if="it.step.status === 'err' && it.step.name === 'ask_user'">
                  <span
                    class="failword"
                    :title="askFailReason(it.step) || '执行失败'"
                    role="button"
                    tabindex="0"
                    @click.stop="copyAskFail(it.step)"
                    @keydown.enter.stop="copyAskFail(it.step)"
                    >执行失败</span
                  >
                  <span class="s-why" :title="askFailReason(it.step)">{{ shortErrReason(it.step) }}</span>
                </template>
                <template v-else-if="it.step.status === 'err'">
                  <span
                    class="failword"
                    :title="stepErrReason(it.step)"
                    role="button"
                    tabindex="0"
                    @click.stop="copyFail(it.step)"
                    @keydown.enter.stop="copyFail(it.step)"
                    >失败</span
                  >
                  <span class="s-why" :title="stepErrReason(it.step)">{{ shortErrReason(it.step) }}</span>
                </template>
                <template v-else-if="isStoppedStep(it.step)">
                  <span class="prow-state">已停止</span>
                </template>
                <template v-else-if="it.step.status === 'denied'">
                  <span class="prow-state">已拒绝</span>
                </template>
              </template>
              <span v-if="canOpenStep(it.step)" class="prow-chev"
                ><IconSpan :name="isRowOpen(it.step.id) ? 'chevron-up' : 'chevron-right'" :size="16"
              /></span>
            </button>
            <div v-if="isStepRunning(it.step) && it.step.progress" class="tprog">{{ it.step.progress }}</div>
            <div v-if="isRowOpen(it.step.id)" class="s-det" :class="{ 'has-dc': isRowsStep(it.step) }">
              <div v-if="it.step.name !== 'ask_user' && toolParams(it.step).length" class="sd">
                <div class="sd-h">参数</div>
                <div class="sd-kv">
                  <span v-for="p in toolParams(it.step)" :key="p.raw" class="sd-p"><i>{{ p.k }}</i>{{ p.v }}</span>
                </div>
              </div>
              <!-- Q9-06：编辑 / 写入行内 diff（带行号 + 文件名可点） -->
              <div v-if="inlineDiffOf(it.step)" class="kdiff-card">
                <div class="kdc-h">
                  <button
                    v-if="inlineDiffOf(it.step)!.path && !isNarrow"
                    type="button"
                    class="kdc-file"
                    :title="inlineDiffOf(it.step)!.path"
                    @click.stop="openTurnFile(inlineDiffOf(it.step)!.path)"
                  >
                    <img class="fchip-ic" :src="fileIconUrl(inlineDiffOf(it.step)!.path)" alt="" aria-hidden="true" />
                    <span>{{ leafName(inlineDiffOf(it.step)!.path) }}</span>
                  </button>
                  <span v-else class="kdc-file">{{ leafName(inlineDiffOf(it.step)!.path) || '改动' }}</span>
                  <span class="kdiff">
                    <b class="add">+{{ inlineDiffOf(it.step)!.added }}</b>
                    <b class="del">−{{ inlineDiffOf(it.step)!.removed }}</b>
                  </span>
                  <button
                    v-if="inlineDiffOf(it.step)!.path && !isNarrow"
                    type="button"
                    class="kdc-full"
                    @click.stop="openTurnFile(inlineDiffOf(it.step)!.path)"
                  >查看完整差异</button>
                </div>
                <div class="kdc-rows">
                  <div v-for="(r, ri) in inlineDiffOf(it.step)!.rows" :key="ri" class="kdc-row" :class="'kdc-' + r.type">
                    <span class="kdc-ln">{{ r.oldNo ?? '' }}</span>
                    <span class="kdc-ln">{{ r.newNo ?? '' }}</span>
                    <span class="kdc-sign">{{ r.type === 'add' ? '+' : r.type === 'del' ? '−' : ' ' }}</span>
                    <span class="kdc-tx">{{ r.text }}</span>
                  </div>
                  <div v-if="inlineDiffOf(it.step)!.truncated" class="kdc-more">仅显示前 400 行，查看完整差异看全文</div>
                </div>
              </div>
              <div v-if="it.step.status === 'err'" class="sd sd-err">
                <div class="sd-h">错误</div>
                <div class="sd-t">{{ toolErrorText(it.step) }}</div>
                <button type="button" class="sd-copy" @click.stop="copyFail(it.step)">复制错误</button>
              </div>
              <div v-else-if="it.step.status === 'denied' || isStoppedStep(it.step)" class="sd">
                <div class="sd-h">{{ it.step.status === 'denied' ? '已拒绝' : '已停止' }}</div>
                <div class="sd-t">{{ toolResultFull(it.step) || '这一步没有返回结果' }}</div>
              </div>
              <div v-else-if="isExecStep(it.step)" class="sd sd-exec">
                <div class="sd-h">输出</div>
                <div v-if="execOutput(it.step).noOutput" class="sd-t sd-empty">
                  {{ isStepRunning(it.step) ? '等待结果…' : '无输出' }}
                </div>
                <template v-else>
                  <pre class="sd-out">{{ execOutput(it.step).text }}</pre>
                  <div class="sd-foot">
                    <span v-if="execOutput(it.step).exitCode !== null" class="sd-meta">退出码 {{ execOutput(it.step).exitCode }}</span>
                    <button type="button" class="sd-copy" @click.stop="copyResult(it.step)">复制输出</button>
                  </div>
                </template>
              </div>
              <div v-else-if="hasResult(it.step)" class="sd">
                <div class="sd-h">{{ isRowsStep(it.step) ? '数据结果' : '结果' }}</div>
                <data-card v-if="isRowsStep(it.step)" :step="it.step" @pgoto="(p) => emit('pgoto', p)" />
                <template v-else>
                  <div class="sd-t sd-full">{{ toolResultFull(it.step) }}</div>
                  <div v-if="!isStepRunning(it.step)" class="sd-foot">
                    <button type="button" class="sd-copy" @click.stop="copyResult(it.step)">复制结果</button>
                  </div>
                </template>
              </div>
              <div v-else-if="isStepRunning(it.step)" class="sd">
                <div class="sd-h">结果</div>
                <div class="sd-t sd-empty">等待结果…</div>
              </div>
              <div v-else class="sd">
                <div class="sd-h">结果</div>
                <div class="sd-t sd-empty">暂无结果</div>
              </div>
              <details v-if="it.step.argsText || it.step.resultFull" class="sd-raw">
                <summary>查看调用详情</summary>
                <pre>{{ toolRaw(it.step) }}</pre>
              </details>
            </div>
          </div>
        </template>
      </template>
      <!-- 运行中时间线尾部「工作中 N 分 N 秒」（沿用同一计时口径，不另起计时器） -->
      <div v-if="live && !folded" class="proc-live">工作中 {{ durText }}</div>
    </div>

    <!-- 外接知识库（二期之二 WP4-B）：降级 / 阻断 / 空结果提示；普通对话无知识库状态时不渲染。
         系统先查（knowledgePreSearch）走回答上方的专用状态行与尾注，模型自查 knowledge_search 保持既有文案不变 -->
    <template v-if="!turn.knowledgePreSearch">
      <div v-if="turn.knowledgeStatus === 'DEGRADED'" class="ecard kb-notice degraded" role="status">
        <IconSpan name="warn" :size="14" />
        <span>{{ KNOWLEDGE_UNAVAILABLE_TEXT }}</span>
      </div>
      <div v-else-if="turn.knowledgeStatus === 'BLOCKED'" class="ecard kb-notice blocked" role="alert">
        <IconSpan name="ban" :size="14" />
        <span>{{ KNOWLEDGE_BLOCKED_TEXT }}</span>
      </div>
      <div v-else-if="turn.knowledgeStatus === 'EMPTY'" class="kb-empty" role="status">{{ KNOWLEDGE_EMPTY_TEXT }}</div>
    </template>

    <!-- 已用工具章（原型 stamp）：UI 专项批1 删除——折叠态胶囊「用了 N 个工具」、
         展开态工具行 verb 双侧都与其重复（视觉评审 ui3 两轮实锤），动词语义留这两处承载 -->

    <!-- 计划卡（题四甲 2026-11-04）：最新一张待确认计划渲染成消息流表单卡
         （编号行+自由输入+忽略/提交）；其余状态与旧卡一律只读收据 -->
    <plan-form-card
      v-if="turn.plan && isActivePlan"
      :plan="turn.plan"
      :busy="planBusy"
      @confirm="(id) => emit('plan-confirm', id)"
      @adjust="(id, text) => emit('plan-adjust', id, text)"
      @cancel="(id) => emit('plan-cancel', id)"
      @collapse="emit('plan-collapse')"
    />
    <plan-card v-else-if="turn.plan" :plan="turn.plan" />

    <!-- G3-A1：MCP 外部工具反问卡（server 在飞挂起，run 保持 RUNNING）——作答走独立端点，
         不进 HITL resume 体系；done 后本地移除（后端超时 CANCEL 兜底） -->
    <elicit-card
      v-for="ec in turn.elicitations"
      :key="ec.id"
      :card="ec"
      :thread-id="sessionThreadId ?? ''"
      @done="(id) => emit('elicit-done', id)"
    />

    <!-- 题8 甲（2026-11-06）：反问回执——问过就留一行，四种结局都写清楚；点「详情」看逐题问答。
         活卡不在这里：题10 乙把它钉到输入框上方了（见宿主 dock），滚走也不会丢。 -->
    <div v-for="rc in turn.askReceipts" :key="'rc-' + rc.id" class="askrc">
      <button class="askrc-hd" type="button" :aria-expanded="askReceiptOpen.has(rc.id)" @click="toggleAskReceipt(rc.id)">
        <IconSpan name="help" :size="13" />
        <span class="askrc-lb">{{ receiptLead(rc) }}</span>
        <span v-if="rc.failed" class="askrc-fail" :title="rc.failReason || '执行失败'" @click.stop>执行失败</span>
        <span class="askrc-x">{{ askReceiptOpen.has(rc.id) ? '收起' : '详情' }}</span>
      </button>
      <div v-if="askReceiptOpen.has(rc.id)" class="askrc-body">
        <div v-for="(q, qi) in rc.questions" :key="qi" class="askrc-q">
          <b>{{ q.question }}</b>
          <span>{{ receiptAnswer(rc, qi) }}</span>
        </div>
      </div>
    </div>

    <!-- 本轮改动摘要（2026-12-11 文件改动摘要拍板 Q1-1 / Q2-1 / Q3-1 / Q4-1）：
         回答下方一条，默认收起；每完成一个写文件步骤就更新；数字来自版本接口，
         取不到 / 文件太大就显示「—」，不编数字。点文件名在右栏预览（含历史版本与下载） -->
    <div v-if="tfEntries.length || turnFileInfo.failed" class="tfc">
      <div class="tfc-headbar">
        <button type="button" class="tfc-head" :aria-expanded="tfOpen" @click="tfOpen = !tfOpen">
          <span class="tfc-ic"><img :src="fileIconUrl('document')" alt="" aria-hidden="true" /></span>
          <span class="tfc-title">
            本轮改动 <b>{{ tfEntries.length }}</b> 个文件
            <span v-if="turnFileInfo.failed" class="tfc-fail">· {{ turnFileInfo.failed }} 个写入失败</span>
            <span v-if="tfLive" class="tfc-live">写入中…</span>
            <span v-else-if="tfRolledBack.size" class="tfc-live">· 已回滚 {{ tfRolledBack.size }} 个</span>
          </span>
          <span v-if="tfDiffKnown" class="tfc-num">
            <b class="tfc-add">+{{ tfTotals.added }}</b>
            <b class="tfc-del">−{{ tfTotals.removed }}</b>
            <span v-if="tfDiffLoading" class="tfc-wait" title="还有文件在算行差">…</span>
            <span v-if="tfTotals.unknown" class="tfc-more" :title="`${tfTotals.unknown} 个文件没有逐行比：文档、超大文件，或取不到上一版`">
              · {{ tfTotals.unknown }} 个未比
            </span>
          </span>
          <span v-else-if="tfDiffLoading" class="tfc-num is-wait">算行差…</span>
          <span v-else-if="tfDiffAttempted" class="tfc-num is-wait" title="没有可用的行差，点开看每个文件的原因">—</span>
          <span class="tfc-toggle"><span class="tfc-toggle-t">{{ tfOpen ? '收起' : '展开' }}</span><IconSpan :name="tfOpen ? 'chevron-up' : 'chevron-down'" :size="13" /></span>
        </button>
        <button type="button" class="tfc-review" title="在右栏打开审查页签" @click="openReviewPanel">审查</button>
      </div>

      <div v-if="tfOpen" class="tfc-list">
        <div v-if="!tfEntries.length" class="tfc-empty">本轮没有写入成功的文件</div>
        <div v-for="f in tfEntries" :key="f.path" class="tfc-row">
          <img class="tfc-icon" :src="fileIconUrl(f.path)" alt="" aria-hidden="true" />
          <button type="button" class="tfc-name" :title="`${f.path}（点击在右栏预览，含历史版本与下载）`" @click="openTurnFile(f.path)">
            {{ f.path }}
          </button>
          <span v-if="f.created === true" class="tfc-tag is-new" title="本轮新建；系统还没有删除文件的能力，需要手动删除">新建 · 需手动删除</span>
          <span v-else-if="f.writes > 1" class="tfc-tag">写入 {{ f.writes }} 次</span>
          <span v-if="tfRolledBack.has(f.path)" class="tfc-tag is-done">已回滚</span>
          <span class="tfc-diff" :title="tfDiffTitle(f.path)">
            <template v-if="tfDiffs[f.path]?.status === 'loading'"><i class="tfc-dot" />…</template>
            <template v-else-if="tfDiffs[f.path]?.status === 'ok'">
              <b class="tfc-add">+{{ tfDiffs[f.path]!.diff!.added }}</b>
              <b class="tfc-del">−{{ tfDiffs[f.path]!.diff!.removed }}</b>
            </template>
            <template v-else>—</template>
          </span>
          <span class="tfc-acts">
            <button type="button" title="在右栏预览" @click="openTurnFile(f.path)">打开</button>
            <button type="button" title="下载当前版本" @click="downloadSessionFile(props.threadId, f.path)">下载</button>
          </span>
        </div>
        <div v-if="tfEntries.length" class="tfc-foot">
          <span v-if="tfCreated.length" class="tfc-hint">
            新建的 {{ tfCreated.length }} 个文件不会随回滚删除，需要手动删除
          </span>
          <span v-if="tfExisting.length && !tfRollbackTargets.length" class="tfc-hint">
            本轮改过的旧文件都已回滚
          </span>
          <span v-if="tfVersionUnknown.length" class="tfc-hint">
            另有 {{ tfVersionUnknown.length }} 个文件版本未知，无法回滚
          </span>
          <button
            v-if="tfRollbackTargets.length"
            type="button"
            class="tfc-rollback"
            :disabled="tfRollbackBusy || !tfTerminal || props.threadBusy"
            :title="
              !tfTerminal
                ? '这一轮还没结束，等它结束再回滚'
                : props.threadBusy
                  ? '对话还在运行，等它停下来再回滚'
                  : '只还原本轮改过的文件到本轮开始前的版本'
            "
            @click="rollbackTurnFiles"
          >
            {{ tfRollbackBusy ? '回滚中…' : `回滚本轮改过的 ${tfRollbackTargets.length} 个文件` }}
          </button>
        </div>
      </div>
    </div>

    <!-- Q4（三张板并行 ★ 案 1）：回滚先只读预检三组，再执行；不安全整批不写 -->
    <rollback-precheck-dialog
      v-model="tfPrecheckOpen"
      :result="tfPrecheckResult"
      :loading="tfPrecheckLoading"
      @confirm="confirmRollbackFiles"
      @cancel="onRollbackDialogCancel"
    />

    <!-- Q11-3：正文里的文件引用 → 终态预览卡（只列本会话文件清单里真实存在的，最多 10 张；
         不在清单里的正文链接不冒充可点，点了给人话） -->
    <div v-if="fileRefCards.length" class="turn-files turn-filerefs">
      <div class="turn-files-h">正文引用的文件</div>
      <div class="fr-grid">
        <button
          v-for="f in fileRefCards"
          :key="f.path"
          type="button"
          class="fr-card"
          :title="f.path"
          @click="openFileRef(f.path)"
        >
          <span class="fr-ic"><img :src="fileIconUrl(f.path)" alt="" aria-hidden="true" /></span>
          <span class="fr-main"><b>{{ f.name || f.path.split('/').pop() }}</b><span>{{ formatBytes(f.bytes) }}</span></span>
          <span class="fr-open">打开</span>
        </button>
      </div>
    </div>

    <!-- 三批④（2026-11-01）+ 写文件总板 v1.2 Q7-1（2026-12-06）：自动执行完成卡（auto_done CUSTOM 帧，
         RUN_FINISHED 非 interrupt 收尾时后端按 run 查账本下发）——逐条列出本轮 AI 自动执行的操作：
         全自动档的存记忆 / 建任务，第四档「自动改文件」的写 / 改文件。每一项能不能直接撤由后端定
         （autoDoneView）：同一文件后面又改过的只给说明、不给按钮。卡片随回合内存态（刷新消失属预期） -->
    <div v-if="autoDoneRows.length" class="autodone">
      <div class="ad-head"><IconSpan name="check-circle" cls="ok-ic" :size="13" /> 已自动执行 {{ autoDoneRows.length }} 项操作</div>
      <div v-for="a in autoDoneRows" :key="a.id" class="ad-row">
        <span class="ad-verb">{{ a.verb }}</span>
        <span v-if="a.summary" class="ad-sum" :title="a.summary">{{ a.summary }}</span>
        <button
          v-if="!a.stuck"
          class="ad-revoke"
          type="button"
          :disabled="revokeBusyId === a.id"
          :title="a.tooltip"
          @click="onRevokeAutoDone(a.id)"
        >
          撤回
        </button>
        <span v-else class="ad-stuck" :title="a.tooltip">{{ a.note }}</span>
      </div>
    </div>

    <!-- ckys3 解锁板题8（2026-11-12）：同主题覆盖小卡——本条记忆把旧的顶掉了，旧内容进历史
         可回滚；随回合内存态（刷新消失属预期，与 auto_done 同口径） -->
    <div v-if="turn.memUpdated && turn.memUpdated.length" class="memcard">
      <div class="mc-head"><IconSpan name="brain" :size="12" /> 记忆已更新</div>
      <div v-for="(u, i) in turn.memUpdated" :key="i" class="mc-row">
        <span class="mc-from">{{ u.from }}</span>
        <span class="mc-arrow">→</span>
        <span class="mc-to">{{ u.to }}</span>
        <span class="mc-hint">旧内容进历史，可在记忆页回滚</span>
      </div>
    </div>

    <!-- 业务批10 #2/#4：空回答轮诚实化——done 却无正文无工具=模型没吐过一个字（零事件卡死被
         收割/重放悬挂轮），不再假装"已完成"绿胶囊+静态推荐题；给人话结论+一键重问出路。
         2026-11-11：补上第三种真实成因——模型回了 200 但正文为空（实测 17 token 无内容），
         原来只写「卡住或中断」会在这种情形下误导；顺带指出去哪查余额/可用性 -->
    <!-- 2026-11-11 拍板 Q3-2/Q4-2：有原因码（服务端判因、刷新不丢）按码出人话+下一步；
         无码（拉取未到/历史旧行）回退通用文案。原文仅管理员可展开（Q2-2 脱敏后落库） -->
    <div v-if="emptyFail && !hideErrorCard && turn.knowledgeStatus !== 'BLOCKED'" class="ecard">
      <!-- Q4（2026-12-31）：当天免费额度用完专属提示卡——原因 / 为什么等没用 / 出路三行，
           不编造次数与恢复时刻；「换一个模型」只开选择器不自动重发 -->
      <div v-if="quotaDaily" class="ec-qd">
        <p class="ec-qd__why">这轮没等到回答：这个模型今天的免费次数已用完（明天恢复）</p>
        <p class="ec-qd__wait">为什么等没用：这不是请求太快，等 60 秒再点还是失败</p>
        <p class="ec-qd__way">
          出路：先
          <button type="button" class="ec-recover ec-recover--inline" @click="emit('open-model-picker')">换一个模型</button>，
          选好后再点
          <button
            v-if="turn.question"
            type="button"
            class="ec-recover ec-recover--inline"
            title="按原问题重新生成这轮回答"
            aria-label="再问一次"
            :disabled="threadBusy"
            @click="emit('resend-run', turn.question)"
          >再问一次</button>
          <template v-if="showDefaultRerun">
            ，或
            <button
              type="button"
              class="ec-recover ec-recover--inline"
              title="切回管理员默认模型并按原问题重新发一次"
              aria-label="用默认模型再问一次"
              :disabled="threadBusy"
              @click="emit('retry-with-default', turn.question)"
            >用默认模型再问一次</button>
          </template>
        </p>
      </div>
      <!-- Q11（2026-11-25 钱包批=案1）：额度用尽三行说清三件事——原因 / 找谁 / 出路。
           原版只有一句「请联系管理员充值或换模型」，成员看完不知道该找谁、还能不能继续。 -->
      <div v-else-if="issueAction === 'quota'" class="ec-quota">
        <p class="ec-quota__why">这轮没等到回答：<b>{{ issueLine }}</b></p>
        <p class="ec-quota__who">找谁：联系{{ issueAdmin ? '平台管理员' : '你们单位的管理员' }}充值</p>
        <p class="ec-quota__way">
          出路：可以先
          <button v-if="turn.question" class="ec-recover ec-recover--inline" title="按原问题重新生成这轮回答" aria-label="再问一次" @click="emit('resend-run', turn.question)">再问一次</button>
          <span v-else class="ec-note">稍后再试</span>
          ，或换一个免费模型继续。
        </p>
      </div>
      <template v-else>
        这轮没等到回答：{{ issueLine }}
        <button v-if="turn.question && (issueAction === 'retry' || issueAction === null)" class="ec-recover" title="按原问题重新生成这轮回答" aria-label="再问一次" @click="emit('resend-run', turn.question)">↻ 再问一次</button>
        <span v-if="issueAction === 'wait'" class="ec-note">等几秒再试就好</span>
        <span v-else-if="issueAction === 'admin'" class="ec-note">请联系管理员更换钥匙</span>
      </template>
      <details v-if="turn.issueDetail && issueAdmin" class="ec-detail">
        <summary>查看服务商原文</summary>
        <code>{{ turn.issueDetail }}</code>
      </details>
    </div>

    <!-- 错误卡（AU-35 1008拍板A：挂起中断类=恢复优先双按钮——code+框架文案双保险判定，
         不再只匹配英文文案；「恢复挂起的确认」调 /hitl/pending 重建确认卡，会话不废）。
         2026-11-11：emptyFail（判因卡）接管时不叠旧错误文案——判因说得清就不重复报忧 -->
    <div v-if="turn.errorMsg && !emptyFail && !hideErrorCard && turn.knowledgeStatus !== 'BLOCKED'" class="ecard">
      {{ turn.errorMsg }}
      <!-- 业务批(1015) Q9：人话化映射后的原始报错收进折叠——用户不慌，排错有现场 -->
      <details v-if="turn.errorDetail" class="ec-detail">
        <summary>查看技术详情</summary>
        <code>{{ turn.errorDetail }}</code>
      </details>
      <template v-if="isInterruptErr">
        <button class="ec-recover" @click="emit('recover-interrupt')">↩ 恢复挂起的确认</button>
        <button class="ec-escape" @click="emit('new-session')">新建会话</button>
      </template>
      <!-- 业务批10 #4：非中断类失败（模型无应答/网络断等）给一键再问一次——按原问题重新生成这轮回答，不改会话历史 -->
      <button v-else-if="turn.question" class="ec-recover" title="按原问题重新生成这轮回答" aria-label="再问一次" @click="emit('resend-run', turn.question)">↻ 再问一次</button>
    </div>

    <!-- 停止便条（v3.18⑤：继续说完=按原问题重新请求；Q10 预期管理：说明会整段重生成，不是接着写；
         Q1-1·35 文案：停止是「请求停下」，正在跑的脚本可能继续跑完，不再承诺立刻停） -->
    <div v-if="turn.phase === 'stopped' && !hideErrorCard" class="stop-note">
      已请求停止——正在跑的脚本可能继续跑完、结果稍后回；上面是已生成的部分。<button class="sn-go" @click="emit('resume')"><IconSpan name="play-circle" /> 继续说完</button
      ><span class="sn-hint">（按原问题重新生成完整回答，不是从断处接着写）</span>
    </div>

    <!-- HITL 确认卡（E3 → 停靠区）：待确认卡占据输入框位置（HitlDock），
         流内只留一行状态；确认/取消后收成一行回执，点「详情」展开原卡只读内容 -->
    <div v-if="turn.hitl" class="hitl-history">
      <button v-if="hitlPending" type="button" class="hitl-line pending" title="确认卡停在输入框位置，点此把焦点移过去" @click="focusHitlDock">
        <IconSpan name="loader-circle" :size="13" />
        <span class="hl-t">{{ hitlReceiptText }}</span>
        <span class="hl-ln">去确认</span>
      </button>
      <template v-else>
        <button
          type="button"
          class="hitl-line"
          :class="{ cancelled: turn.hitl.cancelled, stopped: turn.hitl.stopped }"
          :aria-expanded="receiptOpen"
          @click="receiptOpen = !receiptOpen"
        >
          <IconSpan :name="turn.hitl.cancelled ? 'x' : turn.hitl.stopped ? 'pause' : 'check'" :size="13" />
          <span class="hl-t">{{ hitlReceiptText }}</span>
          <span class="hl-ln">{{ receiptOpen ? '收起' : '详情' }}</span>
        </button>
        <div v-if="receiptOpen" class="hitl-detail">
          <form-card
            v-if="turn.hitl.toolName === 'act_create_mission'"
            :ask="turn.hitl"
            @resolve="(a, r, e) => emit('resolve-hitl', a, r, e)"
            @revise="(m) => emit('ask', m)"
          />
          <template-card
            v-else-if="turn.hitl.toolName === 'act_create_template'"
            :ask="turn.hitl"
            @resolve="(a, r, e) => emit('resolve-hitl', a, r, e)"
            @revise="(m) => emit('ask', m)"
          />
          <confirm-card v-else :ask="turn.hitl" @resolve="(a, r, e) => emit('resolve-hitl', a, r, e)" />
        </div>
      </template>
    </div>

    <!-- 来源（2026-11-09 改回 ZCode 口径）：只列联网搜索带回来的真实网页，编号 [n] 与正文互相跳转；
         工具调用不再冒充来源（它们长在各自工具行的展开区里）。没有真来源时整块不出现。 -->
    <div v-if="hasFoot && sourceItems.length" class="srcwrap">
      <button class="srcbar" :aria-expanded="srcOpen" @click="srcOpen = !srcOpen">
        <IconSpan name="history" /> {{ sourceItems.length }} 个来源 <IconSpan name="chevron-down" />
      </button>
      <div v-if="srcOpen" class="srclist">
        <button
          v-for="it in sourceItems"
          :key="it.key"
          type="button"
          class="src-row"
          :data-ref="it.n"
          :class="{ hot: hotRef === it.n }"
          :title="`${it.title}
${it.url}`"
          @mouseenter="hotRef = it.n"
          @mouseleave="hotRef = 0"
          @click="onSrcClick(it)"
        >
          <b>[{{ it.n }}]</b>
          <span v-if="it.url" class="src-fav">
            <img
              v-if="!favHostDead.has(hostOf(it.url))"
              class="src-favimg"
              :src="`${favBase}/ai/favicon?host=${encodeURIComponent(hostOf(it.url))}`"
              alt=""
              loading="lazy"
              @error="favHostDead.add(hostOf(it.url))"
            />
            <template v-else>{{ (hostOf(it.url) || '?').slice(0, 1).toUpperCase() }}</template>
          </span>
          <span class="src-main">
            <span class="src-t">{{ it.title }}</span>
            <span v-if="it.meta" class="src-m">{{ it.meta }}{{ it.url ? ' ↗' : '' }}</span>
          </span>
        </button>
        <div class="cite-note">链接来自第三方网站，请注意辨别真伪；标题与摘要由搜索引擎返回</div>
      </div>
    </div>

    <!-- 外接知识库来源卡（二期之二 WP4-B）：编号与正文 [n] 对应；1440 双列 / 390 单列 -->
    <knowledge-sources v-if="hasFoot && knowledgeItems.length" :sources="knowledgeItems" :hot-ref="hotRef" />

    <!-- 2026-12-31 Q1：系统先查知识库的回答尾注（仅系统先查回合显示；模型自查流程沿用既有来源卡/提示） -->
    <div v-if="hasFoot && preSearchFootnote" class="kb-footnote" role="note">{{ preSearchFootnote }}</div>

    <!-- 追问 chips（原型 fu）——业务反馈批1015c Q10(拍板A)：删静态兜底池，贴题追问宁缺毋滥
         （对齐 lobe-chat/open-webui：侧车生成失败就不显示，不再回退写死的通用问题冒充贴题）；
         空回答轮不挂推荐题（业务批10 #2 口径保留）；点击=填入输入框（业务批(1015) Q10） -->
    <div v-if="turn.phase === 'done' && !emptyFail && followups.length" class="fu">
      <button v-for="f in followups" :key="f" class="chip" :title="`${f}（点击填入输入框，可修改后发送）`" @click="emit('fill', f)">{{ f }}</button>
    </div>

    <!-- 尾行（原型 fua）：hover 显现操作行——复制/再问一次/分支/赞/踩(问卷)/收藏 + AI 角标 + 用量 -->
    <!-- E4 纪律：成本只用后端元值（title 悬停），前端禁自算价格 -->
    <div v-if="hasFoot" class="foot" :class="{ 'has-cost': hasCostMeta }">
      <button class="fua-b" :title="copied ? '已复制' : '复制这轮回答的全文'" :aria-label="copied ? '已复制' : '复制'" @click="onCopy">
        <IconSpan :name="copied ? 'check' : 'clipboard'" />
      </button>
      <!-- 五需求批 R4b / Q7-A 一键汇报：Word（结论+表格）/ Excel（表格明细）下载。
           业务批(1015) Q5 回修：原手写 .reppop 浮层长在滚动容器内，贴近视口上缘被裁成
           "点了没反应"——改 el-popover（teleport 到 body + 自动翻转方向），根治裁剪 -->
      <el-popover v-model:visible="repOpen" trigger="click" placement="top" :width="232" popper-class="dcs-rep-pop">
        <template #reference>
          <button class="fua-b" title="把这轮的结论导出成 Word 汇报 / Excel 明细" aria-label="生成汇报" :aria-expanded="repOpen">
            <IconSpan name="file" />
          </button>
        </template>
        <div class="rep-inner">
          <b>生成汇报</b>
          <button class="rep-row" :disabled="repBusy" @click="exportReport('docx')"><IconSpan name="file" /> Word 汇报（结论+表格）</button>
          <button class="rep-row" :disabled="repBusy" @click="exportReport('xlsx')"><IconSpan name="grid" /> Excel 明细（表格数据）</button>
        </div>
      </el-popover>
      <button class="fua-b" title="按原问题重新生成这轮回答" aria-label="再问一次" @click="emit('resend-run', turn.question)">
        <IconSpan name="refresh" />
      </button>
      <button class="fua-b" title="分支：从这轮分叉，带着前文开新会话（原会话保留）" aria-label="分支" @click="onBranch">
        <IconSpan name="arrow-up-right" />
      </button>
      <button
        class="fua-b emj"
        :class="{ on: voted === 'UP' }"
        title="这轮回答有帮助"
        aria-label="点赞"
        :aria-pressed="voted === 'UP'"
        @click="onVote('UP')"
      >
        <IconSpan name="thumbs-up" />
      </button>
      <div class="fb-host">
        <button
          class="fua-b emj"
          :class="{ on: voted === 'DOWN' }"
          title="没帮助，告诉我怎么改"
          aria-label="点踩"
          :aria-pressed="voted === 'DOWN'"
          :aria-expanded="fbOpen"
          @click="onDownClick"
        >
          <IconSpan name="thumbs-down" />
        </button>
        <div v-if="fbOpen" class="fbpop" role="dialog" aria-label="反馈问卷">
          <b>哪里不对？</b>
          <label v-for="r in FB_REASONS" :key="r" class="fr"><input v-model="fbReason" type="radio" :value="r" /> {{ r }}</label>
          <textarea v-model="fbNote" placeholder="补充一句（可选）" />
          <div class="fb-btns">
            <button type="button" class="fb-cancel" @click="fbOpen = false">取消</button>
            <button type="button" class="fb-go" @click="onVote('DOWN')">提交</button>
          </div>
        </div>
      </div>
      <button
        class="fua-b emj star"
        :class="{ on: faved }"
        :title="faved ? '已在「我的常用」' : '收藏这个问题，加入我的常用'"
        aria-label="收藏"
        @click="onFav"
      >
        <IconSpan name="star" />
      </button>
      <!-- 本轮用量、记忆和时间 -->
      <div class="foot-meta" :class="{ 'has-mem': !!turn.memInjected }">
        <div v-if="hasCostMeta" class="cost-host">
          <button
            type="button"
            class="fua-t fua-cost"
            :aria-expanded="costOpen"
            :aria-label="costAriaLabel"
            :title="usageButtonTitle(turn)"
            @click="costOpen = !costOpen"
          >
            <span class="cost-box">
              <span class="cost-words">
                <span v-if="costChip.prefix" class="cost-prefix">{{ costChip.prefix }}</span>
                <span class="cost-value">{{ costChip.value }}</span>
                <span v-if="costChip.unit" class="cost-unit">{{ costChip.unit }}</span>
              </span>
              <IconSpan name="chevron-down" :size="12" class="cost-arrow" />
            </span>
          </button>
          <div v-if="costOpen" class="costpop" role="dialog" :aria-label="costPopupTitle">
            <b>{{ costPopupTitle }}</b>
            <div class="cr">
              <span>扣费来源</span><span>{{ costSourceLabel }}</span>
            </div>
            <div v-if="turn.costCredits > 0" class="cr">
              <span>套餐积分</span><span>{{ turn.costCredits }} 积分</span>
            </div>
            <div v-if="turn.costWalletYuan != null && turn.costWalletYuan > 0" class="cr">
              <span>钱包余额</span><span>¥{{ turn.costWalletYuan.toFixed(4) }}</span>
            </div>
            <div v-if="turn.tokens != null && turn.tokens > 0" class="cr">
              <span>{{ turn.costEstimated ? '估算用量' : '用量' }}</span><span>{{ formatExactTokens(turn.tokens) }} tokens（含上下文）</span>
            </div>
            <div v-if="hasUsageBreakdown(turn)" class="cr">
              <span>输入 / 输出</span><span>{{ formatExactTokens(turn.costInputTokens) }} / {{ formatExactTokens(turn.costOutputTokens) }}</span>
            </div>
            <div v-if="turn.costYuan != null && (hasCharge || turn.costYuan > 0)" class="cr">
              <span>折算金额</span><span>¥{{ turn.costYuan.toFixed(4) }}</span>
            </div>
            <p v-if="hasCharge" class="cn">套餐积分 1 积分 = 1 分钱；折算金额按模型原价显示，未乘积分倍率；扣费以账本流水为准。</p>
            <p class="cn">{{ usageNote(turn) }}</p>
          </div>
        </div>
        <span v-if="turn.memInjected" class="fua-mem" :title="`已参考你的 ${turn.memInjected.count} 条记忆，约 ${turn.memInjected.chars} 字（没命中时不显示）`"
          ><IconSpan name="brain" /> 参考 {{ turn.memInjected.count }} 条记忆 · 约 {{ turn.memInjected.chars }} 字</span
        >
        <span v-if="turn.startedAt" class="fua-time" :title="new Date(turn.startedAt).toLocaleString()">{{ fmtTurnTime(turn.startedAt) }}</span>
      </div>
    </div>

    <!-- Q11-3 表格放大：只读预览，Esc / 点遮罩关闭；内容与正文同一张表 -->
    <Teleport to="body">
      <div
        v-if="zoomHtml"
        class="tbl-zoom-mask"
        role="dialog"
        aria-modal="true"
        aria-label="表格放大预览"
        tabindex="-1"
        @click.self="closeZoom"
        @keydown.esc="closeZoom"
      >
        <div class="tbl-zoom">
          <div class="tz-h">
            <b>表格预览</b>
            <button type="button" class="tz-x" title="关闭（Esc）" @click="closeZoom"><IconSpan name="x" :size="14" /></button>
          </div>
          <div class="tz-body" v-html="zoomHtml" />
        </div>
      </div>
    </Teleport>
  </div>
</template>

<script lang="ts">
import { reactive } from 'vue';
// Q9-A 会话内开合记忆（批8-3 回修 glm53 P2-9）：原实现把 sessionThinkOpen 写在 script setup 里
// =实例级变量，而每回合 :key=turn.id 换新实例——「同会话多回合共享记忆」从未生效；
// 真 module 级按 threadId 分键：同会话共享、换会话天然隔离、刷新页面即回偏好
const thinkOpenByThread = new Map<string, boolean>();
// 分支教学 toast 记名册（批1015c Q5）：必须 module 级——TurnBlock 每回合换实例，
// 写在 script setup 里=每回合首点都弹一遍教学（m3/dspro 三审 P2，同 sessionThinkOpen 错型）
const branchTaught = new Set<string>();
// favicon 失败黑名单（批1015c Q6）：module 级共享——同一 host 的坏图标跨回合/跨会话
// 只探测一次，防翻多回合搜索卡时同 host 反复打代理把 IP 限流(60/分)烧满（m3 P1-3）
const favHostDead = reactive(new Set<string>());
</script>

<script setup lang="ts">
/**
 * AI 回合块（批E Task E2，原型 .mrow.ai 翻译）：tstat 状态行 + 思考行 + 工具行
 * + 正文气泡（打字机流式/完成 md）+ 错误卡 + 停止便条 + 确认卡 + AI 角标。
 * 批C 补件：工具章/已完成章/来源折叠条/追问 chips/hover 六图标操作行（fua）
 * + 👎问卷（submitFeedback 落库）+ ⭐收藏（favBar）+ 代码卡复制（事件委托）。
 */
import type { AssistantAskReceipt, AssistantStep, AssistantTurn, HitlEdits, TextSeg, ThinkSeg } from './useAssistant';
import { ACT, ASSISTANT_ISSUE_COPY, getAssistant } from './useAssistant';
import { createVNode, defineAsyncComponent, inject, render, watch } from 'vue';
import ConfirmCard from './ConfirmCard.vue';
import DataCard from './DataCard.vue';
import FormCard from './FormCard.vue';
import TemplateCard from './TemplateCard.vue';
import { formatBytes, isDocPath } from './fileCard';
import { collectTurnFiles, DIFF_MAX_LINES, isDocToolboxReadAction, isTurnFileWriteStep, lineDiff, sumDiffs, toDiffView, type LineDiff, type TurnFileEntry } from './turnFiles';
import type { WorkspaceFileVo } from '@/api/smartdock/assistant/workspaceFile';
import { getWorkspaceFileContent, listWorkspaceFileVersions, restoreWorkspaceFile } from '@/api/smartdock/assistant/workspaceFile';
import { ElMessage } from 'element-plus';
import { autoDoneView } from './autoDoneCard';
import { downloadSessionFile, previewSessionFile } from './fileActions';
import { FILE_PANEL_HOST, filePanel } from './filePanel';
import PlanCard from './PlanCard.vue';
import PlanFormCard from './PlanFormCard.vue';
import ElicitCard from './ElicitationCard.vue';
import IconSpan from './IconSpan.vue';
import TodoTrace from './TodoTrace.vue';
import McpTrace from './McpTrace.vue';
import BlockedCapabilityCard from './BlockedCapabilityCard.vue';
import KnowledgeSources from './KnowledgeSources.vue';
import {
  KNOWLEDGE_BLOCKED_TEXT,
  KNOWLEDGE_EMPTY_TEXT,
  KNOWLEDGE_UNAVAILABLE_TEXT,
  knowledgePreSearchFootnote,
  knowledgePreSearchStatusText,
  knowledgeStepSummary,
  parseKnowledgeSearchResult
} from './knowledgeRefs';
import { blockedCardOfStep as blockedCardOf, blockedNeedOfStep as blockedNeedOf } from './blockedCapability';
import { buildRollbackPrecheck, rollbackPrecheckNeedsVersions, type RollbackPrecheckResult } from './rollbackPrecheck';
import RollbackPrecheckDialog from './RollbackPrecheckDialog.vue';
import SkillInstallConfirmCard from './SkillInstallConfirmCard.vue';
import { skillInstallCardOfStep as skillInstallCardOf } from './skillInstallCard';
import {
  buildInlineDiff,
  execOutputOf,
  formatTurnTime,
  readVote,
  toggleVote,
  toolCategory,
  voteStorageKey,
  writeVote,
  type InlineDiff,
  type VoteRating
} from './trace';
import SubagentSummaryRow from './subagent/SubagentSummaryRow.vue';
import { parseDispatchArgs, parseDispatchBrief, parseDispatchResult } from './subagent/subagentStore';
import { buildTurnStats, formatTurnStats, stepFilePath } from './turnStats';
import { formatExactTokens, hasUsageBreakdown, hasUsageCharge, usageButtonTitle, usageChipLabel, usageNote, usagePopupTitle } from './turnUsage';
import {
  buildTimeline,
  groupFailCount,
  groupFilePaths,
  groupIconKind,
  isFileRowStep,
  isPureFileGroup,
  kidVerbOf,
  runningVerbOf,
  singleSummaryText,
  stepTargetText,
  thinkLatestLine
} from './turnTimeline';
import { buildTextSegViews, normalizeTextSegs } from './textSegs';
import { fileIconUrl, fileLeafName } from './fileIcon';
import { ensureMcpCatalog, mcpServerOf, resetMcpCatalog } from './mcpCatalog';
import { emoToSvgHtml } from './icons';
import { turnStateWord } from './assistantCtx';
import { linkRefs, renderMd, renderStream } from './md';
import { argPairs, parseToolJson } from './toolJson';
import { submitFeedback, listConversations, listMessages, exportAssistantReport } from '@/api/smartdock/assistant';
import { useUserStore } from '@/store/modules/user';
import { getAgentPrefs } from './prefsStore';
import { pushToast } from './toastStore';
import { useFavs, initFavsScope, reloadFavs } from './favStore';
import { identityFromUser } from './assistantScope';
import { getActiveScope, subscribeScopeChange } from '@/utils/scopeContext';
import { findVisibleHitlDock } from './util';
// 批4回修 P2（两席共识）：异步组件——echarts（gzip ~300KB）只在回答真出现图占位时才下载，
// 不随抽屉 chunk 人人必载；createVNode 支持异步组件，加载完成自动填充 host
const ChartBlock = defineAsyncComponent(() => import('./ChartBlock.vue'));

const props = withDefaults(
  defineProps<{
    turn: AssistantTurn;
    turnIndex?: number;
    now: number;
    threadId?: string;
    showThink?: boolean;
    /** 题四甲：当前可操作的计划卡 id（宿主算好传进来；空串=没有可操作的卡） */
    activePlanId?: string;
    /** 计划决策请求在飞（锁卡防重复提交） */
    planBusy?: boolean;
    /** 挂载时是否自动算「本轮改动」的行差：最新回合 true；历史回合传 false，展开时再取，
     *  免得一打开长会话就对每个历史回合打一串版本接口（本会话亲眼看过的活跃回合不受它限制） */
    autoLoadDiffs?: boolean;
    /** 这条会话有运行中的回合（HITL 续跑可能正在写同一文件）：回滚按钮先禁用，避免与进行中的写入抢 */
    threadBusy?: boolean;
    /** Q7-B：错误/限流横幅已停在输入框上方，不再在消息流里重复铺一块错误卡 */
    hideErrorCard?: boolean;
    /** WP-E：agent 工作台启用子智能体单行摘要（普通会话页 / 悬浮抽屉不渲染） */
    subagentMode?: boolean;
    /** Q4：当天免费额度用完卡的「用默认模型再问一次」——管理员默认可用且当前不是默认模型时才出 */
    canUseDefaultModel?: boolean;
    currentIsDefault?: boolean;
  }>(),
  { autoLoadDiffs: true, threadBusy: false, subagentMode: false }
);
const userStore = useUserStore();
const scopeTick = ref(0);
const identity = computed(() => {
  scopeTick.value;
  return identityFromUser(userStore);
});
const prefs = computed(() => getAgentPrefs(identity.value, getActiveScope()));
/* Q10（2026-12-11 批 3）：MCP 服务名目录——工具事件只带工具名，服务名来自真实调用账本。
   平台工具优先（filesystem 的 read_file 与平台同名时按平台渲染，绝不冒充 MCP） */
onMounted(() => {
  void ensureMcpCatalog();
});
function mcpServerFor(s: AssistantStep): string {
  return ACT[s.name] ? '' : mcpServerOf(s.name);
}
/** Q9-07：MCP 行由元数据驱动——目录首次没命中（首调）或账本拉取失败时补拉一次（按 工具名:运行态 去重，不循环打接口） */
const mcpRefreshSeen = new Set<string>();
watch(
  () => props.turn.steps.map((s) => `${s.name}:${s.status}`).join('|') + ':' + props.turn.steps.length,
  () => {
    let need = false;
    for (const s of props.turn.steps) {
      if (ACT[s.name] || mcpServerOf(s.name)) {
        continue;
      }
      const key = `${s.name}:${s.status === 'run' ? 'run' : 'done'}`;
      if (mcpRefreshSeen.has(key)) {
        continue;
      }
      mcpRefreshSeen.add(key);
      need = true;
    }
    if (need) {
      void ensureMcpCatalog(true);
    }
  },
  { immediate: true }
);
function isSpecialTrace(s: AssistantStep): boolean {
  // 被挡说明卡 / 技能安装确认卡独立渲染（有专门卡面），不并进普通工具组；
  // Q9-08：子智能体摘要行一律单独成行（不再只在 agent 工作台生效）
  return s.name === 'todo_write' || s.name === 'dispatch_subagent' || !!blockedCardOf(s) || !!skillInstallCardOf(s) || !!mcpServerFor(s);
}
/** WP-E：dispatch_subagent 步骤 → SubagentSummaryRow 的 props（runId 从工具结果 JSON 解析；取不到回退 args 静态展示） */
function dispatchRowOf(step: AssistantStep) {
  const result = parseDispatchResult(step.resultFull || '') ?? parseDispatchBrief(step.brief || '');
  const args = parseDispatchArgs(step.argsText || '');
  return {
    runId: result?.runId,
    name: result?.name || args.name,
    task: args.task,
    result
  };
}
const rootEl = ref<HTMLElement | null>(null);
/** 这棵组件树里有没有文件栏宿主：工作台 provide(true) / 壳层抽屉 provide(false)；没人 provide 时看全局标记。
 *  抽屉可能开在会话页上面——只看全局会把面板开到抽屉底下（多审 4 席 S4-05） */
const fpHost = inject(FILE_PANEL_HOST, undefined);
const fpHosted = () => fpHost ?? filePanel.state.hosted;
/** 只有「最新一张 pending 卡」可操作；历史卡/已决策卡走只读收据 */
const isActivePlan = computed(
  () => !!props.turn.plan?.planId && props.turn.plan.planId === props.activePlanId && (!props.turn.plan.status || props.turn.plan.status === 'pending')
);

/** 流内回执——待确认只留一行指路（真卡在输入框位置的停靠区），
 *  完成/取消后折叠为一行（详情可展开原卡只读内容） */
const receiptOpen = ref(false);
const HITL_LABELS: Record<string, string> = {
  act_create_mission: '创建任务草稿',
  act_create_template: '创建模板',
  act_remind: '催办',
  act_forward: '转发',
  act_audit: '审核',
  // 写文件拍板板 Q3（2026-12-04）：文件三件的回执行说人话，别落到兜底「操作」
  write_file: '写文件',
  edit_file: '改文件',
  list_files: '列目录',
  // 写文件总板 v1.2 Q6-1：文档工具箱的回执行也说人话
  doc_toolbox: '文档工具箱',
  // 写文件总板 v1.2 Q14-1：跑脚本的回执行
  execute: '运行脚本',
  // 文档转换（设计页第一期）
  convert_document: '转成 PDF'
};
const hitlPending = computed(() => props.turn.hitl?.cardState === 'pending');
const hitlLabel = computed(() => HITL_LABELS[props.turn.hitl?.toolName ?? ''] ?? '操作');
const hitlReceiptText = computed(() => {
  const h = props.turn.hitl;
  if (!h) return '';
  if (h.cardState === 'pending') return `等待确认 · ${hitlLabel.value}`;
  if (h.cancelled) return `已取消 · ${hitlLabel.value}（未执行）`;
  if (h.stopped) return `已停止 · ${hitlLabel.value}（执行结果未知）`;
  return `已确认执行 · ${hitlLabel.value}`;
});
function focusHitlDock() {
  const el = findVisibleHitlDock();
  if (!el) return;
  el.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
  el.focus({ preventScroll: true });
}
const emit = defineEmits<{
  resume: [];
  /** Q12-② 停止思考：思考进行中胶囊旁中断入口——上浮到宿主 onStop（复用整轮停止通道） */
  stop: [];
  /** G3 反问卡收卡（作答/超时）上浮宿主 store 移除——不在子组件里改 prop（eslint
   *  vue/no-mutating-props，三审回修） */
  'elicit-done': [id: string];
  /** 题12 案1：结构化反问卡收卡（提交/关闭/超时） */
  'resolve-hitl': [approved: boolean, remember?: boolean, edits?: HitlEdits];
  'new-session': [];
  /** AU-35：错误卡「恢复挂起的确认」——上浮到状态机 recoverInterrupt（peek 悬挂缓存重建卡） */
  'recover-interrupt': [];
  resend: [text: string];
  /** BN-7 原型口径：再问一次=直接重发（resend=复制到输入框，两者分离） */
  'resend-run': [text: string];
  branch: [turn: AssistantTurn];
  ask: [text: string];
  /** 业务批(1015) Q10：追问 chip 点击=回填输入框不直接发（复用 HeroWelcome「帮我填一句」通道） */
  fill: [text: string];
  pgoto: [payload: { missionId: string; missionName: string }];
  /** 批3 Q6 站内链/任务卡导航（回修 P1-2：上浮宿主——抽屉态要先收抽屉再跳转，
   *  直接 router.push 会把目标页压在抽屉遮罩后面；session 页直接 push） */
  mdnav: [url: string];
  /** 题四甲：消息流计划卡上的决策（上浮宿主，与旧停靠区同一套 handler） */
  'plan-confirm': [planId: string];
  'plan-adjust': [planId: string, feedback: string];
  'plan-cancel': [planId: string];
  'plan-collapse': [];
  /** WP-E：子智能体摘要行点击 → 宿主打开右栏只读子会话页签 */
  'open-subagent': [runId: string];
  /** Q4：当天免费额度用完卡「换一个模型」→ 宿主打开输入条模型选择器（只切模型不重发） */
  'open-model-picker': [];
  /** Q4：当天免费额度用完卡「用默认模型再问一次」→ 宿主切回默认模型并按原问题重发一次 */
  'retry-with-default': [text: string];
}>();

/** 👎问卷三选一（原型 fbpop 固定文案） */
const FB_REASONS = ['答非所问', '数据不对', '看不懂'];

// Q9-A（2026-10-09 拍板）：思考块开合=会话内记忆——用户手点过的最后状态在同会话后续回合
// 沿用（T-2「过程显示」偏好退居没点过时的初始默认）；换会话天然重置回偏好（Map 按 threadId 分键）。
// R3(2026-10-10 拍板A)：分段版——thinkBaseOpen=未点过段的默认基准（会话记忆 > 偏好 > 完成自动收）；
// 用户点过的段进 segOpen 显式记忆；「完成自动收」由 segIsOpen 公式自然涌现（done 段未点过=收）
const sessionThreadId = props.threadId;
const thinkBaseOpen = ref(
  thinkOpenByThread.has(sessionThreadId)
    ? !!thinkOpenByThread.get(sessionThreadId)
    : !!props.showThink && !(props.turn.thinkDone && !['thinking', 'acting', 'writing'].includes(props.turn.phase))
);
/** R3 分段显式开合记忆：segId → 用户点过后的状态（点哪条开哪条） */
const segOpen = ref(new Map<string, boolean>());
function segIsOpen(seg: ThinkSeg): boolean {
  const touched = segOpen.value.get(seg.id);
  if (touched !== undefined) {
    return touched;
  }
  return seg.done ? false : thinkBaseOpen.value;
}
function onSegToggle(seg: ThinkSeg) {
  const next = !segIsOpen(seg);
  const m = new Map(segOpen.value);
  m.set(seg.id, next);
  segOpen.value = m;
  thinkBaseOpen.value = next;
  if (thinkOpenByThread.size > 100) {
    thinkOpenByThread.clear(); // 同页面生命周期内的会话数有限，兜底防无界
  }
  thinkOpenByThread.set(sessionThreadId, next);
  notifyLayoutChange();
}
watch(
  () => props.showThink,
  (v) => {
    if (!thinkOpenByThread.has(sessionThreadId)) {
      thinkBaseOpen.value = !!v;
    }
  }
);
/* Q9-14：收起态只显示最新一行摘要（模板直接取 thinkLatestLine），不再有 90px 滚动小窗；
   Q9-18：点开态思考正文流式追加时自动贴底跟随，用户上滚暂停跟随、回到底部 4px 内恢复 */
const tkbEl = ref<HTMLElement | null>(null);
const tkbFollowing = ref(true);
const tkbAtTop = ref(true);
const tkbAtBottom = ref(true);
function syncTkb() {
  const el = tkbEl.value;
  if (!el) return;
  const max = el.scrollHeight - el.clientHeight;
  tkbAtTop.value = el.scrollTop <= 2;
  tkbAtBottom.value = max - el.scrollTop <= 4;
}
function setTkB(el: unknown) {
  const node = (el as HTMLElement | null) ?? null;
  if (node === tkbEl.value) return;
  tkbEl.value = node;
  if (!node) return;
  tkbFollowing.value = true;
  nextTick(() => {
    node.scrollTop = node.scrollHeight;
    syncTkb();
  });
}
let tkbScrollRaf = 0;
function onTkBScroll() {
  if (tkbScrollRaf) return;
  tkbScrollRaf = window.requestAnimationFrame(() => {
    tkbScrollRaf = 0;
    const el = tkbEl.value;
    if (el) {
      tkbFollowing.value = el.scrollHeight - el.scrollTop - el.clientHeight <= 4;
    }
    syncTkb();
  });
}
watch(
  () => (props.turn.thinkSegs.length ? props.turn.thinkSegs.map((s) => s.text.length).join(',') : props.turn.thinkText.length),
  () => {
    if (!tkbFollowing.value) return;
    const el = tkbEl.value;
    if (!el) return;
    // flush:'pre' 下回调早于 DOM 更新，必须等一帧再量 scrollHeight
    nextTick(() => {
      el.scrollTop = el.scrollHeight;
      syncTkb();
    });
  }
);
const openSteps = ref(new Set<string>());
const srcOpen = ref(false);
const copied = ref(false);
const voted = ref<VoteRating>('');
const fbOpen = ref(false);
const voteBusy = ref(false);
/** Q9-09：赞踩按 会话 + 问题 + 回答 落本地存储（刷新后恢复）；失败回滚高亮 */
function voteStore(): Storage | null {
  try {
    return typeof window !== 'undefined' ? window.localStorage : null;
  } catch {
    return null;
  }
}
const voteKey = computed(() =>
  voteStorageKey(props.threadId, props.turn.question, props.turn.bufText || props.turn.answerHtml || '')
);
function restoreVote() {
  if (voteBusy.value) return;
  voted.value = readVote(voteStore(), voteKey.value);
  fbOpen.value = false;
}
watch([() => props.threadId, () => props.turn.id], restoreVote, { immediate: true });
const costOpen = ref(false);
const hasCharge = computed(() => hasUsageCharge(props.turn));
const hasCostMeta = computed(() => (props.turn.tokens ?? 0) > 0 || hasCharge.value);
const costChip = computed(() => usageChipLabel(props.turn));
const costAriaLabel = computed(() => {
  const { prefix, value, unit } = costChip.value;
  const label = [prefix, value, unit].filter(Boolean).join(' ');
  return `${label}，查看本轮明细`;
});
const costPopupTitle = computed(() => usagePopupTitle(props.turn));
const costSourceLabel = computed(() => {
  switch (props.turn.costSource) {
    case 'PREPAID':
      return '套餐积分（周池 / 加油包）';
    case 'WALLET':
      return '钱包余额';
    case 'PREPAID+WALLET':
      return '套餐积分 + 钱包余额（已开启「自动扣余额」）';
    case 'NONE':
      return '未扣费';
    default:
      if (props.turn.costCredits > 0) return '套餐积分（周池 / 加油包）';
      return (props.turn.costWalletYuan ?? 0) > 0 ? '钱包余额' : '未扣费';
  }
});
/** 过程行时间线（2026-12-20 拍板 Q1-1/Q5-1）：干完不再 1s 自动整块收起，默认 folded=false；
 *  点状态条才整轮收起/放出（只藏过程行，正文与子智能体摘要保留）。 */
const isTerminal = computed(() => ['done', 'stopped', 'error', 'waiting'].includes(props.turn.phase));
const folded = ref(false);
/** 每行明细开合：用户点过的进 rowOpen；没点过的按设置开关 prefs.toolsOpen（「每一行默认展不展开明细」） */
const rowOpen = ref(new Map<string, boolean>());
const autoFailOpened = new Set<string>();
function isRowOpen(key: string): boolean {
  const touched = rowOpen.value.get(key);
  return touched !== undefined ? touched : !!prefs.value.toolsOpen;
}
function toggleRow(key: string) {
  const s = new Map(rowOpen.value);
  s.set(key, !isRowOpen(key));
  rowOpen.value = s;
  notifyLayoutChange();
}
/** Q9-21：明细开合/整轮折叠改变高度后，通知消息流重算右侧轨道当前定位 */
function notifyLayoutChange() {
  if (typeof window !== 'undefined') {
    window.dispatchEvent(new CustomEvent('smartdock-layout-change'));
  }
}
watch(
  () => prefs.value.toolsOpen,
  () => {
    // 设置开关变了：清掉用户逐行覆盖，让新默认对所有行生效
    rowOpen.value = new Map();
  }
);
function onStatClick() {
  if (!hasProcess.value) return;
  folded.value = !folded.value;
  notifyLayoutChange();
}
/** DP-3：统计面板跳步骤命中本回合（MsgFlow 派发）——整轮展开 */
function onExpandFold() {
  folded.value = false;
}
/** MsgFlow 跳步骤（dcs-expand-row, detail={stepId}）：把包含该步的组/行展开（整轮也展开） */
function onExpandRow(e: Event) {
  folded.value = false;
  const stepId = (e as CustomEvent<{ stepId?: string }>).detail?.stepId;
  if (!stepId) {
    return;
  }
  const s = new Map(rowOpen.value);
  for (const it of timeline.value) {
    if (it.kind === 'group' && it.steps.some((st) => st.id === stepId)) {
      s.set(it.gid, true);
    }
  }
  s.set(stepId, true);
  rowOpen.value = s;
  notifyLayoutChange();
  nextTick(() => {
    const el = rootEl.value?.querySelector<HTMLElement>(`[data-step-id="${stepId}"]`);
    if (typeof el?.scrollIntoView === 'function') {
      el.scrollIntoView({ block: 'nearest' });
    }
    if (el) {
      el.classList.add('flash');
      setTimeout(() => el.classList.remove('flash'), 1400);
    }
  });
}
/** 失败自动展开（Q5-1 新加）：终态且某组/单步含失败 → 自动展开一次并停在首个失败步骤；用户手动收起后不再强开 */
function autoOpenFailures() {
  const initial = autoOpenInitial;
  autoOpenInitial = false;
  if (!isTerminal.value) {
    return;
  }
  let changed = false;
  const s = new Map(rowOpen.value);
  for (const it of timeline.value) {
    if (it.kind === 'group' && it.steps.some((st) => st.status === 'err')) {
      if (!autoFailOpened.has(it.gid)) {
        autoFailOpened.add(it.gid);
        s.set(it.gid, true);
        changed = true;
      }
    } else if (it.kind === 'single' && it.step.status === 'err') {
      if (!autoFailOpened.has(it.step.id)) {
        autoFailOpened.add(it.step.id);
        s.set(it.step.id, true);
        changed = true;
      }
    }
  }
  if (!changed) {
    return;
  }
  rowOpen.value = s;
  notifyLayoutChange();
  if (initial) {
    // 多审 P2-2：挂载即终态（历史回放）只展开不滚动/闪烁，别把视口从最新消息拉回旧失败行
    return;
  }
  nextTick(() => {
    const root = rootEl.value;
    if (!root) {
      return;
    }
    const failed = root.querySelector<HTMLElement>('.prow-detail .kid.kfail, .prow-single.st-err');
    if (!failed) {
      return;
    }
    // Q9-25：用户上滚在看旧内容时，失败自动展开不能把视口抢走——失败行不在视口内就不滚/不闪
    if (typeof failed.getBoundingClientRect === 'function') {
      const rect = failed.getBoundingClientRect();
      const vh = window.innerHeight || document.documentElement?.clientHeight || 0;
      const inView = rect.bottom > 0 && rect.top < (vh || 800);
      if (!inView) {
        return;
      }
    }
    if (typeof failed.scrollIntoView === 'function') {
      failed.scrollIntoView({ block: 'nearest' });
    }
    failed.classList.add('flash');
    setTimeout(() => failed.classList.remove('flash'), 1400);
  });
}

/** TW-1：失败词点击复制错误信息（原型 .failword 虚线下划 cursor:copy） */
/* ---- 题8 甲（2026-11-06）：反问回执行 ---- */
/** 展开状态按卡 id 记忆（同 ZCode 的 toolId 记忆口径） */
const askReceiptOpen = reactive(new Set<string>());
function toggleAskReceipt(id: string) {
  if (askReceiptOpen.has(id)) {
    askReceiptOpen.delete(id);
  } else {
    askReceiptOpen.add(id);
  }
}
function receiptLead(rc: AssistantAskReceipt): string {
  const n = rc.questions.length;
  if (rc.failed || rc.outcome === 'answered') {
    return `已询问 · ${n} 个问题`;
  }
  if (rc.outcome === 'cancelled') return '已询问 · 未提供回答';
  if (rc.outcome === 'timeout') return '已询问 · 未回答，已超时';
  return '已询问 · 未回答，已自动继续';
}
function receiptAnswer(rc: AssistantAskReceipt, qi: number): string {
  const byQuestion = rc.answers.find((a) => a.question === rc.questions[qi]?.question);
  const a = byQuestion ?? rc.answers[qi];
  const picked = a?.picked ?? [];
  const other = (a?.other ?? '').trim();
  if (!picked.length && !other) {
    return '未提供回答';
  }
  return picked.map((p) => `「${p}」`).join('、') + (other ? `；补充：${other}` : '');
}
/** ask_user 参数里的题数（失败行也要说「已询问 · N 个问题」） */
function askedCount(step: AssistantStep): number {
  try {
    const v = JSON.parse(step.argsText || '{}')?.questions;
    return Array.isArray(v) ? v.length : 0;
  } catch {
    return 0;
  }
}
function askFailReason(step: AssistantStep): string {
  const raw = (step.resultFull || step.brief || '').replace(/\s+/g, ' ').trim();
  return raw ? `反问没有发出去：${raw.slice(0, 160)}` : '反问没有发出去（模型给的参数不合法）';
}
function copyAskFail(step: AssistantStep) {
  const text = askFailReason(step);
  if (navigator.clipboard?.writeText) {
    navigator.clipboard.writeText(text).then(
      () => pushToast('失败原因已复制', 'ok'),
      () => pushToast('复制失败，可点详情查看', 'info')
    );
  } else {
    pushToast('复制失败，可点详情查看', 'info');
  }
}

function copyFail(s: { resultFull?: string; brief?: string; argsText?: string }) {
  const text = s.resultFull || s.brief || s.argsText || '';
  const done = () => pushToast(text ? '错误信息已复制' : '该步骤没有可复制的错误详情', text ? 'ok' : 'info');
  if (navigator.clipboard?.writeText && text) {
    navigator.clipboard.writeText(text).then(done, done);
  } else {
    done();
  }
}
const fbReason = ref(FB_REASONS[0]);
const fbNote = ref('');

initFavsScope(identity.value, getActiveScope());
const { has, add, remove } = useFavs(identity.value, getActiveScope());
/** 作用域切换：清旧格收藏/偏好/MCP 映射并重读新格 */
function handleScopeChange() {
  scopeTick.value += 1;
  const id = identityFromUser(userStore);
  initFavsScope(id, getActiveScope());
  reloadFavs();
  resetMcpCatalog();
  void ensureMcpCatalog(true);
}
const offScopeChange = subscribeScopeChange(handleScopeChange);
const faved = computed(() => has(props.turn.question));

/** Q9-12：反问等待作答期间不是「正在调用工具·工作中」——状态行显示「等你回答」且不计时 */
const awaitingAsk = computed(() => (props.turn.askUsers?.length ?? 0) > 0);
const live = computed(() => !awaitingAsk.value && ['thinking', 'acting', 'writing'].includes(props.turn.phase));

/** Q16 流式正文：打字机长度不变（shownLen 逐帧增长），但每帧渲染的是「行内已闭合」的 HTML；
 *  时间线按正文分段渲染（textSegs.ts 纯函数），每段可见字数由 shownLen 按累计偏移折算。 */
const textSegViews = computed(() =>
  buildTextSegViews({
    textSegs: props.turn.textSegs,
    bufText: props.turn.bufText,
    answerHtml: props.turn.answerHtml,
    shownLen: props.turn.shownLen,
    streamDone: props.turn.streamDone
  })
);
const textViewBySeg = computed(() => new Map(textSegViews.value.map((v) => [v.seg.id, v])));
const segHtmlCache = new Map<string, { text: string; refs: string; html: string }>();
function textViewOf(seg: TextSeg) {
  // 按 id 查：老数据兜底段是 normalizeTextSegs 每次新合成的对象，按对象身份查会永远落空（正文变三个点）
  return textViewBySeg.value.get(seg.id);
}
/** 完成段：走 md（老数据兜底段直接用聚合 answerHtml），并把 [n] 变成可点的 .refn */
function segHtml(seg: TextSeg): string {
  const view = textViewOf(seg);
  if (view?.legacy) {
    return linkRefs(props.turn.answerHtml, refTargets.value);
  }
  const key = seg.id + ':' + seg.seq;
  // 引用目标变化也会改变 [n] 链接结果（如历史回放后补上 knowledgeSources），命中条件必须连带比对
  const refs = Array.isArray(refTargets.value) ? refTargets.value.join(',') : String(refTargets.value);
  const hit = segHtmlCache.get(key);
  if (hit && hit.text === seg.text && hit.refs === refs) {
    return hit.html;
  }
  const html = linkRefs(renderMd(seg.text), refTargets.value);
  if (segHtmlCache.size > 40) {
    segHtmlCache.clear();
  }
  segHtmlCache.set(key, { text: seg.text, refs, html });
  return html;
}
/** 流式段：按本段可见字数走 renderStream（与旧口径同链路） */
function segStreamHtml(seg: TextSeg): string {
  const view = textViewOf(seg);
  return renderStream(seg.text.slice(0, view?.visible ?? 0));
}
onBeforeUnmount(() => {
  window.removeEventListener('resize', syncNarrow);
  offScopeChange();
  if (tkbScrollRaf) cancelAnimationFrame(tkbScrollRaf);
  tblRo?.disconnect();
  tblRo = null;
  document.removeEventListener('mousedown', onFbDocDown);
  document.removeEventListener('keydown', onFbEsc);
  document.removeEventListener('keydown', onZoomKey);
  document.body.style.overflow = '';
  unmountCharts();
});

/** 批4 Q5：chart 占位挂载——answerHtml 是 v-html，.dcs-chart 进不了虚拟树，
 *  终态渲染后手动 createVNode+render 挂 ChartBlock（ECharts）。answerHtml 重置
 *  （重发/分支）会整体重绘 innerHTML，先卸旧实例再挂新防 echarts 泄漏；
 *  流式期 answerHtml 恒空不受影响（S-23：流式不解析 md）。 */
const chartHosts: { el: Element; unmount: () => void }[] = [];
function unmountCharts() {
  chartHosts.forEach((h) => h.unmount());
  chartHosts.length = 0;
}
/** Q11-3 Mermaid：只有完成态 answerHtml 才产 .mermaid-src 占位（流式 renderStream 不解析
 *  块结构，天然只显示源码）；库按需动态加载，单张渲染失败保留源码并标错，不炸整条消息 */
let mermaidApi: { initialize: (cfg: Record<string, unknown>) => void; render: (id: string, src: string) => Promise<{ svg: string }> } | null = null;
let mmSeq = 0;
async function mountMermaid(): Promise<void> {
  const root = rootEl.value;
  if (!root) {
    return;
  }
  const boxes = [...root.querySelectorAll<HTMLElement>('.bub .md .mermaid-src[data-mermaid]:not([data-mm-done])')];
  if (!boxes.length) {
    return;
  }
  try {
    if (!mermaidApi) {
      const mod = await import('mermaid');
      mermaidApi = mod.default as unknown as NonNullable<typeof mermaidApi>;
      mermaidApi.initialize({ startOnLoad: false, securityLevel: 'strict', theme: 'neutral' });
    }
    const api = mermaidApi;
    for (const box of boxes) {
      box.dataset.mmDone = '1';
      const src = decodeURIComponent(box.dataset.mermaid || '');
      if (!src.trim()) {
        box.classList.add('is-err');
        continue;
      }
      try {
        const { svg } = await api.render(`sd-mm-${++mmSeq}`, src);
        box.innerHTML = svg;
        box.classList.add('is-done');
      } catch {
        box.classList.add('is-err');
        box.title = 'Mermaid 源码无法渲染，已保留原文';
      }
    }
  } catch {
    boxes.forEach((b) => b.classList.add('is-err'));
  }
}
function mountCharts() {
  const root = rootEl.value;
  if (!root) {
    return;
  }
  // 批4回修 P2（两席共识）：只挂正文气泡内的占位——segHtml（思考块）走同一 renderMd，
  // 思考文本里的 chart 围栏也产 .dcs-chart 占位，挂进思考区既非预期、折叠销毁 DOM 时
  // dispose 也不触发；收窄后思考块围栏自然保持占位不挂图
  root.querySelectorAll<HTMLElement>('.bub .md .dcs-chart:not([data-mounted])').forEach((host) => {
    const spec = host.getAttribute('data-chart');
    if (!spec) {
      return;
    }
    host.setAttribute('data-mounted', '1');
    const vnode = createVNode(ChartBlock, { spec });
    render(vnode, host);
    chartHosts.push({ el: host, unmount: () => render(null, host) });
  });
  // 业务批4 Q12 基线修：横向滚动提示——.tbl-scroll 实际溢出才挂 .can-scroll
  // （右缘 hover 渐隐+卡条「横滑」提示只给真溢出的表，窄表保持完整不盖字）
  measureTables();
  syncFileRefs();
  void mountMermaid();
}
/** Q12 表格溢出复测：m3 P1-3 回修——窗口 resize/抽屉全屏切换/520px 媒体查询跨越都会
 *  改变气泡宽度使溢出状态翻转，靠 ResizeObserver 兜底重测（挂类幂等，无副作用） */
function measureTables() {
  const root = rootEl.value;
  if (!root) {
    return;
  }
  root.querySelectorAll<HTMLElement>('.bub .md .tbl-scroll').forEach((sc) => {
    sc.classList.toggle('can-scroll', sc.scrollWidth > sc.clientWidth + 2);
  });
}
/** 正文段从流式变完成/内容变化时：重挂图、量表格、同步文件引用（多段正文都在 root 内） */
watch(
  () => textSegViews.value.map((v) => (v.full ? `${v.seg.id}:${v.seg.text.length}` : '')).join('|'),
  () => {
    unmountCharts();
    nextTick(mountCharts);
  }
);
let tblRo: ResizeObserver | null = null;
onMounted(() => {
  syncNarrow();
  window.addEventListener('resize', syncNarrow);
  mountCharts();
  if (typeof ResizeObserver !== 'undefined' && rootEl.value) {
    tblRo = new ResizeObserver(() => measureTables());
    tblRo.observe(rootEl.value);
  }
});

/** AU-27: 反馈问卷点外/Esc 关闭（sessMenu 范式）——开着时挂一次性监听 */
function onFbDocDown(ev: MouseEvent) {
  if (!(ev.target as HTMLElement)?.closest('.fb-host:not(.rep-host)')) {
    fbOpen.value = false;
  }
}
function onFbEsc(ev: KeyboardEvent) {
  if (ev.key === 'Escape') {
    fbOpen.value = false;
  }
}
watch(fbOpen, (open) => {
  document.removeEventListener('mousedown', onFbDocDown);
  document.removeEventListener('keydown', onFbEsc);
  if (open) {
    setTimeout(() => {
      document.addEventListener('mousedown', onFbDocDown);
      document.addEventListener('keydown', onFbEsc);
    }, 0);
  }
});
/** 业务批(1015) Q5：onRepDocDown/onRepEsc 已随 el-popover 改造下线（见 repOpen 注释） */
/** 尾部件显隐口径：waiting（等你确认）还没有可操作的回答，不出操作行/来源条 */
const hasFoot = computed(() => ['done', 'stopped', 'error'].includes(props.turn.phase));
/** 业务批10 #2：空回答轮——done 却无正文无工具（零事件卡死收割后重放/悬挂轮回放）。
 *  判定与 statText/推荐题/错误卡三处联动：不显示"已完成"、不荐题、给人话+重问出路。
 *  2026-11-11 补丁：error 轮（服务商故障关流，活体实证框架只关流不出 RUN_ERROR）拿到
 *  判因码后也归入——判因卡比「连接已断开」说得清；无码 error 轮维持旧错误卡兜底 */
const quotaDaily = computed(() => props.turn.issueCode === 'quota_daily');
/** Q4：默认模型按钮只在「当前模型不是默认」且「默认模型可用」时出现 */
const showDefaultRerun = computed(
  () => quotaDaily.value && !!props.canUseDefaultModel && !props.currentIsDefault && !!props.turn.question
);
const emptyFail = computed(() => {
  const t = props.turn;
  // Q9：只有思考段的回合不是空回答（过程区有正文可展开，不能标红「没等到回答」）
  const hasThink = t.thinkSegs.some((s) => s.text || !s.done) || !!t.thinkText;
  const zeroContent = !t.bufText && !t.answerHtml && t.toolCalls === 0 && !hasThink;
  if (!zeroContent) {
    return false;
  }
  if (t.phase === 'done') {
    return true;
  }
  return t.phase === 'error' && !!t.issueCode;
});

/* ---- 2026-11-11 拍板 Q3-2/Q4-2：「这轮为什么没回答」按码出人话 ----
 * 文案/下一步词典与 StatPanel 共用（useAssistant.ASSISTANT_ISSUE_COPY），后端只发七码（含 quota_daily）；
 * 无码（拉取未到/历史旧行）回退旧通用文案——卡片文案永不空。原文仅 superadmin 展开。 */
const AI_CONFIG_PATH = '/tenant/ai-config';
const issueInfo = computed(() => (props.turn.issueCode ? ASSISTANT_ISSUE_COPY[props.turn.issueCode] : undefined));
const issueLine = computed(() =>
  issueInfo.value
    ? `${issueInfo.value.text}。`
    : '模型结束时一个字都没返回（可能中途停住，或服务商返回了空回答）。反复出现就去「AI 模型与钥匙」看该模型的余额和可用状态。'
);
const issueAction = computed<'retry' | 'wait' | 'quota' | 'admin' | 'quotaDaily' | null>(
  () => issueInfo.value?.action ?? null
);
const issueAdmin = computed(() => userStore.roles.includes('superadmin'));

/* ---- 来源（2026-11-09 按 ZCode 真源码改口径）：只列"真来源" ----
 * ZCode 全仓没有"每轮来源清单"这种东西（ai-elements 的 Sources / SourcesTrigger 零调用）；
 * 它的来源只有两种：正文里的 [n] 行内角标、以及模型自己声明的文件引用卡。**工具调用从不进来源**
 * （工具结果长在工具行自己的展开区里）。我们上一版把每个工具步骤都塞进清单并分了五组，
 * 用户原话「你怎么全部来源都上了」——这里改回真来源口径：
 *   来源 = turn.citations（web_search 结构化出来的真实网页，带地址可点）；
 *   一条都没有 → 整块不出现（宁缺毋滥，不拿工具充数）。 */
interface SrcItem {
  key: string;
  n: number;
  title: string;
  meta?: string;
  url?: string;
}
/** 扁平来源清单：citations 顺序即编号，与正文 [n] 对齐 */
const sourceItems = computed<SrcItem[]>(() =>
  (props.turn.citations ?? []).map((c, i) => ({
    key: `web-${i}-${c.url}`,
    n: i + 1,
    title: c.title || hostOf(c.url),
    meta: c.siteName || hostOf(c.url),
    url: c.url
  }))
);
/** 知识库来源卡（编号按工具 index，可能不连续） */
const knowledgeItems = computed(() => props.turn.knowledgeSources ?? []);
/** 2026-12-31 Q1：系统先查知识库状态行文案（仅 knowledgePreSearch 回合） */
const preSearchStatusLine = computed(() =>
  props.turn.knowledgePreSearch
    ? knowledgePreSearchStatusText(props.turn.knowledgeStatus, knowledgeItems.value.length)
    : ''
);
/** 2026-12-31 Q1：系统先查回答尾注；模型有正文才显示「来自模型通用知识」兜底说明 */
const preSearchFootnote = computed(() => {
  if (!props.turn.knowledgePreSearch) {
    return '';
  }
  const t = props.turn;
  const hasAnswer = !!(
    t.bufText?.trim() ||
    t.answerHtml?.trim() ||
    (t.textSegs ?? []).some((seg) => (seg.text ?? '').trim())
  );
  return knowledgePreSearchFootnote(t.knowledgeStatus, knowledgeItems.value.length, hasAnswer);
});
/** 正文 [n] 可点范围：有知识库来源时只认这些 index（未知编号不做死链），否则沿用联网搜索条数 */
const refTargets = computed<number[] | number>(() =>
  knowledgeItems.value.length ? knowledgeItems.value.map((k) => k.index) : sourceItems.value.length
);
const hotRef = ref(0);

/** 本轮写文件结果（write_file / edit_file / doc_toolbox 成功行），按路径归组。
 *  收集规则与行差算法在 turnFiles.ts（纯函数有单测），这里只负责显示与按需取数 */
const turnFileInfo = computed(() => collectTurnFiles(props.turn.steps ?? []));
const tfEntries = computed(() => turnFileInfo.value.files);
const tfExisting = computed(() => tfEntries.value.filter((f) => f.created === false));
const tfCreated = computed(() => tfEntries.value.filter((f) => f.created === true));
/** 还没回滚的旧文件：按钮计数与确认范围都用这一份，避免「全部回滚后按钮还在、点了没反应」 */
const tfRollbackTargets = computed(() =>
  tfExisting.value.filter(
    (f) => typeof f.first.version === 'number' && f.first.version > 1 && !tfRolledBack.has(f.path)
  )
);
/** 版本号缺失的文件：不能回滚，但要在列表底部说清楚 */
const tfVersionUnknown = computed(() => tfEntries.value.filter((f) => f.created === null));

interface TfDiffState {
  status: 'loading' | 'ok' | 'na';
  diff?: LineDiff;
  note?: string;
}

const tfOpen = ref(false);
const tfDiffs = reactive<Record<string, TfDiffState>>({});
/** 已回滚的路径：行差归零（文件已经回到本轮基线），旁边标「已回滚」说明 */
const tfRolledBack = reactive(new Set<string>());
const tfRollbackBusy = ref(false);
/** Q4（三张板并行 ★ 案 1）：回滚预检弹窗状态；只读预检完成前 loading，确认按钮禁用 */
const tfPrecheckOpen = ref(false);
const tfPrecheckLoading = ref(false);
const tfPrecheckResult = ref<RollbackPrecheckResult | null>(null);
/** 预检/弹窗序号守卫：关闭弹窗或重新预检后，旧请求结果回来不覆盖 */
let tfPrecheckSeq = 0;
/** 每个路径最近一次取数用的「版本指纹」；步骤里版本变了才重新取（流式期间每写完一个文件就更新） */
const tfKeys: Record<string, string> = {};
const tfSeq = new Map<string, number>();
let tfAlive = true;
onBeforeUnmount(() => {
  tfAlive = false;
});
/** 一轮写太多文件时自动取数封顶：展开后再按需取，避免一次打几十个请求 */
const TF_AUTO_DIFF_MAX = 12;
/** 本会话里亲眼见过的活跃回合才自动取行差；打开历史会话时先不批量打版本接口，展开再取 */
const TF_TERMINAL_PHASES = ['done', 'stopped', 'error'];
let tfSeenLive = !TF_TERMINAL_PHASES.includes(props.turn.phase);
watch(
  () => props.turn.phase,
  (phase) => {
    if (!TF_TERMINAL_PHASES.includes(phase)) {
      tfSeenLive = true;
    }
  },
  { immediate: true }
);
const tfLive = computed(() => ['thinking', 'acting', 'writing'].includes(props.turn.phase));
const tfTerminal = computed(() => TF_TERMINAL_PHASES.includes(props.turn.phase));
const tfDiffKnown = computed(() => tfEntries.value.some((f) => tfDiffs[f.path]?.status === 'ok'));
const tfDiffLoading = computed(() => tfEntries.value.some((f) => tfDiffs[f.path]?.status === 'loading'));
/** 是否真的取过数：历史回合默认不自动取，抬头不能写「取不到」——那是还没取 */
const tfDiffAttempted = computed(() =>
  tfEntries.value.some((f) => !!tfDiffs[f.path] && tfDiffs[f.path].status !== 'loading')
);
const tfTotals = computed(() =>
  sumDiffs(
    tfEntries.value.map((f) => {
      const d = tfDiffs[f.path];
      return d?.status === 'ok' && d.diff ? d.diff : { added: null, removed: null };
    })
  )
);

function tfVersionKey(f: TurnFileEntry): string {
  return `${f.first.version ?? '-'}/${f.last.version ?? '-'}/${f.last.bytes ?? '-'}`;
}

function tfDiffTitle(path: string): string {
  const d = tfDiffs[path];
  const f = tfEntries.value.find((e) => e.path === path);
  if (!d) {
    return '还没算行差';
  }
  if (d.status === 'loading') {
    return '正在取上一版内容…';
  }
  if (d.status === 'na') {
    return d.note || '未逐行比较';
  }
  const base = f && f.created === false && typeof f.first.version === 'number' ? `对比第 ${f.first.version - 1} 版` : '本轮新建，按全文算';
  return `${base}：新增 ${d.diff?.added ?? 0} 行，删除 ${d.diff?.removed ?? 0} 行`;
}

/** 行差取数并发上限：一次展开几十个文件时不把浏览器连接和主线程打满 */
const TF_DIFF_CONCURRENCY = 3;
let tfDiffActive = 0;
const tfDiffQueue: Array<() => void> = [];
function tfQueueDiff(task: () => Promise<void>): void {
  const start = () => {
    tfDiffActive++;
    void task().finally(() => {
      tfDiffActive--;
      const next = tfDiffQueue.shift();
      if (next) {
        next();
      }
    });
  };
  if (tfDiffActive < TF_DIFF_CONCURRENCY) {
    start();
  } else {
    tfDiffQueue.push(start);
  }
}

/** 取一个文件的上一版与当前版算行差；失败 / 太大 / 版本未知都给「—」和一句原因，不编数字 */
async function loadTurnFileDiff(entry: TurnFileEntry, key: string): Promise<void> {
  const seq = (tfSeq.get(entry.path) ?? 0) + 1;
  tfSeq.set(entry.path, seq);
  const stillMine = () => tfAlive && tfSeq.get(entry.path) === seq && tfKeys[entry.path] === key;

  if (isDocPath(entry.path)) {
    tfDiffs[entry.path] = { status: 'na', note: '文档不逐行比，点开可以看内容和历史版本' };
    return;
  }
  if (entry.created === null) {
    tfDiffs[entry.path] = { status: 'na', note: '工具结果没有版本号，算不出行差' };
    return;
  }
  // 本轮新建：没有上一版，增行就是全文行数（工具返回的总行数，不截断）
  if (entry.created === true && typeof entry.last.lines === 'number') {
    if (entry.last.lines > DIFF_MAX_LINES) {
      tfDiffs[entry.path] = { status: 'na', note: '大文件（超过 3000 行），未逐行比' };
      return;
    }
    tfDiffs[entry.path] = { status: 'ok', diff: { added: entry.last.lines, removed: 0, capped: false } };
    return;
  }
  if (!props.threadId) {
    tfDiffs[entry.path] = { status: 'na', note: '没有会话号，取不到上一版' };
    return;
  }

  tfDiffs[entry.path] = { status: 'loading' };
  try {
    if (entry.created === true) {
      const current = await getWorkspaceFileContent(props.threadId, entry.path, entry.last.version ?? null);
      if (!stillMine()) {
        return;
      }
      if (current?.truncated) {
        tfDiffs[entry.path] = { status: 'na', note: '文件较大，只取到前一段，未逐行比' };
        return;
      }
      if ((current?.lines ?? 0) > DIFF_MAX_LINES) {
        tfDiffs[entry.path] = { status: 'na', note: '大文件（超过 3000 行），未逐行比' };
        return;
      }
      tfDiffs[entry.path] = toDiffView(lineDiff('', current?.content ?? ''));
      return;
    }
    const baseVersion = (entry.first.version as number) - 1;
    if (baseVersion < 1) {
      tfDiffs[entry.path] = { status: 'na', note: '版本号异常，算不出上一版' };
      return;
    }
    const [previous, current] = await Promise.all([
      getWorkspaceFileContent(props.threadId, entry.path, baseVersion),
      getWorkspaceFileContent(props.threadId, entry.path, entry.last.version ?? null)
    ]);
    if (!stillMine()) {
      return;
    }
    if (previous?.truncated || current?.truncated) {
      tfDiffs[entry.path] = { status: 'na', note: '文件较大，只取到前一段，未逐行比' };
      return;
    }
    if ((previous?.lines ?? 0) > DIFF_MAX_LINES || (current?.lines ?? 0) > DIFF_MAX_LINES) {
      tfDiffs[entry.path] = { status: 'na', note: '大文件（超过 3000 行），未逐行比' };
      return;
    }
    tfDiffs[entry.path] = toDiffView(lineDiff(previous?.content ?? '', current?.content ?? ''));
  } catch {
    if (stillMine()) {
      tfDiffs[entry.path] = { status: 'na', note: '取不到上一版（可能已被清理），未逐行比' };
    }
  }
}

/** 步骤变化 / 展开时补取：每个版本指纹只取一次；展开后不再受自动取数上限约束 */
function ensureTurnFileDiffs(): void {
  const autoLoad = tfSeenLive || props.autoLoadDiffs !== false;
  tfEntries.value.forEach((entry, index) => {
    if (!tfOpen.value && (!autoLoad || index >= TF_AUTO_DIFF_MAX)) {
      if (autoLoad && !tfDiffs[entry.path]) {
        tfDiffs[entry.path] = { status: 'na', note: '文件较多：展开后再按需取数' };
      }
      return;
    }
    const key = tfVersionKey(entry);
    if (tfKeys[entry.path] === key) {
      return;
    }
    // 回滚后又写了一次同一文件：旧「已回滚」标不再代表当前状态
    if (tfKeys[entry.path] && tfKeys[entry.path] !== key) {
      tfRolledBack.delete(entry.path);
    }
    tfKeys[entry.path] = key;
    tfDiffs[entry.path] = { status: 'loading' };
    tfQueueDiff(() => {
      if (tfKeys[entry.path] !== key) {
        return Promise.resolve();
      }
      return loadTurnFileDiff(entry, key);
    });
  });
}

watch(
  () => [turnFileInfo.value, tfOpen.value] as const,
  () => ensureTurnFileDiffs(),
  { immediate: true }
);

function openTurnFile(path: string): void {
  previewSessionFile(props.threadId, path, undefined, fpHosted());
}

/** Q1（三张板并行 ★ 案 1）：回合卡片「审查」直达 → 右栏审查页签（openReview 由 FilePanel 提供，契约 §1.1）。
 *  直接按 FilePanelApi 类型调用：接口改名时编译期就报错，不留「按钮点了没反应」的静默失效 */
function openReviewPanel(): void {
  filePanel.openReview();
}

/** 被整理过的原路径 → 原因（已改名为…/已移动到…/已删除（回收站），无法回滚）；文件整理操作写进 filePanel.state */
function rollbackBlockedPaths(): Record<string, string> {
  return filePanel.state.blockedPaths ?? {};
}

/** Q4（三张板并行 ★ 案 1 / 契约 §1.6）：点「回滚本轮改过的 N 个文件」先做只读预检，
 *  只调 listWorkspaceFileVersions，不调 restoreWorkspaceFile；结果丢给预检弹窗分组展示。 */
async function rollbackTurnFiles(): Promise<void> {
  const threadId = props.threadId;
  if (tfRollbackBusy.value || !tfTerminal.value || props.threadBusy || !threadId) {
    return;
  }
  if (!tfRollbackTargets.value.length) {
    return;
  }
  const seq = ++tfPrecheckSeq;
  tfRollbackBusy.value = true;
  tfPrecheckLoading.value = true;
  tfPrecheckResult.value = null;
  tfPrecheckOpen.value = true;
  try {
    const blocked = rollbackBlockedPaths();
    const entries = tfEntries.value.filter((f) => !tfRolledBack.has(f.path));
    const versionsByPath: Record<string, Array<{ version: number }> | null> = {};
    for (const f of entries) {
      if (!rollbackPrecheckNeedsVersions(f, blocked)) {
        continue;
      }
      try {
        versionsByPath[f.path] = await listWorkspaceFileVersions(threadId, f.path);
      } catch {
        versionsByPath[f.path] = null;
      }
      if (!tfAlive || seq !== tfPrecheckSeq || props.threadId !== threadId) {
        return;
      }
    }
    if (!tfAlive || seq !== tfPrecheckSeq || props.threadId !== threadId) {
      return;
    }
    tfPrecheckResult.value = buildRollbackPrecheck({ entries, versionsByPath, blockedPaths: blocked });
  } catch {
    if (tfAlive && seq === tfPrecheckSeq) {
      const entries = tfEntries.value.filter((f) => !tfRolledBack.has(f.path));
      tfPrecheckResult.value = buildRollbackPrecheck({ entries, versionsByPath: {}, blockedPaths: rollbackBlockedPaths() });
    }
  } finally {
    if (seq === tfPrecheckSeq) {
      tfPrecheckLoading.value = false;
      tfRollbackBusy.value = false;
    }
  }
}

/** 弹窗取消 / 关闭 / Esc：不发任何写请求，明示整批取消 */
function onRollbackDialogCancel(): void {
  tfPrecheckSeq++;
  tfPrecheckOpen.value = false;
  tfPrecheckLoading.value = false;
  tfPrecheckResult.value = null;
  tfRollbackBusy.value = false;
  ElMessage.info('已整批取消，未写入任何文件');
}

/** 预检弹窗点确认（只在全安全时可点）：只对安全组逐文件 restore，expectedVersion=f.last.version */
async function confirmRollbackFiles(): Promise<void> {
  const threadId = props.threadId;
  const result = tfPrecheckResult.value;
  if (tfRollbackBusy.value || !tfTerminal.value || props.threadBusy || !threadId) {
    return;
  }
  if (!result || !result.canConfirm) {
    return;
  }
  tfPrecheckOpen.value = false;
  tfRollbackBusy.value = true;
  const okPaths: string[] = [];
  const badDetails: string[] = [];
  try {
    for (const item of result.safe) {
      if (item.baseVersion === null || item.lastVersion === null) {
        badDetails.push(`${item.path}（版本信息不完整）`);
        continue;
      }
      try {
        await restoreWorkspaceFile(threadId, item.path, item.baseVersion, item.lastVersion);
        okPaths.push(item.path);
        tfRolledBack.add(item.path);
        // 回滚前可能还有一次行差请求在飞：作废它，别让旧结果把「已回滚 +0 −0」盖回去
        tfSeq.set(item.path, (tfSeq.get(item.path) ?? 0) + 1);
        tfDiffs[item.path] = {
          ...(tfDiffs[item.path] ?? { status: 'na' }),
          status: 'ok',
          diff: { added: 0, removed: 0, capped: false }
        };
      } catch (e) {
        // 后端 400 的原话在 response.data.msg（axios 的 message 只有「Request failed with status code 400」）
        const err = e as { message?: string; response?: { data?: { msg?: string } } } | null;
        const reason = err?.response?.data?.msg || err?.message || '';
        badDetails.push(`${item.path}（${reason && reason.length <= 80 ? reason : '恢复请求失败'}）`);
      }
    }
    if (filePanel.state.threadId === threadId) {
      await Promise.all(okPaths.map((p) => filePanel.onFileUndone(p)));
    }
  } finally {
    tfRollbackBusy.value = false;
  }
  if (okPaths.length) {
    ElMessage.success(`已回滚 ${okPaths.length} 个文件`);
  }
  if (badDetails.length) {
    ElMessage.error(`有 ${badDetails.length} 个文件没回滚：${badDetails.join('、')}。可以到右栏历史版本里确认后再恢复`);
  }
}

/** Q11-3 FileRef：正文里的 data-file-ref → 只保留本会话清单里真实存在的（最多 10 张）；
 *  清单没加载出来时不画卡（宁缺毋滥），正文链接保持中性，不冒充死链 */
const fileRefPaths = computed<string[]>(() => {
  const html = props.turn.answerHtml || '';
  const out: string[] = [];
  const re = /data-file-ref="([^"]{1,240})"/g;
  let m: RegExpExecArray | null;
  while ((m = re.exec(html)) && out.length < 10) {
    if (!out.includes(m[1])) {
      out.push(m[1]);
    }
  }
  return out;
});
function findWorkspaceFile(path: string): WorkspaceFileVo | undefined {
  const norm = path.replace(/^\.?\//, '');
  return filePanel.state.files.find((f) => f.path === norm || f.path === path);
}
const fileRefCards = computed<WorkspaceFileVo[]>(() =>
  fileRefPaths.value
    .map((p) => findWorkspaceFile(p))
    .filter((f): f is WorkspaceFileVo => !!f)
    .slice(0, 10)
);
function openFileRef(path: string): void {
  const f = findWorkspaceFile(path);
  if (!f) {
    pushToast('文件清单里没有这个文件，可能已被删除或改名', 'info');
    return;
  }
  previewSessionFile(props.threadId, f.path, undefined, fpHosted());
}
/** 正文链接可用态：清单已加载且命中→可点；清单已加载但没命中→灰掉（不冒充能打开） */
function syncFileRefs(): void {
  const root = rootEl.value;
  if (!root) {
    return;
  }
  const loaded = filePanel.state.listLoaded;
  root.querySelectorAll<HTMLElement>('.bub .md .file-ref').forEach((a) => {
    const ok = !!findWorkspaceFile(a.dataset.fileRef || '');
    a.classList.toggle('is-ok', ok);
    a.classList.toggle('is-missing', !ok && loaded);
  });
}
// 文件清单可能比消息晚到（2026-12-11 审查 P2-5）：晚到后重跑一次同步，
// 否则预览卡都出来了，正文链接还停在「未标记」。
watch(() => filePanel.state.files, () => nextTick(syncFileRefs), { deep: true });
watch(() => filePanel.state.listLoaded, () => nextTick(syncFileRefs));

/** 文件类工具的参数里 content/old_text 可能是几百 KB——摘要/原文区只给路径，别把正文铺出来 */
function isFileWriteStep(step: AssistantStep): boolean {
  return isTurnFileWriteStep(step);
}

/** Q6-B：文件类步骤（读取/写入/编辑）在过程区用 ZCode 原版文件图标 + 文件名 + 行差 */
function filePathOfStep(step: AssistantStep): string {
  return stepFilePath(step);
}
function leafName(path: string): string {
  return fileLeafName(path);
}
function editArgsDiff(step: AssistantStep): { added: number; removed: number } | null {
  if (step.name !== 'edit_file') {
    return null;
  }
  try {
    const a = JSON.parse(step.argsText || '{}') as { old_text?: unknown; new_text?: unknown };
    if (typeof a.old_text === 'string' && typeof a.new_text === 'string') {
      const dd = lineDiff(a.old_text, a.new_text);
      if (dd.added !== null && dd.removed !== null) {
        return { added: dd.added, removed: dd.removed };
      }
    }
  } catch {
    /* 入参不是 JSON：不猜 */
  }
  return null;
}
function fileRowDiff(step: AssistantStep): { added: number; removed: number } | null {
  // Q6-1 运行中的 edit_file：版本接口还没出数（这一步没完成），按入参 old_text/new_text 先算当前这一步的行差——
  // 最下面那行「修改 zh-CN.ts +12 −3」要有数；不能用同一文件上一版（已完成步骤）的旧行差顶替
  if (step.name === 'edit_file' && step.status === 'run') {
    const running = editArgsDiff(step);
    if (running) {
      return running;
    }
  }
  const p = stepFilePath(step);
  const d = p ? tfDiffs[p] : undefined;
  if (d?.status === 'ok' && d.diff) {
    return d.diff;
  }
  return editArgsDiff(step);
}
function fmtTurnTime(ms: number): string {
  // Q9-19：按自然日分档（今天 HH:mm / 昨天 HH:mm / M月D日 HH:mm / YYYY年M月D日 HH:mm）
  return formatTurnTime(ms);
}
/** 悬停来源 → 反过来高亮正文里所有同号 [n]（v-html 里的节点只能直接操作类名；多段正文都在 root 内） */
watch(hotRef, (n) => {
  const root = rootEl.value;
  if (!root) {
    return;
  }
  root.querySelectorAll('.bub .refn.hot').forEach((el) => el.classList.remove('hot'));
  if (n) {
    root.querySelectorAll(`.bub .refn[data-ref="${n}"]`).forEach((el) => el.classList.add('hot'));
  }
});
/** 点来源：有网页就开网页（受控外链），否则把正文里第一个同号 [n] 滚到眼前闪一下 */
function onSrcClick(it: SrcItem) {
  if (it.url) {
    openCitation(it.url);
    return;
  }
  const el = rootEl.value?.querySelector(`.bub .refn[data-ref="${it.n}"]`) as HTMLElement | null;
  if (el) {
    el.scrollIntoView({ block: 'center', behavior: 'smooth' });
    el.classList.add('hot');
    setTimeout(() => el.classList.remove('hot'), 1600);
  }
}

/* ---- 业务批(1015) Q6：联网搜索来源卡（citations 由 useAssistant.onToolResult 从 web_search
 *      结果结构化提取；此处只管展示与受控跳转） ---- */
/** 业务反馈批1015c Q6：favicon 失败黑名单已上移 module 级 favHostDead（按 host 键，
 *  跨回合/跨会话共享——同一坏图标只探测一次，防翻多卡时烧满 IP 限流；m3 P1-3） */
const favBase = import.meta.env.VITE_APP_BASE_API as string;
const hostOf = (u: string): string => {
  try {
    return new URL(u).hostname;
  } catch {
    return '';
  }
};
function openCitation(url: string) {
  // 双保险：提取时已过白名单，点击前再核一次（防转手/篡改）
  if (!/^https?:\/\//i.test(url)) {
    pushToast('该链接不是网页地址，已拦截', 'err');
    return;
  }
  // 自查回修(m3 P1)：弹窗拦截器/未授权自打开时 window.open 返回 null——此前静默无反应，
  // 用户以为卡片坏了；此处如实提示放行方式
  const w = window.open(url, '_blank', 'noopener,noreferrer');
  if (!w) {
    pushToast('浏览器拦截了新标签页，请允许本站弹窗后重试', 'info');
  }
}
/** 业务反馈批1015c Q10(拍板A)：只显示后端侧车生成的贴题追问（≤3 条）；
 *  静态角色池已删——生成失败该区不渲染（宁缺毋滥，对齐行业做法） */
const followups = computed(() => props.turn.followups ?? []);

/* ---- 三批④（2026-11-01）+ 写文件总板 v1.2 Q7-1：自动执行完成卡撤回。自治模式（同 ElicitCard/AskUserCard
 *      卡内直接触后端的口径）：经 getAssistant 单例直达 store.revokeAutoDone（api 调用+
 *      条目移除+toast 都在 store 单点），不上浮事件到 MsgFlow/宿主——撤回只按账本行 id
 *      （全局唯一），不依赖 threadId。useUserStore 在点击时才取（组件测试不点撤回不触 pinia）。 ---- */
/** 卡上每一项 = 账本行 id + 怎么显示、能不能直接撤（autoDoneView：纯函数，单测在 autoDoneCard.test.ts；
 *  摘要去掉账本尾段、动词走 ACT 词典都在它里面） */
const autoDoneRows = computed(() => (props.turn.autoDone ?? []).map((a) => ({ id: a.id, ...autoDoneView(a, ACT) })));
const revokeBusyId = ref('');
function onRevokeAutoDone(id: string) {
  if (revokeBusyId.value) {
    return;
  }
  revokeBusyId.value = id;
  // 失败 toast 由 request 层弹后端人话（store 侧同口径），此处只复位按钮防连点
  getAssistant(useUserStore().userId)
    .revokeAutoDone(id)
    .finally(() => {
      revokeBusyId.value = '';
    });
}
/** 业务反馈批1015c Q5(拍板A)：分支保持可用，首次点击教学一次（会话级，同 thinkOpenByThread 模式）；
 *  用户曾因"看不懂"要求置灰——教学替代置灰，功能不藏 */
function onBranch() {
  if (props.threadId && !branchTaught.has(props.threadId)) {
    branchTaught.add(props.threadId);
    pushToast('分支 = 从这轮分叉开新会话；原会话保留，前文自动带上', 'info');
  }
  emit('branch', props.turn);
}

const statCls = computed(() => ({
  live: live.value,
  err: props.turn.phase === 'error' || emptyFail.value,
  // 橙色 wait 样式只在卡真正待确认时挂（k3 P2-1：run/done 后去橙）
  wait: props.turn.phase === 'waiting' && props.turn.hitl?.cardState === 'pending',
  stopped: props.turn.phase === 'stopped'
}));

/* ---- 批J-2 原型补件：失败计数 / 图标堆 / 思考流式摘要 ---- */
const failCount = computed(() => props.turn.steps.filter((s) => s.status === 'err').length);
const firstFailVerb = computed(() => props.turn.steps.find((s) => s.status === 'err')?.verb ?? '查询');
/** AU-35：挂起中断类错误——结构化 code 优先，框架英文文案兜底（同消息曾配不同 code，双保险） */
const isInterruptErr = computed(
  () =>
    !!props.turn.errorMsg &&
    (props.turn.errorCode === 'AGUI_INTERRUPT_CONTRACT_ERROR' || /unresolved interrupts|must (address|cover) all/i.test(props.turn.errorMsg))
);

/** 原型 ts-ics：acting 期堆叠去重工具图标（上限 3 防溢出；完成态由 v-if 摘除） */
const TOOL_ICON: Record<string, string> = {
  query_my_todos: 'clipboard',
  query_my_missions: 'clipboard',
  query_mission_detail: 'compass',
  query_submission_status: 'chart',
  query_deadline_alerts: 'alarm',
  query_unsubmitted: 'database',
  act_remind: 'megaphone'
};
const toolIcons = computed(() => {
  const names: string[] = [];
  for (const s of props.turn.steps) {
    if (names.length >= 3) {
      break;
    }
    const icn = TOOL_ICON[s.name] ?? 'wrench';
    if (!names.includes(icn)) {
      names.push(icn);
    }
  }
  return names;
});

/** 原型 tk-s（L523-528）已被 Q9 流式摘要小窗（tk-live 滚动窗）替代，删除 */

/** Q10 单步耗时：≥1s 显示一位小数（回放行 durMs=0 不显示） */
function stepDur(s: { durMs?: number }): string {
  const ms = s.durMs ?? 0;
  return ms >= 1000 ? (ms / 1000).toFixed(1) + 's' : '';
}

const statText = computed(() => {
  const t = props.turn;
  if (t.knowledgeStatus === 'BLOCKED') {
    return '已停止 · 知识库不可用';
  }
  if (awaitingAsk.value) {
    return '等你回答';
  }
  switch (t.phase) {
    case 'thinking':
    case 'acting':
    case 'writing':
      // Q1 甲（照 ZCode）：进行中只有一个词；在思考还是在调工具，由下面各行自己说
      return turnStateWord(t.phase);
    case 'waiting': {
      // 确认卡生命周期联动（k3 视觉复审 P2-1）：卡 run/done 后状态行不再挂「等你确认」
      const cs = t.hitl?.cardState;
      if (cs === 'run') return '🛡 正在执行确认的操作…';
      if (cs === 'done') return t.hitl?.cancelled ? '已取消（未执行）' : '已确认执行';
      return '🛡 ' + turnStateWord('waiting'); // 🛡 经 toast/文本通道按 EMO2IC→power 渲染（Q2=A 照搬原型）
    }
    case 'stopped':
      // 失败数已由 ts-f 独立 pill 展示，主词回一个词，不重复计数
      return turnStateWord('stopped');
    case 'error':
      // 2026-11-11：判因卡接管（拿到服务端码）的断流轮——主词同空回答口径
      if (quotaDaily.value) return '没等到回答 · 免费次数已用完';
      return emptyFail.value ? '没等到回答' : turnStateWord('error');
    default:
      // 业务批10 #2：空回答轮不再显示"已完成"——模型一个字都没吐，绿色完成态是误导
      if (emptyFail.value) {
        return quotaDaily.value ? '没等到回答 · 免费次数已用完' : '没等到回答';
      }
      // Q1 甲：有耗时才说「已工作 · N 秒」；太快的轮次照 ZCode 说「已处理」
      return (t.durMs || 0) >= 2100 ? turnStateWord('done') : '已处理';
  }
});

/** Q1 甲（照 ZCode）：计时 0.1 秒跳一次。心跳只挂在本回合自己身上（ZCode 也是独立小组件），
 *  不让整条消息流跟着 10Hz 重渲染；live 才起，终态即停。 */
const liveTick = ref(Date.now());
let liveTimer: ReturnType<typeof setInterval> | null = null;
function stopLiveTimer() {
  if (liveTimer) {
    clearInterval(liveTimer);
    liveTimer = null;
  }
}
watch(
  live,
  (v) => {
    stopLiveTimer();
    if (v) {
      liveTick.value = Date.now();
      liveTimer = setInterval(() => (liveTick.value = Date.now()), 100);
    }
  },
  { immediate: true }
);
onBeforeUnmount(stopLiveTimer);

const durText = computed(() => {
  const t = props.turn;
  if (awaitingAsk.value) {
    return '';
  }
  const ms = t.durMs > 0 ? t.durMs : live.value ? Math.max(0, liveTick.value - t.startedAt) : 0;
  if (!live.value && ms < 2100) {
    return ''; // 终态口径：≥2.1s 才显示；live 从 0.0 秒起跳
  }
  if (ms < 60_000) {
    return live.value ? `${(ms / 1000).toFixed(1)} 秒` : `${(ms / 1000).toFixed(0)} 秒`;
  }
  return `${Math.floor(ms / 60_000)} 分 ${Math.floor((ms % 60_000) / 1000)} 秒`;
});

/* ---- 过程行时间线（2026-12-20 拍板 Q1–Q7）：思考段/正文段/工具步按事件 seq 交错 ---- */
/** 兜底视图：live 无分段数据（旧内存态/回放）时用 thinkText 合成单段置顶=旧行为；
 *  done 且无内容的空段收行不留空壳（Q9 口径保留） */
const thinkSegsView = computed<ThinkSeg[]>(() => {
  const t = props.turn;
  if (t.thinkSegs.length) {
    return t.thinkSegs.filter((s) => s.text || !s.done);
  }
  return t.thinkText ? [{ id: 'legacy-think', text: t.thinkText, done: t.thinkDone, startedAt: 0, durMs: t.thinkDurMs, seq: -1 }] : [];
});

/** 统一时间线：正文段 / 思考段 / 待办 / 子智能体 / 合并组 / 单步行（纯函数 buildTimeline） */
const timeline = computed(() =>
  buildTimeline({
    textSegs: normalizeTextSegs({
      textSegs: props.turn.textSegs,
      bufText: props.turn.bufText,
      answerHtml: props.turn.answerHtml,
      streamDone: props.turn.streamDone
    }),
    thinkSegs: thinkSegsView.value,
    steps: props.turn.steps,
    subagentMode: props.subagentMode,
    isSpecial: isSpecialTrace
  })
);
function itemKey(it: ReturnType<typeof buildTimeline>[number]): string {
  switch (it.kind) {
    case 'text':
      return 'tx-' + it.seg.id;
    case 'think':
      return 'th-' + it.seg.id;
    case 'todo':
    case 'subagent':
    case 'single':
      return 'st-' + it.step.id;
    case 'group':
      return it.gid;
  }
}
/** Q9：过程区是否有真实内容——live 未完成也算（运行中要看进度），终态看时间线（含正文段）。
 *  多审 P2-6：整轮收起藏不了子智能体摘要，就不把它算作可折叠内容（否则状态条是无效按钮）。 */
const hasProcess = computed(
  () => live.value || timeline.value.some((it) => it.kind !== 'text' && it.kind !== 'subagent')
);

/** 首次调用（挂载即终态=历史回放）只自动展开，不滚动/闪烁（多审 P2-2） */
let autoOpenInitial = true;
/** Q5-1：终态含失败时自动展开失败组并停在首个失败步骤（每个组只强开一次，用户手动收起后不再强开） */
watch(
  [timeline, () => props.turn.phase, () => props.turn.steps.map((s) => s.status).join(',')],
  () => {
    nextTick(autoOpenFailures);
  },
  { immediate: true }
);

/** 组行/单步行辅助（文案与图标来自 turnTimeline 纯函数） */
function isStepRunning(s: AssistantStep): boolean {
  // 2026-12-21 多审 P1-1：只有直播相位才算「进行中」；停止/报错/等确认/历史回放里
  // status 仍是 run 的步骤不再转圈/扫光，改走中性当前步骤文案（不带「已」也不冒充完成）
  return live.value && s.status === 'run';
}
/** Q9-03 / Q9-15：停止 / 拒绝的步骤有独立状态词，不冒充运行中或完成 */
function isStoppedStep(s: AssistantStep): boolean {
  return s.status === 'stopped' || (props.turn.phase === 'stopped' && s.status === 'run');
}
function pausedStepWord(s: AssistantStep): string {
  if (s.status === 'denied') return '已拒绝';
  if (isStoppedStep(s)) return '已停止';
  if (props.turn.phase === 'waiting') return '等待中';
  return '';
}
/** Q9-20：组是否已关闭——整轮终态或后面已有更晚可见项（不再因为 live 就永远算进行中） */
const trailingItemKey = computed(() => {
  const list = timeline.value;
  const last = list[list.length - 1];
  return last ? itemKey(last) : '';
});
function isGroupClosed(it: { gid: string }): boolean {
  return isTerminal.value || it.gid !== trailingItemKey.value;
}
function groupStatsText(it: { steps: AssistantStep[]; gid: string }): string {
  const stats = buildTurnStats(it.steps);
  const running = !isGroupClosed(it) && it.steps.some((s) => s.status === 'run');
  const text = formatTurnStats(stats, { running });
  if (text) {
    // 全失败纯改文件组：失败写入不计入「修改 N 文件」，但失败数要保留（「已修改 0 文件，其中失败 2」）
    if (isPureFileGroup(it.steps) && stats.read === 0 && stats.exec === 0 && stats.edit === 0) {
      return `${running ? '修改' : '已修改'} 0 文件，其中失败 ${stats.fail}`;
    }
    return text;
  }
  // 多审 P2-3：全失败纯改文件组不退回「工具」（失败步不计数但仍是改文件语义）
  return isPureFileGroup(it.steps) && groupFailCount(it.steps) > 0 ? '已修改 0 文件' : '工具';
}
function groupRunningStep(it: { steps: AssistantStep[]; gid: string }): AssistantStep | undefined {
  if (isGroupClosed(it) || !live.value) return undefined;
  // Q9-20：并行调用时取最新一条运行中的步骤（倒序找），不是第一条
  return [...it.steps].reverse().find((s) => s.status === 'run');
}
function groupPausedStep(it: { steps: AssistantStep[]; gid: string }): AssistantStep | undefined {
  // Q9-03：终态/等待态的残留 run 步骤仍要显示中性状态 +「已停止 / 已拒绝 / 等待中」
  if (live.value) return undefined;
  return [...it.steps].reverse().find((s) => s.status === 'run');
}
function groupIconName(it: { steps: AssistantStep[] }): string {
  return groupIconKind(it.steps);
}
function fileChips(it: { steps: AssistantStep[] }): { shown: string[]; rest: number } {
  // Q3-1：手机档放不下 → 只留 1 个文件名，其余折成「+N」（电脑屏最多 3 个）
  return groupFilePaths(it.steps, isNarrow.value ? 1 : 3);
}
function runningStepText(s: AssistantStep): string {
  const verb = runningVerbOf(s);
  const target = stepTargetText(s);
  return target && target !== verb ? `${verb} ${target}` : verb;
}
function kidVerbText(s: AssistantStep): string {
  return kidVerbOf(s);
}
function kidIconName(s: AssistantStep): string {
  // 失败步一律圆叉（与单步行同口径；旧模板失败命令画 circle-x，不画终端图标）
  if (s.status === 'err') {
    return 'circle-x';
  }
  // Q9-03：已拒绝 / 已停止用中性状态图标，不冒充完成也不冒充失败
  if (s.status === 'denied') {
    return 'ban';
  }
  if (isStoppedStep(s)) {
    return 'square';
  }
  if (toolCategory(s.name) === 'exec') {
    return 'terminal';
  }
  if (s.name === 'web_search' || s.name === 'knowledge_search' || /^search_/.test(s.name)) {
    return 'search';
  }
  return 'wrench';
}
function singleIconName(s: AssistantStep): string {
  if (s.status === 'err') {
    return 'circle-x';
  }
  if (s.status === 'denied') {
    return 'ban';
  }
  if (isStoppedStep(s)) {
    return 'square';
  }
  const cat = toolCategory(s.name);
  if (cat === 'exec') {
    return 'terminal';
  }
  if (cat === 'read') {
    return 'search';
  }
  if (cat === 'write') {
    return 'pencil';
  }
  return 'wrench';
}
function canOpenStep(s: AssistantStep): boolean {
  // Q9-17：运行中也能点开看（参数/进度），不再要求终态
  return !!(s.resultFull || s.argsText) || s.status === 'run' || s.status === 'stopped' || s.status === 'denied';
}
function toggleStep(id: string) {
  const s = new Set(openSteps.value);
  if (s.has(id)) {
    s.delete(id);
  } else {
    s.add(id);
  }
  openSteps.value = s;
}
function onKidClick(s: AssistantStep) {
  if (canOpenStep(s)) {
    toggleStep(s.id);
  }
}
const isNarrow = ref(false);
function syncNarrow() {
  isNarrow.value =
    typeof window !== 'undefined' &&
    typeof window.matchMedia === 'function' &&
    window.matchMedia('(max-width: 430px)').matches;
}
function onChipClick(e: Event, path: string) {
  e.stopPropagation();
  if (isNarrow.value) {
    return;
  }
  openTurnFile(path);
}

/* 题6 甲（2026-11-06）：思考段不再编号——序号只表示「第几段」，对用户无信息量，
   三个参照仓（ZCode/cline/assistant-ui）也都不编号。多段就是多行，按时间顺序排。 */
function segLabel(seg: ThinkSeg): string {
  const t = props.turn;
  // Q9 停止灰态：思考中被中断（该段未置 done 而回合已停）→「思考中断」
  if (t.phase === 'stopped' && !seg.done) {
    return '思考中断';
  }
  if (seg.done) {
    // Q9（2026-12-15 拍板）：历史回放 durMs=0 没有真值，不再拿 startedAt/整轮耗时回填出假秒数；
    // 只有本段真有耗时才显示「思考 持续了 N 秒」，否则只写「思考」
    if (seg.durMs <= 0) {
      return '思考';
    }
    const sec = Math.max(1, Math.round(seg.durMs / 1000));
    return `思考 持续了 ${sec} 秒`;
  }
  return '正在思考…';
}

/** Q9 思考中断灰态（逐段判定：cut 类=去呼吸动画、灰字） */
function segCut(seg: ThinkSeg): boolean {
  return props.turn.phase === 'stopped' && !seg.done;
}

/** 状态面板跳步骤（dcs-expand-steps）：整轮展开并打开所有行（无整轮折叠/中段折叠） */
function expandAllSteps() {
  folded.value = false;
  const s = new Map(rowOpen.value);
  for (const it of timeline.value) {
    if (it.kind === 'group') {
      s.set(it.gid, true);
    } else if (it.kind === 'single' || it.kind === 'todo') {
      s.set(it.step.id, true);
    }
  }
  rowOpen.value = s;
  notifyLayoutChange();
}

/** D-07：失败 exec 的 JSON 结果解析成人话（优先 stderr，其次 stdout / 错误信息，再退出码）；原始 JSON 留在「查看调用详情」 */
function execErrText(step: AssistantStep): string {
  const raw = (step.resultFull || step.brief || '').trim();
  if (!raw) {
    return '';
  }
  const out = execOutputOf(raw);
  let stderr = '';
  let stdout = '';
  let errMsg = '';
  try {
    const o = JSON.parse(raw) as Record<string, unknown>;
    if (o && typeof o === 'object' && !Array.isArray(o)) {
      stderr = typeof o.stderr === 'string' ? o.stderr.trim() : '';
      stdout = typeof o.stdout === 'string' ? o.stdout.trim() : '';
      errMsg =
        (typeof o.error === 'string' ? o.error.trim() : '') || (typeof o.message === 'string' ? o.message.trim() : '');
    }
  } catch {
    // 纯文本输出
  }
  const text = stderr || stdout || errMsg || (out.noOutput ? '' : out.text);
  if (text) {
    return out.exitCode !== null ? `${text}（退出码 ${out.exitCode}）` : text;
  }
  if (out.exitCode !== null) {
    return `退出码 ${out.exitCode}`;
  }
  return '';
}
/** 失败原因（Q10：虚线下划线 + 原因，不静默变完成）：优先工具返回里的 message，再退回原文 */
function stepErrReason(step: AssistantStep): string {
  if (step.name === 'ask_user') {
    return askFailReason(step) || '执行失败';
  }
  if (step.name === 'knowledge_search') {
    // 外接知识库：只显示固定人话提示，不把外库报错 / 连接地址铺给用户
    const k = parseKnowledgeSearchResult(step.resultFull || '', step.name);
    return k?.status === 'BLOCKED' ? KNOWLEDGE_BLOCKED_TEXT : KNOWLEDGE_UNAVAILABLE_TEXT;
  }
  if (isExecStep(step)) {
    const t = execErrText(step);
    if (t) {
      return t;
    }
  }
  const parsed = parseToolJson(step.resultFull || '') as (Record<string, unknown> & { message?: unknown }) | null;
  const msg = parsed && typeof parsed.message === 'string' ? parsed.message : '';
  const raw = msg || (step.brief || step.resultFull || '').replace(/\s+/g, ' ').trim();
  // Q9-02：完整错误不截 300 字（列表里的短原因另由 shortErrReason 负责省略）
  return raw || '执行失败（没有返回错误详情）';
}
function shortErrReason(step: AssistantStep): string {
  const s = stepErrReason(step).replace(/^错误[:：]\s*/, '');
  return s.length > 46 ? s.slice(0, 46) + '…' : s;
}
/** 三段式详情：参数段（Q9-02 全部参数都展示；写文件正文改走行内 diff，不再把 content 换成「N 字」占位） */
function toolParams(step: AssistantStep) {
  return argPairs(step.argsText);
}
/** 失败行的错误正文：ask_user 有专门的人话口径，其它工具完整展示（Q9-02 不截 300 字） */
function toolErrorText(step: AssistantStep): string {
  if (step.name === 'ask_user') {
    return askFailReason(step);
  }
  if (step.name === 'knowledge_search') {
    return stepErrReason(step);
  }
  if (isExecStep(step)) {
    return execErrText(step) || '这一步没有返回错误详情';
  }
  const raw = (step.resultFull || step.brief || '').replace(/\s+/g, ' ').trim();
  return raw || '这一步没有返回错误详情';
}
/** 结果段全文（Q9-02）：完整返回不截断；知识库只给固定摘要不暴露库 id / 地址 */
function toolResultFull(step: AssistantStep): string {
  if (step.name === 'knowledge_search') {
    return knowledgeStepSummary(step.resultFull || '', step.name);
  }
  return step.resultFull || step.brief || '';
}
/** 是否有可展示的结果（失败走错误区；运行中/拒绝/停止走各自占位） */
function hasResult(step: AssistantStep): boolean {
  return step.status !== 'err' && !!(step.resultFull || step.brief);
}
function isExecStep(step: AssistantStep): boolean {
  return toolCategory(step.name) === 'exec';
}
function execOutput(step: AssistantStep) {
  return execOutputOf(step.resultFull || step.brief || '');
}
/** Q9-06：编辑 / 写入行内 diff——按步骤 id 缓存，模板里多次读不重复算 */
const inlineDiffMap = computed(() => {
  const m = new Map<string, InlineDiff>();
  for (const s of props.turn.steps) {
    if (s.name !== 'edit_file' && s.name !== 'write_file') continue;
    const d = buildInlineDiff(s);
    if (d) {
      m.set(s.id, d);
    }
  }
  return m;
});
function inlineDiffOf(step: AssistantStep): InlineDiff | null {
  return inlineDiffMap.value.get(step.id) ?? null;
}
/** Q9-02：展开明细「复制结果 / 复制输出 / 复制错误」共用 */
function copyResult(step: AssistantStep): void {
  const text = step.status === 'err' ? toolErrorText(step) : toolResultFull(step);
  if (!text) {
    pushToast('这一步没有可复制的输出', 'info');
    return;
  }
  writeClipboard(text).then(
    () => pushToast('已复制', 'ok'),
    () => pushToast('复制失败，请手动选择内容复制', 'err')
  );
}
/** 原始 JSON：参数与结果拼在一起，收进第二层折叠 */
function toolRaw(step: AssistantStep): string {
  const parts: string[] = [];
  if (step.argsText) {
    // 写文件的参数里带着整份正文——原始 JSON 只留开头，别把 10 MB 塞进 <pre>
    const args = isFileWriteStep(step) && step.argsText.length > 2000
      ? step.argsText.slice(0, 2000) + '\n…（参数过长，已省略）'
      : step.argsText;
    parts.push('参数：\n' + args);
  }
  if (step.resultFull) {
    parts.push('结果：\n' + step.resultFull);
  }
  return parts.join('\n\n');
}

/** rows 型工具判定（来源区升级为 DataCard 数据原件；解析失败回退文本摘要）。
 *  「问数据」批：analytics 三个带 rows 的工具同样升卡（DataCard 的 TOOL_CARDS
 *  已配列定义与 sourceNote 脚注；总览/留存/路径无 rows 仍走文本摘要，设计如此） */
const ROWS_TOOLS = new Set([
  'query_my_todos',
  'query_my_missions',
  'query_mission_detail',
  'query_submission_status',
  'query_deadline_alerts',
  'query_unsubmitted',
  'query_unsubmitted_by_dept',
  'analytics_trend',
  'analytics_funnel',
  'analytics_custom'
]);
function isRowsStep(s: { name: string; resultFull: string }): boolean {
  if (!ROWS_TOOLS.has(s.name) || !s.resultFull) {
    return false;
  }
  const j = parseToolJson(s.resultFull);
  return Array.isArray(j?.rows);
}

/** 复制整条回答（原型 msgCopy：取纯文本；bufText=完整明文累积）。
 *  业务批(1015) Q5：图标静变 1.2s 太含蓄（用户实锤"点了没反应"）——补「已复制」toast；
 *  剪贴板 API 不可用/写入失败时如实报失败，不再假装复制成功 */
function onCopy() {
  // Q9-10：只复制这轮回答；空回答/纯工具轮没有正文时不拿用户问题冒充回答
  const text = (props.turn.bufText || '').trim() ? props.turn.bufText : '';
  if (!text) {
    pushToast('这轮还没有可复制的回答', 'info');
    return;
  }
  if (navigator.clipboard?.writeText) {
    navigator.clipboard
      .writeText(text)
      .then(() => {
        copied.value = true;
        setTimeout(() => (copied.value = false), 1200);
        pushToast('已复制', 'ok');
      })
      .catch(() => pushToast('复制失败，请手动选择内容复制', 'err'));
  } else {
    pushToast('当前环境不支持一键复制，请手动选择内容复制', 'info');
  }
}

/** 五需求批 R4b / Q7-A 一键汇报：回答原文（bufText 直播/回放两形态都全量）交后端渲染 poi 流下载。
 *  业务批(1015) Q5：弹层改 el-popover（teleport+自动翻转），外点/Esc 由 EP 自管——
 *  原手写 onRepDocDown/onRepEsc 整组下线（teleport 后弹层不在 .rep-host 内，旧外点
 *  判定会把"点菜单项"误判为外点先关层，mousedown 先于 click 导致导出永远不触发） */
const repOpen = ref(false);
const repBusy = ref(false);
async function exportReport(format: 'docx' | 'xlsx') {
  if (!props.turn.bufText) {
    pushToast('该回合还没有可导出的回答', 'info');
    return;
  }
  repBusy.value = true;
  try {
    const blob = (await exportAssistantReport({
      format,
      question: props.turn.question,
      content: props.turn.bufText
    })) as unknown as Blob;
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    // 六审回修（k3 P2）：toISOString 是 UTC——东八区 0~8 点下载文件名日期是昨天，改取本地日
    const d = new Date();
    const localDate = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
    a.download = `AI助手汇报_${localDate}.${format}`;
    a.click();
    URL.revokeObjectURL(url);
    pushToast(format === 'docx' ? 'Word 汇报已生成，开始下载' : 'Excel 明细已生成，开始下载', 'ok');
    repOpen.value = false;
  } catch {
    // 失败提示由 request.ts 统一弹（blob 分支解析业务 msg），此处再 toast 会双弹（六审回修 k3 P2）
  } finally {
    repBusy.value = false;
  }
}

/** 👍/👎 落库（assistant_feedback；👎带问卷 reason+补充）
 *  Q9-09：同向再点撤销（清本地记录）；异向切换先乐观高亮，提交失败回滚并提示 */
async function onVote(rating: 'UP' | 'DOWN') {
  if (voteBusy.value) return;
  const next = toggleVote(voted.value, rating);
  const prev = voted.value;
  if (next === '') {
    // 同向再点 = 撤销本地评价
    voted.value = '';
    writeVote(voteStore(), voteKey.value, '');
    fbOpen.value = false;
    pushToast('已取消你的评价', 'info');
    return;
  }
  const note = rating === 'DOWN' ? [fbReason.value, fbNote.value.trim()].filter(Boolean).join('：') : undefined;
  voted.value = rating;
  fbOpen.value = false;
  voteBusy.value = true;
  // messageId 契约：后端只收真实消息表 Long id（turn.id 是前端回合号会被 400「消息 ID 不合法」）；
  // 惰性两跳解析 threadId→会话→最后一条 assistant 消息；解析不到降级整会话评价（后端允许空）
  const mid = await resolveMessageId();
  submitFeedback({ messageId: mid, rating, note }).then(
    () => {
      voteBusy.value = false;
      writeVote(voteStore(), voteKey.value, rating);
      pushToast(rating === 'UP' ? '已记录你的反馈' : '已收到，我们会改进', 'ok');
    },
    () => {
      voteBusy.value = false;
      // 提交失败：高亮回滚到先前状态（不留假选中）
      voted.value = prev;
      writeVote(voteStore(), voteKey.value, prev);
      pushToast('反馈提交失败，稍后再试', 'err');
    }
  );
}

/** Q9-09：点踩——已踩再点=撤销；否则打开原因问卷（选完提交才落库） */
function onDownClick() {
  if (voted.value === 'DOWN') {
    void onVote('DOWN');
    return;
  }
  fbOpen.value = !fbOpen.value;
}

/** AU-56(1008 拍板B)：反馈按「回合序号配对走位」精确归属——消息列表 user→assistant
 *  交替配对与 rebuildFromHistory 同款（中断留下的"无回答回合"不位移后续归属）；
 *  对不上（超 100 条 clamp 窗口/回合尚无消息）→ null 降级整会话评价（后端允许空 messageId） */
async function resolveMessageId(): Promise<number | string | null> {
  const tid = props.threadId;
  if (!tid) {
    return null;
  }
  try {
    // AU-19 关联缓解：反馈归属按 threadId 找会话行——50 条上限外的旧会话找不到行=反馈丢失，
    // 放宽到后端 clamp 上限 100
    const convs = (await listConversations({ pageNum: 1, pageSize: 100 })) as unknown as {
      rows?: Array<{ id: number | string; threadId: string }>;
    };
    const conv = (convs?.rows ?? []).find((c) => c.threadId === tid);
    if (!conv) {
      return null;
    }
    const msgs = (await listMessages(conv.id, { limit: 100 })) as unknown as {
      data?: Array<{ id: number | string; role: string }>;
    };
    const list = msgs?.data ?? [];
    if (props.turnIndex == null) {
      // 宿主未传序号（非 MsgFlow 挂载）：维持旧口径=最后一条 assistant 消息
      const last = [...list].reverse().find((m) => m.role === 'assistant');
      return last?.id ?? null;
    }
    let ti = -1;
    for (const m of list) {
      if (m.role === 'user') {
        ti++;
      } else if (m.role === 'assistant' && ti === props.turnIndex) {
        return m.id;
      }
    }
    return null;
  } catch {
    return null;
  }
}

/** ⭐ 收藏问答句进「我的常用」（上限 6，favBar 展示前 4） */
function onFav() {
  const q = props.turn.question;
  if (has(q)) {
    remove(q);
    pushToast('已从「我的常用」移除', 'ok');
  } else if (add(q)) {
    pushToast('已加入「我的常用」：' + q.slice(0, 14), 'ok');
  } else {
    pushToast('「我的常用」已满（6 条），先移除一条再收藏', 'err');
  }
}

/** md 区点击/回车委托（v-html，元素不进虚拟树）：
 *  ①站内直达链 a[data-dcs-link]/任务卡按钮 → 上浮宿主 mdnav（批3回修 P1-2：抽屉态收抽屉再跳，白名单在 md.ts 侧把关）；
 *  ②代码卡/表格「复制」→ 剪贴板（表格转 TSV，Q7-2；table 优先于 code——.tbl 单元格里的行内代码不算复制目标，回修 P1-1） */
function tableToTsv(table: Element): string {
  return [...table.querySelectorAll('tr')]
    .map((tr) => [...tr.children].map((td) => (td.textContent ?? '').replace(/[\t\n]+/g, ' ').trim()).join('\t'))
    .join('\n');
}
/** Q11-3 CSV：按 RFC4180 给逗号/引号/换行加引号；带 BOM 让 Excel 认中文 */
function tableToCsv(table: Element): string {
  const cell = (td: Element) => {
    let v = (td.textContent ?? '').trim();
    // 2026-12-11 审查 P2-4：单元格可能回显用户输入/模型输出，以 = + @ 或制表符开头会被 Excel
    // 当公式执行；负数不算（-5 这种纯数字放行）。前缀一个单引号，Excel 按文本处理。
    if (/^[=+@\t\r]/.test(v) || (/^-/.test(v) && !/^-?\d+(?:\.\d+)?$/.test(v))) {
      v = `'${v}`;
    }
    return /[",\n]/.test(v) ? `"${v.replace(/"/g, '""')}"` : v;
  };
  return [...table.querySelectorAll('tr')].map((tr) => [...tr.children].map(cell).join(',')).join('\r\n');
}
function downloadTableCsv(table: Element): void {
  const d = new Date();
  const stamp = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
  const blob = new Blob(['\ufeff' + tableToCsv(table)], { type: 'text/csv;charset=utf-8' });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = `表格_${stamp}.csv`;
  a.click();
  URL.revokeObjectURL(url);
  pushToast('CSV 已开始下载', 'ok');
}
/** Q11-3 放大：只读整表预览，不复制 DOM 事件（Teleport 到 body，Esc / 遮罩关闭） */
const zoomHtml = ref('');
function openTableZoom(table: Element): void {
  zoomHtml.value = (table as HTMLElement).outerHTML;
  document.body.style.overflow = 'hidden';
  nextTick(() => (document.querySelector('.tbl-zoom-mask') as HTMLElement | null)?.focus());
}
function closeZoom(): void {
  zoomHtml.value = '';
  document.body.style.overflow = '';
}
function onZoomKey(e: KeyboardEvent): void {
  if (e.key === 'Escape') {
    closeZoom();
  }
}
watch(zoomHtml, (v) => {
  document.removeEventListener('keydown', onZoomKey);
  if (v) {
    document.addEventListener('keydown', onZoomKey);
  }
});
/** 剪贴板兜底（回修 P1-3）：http 局域网下 navigator.clipboard 不存在——退化 execCommand
 *  textarea 方案（同 src/directive/common/copyText.ts 口径）；失败 reject 交调用方提示 */
function writeClipboard(text: string): Promise<void> {
  if (navigator.clipboard?.writeText) {
    return navigator.clipboard.writeText(text);
  }
  return new Promise((resolve, reject) => {
    const ta = document.createElement('textarea');
    ta.value = text;
    ta.style.cssText = 'position:fixed;left:-9999px;top:0';
    document.body.appendChild(ta);
    ta.select();
    try {
      if (document.execCommand('copy')) {
        resolve();
      } else {
        reject(new Error('execCommand copy failed'));
      }
    } finally {
      ta.remove();
    }
  });
}
function onMdClick(e: MouseEvent | KeyboardEvent) {
  // Q6 丙：正文里的 [n] → 展开来源区并高亮对应那条（来源→正文的反向路径见 onSrcClick）
  const ref = (e.target as HTMLElement).closest('.refn');
  if (ref) {
    e.preventDefault();
    const n = Number(ref.getAttribute('data-ref') || 0);
    if (n > 0) {
      srcOpen.value = true;
      hotRef.value = n;
      nextTick(() => {
        const row = rootEl.value?.querySelector(`.src-row[data-ref="${n}"], .ks-card[data-ref="${n}"]`) as HTMLElement | null;
        row?.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
      });
      setTimeout(() => (hotRef.value = 0), 2000);
    }
    return;
  }
  const link = (e.target as HTMLElement).closest('[data-dcs-link]');
  if (link) {
    e.preventDefault();
    const url = link.getAttribute('data-dcs-link');
    if (url) {
      emit('mdnav', url);
    }
    return;
  }
  // Q11-3 FileRef：正文文件链接 → 本会话文件清单命中才打开预览；没命中给人话，不当死链硬跳
  const fref = (e.target as HTMLElement).closest('[data-file-ref]');
  if (fref) {
    e.preventDefault();
    openFileRef(fref.getAttribute('data-file-ref') || '');
    return;
  }
  // Q11-3 表格三件套：复制 Markdown / 下载 CSV / 放大
  const tblAct = (e.target as HTMLElement).closest('.tbl-act');
  if (tblAct) {
    const host = tblAct.closest('.tbl');
    const table = host?.querySelector('table');
    if (!host || !table) {
      return;
    }
    const act = tblAct.getAttribute('data-act');
    if (act === 'zoom') {
      openTableZoom(table);
      return;
    }
    if (act === 'csv') {
      downloadTableCsv(table);
      return;
    }
    let md = '';
    try {
      md = decodeURIComponent(host.getAttribute('data-md') || '');
    } catch {
      md = '';
    }
    copyAndFlash(tblAct, md || tableToTsv(table), '复制 Markdown');
    return;
  }
  const btn = (e.target as HTMLElement).closest('.cc-copy');
  if (!btn) {
    return;
  }
  const host = btn.closest('.cc');
  const code = host?.querySelector('code');
  copyAndFlash(btn, code?.textContent ?? '', '复制');
}
/** 复制 + 按钮原地回显（表格按钮文案较长，必须还原原标签，不能统一写回「复制」） */
function copyAndFlash(btn: Element, text: string, label: string): void {
  writeClipboard(text)
    .then(() => {
      btn.textContent = '已复制';
      setTimeout(() => (btn.textContent = label), 1200);
    })
    .catch(() => pushToast('复制失败，请手动选择内容复制', 'err'));
}
</script>

<style lang="scss" scoped>
html[data-palette='zcode'] .dcs-turn {
  --turn-warn-border: color-mix(in srgb, var(--color-warning) 35%, transparent);
}
.dcs-turn {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin-top: 8px;

  /* HITL 流内回执行——待确认只留一行指路（真卡在输入框位置的停靠区），
     完成后收成一行回执，点「详情」展开原卡只读内容 */
  .hitl-history {
    margin-top: 6px;
    max-width: 100%;
  }
  .hitl-line {
    display: flex;
    align-items: center;
    gap: 6px;
    max-width: 100%;
    padding: 5px 10px;
    font: inherit;
    font-size: 12px;
    line-height: 1.5;
    color: var(--dcs-text-secondary);
    background: var(--color-surface, var(--el-fill-color-lighter, #f5f5f5));
    border: 1px solid var(--color-border, var(--el-border-color-lighter, #ebeef5));
    border-radius: 8px;
    cursor: pointer;
    text-align: left;

    .hl-t {
      flex: 1;
      min-width: 0;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    .hl-ln {
      flex: none;
      font-size: 12px;
      color: var(--el-color-primary);
    }
    &:hover .hl-ln {
      text-decoration: underline;
    }

    /* 待确认：虚线+主色（动作还没做完，提示去停靠区） */
    &.pending {
      color: var(--el-color-primary);
      background: var(--el-color-primary-light-9, #ecf5ff);
      border-style: dashed;
      border-color: var(--el-color-primary-light-7, #a0cfff);
    }
    &.cancelled {
      color: var(--dcs-text-placeholder);
      background: transparent;
    }
    &.stopped {
      color: var(--el-color-warning, #e6a23c);
      border-color: var(--el-color-warning-light-7, #f3d19e);
      background: var(--el-color-warning-light-9, #fdf6ec);
    }
  }
  .hitl-detail {
    margin-top: 8px;
  }

  /* 三批④（2026-11-01）：全自动完成通知卡——hitl 回执同款安静边框口径（design-taste
     app-screens：细边框+浅底常态，无渐变/辉光/阴影）；行内动词+摘要+撤回钮 */
  .autodone {
    margin-top: 6px;
    max-width: 100%;
    display: flex;
    flex-direction: column;
    gap: 4px;
    padding: 6px 10px;
    background: var(--color-surface, var(--el-fill-color-lighter, #f5f5f5));
    border: 1px solid var(--color-border, var(--el-border-color-lighter, #ebeef5));
    border-radius: 8px;

    .ad-head {
      display: flex;
      align-items: center;
      gap: 6px;
      font-size: 12px;
      line-height: 1.5;
      color: var(--dcs-text-secondary);
    }
    .ad-row {
      display: flex;
      align-items: center;
      gap: 8px;
      min-width: 0;
      font-size: 12px;
      line-height: 1.5;
      color: var(--dcs-text-regular);
    }
    .ad-verb {
      flex: none;
      font-weight: 500;
    }
    .ad-sum {
      flex: 1;
      min-width: 0;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
      color: var(--dcs-text-secondary);
    }
    .ad-revoke {
      flex: none;
      border: 1px solid var(--color-border, var(--dcs-border-color-light));
      background: var(--color-card, var(--el-bg-color));
      color: var(--color-foreground-subtle, var(--dcs-text-secondary));
      border-radius: 4px;
      padding: 1px 8px;
      font-size: 11px;
      cursor: pointer;

      &:hover {
        color: var(--el-color-primary);
        border-color: var(--el-color-primary-light-5);
      }
      &:disabled {
        opacity: 0.6;
        cursor: default;
      }
    }
    /* 这一项不能直接撤（同一文件后面又改过 / 没记下文件）：按钮的位置换一句短说明，整句原因在悬停里 */
    .ad-stuck {
      flex: none;
      color: var(--dcs-text-secondary);
    }
  }

  /* 批3 Q6/Q7（回修 P2-1）：站内链/任务卡/表格容器挂根级 :deep——正文气泡 .md 与
     思考块 .tk-b 两处 v-html 共用同一份样式，思考块内不再是死按钮+裸样式 */
  :deep(.dcs-chart) {
    margin: 8px 0;
  }
  :deep(.dcs-link) {
    color: var(--el-color-primary);
    text-decoration: none;
    cursor: pointer;

    &:hover {
      text-decoration: underline;
    }
  }
  :deep(.tbl) {
    /* 表格优化回修（用户截图实锤）：外框卡也随内容收缩——原块级 width:auto 在宽宿主
     * （全屏会话页 1075px 内容列）里占满整行，内部 table 收缩后卡框右侧大片空白+
     * 复制钮悬在空白区+表格右缘无闭合边框。fit-content 让卡贴表格走（窄表=窄卡，
     * 卡外是气泡正常行文空白，与短段落同排版）；max-width 兜底宽表不撑破 */
    width: fit-content;
    max-width: 100%;
    margin: 6px 0;
    border: 1px solid var(--color-border, var(--dcs-border-color-light));
    border-radius: 8px;
    overflow: hidden;
    background: var(--color-card, var(--el-bg-color));

    .tbl-bar {
      display: flex;
      justify-content: space-between;
      align-items: center;
      padding: 3px 10px;
      background: var(--color-surface, var(--el-fill-color-light));
      color: var(--color-foreground-subtle, var(--dcs-text-secondary));
      font-size: 11px;

      /* 业务批4 Q12 基线修：溢出表卡条给「横滑」提示（.can-scroll 由 mountCharts 实测溢出挂类；
         :has 串联=窄表不提示，与右缘渐隐同源同宽 */
      span:first-child::after {
        content: '';
      }
    }
    .tbl-ops {
      display: inline-flex;
      align-items: center;
      gap: 4px;
    }
    &:has(> .tbl-scroll.can-scroll) .tbl-bar span:first-child::after {
      content: ' · ←→ 可横滑';
    }
    .tbl-copy,
    .tbl-act {
      border: 1px solid var(--color-border, var(--dcs-border-color-light));
      background: var(--color-card, var(--el-bg-color));
      color: var(--color-foreground-subtle, var(--dcs-text-secondary));
      border-radius: 4px;
      padding: 1px 8px;
      font-size: 11px;
      cursor: pointer;

      &:hover {
        color: var(--el-color-primary);
        border-color: var(--el-color-primary-light-5);
      }
    }
    /* 表格优化：滚动承载移到独立容器（table 不再 display:block 块化），宽度自适应见 .md table 段。
     * 业务批5 Q5-乙（2026-10-13 拍板）：撤 340px 限高——业界 7 个同类产品无一限高，整表
     * 展开随页滚（业务红圈痛点：36 行只见 9 行+横向滚动条悬在半截腰压行；全展开后滚动条
     * 自然落到表格真正底部，两痛点一起解）。配套：padding-bottom 让位防滚动条贴末行文字
     * （LibreChat 同款）；移动端触摸惯性横滑+滚动遏制（横向滚动不外溢到页面） */
    .tbl-scroll {
      overflow-x: auto;
      overflow-y: auto;
      max-height: none;
      -webkit-overflow-scrolling: touch;
      overscroll-behavior-x: contain;
      scrollbar-width: thin;
      position: relative;
      /* 回修（dspro P2-5①）：让位只给真溢出表——窄表末行与卡底不留 6px 灰缝（can-scroll 由
         measureTables 实测溢出挂类，与"可横滑"提示同源） */
      &.can-scroll {
        padding-bottom: 6px;
      }

      &::-webkit-scrollbar {
        height: 6px;
        width: 6px;
      }
      &::-webkit-scrollbar-thumb {
        background: var(--dcs-border-color);
        border-radius: 3px;
      }
      &.can-scroll::after {
        content: '';
        position: absolute;
        top: 0;
        right: 0;
        bottom: 0;
        max-height: 420px;
        width: 26px;
        background: linear-gradient(to right, transparent, var(--el-fill-color-lighter, #fafafa));
        opacity: 0;
        pointer-events: none;
        transition: opacity 0.15s;
      }
      &.can-scroll:hover::after {
        opacity: 1;
      }
    }
    table {
      margin: 0;
    }
    /* 业务批4 Q12：状态列小标签（md.ts CELL_TAG 升格）——四色口径与 statusColor 人话对齐 */
    .cell-tag {
      display: inline-block;
      padding: 0 7px;
      border-radius: 999px;
      font-size: 11px;
      line-height: 18px;
      white-space: nowrap;
    }
    .ct-ok {
      color: var(--el-color-success);
      background: var(--el-color-success-light-9);
    }
    .ct-bad {
      color: var(--el-color-danger);
      background: var(--el-color-danger-light-9);
    }
    .ct-mid {
      color: var(--el-color-warning);
      background: var(--el-color-warning-light-9);
    }
    .ct-dim {
      color: var(--dcs-text-secondary);
      background: var(--el-fill-color-light);
    }
  }
  :deep(.task-card) {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    margin: 10px 0;
    padding: 10px 14px;
    background: var(--el-color-primary-light-9);
    border: 1px solid var(--el-color-primary-light-7);
    border-radius: 8px;

    .tc-info {
      min-width: 0;
    }
    .tc-head {
      display: flex;
      align-items: center;
      gap: 8px;
      min-width: 0;
    }
    .tc-dot {
      width: 8px;
      height: 8px;
      border-radius: 50%;
      background: var(--el-color-warning);
      flex: none;
    }
    .tc-title {
      color: var(--el-color-primary);
      font-weight: 600;
      cursor: pointer;
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;

      &:hover {
        text-decoration: underline;
      }
    }
    .tc-meta {
      margin-top: 2px;
      font-size: 12px;
      color: var(--dcs-text-secondary);
    }
    .tc-btn {
      flex: none;
      border: none;
      background: var(--el-color-primary);
      color: var(--app-primary-ink);
      border-radius: 4px;
      padding: 6px 14px;
      font-size: 13px;
      cursor: pointer;

      &:hover {
        background: var(--el-color-primary-light-3);
      }
    }
    @media (max-width: 520px) {
      flex-wrap: wrap;

      .tc-btn {
        margin-left: auto;
      }
      .tc-title {
        white-space: normal;
      }
    }
  }
}
.tstat {
  /* Q4-B（照 ZCode）：回合状态行=全宽底部分隔条（「已工作 3.2 秒」+ 折叠箭头），
     不再做灰底胶囊；正文直接接在下面，不再套白卡片 */
  display: flex;
  align-items: center;
  gap: 7px;
  width: 100%;
  max-width: 100%;
  padding: 4px 0 9px;
  margin-bottom: 12px;
  border: 0;
  border-bottom: 1px solid var(--color-border, var(--dcs-border-color-lighter));
  background: transparent;
  box-shadow: none;
  font: inherit;
  text-align: left;
  cursor: pointer;
  font-size: 12px;
  color: var(--color-foreground-subtle, var(--dcs-text-secondary));
  user-select: none;
  font-variant-numeric: tabular-nums;
  align-self: stretch;

  &:hover {
    color: var(--color-foreground, var(--dcs-text-regular));
    border-bottom-color: var(--color-border-hover, var(--dcs-border-color));
  }
  &.tstat-empty {
    cursor: default;
    pointer-events: none;
  }

  .ts-fold {
    margin-left: auto;
    flex: none;
    color: var(--dcs-text-placeholder);
    opacity: 0.55;
    transition: opacity 0.15s;

    .iswap {
      transition: transform 0.15s;
    }
  }
  &:hover .ts-fold,
  &:focus-visible .ts-fold {
    opacity: 1;
  }

  /* Q1 甲（参数照 ZCode chat-loading.tsx / styles.css）：3×3 共 9 格，总 13px，
     格间距 1.3px，圆角 1px；中心格固定 0.07，其余按环形顺序依次亮起（950ms，相邻 110ms）。 */
  .px {
    display: grid;
    grid-template-columns: repeat(3, 3.4px);
    grid-template-rows: repeat(3, 3.4px);
    gap: 1.3px;
    width: 13px;
    height: 13px;
    flex: none;
    color: currentColor;

    i {
      display: block;
      background: currentColor;
      border-radius: 1px;
      opacity: 0.15;
      animation: dcs-pxon 950ms ease-in-out infinite;
      &:nth-child(5) {
        opacity: 0.07;
        animation: none;
      }
      &:nth-child(1) { animation-delay: 0ms; }
      &:nth-child(2) { animation-delay: 110ms; }
      &:nth-child(3) { animation-delay: 220ms; }
      &:nth-child(6) { animation-delay: 330ms; }
      &:nth-child(9) { animation-delay: 440ms; }
      &:nth-child(8) { animation-delay: 550ms; }
      &:nth-child(7) { animation-delay: 660ms; }
      &:nth-child(4) { animation-delay: 770ms; }
    }
  }

  /* 运行态扫字呼吸（ZCode zcode-loading-label：1.4s，中性灰→主字色→中性灰） */
  &.live .ts-t.run {
    background: linear-gradient(90deg, var(--dcs-text-secondary) 35%, var(--dcs-text-primary) 50%, var(--dcs-text-secondary) 65%);
    background-size: 200% 100%;
    -webkit-background-clip: text;
    background-clip: text;
    color: transparent;
    animation: dcs-sweep 1.4s linear infinite;
  }
  /* 完成态强化（原型 L324：t1 色+500） */
  &:not(.live) .ts-t {
    color: var(--color-foreground, var(--dcs-text-primary));
    font-weight: 500;
  }
  &.err .ts-t {
    color: var(--dcs-color-danger);
  }
  /* 六审回修（glm53 P2）：stopped 且带失败步骤——胶囊文案警示色（非 error 级红，介于中性与红之间） */
  &:not(.live) .ts-t.fin-warn {
    color: var(--el-color-warning, #e6a23c);
  }
  /* 等待确认 pill（原型 ts-w8 L333-336：wn 底 wn 边胶囊，替代文案着色） */
  .ts-w8 {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    background: var(--color-warning-surface, var(--app-warm-bg));
    color: var(--color-warning-surface-foreground, var(--dcs-color-warning, #e6a23c));
    border: 1px solid var(--turn-warn-border, var(--app-warm-border));
    border-radius: 999px;
    font-size: 11px;
    font-weight: 600;
    padding: 0 8px;
    line-height: 17px;
  }
  /* 失败计数 pill（原型 ts-f L333-336：红边胶囊 ⛔×N） */
  .ts-f {
    display: inline-flex;
    align-items: center;
    gap: 2px;
    background: var(--color-destructive-surface, var(--dcs-color-danger-light-9));
    color: var(--color-destructive, var(--dcs-color-danger));
    border: 1px solid color-mix(in srgb, var(--color-destructive, var(--dcs-color-danger)) 34%, transparent);
    border-radius: 999px;
    font-size: 11px;
    padding: 0 7px;
    line-height: 17px;
  }
  /* 图标堆（原型 ts-ics L317-322：10px 小图标+live 脉冲） */
  .ts-ics {
    display: inline-flex;
    align-items: center;
    gap: 2px;
    color: var(--dcs-text-placeholder);

    &.live {
      color: var(--color-ask-foreground, var(--el-color-primary));

      .iswap {
        animation: dcs-istk 1.4s ease infinite;
      }
    }
  }
  .ts-x,
  .ts-d {
    color: var(--dcs-text-placeholder);
  }
}
/* 展开态状态条随回合正常滚动（2026-12-27 用户实锤：此前 position: sticky 钉顶，
   回合快滚出视口时状态条会浮在顶部盖住追问/下一条消息，像样式垮掉；守卫见 TurnBlock.fold.test.ts） */
/* 原型 L374：折叠时 chevron 旋 -90° 指右；UI 专项批1：展开态旋 180° 指上（暗示「点击收起」，
   视觉评审 ui3 实锤：展开仍朝下读作「还有下文」） */
.dcs-turn:not([data-folded='1']) .tstat .ts-fold .iswap {
  transform: rotate(180deg);
}
.dcs-turn[data-folded='1'] .tstat .ts-fold .iswap {
  transform: rotate(-90deg);
}
/* 折叠密度（原型 foldt：L354-355；胶囊化后只收 margin，padding 保持胶囊比例） */
.dcs-turn[data-folded='1'] .tstat {
  margin-bottom: 4px;
}
/* tkl 换行滑动（原型 tkin/tkout L327-331） */
.tkl-enter-active,
.tkl-leave-active {
  transition:
    opacity 0.18s ease,
    transform 0.18s ease;
}
.tkl-enter-from {
  opacity: 0;
  transform: translateY(6px);
}
.tkl-leave-to {
  opacity: 0;
  transform: translateY(-6px);
}
/* 题8 甲：反问回执行——安静一行，点「详情」展开逐题问答（题目加粗、回答偏灰） */
.askrc {
  margin: 6px 0 2px;
  border: 1px solid var(--dcs-border-color-lighter);
  border-radius: 10px;
  background: var(--el-bg-color);
  overflow: hidden;
}
.askrc-hd {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  padding: 7px 10px;
  border: 0;
  background: transparent;
  cursor: pointer;
  font: inherit;
  font-size: 12px;
  color: var(--dcs-text-secondary);
  text-align: left;

  &:hover {
    background: var(--el-fill-color-lighter);
  }
}
.askrc-lb {
  color: var(--dcs-text-primary);
}
.askrc-fail {
  color: var(--dcs-color-danger);
  border-bottom: 1px dashed currentColor;
  cursor: copy;
}
.askrc-x {
  margin-left: auto;
  color: var(--dcs-text-placeholder);
  font-size: 11px;
}
.askrc-body {
  border-top: 1px solid var(--dcs-border-color-lighter);
  padding: 8px 10px 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.askrc-q {
  display: grid;
  gap: 2px;
  border-left: 1px solid var(--dcs-border-color-light);
  padding-left: 10px;

  b {
    font-size: 12px;
    font-weight: 600;
    color: var(--dcs-text-primary);
  }
  span {
    font-size: 12px;
    color: var(--dcs-text-secondary);
  }
}
@keyframes dcs-istk {
  50% {
    opacity: 0.35;
  }
}
/* 图标态修复（批J-2 P1）：cls 经 ic() 落在 v-html 注入的 svg 上，scoped 编译后
   `.spin[data-v]` 永不命中（svg 无 data-v 属性）——必须 :deep 才能生效 */
.dcs-turn :deep(.spin) {
  /* 题7 甲（对齐 ZCode reasoning.tsx / ToolLayout.tsx：时间线里不许有旋转 loader）：
     运行态只留静态图标 + 文字扫光，别让一排小圈同时转 */
  animation: none;
  color: var(--el-color-primary);
  font-size: 15px;
}
.dcs-turn :deep(.spin.mini) {
  font-size: 13px;
}
.dcs-turn :deep(.ok-ic) {
  color: var(--dcs-color-success);
  font-size: 15px;
}
.dcs-turn :deep(.fail-ic) {
  color: var(--dcs-color-danger);
  font-size: 15px;
}
@keyframes dcs-rot {
  to {
    transform: rotate(360deg);
  }
}
/* ===== 过程行时间线（2026-12-20 拍板 Q1–Q7）：正文段 / 思考 / 待办 / 子智能体 / 过程行按事件顺序交错 ===== */
.tl {
  display: flex;
  flex-direction: column;
  gap: 13px;
  margin-top: 13px;
  min-width: 0;
}
.tl > .bub {
  margin-top: 0;
}
/* 思考行（Q2-1）：单独一行，不参与合并；保持 12 号样式，仅去掉旧容器 margin */
.think {
  margin: 0;
  min-width: 0;

  .tk-h {
    display: flex;
    align-items: center;
    gap: 8px;
    border: none;
    background: none;
    padding: 0;
    cursor: pointer;
    font-size: 12px;
    line-height: 20px;
    color: var(--dcs-text-secondary);
    width: 100%;

    .tk-t.run {
      /* 题9 甲：四个状态词统一 1.4s（ZCode .zcode-loading-label 同参数） */
      color: var(--el-color-primary);
      animation: dcs-sweep 1.4s linear infinite;
      background: linear-gradient(90deg, #6b7280 25%, var(--el-color-primary) 50%, #6b7280 75%);
      background-size: 200% 100%;
      -webkit-background-clip: text;
      background-clip: text;
      color: transparent;
    }
    /* Q9 思考中断灰态：去动画、灰字（不动 .run 优先级——cut 只在非 run 态出现） */
    .tk-t.cut {
      color: var(--dcs-text-placeholder);
    }
    .tk-r {
      margin-left: auto;
      display: inline-flex;
      align-items: center;
      gap: 8px;
      flex: none;
    }
    .tk-c {
      font-size: 12px;
      opacity: 0;
      transition: opacity 0.15s;
    }
    &:hover .tk-c,
    .tk-c.on {
      opacity: 1;
    }
    @media (hover: none) {
      .tk-c {
        opacity: 0.35;
      }
    }
    &:hover .tk-t {
      color: var(--dcs-text-primary);
    }
  }
  .tk-live {
    margin: 2px 0 3px 22px;
    overflow: hidden;
    font-size: 12px;
    line-height: 18px;
    color: var(--dcs-text-secondary);
    white-space: nowrap;
    text-overflow: ellipsis;
    cursor: pointer;
  }
  .tk-live.fade-b,
  .tk-b.fade-b {
    -webkit-mask-image: linear-gradient(180deg, #000 calc(100% - 16px), transparent 100%);
    mask-image: linear-gradient(180deg, #000 calc(100% - 16px), transparent 100%);
  }
  .tk-live.fade-t,
  .tk-b.fade-t {
    -webkit-mask-image: linear-gradient(180deg, transparent 0, #000 16px);
    mask-image: linear-gradient(180deg, transparent 0, #000 16px);
  }
  .tk-live.fade-t.fade-b,
  .tk-b.fade-t.fade-b {
    -webkit-mask-image: linear-gradient(180deg, transparent 0, #000 16px, #000 calc(100% - 16px), transparent 100%);
    mask-image: linear-gradient(180deg, transparent 0, #000 16px, #000 calc(100% - 16px), transparent 100%);
  }
  .tk-b {
    margin: 2px 0 2px 22px;
    padding-left: 12px;
    border-left: 1px solid var(--dcs-border-color-light);
    max-height: 306px;
    overflow-y: auto;
    scrollbar-width: thin;
    scrollbar-color: var(--dcs-border-color) transparent;
    &::-webkit-scrollbar {
      width: 6px;
    }
    &::-webkit-scrollbar-track {
      background: transparent;
    }
    &::-webkit-scrollbar-thumb {
      background: var(--dcs-border-color);
      border-radius: 3px;
      &:hover {
        background: var(--dcs-text-placeholder);
      }
    }
    font-size: 12px;
    line-height: 1.7;
    color: var(--dcs-text-placeholder);
    white-space: pre-wrap;

    :deep(p) {
      margin: 0 0 6px;
      white-space: pre-wrap;
      &:last-child {
        margin-bottom: 0;
      }
    }
    :deep(ul) {
      margin: 4px 0;
      padding-left: 18px;
    }
    :deep(code) {
      background: var(--el-fill-color-light);
      border-radius: 4px;
      padding: 1px 5px;
      font-size: 12px;
      font-family: ui-monospace, Menlo, Consolas, monospace;
    }
  }
}
@keyframes dcs-pxon {
  0%,
  100% {
    opacity: 0.15;
    transform: scale(1);
  }
  35% {
    opacity: 0.75;
    transform: scale(1.08);
  }
}
@keyframes dcs-sweep {
  to {
    background-position: -200% 0;
  }
}
@keyframes dcs-dt {
  30% {
    transform: translateY(-4px);
    opacity: 0.6;
  }
  60% {
    transform: translateY(0);
    opacity: 1;
  }
}
/* 过程行 / 合并组行（Q1-1/Q3-1/Q5-1/Q6-1/Q7-1）：ZCode 数值 14px / #5a5a5a / 行高 24 / 图标 16 / 间距 8 */
.titem {
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.prow {
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: 24px;
  width: 100%;
  max-width: 100%;
  margin: 0;
  padding: 0;
  border: 0;
  background: none;
  font: inherit;
  font-size: 14px;
  line-height: 24px;
  color: var(--dcs-text-secondary);
  text-align: left;
  cursor: pointer;
  border-radius: 4px;
  min-width: 0;

  &:hover,
  &:focus-visible {
    color: var(--dcs-text-primary);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary-light-5);
  }
}
.prow-ic {
  flex: none;
  display: inline-flex;
  align-items: center;
}
.prow-txt {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  /* 不撑满整行：文件名 chips 与箭头紧跟文字（对齐 ZCode 红框 4），不右对齐留大空格 */
  flex: 0 1 auto;
}
.prow-main {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.prow-fail {
  flex: none;
  color: var(--dcs-color-danger);
  font-size: 14px;
}
.prow-chev {
  flex: none;
  display: inline-flex;
  align-items: center;
  color: var(--color-foreground-subtlest, var(--dcs-text-placeholder));
  opacity: 0;
  transition: opacity 0.15s;
}
.prow:hover .prow-chev,
.prow:focus-visible .prow-chev,
.prow.is-open .prow-chev {
  opacity: 1;
}
@media (hover: none) {
  .prow-chev {
    opacity: 0.35;
  }
}
/* 纯改文件行的文件 chips（Q3-1）：文件图标 + 文件名，最多 3 个 +N */
.chips {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  flex: 0 1 auto;
}
.fchip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.fchip-ic {
  width: 16px;
  height: 16px;
  flex: none;
  display: block;
}
.fchip-n {
  color: var(--dcs-text-primary);
  font-size: 14px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.fchip-n.clickable {
  cursor: pointer;
}
.fchip-n.clickable:hover {
  text-decoration: underline;
}
.fchip-more {
  color: var(--dcs-text-placeholder);
  font-size: 14px;
  flex: none;
}
.kdiff {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  flex: none;

  .add {
    color: #16a34a;
    font-weight: 600;
  }
  .del {
    color: var(--dcs-color-danger);
    font-weight: 600;
  }
}
/* 展开明细（Q5-1）：左导线 + 限高约 16 行（16*24 + 15*8 = 504px）内部滚动 */
.prow-detail {
  margin: 8px 0 0 8px;
  padding: 4px 0 4px 16px;
  border-left: 1px solid var(--dcs-border-color-light);
  max-height: 504px;
  overflow-y: auto;
  overscroll-behavior: contain;
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  scrollbar-width: thin;
  scrollbar-color: var(--dcs-border-color) transparent;
  /* 限高滚动容器里的子项不许被 flex 压缩：否则展开多张明细卡时后几张被挤成几像素高（实测 8.9px） */
  > * {
    flex: none;
  }
}
.kid {
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: 24px;
  font-size: 14px;
  line-height: 24px;
  color: var(--dcs-text-secondary);
  min-width: 0;

  &.clickable {
    cursor: pointer;
  }
  .kic {
    flex: none;
    display: inline-flex;
    align-items: center;
    color: var(--dcs-text-placeholder);
  }
  .kv {
    flex: none;
  }
  .kn {
    min-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
    color: var(--dcs-text-primary);
  }
  .kc {
    min-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
    font-family: ui-monospace, Menlo, Consolas, monospace;
    font-size: 12px;
    color: var(--dcs-text-placeholder);
  }
  .kerr {
    min-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
    font-size: 12px;
    color: var(--dcs-color-danger);
  }
  .fchip-n {
    font-size: 14px;
  }
}
.kid.kfail {
  color: var(--dcs-color-danger);
  .kic,
  .kv,
  .kn {
    color: var(--dcs-color-danger);
  }
}
.shimmer {
  background: linear-gradient(
    90deg,
    var(--dcs-text-secondary) 0%,
    var(--color-foreground-subtlest, var(--dcs-text-placeholder)) 34%,
    var(--dcs-text-secondary) 50%,
    var(--color-foreground-subtlest, var(--dcs-text-placeholder)) 66%,
    var(--dcs-text-secondary) 100%
  );
  background-size: 300% 100%;
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
  animation: sd-row-shimmer 1.6s linear infinite;
}
@keyframes sd-row-shimmer {
  from {
    background-position: 100% 0;
  }
  to {
    background-position: -200% 0;
  }
}
@media (prefers-reduced-motion: reduce) {
  .shimmer {
    animation: none;
    color: var(--dcs-text-secondary);
  }
}
/* 单步行（Q7-1）：文件行 / 非文件行共用 .prow，明细复用 .s-det */
.tool.prow-single {
  display: flex;
  flex-direction: column;
  gap: 2px;
  font-size: 14px;
  min-width: 0;

  .s-det {
    margin: 4px 0 2px 8px;
  }
  /* Q5-1：单步行点开也走「左导线 + 限高约 16 行（504px）内部滚动」口径 */
  > .s-det {
    margin: 8px 0 0 8px;
    padding: 4px 0 4px 16px;
    max-height: 504px;
    overflow-y: auto;
    overscroll-behavior: contain;
    border: 0;
    border-left: 1px solid var(--dcs-border-color-light);
    /* 抵掉 .s-det 基类的圆角（初始值 0；不写字面量 0px 免得撞令牌基线） */
    border-radius: unset;
    background: transparent;
    font-size: 14px;
    line-height: 24px;
    &.has-dc {
      max-height: none;
      overflow: visible;
    }
  }
  &.st-err .prow {
    color: var(--dcs-color-danger);
  }
  &.st-err .prow-ic {
    color: var(--dcs-color-danger);
  }
}
/* 单步 / 明细内通用小件（沿用旧 .tool 内规则，提为顶层） */
.s-why {
  min-width: 0;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--dcs-color-danger);
  font-size: 12px;
  flex: 0 1 auto;
}
.tprog {
  margin-left: 24px;
  padding-left: 8px;
  border-left: 2px solid var(--el-color-primary-light-5);
  color: var(--dcs-text-placeholder);
  font-size: 11px;
  line-height: 1.5;
  font-variant-numeric: tabular-nums;
  width: fit-content;
}
.s-dur {
  color: var(--dcs-text-placeholder);
  font-size: 11px;
  font-variant-numeric: tabular-nums;
  flex: none;
}
.s-det {
  margin: 4px 0 2px 8px;
  max-height: 240px;
  overflow: auto;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-sm, 8px);
  background: rgba(127, 127, 127, 0.05);
  padding: 8px 10px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  font-size: 12px;
  line-height: 1.6;
  min-width: 0;

  &.has-dc {
    max-height: none;
    overflow: visible;
  }
  &.kid-det {
    margin: 2px 0 2px 0;
  }
}
.sd-h {
  font-size: 11px;
  color: var(--dcs-text-placeholder);
  letter-spacing: 0.04em;
  margin-bottom: 2px;
}
.sd-kv {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 12px;
}
.sd-p {
  display: inline-flex;
  align-items: baseline;
  gap: 4px;
  word-break: break-all;

  i {
    font-style: normal;
    color: var(--dcs-text-placeholder);
  }
}
.sd-t {
  white-space: pre-wrap;
  word-break: break-word;
  color: var(--dcs-text-secondary);
}
.sd-err .sd-t {
  color: var(--dcs-color-danger);
}
.sd-copy {
  margin-top: 4px;
  padding: 1px 8px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: 6px;
  background: none;
  color: var(--dcs-text-secondary);
  font-size: 11px;
  cursor: copy;
}
.sd-raw {
  summary {
    cursor: pointer;
    color: var(--dcs-text-placeholder);
    font-size: 11px;
  }
  pre {
    margin: 6px 0 0;
    max-height: 180px;
    overflow: auto;
    white-space: pre-wrap;
    word-break: break-all;
    font-family: ui-monospace, Menlo, Consolas, monospace;
    font-size: 11px;
    color: var(--dcs-text-secondary);
  }
}
.failword {
  color: var(--dcs-color-danger);
  font-size: 14px;
  border-bottom: 1px dotted var(--dcs-color-danger);
  cursor: copy;
  flex: none;
}
/* Q9-03 / Q9-15：步骤状态词（进行中 / 已停止 / 已拒绝）——文字标识，不仅靠颜色；中性灰不冒充失败或完成 */
.prow-state,
.kid .kstate {
  flex: none;
  padding: 0 6px;
  border-radius: var(--dcs-radius-sm);
  background: var(--el-fill-color-light);
  color: var(--dcs-text-placeholder);
  font-size: var(--dcs-font-xs);
  line-height: 20px;
  white-space: nowrap;
}
.kid .krun {
  color: var(--dcs-text-secondary);
}
.prow-single.st-stopped .prow,
.prow-single.st-denied .prow,
.kid.st-stopped,
.kid.st-denied {
  color: var(--dcs-text-placeholder);
}
.kid.st-run .kic {
  color: var(--dcs-text-secondary);
}
/* Q9-04：组内思考项（按钮化）与最新一行摘要 */
.kid.kthink {
  width: 100%;
  padding: 0;
  border: 0;
  background: none;
  font: inherit;
  text-align: left;
  cursor: default;
  &.clickable {
    cursor: pointer;
  }
}
.kid .ksum {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-placeholder);
}
/* Q9-06：编辑 / 写入行内 diff 卡（行号 + 增删底色；文件名可点开全文） */
.kdiff-card {
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-sm);
  background: var(--el-fill-color-lighter);
  overflow: hidden;
  min-width: 0;
}
.kdc-h {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  padding: 4px 8px;
  border-bottom: 1px solid var(--dcs-border-color-light);
  font-size: var(--dcs-font-xs);
}
.kdc-file {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  padding: 0;
  border: 0;
  background: none;
  font: inherit;
  color: var(--dcs-text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  cursor: pointer;
  .fchip-ic {
    width: 16px;
    height: 16px;
  }
}
.kdc-full {
  margin-left: auto;
  flex: none;
  padding: 0;
  border: 0;
  background: none;
  font: inherit;
  color: var(--dcs-text-secondary);
  cursor: pointer;
  &:hover {
    color: var(--dcs-text-primary);
    text-decoration: underline;
  }
}
.kdc-rows {
  max-height: 260px;
  overflow: auto;
  overscroll-behavior: contain;
  padding: 4px 0;
  font-family: ui-monospace, Menlo, Consolas, monospace;
  font-size: var(--dcs-font-xs);
  line-height: 1.6;
}
.kdc-row {
  display: flex;
  align-items: baseline;
  gap: 6px;
  padding: 0 8px;
  min-width: 0;
  white-space: pre-wrap;
  word-break: break-word;
  color: var(--dcs-text-secondary);
}
.kdc-same {
  color: var(--dcs-text-placeholder);
}
.kdc-add {
  background: var(--dcs-color-success-light-9);
  color: var(--dcs-text-primary);
}
.kdc-del {
  background: var(--dcs-color-danger-light-9);
  color: var(--dcs-text-primary);
}
.kdc-ln {
  flex: none;
  width: 28px;
  text-align: right;
  color: var(--dcs-text-placeholder);
  font-variant-numeric: tabular-nums;
  user-select: none;
}
.kdc-sign {
  flex: none;
  width: 10px;
  color: var(--dcs-text-placeholder);
}
.kdc-tx {
  flex: 1 1 auto;
  min-width: 0;
}
.kdc-more {
  padding: 4px 8px 0;
  color: var(--dcs-text-placeholder);
  font-size: var(--dcs-font-xs);
}
/* Q9-02：展开明细——执行输出卡 / 全文结果 / 等待占位 / 复制按钮 */
.sd-exec .sd-out {
  margin: 0;
  padding: 6px 8px;
  max-height: 200px;
  overflow: auto;
  border-radius: var(--dcs-radius-sm);
  background: var(--el-fill-color-lighter);
  color: var(--dcs-text-secondary);
  font-family: ui-monospace, Menlo, Consolas, monospace;
  font-size: var(--dcs-font-xs);
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-word;
}
.sd-foot {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 4px;
}
.sd-meta {
  color: var(--dcs-text-placeholder);
  font-size: var(--dcs-font-xs);
  font-variant-numeric: tabular-nums;
}
.sd-foot .sd-copy {
  margin-top: 0;
}
.sd-full {
  max-height: 240px;
  overflow: auto;
  overscroll-behavior: contain;
}
.sd-empty {
  color: var(--dcs-text-placeholder);
}
.sd .sd-copy {
  align-self: flex-start;
}
/* 定位高亮（MsgFlow 跳步骤 / 失败自动展开） */
.prow.flash,
.kid.flash,
.trow.flash {
  outline: 2px solid var(--dcs-color-danger);
  outline-offset: 2px;
  border-radius: 4px;
}
/* 时间线尾部：运行中「工作中 N 分 N 秒」 */
.proc-live {
  font-size: 12px;
  line-height: 20px;
  color: var(--dcs-text-placeholder);
  font-variant-numeric: tabular-nums;
}
/* 390：过程行允许折行/省略，不横向溢出；chips 最多展示 2 个由 JS/CSS 截断 */
@media (max-width: 430px) {
  .prow {
    align-items: flex-start;
    flex-wrap: wrap;
  }
  .prow-txt {
    flex: 1 1 0;
    flex-wrap: wrap;
    row-gap: 2px;
  }
  .prow-main {
    white-space: normal;
    word-break: break-word;
  }
  .chips {
    flex-wrap: wrap;
  }
  .fchip-n {
    max-width: 140px;
  }
  .kid {
    flex-wrap: wrap;
    row-gap: 2px;
  }
  .kid .kn,
  .kid .kc,
  .kid .kerr {
    white-space: normal;
    word-break: break-word;
  }
  .prow-detail {
    margin-left: 4px;
    padding-left: 12px;
  }
}

.turn-files {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-top: 8px;
}
.turn-files-h {
  font-size: 12px;
  color: var(--dcs-text-secondary);
}

/* 本轮改动摘要（2026-12-11 文件改动摘要拍板 Q1-1/Q2-1/Q3-1/Q4-1） */
.tfc {
  margin-top: 8px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: 12px;
  background: var(--el-bg-color);
  overflow: hidden;
}
.tfc-headbar {
  display: flex;
  align-items: center;
  gap: 4px;
  min-width: 0;
  padding-right: 8px;
}
.tfc-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: 1;
  min-width: 0;
  width: auto;
  padding: 8px 12px;
  border: 0;
  background: transparent;
  color: var(--app-text, #181818);
  text-align: left;
  cursor: pointer;

  &:hover {
    background: var(--el-fill-color-lighter);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: -2px;
  }
}
.tfc-review {
  flex: none;
  padding: 3px 10px;
  border: 1px solid var(--el-color-primary-light-5);
  border-radius: var(--dcs-radius-sm);
  background: var(--el-color-primary-light-9);
  color: var(--dcs-color-primary);
  font-size: 12px;
  line-height: 1.5;
  white-space: nowrap;
  cursor: pointer;

  &:hover {
    border-color: var(--dcs-color-primary);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary-light-5);
    outline-offset: 1px;
  }
}
.tfc-ic {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 28px;
  height: 28px;
  border-radius: 8px;
  background: var(--el-fill-color-light);
  color: var(--dcs-text-secondary);

  /* 图标接线板 Q6：标题前默认文稿图标（ZCode 同款，18px） */
  img {
    width: 18px;
    height: 18px;
    display: block;
    object-fit: contain;
  }
}
.tfc-title {
  min-width: 0;
  font-size: 13px;

  b {
    font-weight: 600;
    font-variant-numeric: tabular-nums;
  }
}
.tfc-fail {
  margin-left: 4px;
  font-size: 12px;
  color: var(--dcs-color-danger);
}
.tfc-live {
  margin-left: 4px;
  font-size: 12px;
  color: var(--dcs-text-secondary);
}
.tfc-num {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin-left: auto;
  flex: none;
  font-size: 12px;
  font-variant-numeric: tabular-nums;

  &.is-wait {
    color: var(--dcs-text-secondary);
  }
}
.tfc-add {
  color: var(--dcs-color-success);
  font-weight: 600;
}
.tfc-del {
  color: var(--dcs-color-danger);
  font-weight: 600;
}
.tfc-more {
  color: var(--dcs-text-secondary);
  font-size: 12px;
}
.tfc-wait {
  color: var(--dcs-text-secondary);
  font-size: 12px;
}
.tfc-toggle {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  flex: none;
  margin-left: 6px;
  font-size: 12px;
  color: var(--el-color-primary);
}
.tfc-list {
  border-top: 1px solid var(--dcs-border-color-light);
  padding: 4px 8px 8px;
}
.tfc-empty {
  padding: 8px 4px;
  font-size: 12px;
  color: var(--dcs-text-secondary);
}
.tfc-row {
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: 34px;
  padding: 4px;
  border-radius: 8px;

  &:hover {
    background: var(--el-fill-color-lighter);
  }
}
/* 图标接线板 Q6：字母方块 → 16px 文件类型图标（按后缀，不带字母） */
.tfc-icon {
  flex: none;
  width: 16px;
  height: 16px;
  display: block;
  object-fit: contain;
}
.tfc-name {
  min-width: 0;
  max-width: 100%;
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--app-text, #181818);
  font-size: 13px;
  text-align: left;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  cursor: pointer;

  &:hover {
    color: var(--el-color-primary);
    text-decoration: underline;
  }
}
.tfc-tag {
  flex: none;
  padding: 0 6px;
  border-radius: 4px;
  background: var(--el-fill-color-light);
  color: var(--dcs-text-secondary);
  font-size: 12px;
  white-space: nowrap;

  &.is-new {
    background: var(--el-color-warning-light-9);
    color: var(--el-color-warning-dark-2);
  }
  &.is-done {
    background: var(--el-color-success-light-9);
    color: var(--el-color-success-dark-2);
  }
}
.tfc-diff {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  flex: none;
  margin-left: auto;
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  color: var(--dcs-text-secondary);
}
.tfc-dot {
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: var(--dcs-text-secondary);
  animation: tfc-pulse 1s ease-in-out infinite;
}
@keyframes tfc-pulse {
  0%,
  100% {
    opacity: 0.3;
  }
  50% {
    opacity: 1;
  }
}
.tfc-acts {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  flex: none;

  button {
    padding: 2px 6px;
    border: 0;
    border-radius: 4px;
    background: transparent;
    color: var(--dcs-text-secondary);
    font-size: 12px;
    cursor: pointer;

    &:hover {
      color: var(--el-color-primary);
      background: var(--el-fill-color-light);
    }
  }
}
.tfc-foot {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  padding: 6px 4px 0;
  border-top: 1px dashed var(--dcs-border-color-light);
  margin-top: 4px;
}
.tfc-hint {
  font-size: 12px;
  color: var(--dcs-text-secondary);
}
.tfc-rollback {
  margin-left: auto;
  padding: 4px 10px;
  border: 1px solid var(--el-color-danger-light-5);
  border-radius: 8px;
  background: transparent;
  color: var(--dcs-color-danger);
  font-size: 12px;
  cursor: pointer;

  &:hover:not(:disabled) {
    background: var(--el-color-danger-light-9);
  }
  &:disabled {
    opacity: 0.5;
    cursor: not-allowed;
  }
}
@media (max-width: 480px) {
  .tfc-title {
    font-size: 12px;
  }
  .tfc-toggle {
    display: none;
  }
  .tfc-row {
    flex-wrap: wrap;
  }
  .tfc-name {
    flex: 1 1 auto;
  }
  .tfc-diff {
    margin-left: 0;
  }
  .tfc-acts button {
    padding: 2px 4px;
  }
}
.fr-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.fr-card {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 220px;
  max-width: 100%;
  padding: 8px 10px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: 12px;
  background: var(--el-bg-color);
  color: var(--app-text, #181818);
  text-align: left;
  cursor: pointer;

  &:hover {
    border-color: var(--el-color-primary-light-5);
  }
}
.fr-ic {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 44px;
  height: 44px;
  border-radius: 8px;
  background: var(--el-fill-color-light);
  color: var(--dcs-text-secondary);

  /* 图标接线板 Q7：卡片左侧 44px 浅灰方块里按后缀显示文件类型图标（22px） */
  img {
    width: 22px;
    height: 22px;
    display: block;
    object-fit: contain;
  }
}
.fr-main {
  display: flex;
  flex-direction: column;
  gap: 1px;
  min-width: 0;
  flex: 1;

  b {
    font-size: 13px;
    font-weight: 500;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  span {
    font-size: 12px;
    color: var(--dcs-text-secondary);
  }
}
.fr-open {
  flex: none;
  font-size: 12px;
  color: var(--el-color-primary);
}
@media (max-width: 480px) {
  .fr-card {
    flex: 1 1 100%;
    min-width: 0;
  }
}
.tbl-zoom-mask {
  position: fixed;
  inset: 0;
  z-index: 3000;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 24px;
  background: rgba(0, 0, 0, 0.45);
}
.tbl-zoom {
  display: flex;
  flex-direction: column;
  width: min(1100px, 92vw);
  max-height: 86vh;
  border-radius: 12px;
  background: var(--el-bg-color);
  overflow: hidden;
}
.tz-h {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 10px 14px;
  border-bottom: 1px solid var(--dcs-border-color-light);
  font-size: 14px;
}
.tz-x {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  border: 0;
  border-radius: 4px;
  background: transparent;
  color: var(--dcs-text-secondary);
  cursor: pointer;

  &:hover {
    background: var(--el-fill-color-light);
  }
}
.tz-body {
  overflow: auto;
  padding: 12px;

  :deep(table) {
    border-collapse: collapse;
    width: 100%;
  }
  :deep(th),
  :deep(td) {
    padding: 6px 8px;
    border: 1px solid var(--dcs-border-color-light);
    font-size: 13px;
    text-align: left;
    white-space: nowrap;
  }
  :deep(th) {
    background: var(--el-fill-color-light);
    font-weight: 600;
  }
  /* 放大层 Teleport 到 body，正文 .md 作用域里的状态标签样式不跟过来（2026-12-11 审查 P2-1）：
     这里补一份同色标签；字号用 12px 令牌档，与正文 11px 差 1px，避免为视觉一致往基线加豁免。 */
  :deep(.cell-tag) {
    display: inline-block;
    padding: 0 7px;
    border-radius: 999px;
    font-size: 12px;
    line-height: 18px;
    white-space: nowrap;
  }
  :deep(.ct-ok) {
    color: var(--el-color-success);
    background: var(--el-color-success-light-9);
  }
  :deep(.ct-bad) {
    color: var(--el-color-danger);
    background: var(--el-color-danger-light-9);
  }
  :deep(.ct-mid) {
    color: var(--el-color-warning);
    background: var(--el-color-warning-light-9);
  }
  :deep(.ct-dim) {
    color: var(--dcs-text-secondary);
    background: var(--el-fill-color-light);
  }
}
@media (max-width: 480px) {
  .tbl-zoom-mask {
    padding: 12px;
  }
  .tbl-zoom {
    width: 96vw;
    max-height: 90vh;
  }
}
:deep(.file-ref) {
  color: var(--el-color-primary);
  text-decoration: underline dotted;
  cursor: pointer;

  &.is-missing {
    color: var(--dcs-text-secondary);
    text-decoration: line-through;
    cursor: not-allowed;
  }
}
:deep(.mermaid-src) {
  margin: 8px 0;
  padding: 10px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: 8px;
  background: var(--color-card, var(--el-bg-color));
  overflow-x: auto;

  svg {
    display: block;
    max-width: 100%;
    height: auto;
    margin: 0 auto;
  }
  &.is-err {
    border-color: var(--el-color-danger-light-5);
  }
  &.is-err::before {
    content: '图渲染失败，已保留源码';
    display: block;
    margin-bottom: 6px;
    color: var(--el-color-danger);
    font-size: 12px;
  }
}

.bub {
  /* 业务批5 Q5-乙（2026-10-13 拍板，业务点名参考 ZCode 答案区）：AI 回复撤白卡回归裸排——
     内容直接躺在消息区灰底上（业界 7 个同类产品 6 个里 5 个裸排，全展开随页滚）。
     历史：UI 专项批1 的白卡源于当时 5.3fh 批「裸文本无归属 3.5/10」，但灰底（第 1 层）
     +用户蓝气泡（第 3 层）的对比仍在，裸排不会回到「什么都白」；真实使用反馈优先于
     视觉席意见。表格/代码卡自带白壳（局部卡片感保留，cherry-studio 同款取向） */
  font-size: var(--dcs-answer-size, 14px);
  line-height: 1.75;
  color: var(--color-foreground, var(--dcs-text-primary));
  min-height: 1.75em;

  /* 批6-#2：中断回答徽标——工作面克制风（灰底细字+橙点），不抢正文注意力 */
  .cut-mark {
    margin-top: 8px;
    padding-top: 6px;
    border-top: 1px dashed var(--el-border-color, #dcdfe6);
    font-size: 12px;
    line-height: 1.5;
    color: var(--dcs-text-secondary, #909399);

    &::before {
      content: '';
      display: inline-block;
      width: 6px;
      height: 6px;
      border-radius: 50%;
      background: var(--el-color-warning, #e6a23c);
      margin-right: 6px;
      vertical-align: 1px;
    }
  }

  /* 带工具成功（g-ok）原为白卡绿描边——撤卡后描边载体没了，语义由状态行「已完成」
     胶囊+工具时间线完整表达，不再叠第三重视觉（class 保留作行为标记） */
  .stream {
    white-space: pre-wrap;
    word-break: break-word;

    /* Q16 流式期行内渲染（v-html 内容无 data-v，必须 :deep）——完整 .md 那套只服务完成态 */
    :deep(strong) {
      font-weight: 600;
      color: var(--dcs-text-primary);
    }
    :deep(code) {
      font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
      font-size: 12px;
      padding: 1px 4px;
      border-radius: 4px;
      background: var(--color-surface, var(--el-fill-color-light, #f5f5f5));
    }
    :deep(.dcs-link) {
      color: var(--color-ask-foreground, var(--el-color-primary));
      cursor: pointer;
      text-decoration: underline;
      text-underline-offset: 2px;
    }

    /* 原型 .dots（L183-186）：首 token 前三点波浪等待 */
    .dots {
      display: inline-flex;
      gap: 4px;
      margin-right: 6px;
      vertical-align: baseline;

      i {
        width: 7px;
        height: 7px;
        border-radius: 50%;
        background: var(--el-color-primary);
        animation: dcs-dt 1.2s ease infinite;

        &:nth-child(2) {
          animation-delay: 0.15s;
        }
        &:nth-child(3) {
          animation-delay: 0.3s;
        }
      }
    }
  }
  .cursor {
    /* 原型 L246：7×15 灰方块光标 */
    display: inline-block;
    width: 7px;
    height: 15px;
    vertical-align: -2px;
    border-radius: 1.5px;
    background: var(--dcs-text-primary);
    margin-left: 1px;
    animation: dcs-blink 0.9s steps(1) infinite;
  }
  :deep(.md) {
    p {
      margin: 0 0 8px;
      &:last-child {
        margin-bottom: 0;
      }
    }
    /* 批2-1 Q2-3（拍板 2026-10-10）：答案首行首个 strong 主色提级——扫读一眼抓住结论
       （如「**27** 项待办」）；只命中首段首个 strong，答案以列表/表格/标题开头时不亮（宁缺勿错） */
    p:first-child strong:first-of-type {
      color: var(--el-color-primary);
      font-size: 15px;
    }
    h4 {
      margin: 10px 0 6px;
      color: var(--dcs-text-primary);
      font-weight: 600;
      font-size: 17px;
      &:first-child {
        margin-top: 0;
      }
    }
    h5 {
      margin: 8px 0 5px;
      color: var(--dcs-text-primary);
      font-weight: 600;
      font-size: 16px;
      &:first-child {
        margin-top: 0;
      }
    }
    ul {
      margin: 0 0 8px;
      padding-left: 20px;
      li {
        margin: 3px 0;
      }
    }
    table {
      /* 表格优化（参考 ZCode markdown-table + EP 企业风）：宽度=内容最大宽（max-content，
       * 列永不被容器压缩——fit-content 会压列导致日期断行/长 ID 折三四行，视觉复核实锤）；
       * 窄表按内容收缩不再 width:100% 强拉空白；min 兜底两用——窄宿主铺满、宽宿主给
       * 2 列小表 480px 存在感；超宽表整体撑开由 .tbl-scroll 裁出横向滚动（逐列完整不折行） */
      width: max-content;
      min-width: min(100%, 480px);
      margin: 0;
      border-collapse: separate;
      border-spacing: 0;
      font-size: 12px;

      th,
      td {
        /* 业务批4 Q12 B 方案（cherry-studio 细线卡）：行底线 0.5px 更淡——去竖线只留
         * 发丝横线，白底干净；斑马纹同步撤（B+D：卡片化后靠细线分列已够，灰底条在
         * 窄气泡里显脏，open-webui/cherry 同款取向） */
        border-bottom: 0.5px solid var(--dcs-border-color-lighter);
        padding: 5px 10px;
        text-align: left;
        vertical-align: top;
        word-break: break-word;
        min-width: 3.5em;
        max-width: 26em;
      }
      th {
        background: var(--el-fill-color-light);
        color: var(--dcs-text-primary);
        font-weight: 600;
        white-space: nowrap;
        border-bottom: 1px solid var(--dcs-border-color);
        /* 表头吸顶（限高竖滚时代配套）：业务批5 Q5-乙 撤限高后 .tbl-scroll 不再竖滚，
           本规则无滚动锚=自然失效（表头随页滚，业界同款表现），保留无害——将来若恢复
           内滚形态（如全屏预览）可直接复用 */
        position: sticky;
        top: 0;
        z-index: 1;
      }
      /* 数字列（md.ts 探测挂 num）：右对齐+等宽数字，统计表个位可比（ZCode/GitHub 同款取向） */
      th.num,
      td.num {
        text-align: right;
        font-variant-numeric: tabular-nums;
      }
      /* 业务批4 Q12 撤斑马纹：hover 行高亮保留（工作面扫行定位刚需），底色条撤走 */
      tbody tr:hover {
        background: var(--el-fill-color);
      }
      tbody tr:last-child td {
        border-bottom: none;
      }
      /* 业务批4 Q12 ↓避让（窄屏）：<520px 长单元格单行省略+悬停原生 title 看全文
         （title 由 md.ts cell() 挂；宽屏保持自动换行不损失信息） */
      @media (max-width: 520px) {
        td > span {
          display: block;
          overflow: hidden;
          text-overflow: ellipsis;
          white-space: nowrap;
        }
      }
    }
    /* 批3 三组样式（.tbl/.dcs-link/.task-card）已上提组件根级 :deep——与思考块 .tk-b 共用 */
    blockquote {
      /* 原型 L430：主色浅蓝身份（左线 p8+底 p9+圆角） */
      margin: 6px 0;
      padding: 6px 12px;
      border-left: 3px solid var(--el-color-primary-light-5);
      border-radius: 4px;
      color: var(--dcs-text-secondary);
      background: var(--el-color-primary-light-9);
    }
    code {
      background: var(--el-fill-color-light);
      border-radius: 4px;
      padding: 1px 5px;
      font-size: 13px;
      font-family: ui-monospace, Menlo, Consolas, monospace;
    }
    /* 代码卡（批C：围栏=cc 容器+卡条语言名+复制钮，事件委托在宿主） */
    .cc {
      margin: 6px 0;
      border-radius: 8px;
      overflow: hidden;

      .cc-bar {
        display: flex;
        justify-content: space-between;
        align-items: center;
        padding: 4px 10px;
        background: rgba(255, 255, 255, 0.06);
        color: #aab3c5;
        font-size: 11px;
        font-family: ui-monospace, Menlo, Consolas, monospace;
      }
      .cc-copy {
        border: 1px solid rgba(255, 255, 255, 0.25);
        background: transparent;
        color: #e8ecf3;
        border-radius: 4px;
        padding: 1px 8px;
        font-size: 11px;
        cursor: pointer;

        &:hover {
          background: rgba(255, 255, 255, 0.12);
        }
      }
      pre {
        margin: 0;
        border-radius: 0;
      }
    }
    pre {
      background: #2b3648;
      color: #e8ecf3;
      border-radius: 8px;
      padding: 10px 12px;
      overflow-x: auto;
      margin: 6px 0;

      code {
        background: none;
        padding: 0;
        color: inherit;
      }
    }
  }
}
@keyframes dcs-blink {
  50% {
    opacity: 0;
  }
}
/* AU-35：恢复钮=主操作（EP 主蓝），逃生钮维持危险描边——视觉层级=恢复优先 */
.ec-recover {
  margin-left: 8px;
  border: 1px solid var(--el-color-primary, #409eff);
  background: var(--el-color-primary, #409eff);
  color: var(--app-primary-ink);
  border-radius: 6px;
  padding: 2px 10px;
  font-size: 12px;
  cursor: pointer;

  &:hover {
    background: var(--el-color-primary-light-3, #79bbff);
    border-color: var(--el-color-primary-light-3, #79bbff);
  }
}

.ec-escape {
  margin-left: 8px;
  border: 1px solid var(--dcs-color-danger-light-5, #f89898);
  background: none;
  color: var(--dcs-color-danger);
  border-radius: 6px;
  padding: 2px 10px;
  font-size: 12px;
  cursor: pointer;

  &:hover {
    background: var(--dcs-color-danger-light-9, #fef0f0);
  }
}
/* Q11（2026-11-25 钱包批）：额度用尽三行卡——原因 / 找谁 / 出路，行距压紧但三行不并成一句 */
.ec-quota {
  display: flex;
  flex-direction: column;
  gap: 3px;
}
/* Q4（2026-12-31）：当天免费额度用完专属三行卡——原因 / 为什么等没用 / 出路 */
.ec-qd {
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.ec-qd p {
  margin: 0;
}
.ec-qd__wait,
.ec-qd__way {
  color: var(--dcs-color-danger);
  opacity: 0.86;
}
.ec-qd .ec-recover:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.ec-quota p {
  margin: 0;
}
.ec-quota__why b {
  font-weight: 600;
}
.ec-quota__who,
.ec-quota__way {
  color: var(--dcs-color-danger);
  opacity: 0.86;
}
.ec-recover--inline {
  margin-left: 2px;
  padding: 1px 8px;
  font-size: 12px;
}
/* 2026-11-11 Q4-2：限流/鉴权类不给按钮，只给一句「接下来做什么」的灰字提示 */
.ec-note {
  margin-left: 8px;
  font-size: 12px;
  color: var(--dcs-text-secondary, #909399);
}
.ecard {
  /* Q7-B：硬错误不再铺整块红底——中性底 + 0.5px 浅红边 + 中性正文，红色只留描边/图标 */
  border: 0.5px solid var(--dcs-color-danger-light-5, #f89898);
  background: var(--el-bg-color);
  color: var(--dcs-text-regular);
  border-radius: 10px;
  padding: 9px 12px;
  font-size: 13px;
}
/* 外接知识库（二期之二 WP4-B）：降级 / 阻断提示复用 .ecard 形态，只改描边与底色 */
.kb-notice {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  overflow-wrap: anywhere;

  &.degraded {
    border-color: var(--el-color-warning-light-5, #f3d19e);
    background: var(--el-color-warning-light-9, #fdf6ec);
  }
  &.blocked {
    border-color: var(--dcs-color-danger-light-5, #f89898);
  }
}
.kb-empty {
  font-size: var(--dcs-font-base);
  line-height: 1.6;
  color: var(--dcs-text-secondary);
}
/* 2026-12-31 Q1：系统先查知识库状态行与回答尾注 */
.kb-presearch {
  font-size: var(--dcs-font-base);
  line-height: 1.6;
  color: var(--dcs-text-secondary);
  overflow-wrap: anywhere;
}
.kb-footnote {
  font-size: var(--dcs-font-xs);
  line-height: 1.6;
  color: var(--dcs-text-secondary);
  overflow-wrap: anywhere;
}
/* 业务批(1015) Q9：人话化错误的原始报错折叠——默认收起不吓人，展开可拷给排错 */
.ec-detail {
  margin-top: 6px;
  font-size: 12px;
  color: var(--dcs-text-secondary);

  summary {
    cursor: pointer;
    user-select: none;
    color: var(--el-color-info);
  }

  code {
    display: block;
    margin-top: 4px;
    padding: 6px 8px;
    border-radius: 6px;
    background: rgba(0, 0, 0, 0.04);
    word-break: break-all;
    white-space: pre-wrap;
    font-size: 11px;
    color: var(--dcs-text-secondary);
  }
}
.stop-note {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: var(--dcs-text-secondary);
  border: 1px dashed var(--dcs-border-color-light);
  border-radius: 10px;
  padding: 7px 10px;

  .sn-go {
    border: none;
    background: none;
    color: var(--el-color-primary);
    cursor: pointer;
    font-size: 12px;
    padding: 0;

    &:hover {
      text-decoration: underline;
    }
  }
  /* Q10 停止预期文案的补语（弱化不抢按钮） */
  .sn-hint {
    color: var(--dcs-text-placeholder);
    font-size: 12px;
  }
}
/* 尾部件（原型 fua：hover 显现操作行） */
.foot {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  align-items: center;
  padding: 1px 2px 0;
  opacity: 0;
  transition: opacity 0.15s;
  position: relative;
  font-size: 11px;
  color: var(--dcs-text-placeholder);
}
.dcs-turn:hover .foot,
.dcs-turn:focus-within .foot,
.foot:has(.fbpop),
.foot:has(.costpop) {
  opacity: 1;
}
/* AU-24 触屏适配：无 hover 能力的设备（手机/平板）操作行常显——否则复制/再问一次/赞踩永不可达 */
@media (hover: none) {
  .foot {
    opacity: 1;
  }
}
.fua-b {
  border: none;
  background: none;
  cursor: pointer;
  /* 2026-12-25 设计板 Q7：操作钮点击热区补到 32×32（原 1px 2px 内边距只够点中 16px 小图标） */
  min-width: 32px;
  min-height: 32px;
  padding: 0 4px;
  font-size: 13px;
  color: var(--dcs-text-secondary);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 8px;

  &:hover {
    color: var(--el-color-primary);
  }
  &.emj {
    font-size: 12px;
    line-height: 1;
  }
  &.on {
    color: var(--el-color-primary);
  }
}
/* star 收藏态=填充（描边→实心，Q2 ☆/⭐ 统一 star 本体） */
.fua-b.star.on :deep(svg) {
  fill: currentColor;
}
.fua-mem {
  margin-left: 10px;
  font-size: 11px;
  color: var(--dcs-text-placeholder);
  user-select: none;
  white-space: nowrap;
  display: inline-flex;
  align-items: center;
  gap: 4px;
}
.fua-time {
  margin-left: auto;
  font-size: 12px;
  color: var(--dcs-text-placeholder);
  font-variant-numeric: tabular-nums;
  user-select: none;
}
/* ckys3 解锁板题8：记忆已更新小卡（安静边框、淡底，不抢回答正文） */
.memcard {
  margin: 8px 0 2px;
  padding: 8px 12px;
  border: 1px dashed var(--dcs-border-color);
  border-radius: 8px;
  background: var(--el-fill-color-lighter);
  font-size: 12.5px;
  color: var(--dcs-text-secondary);
}
.memcard .mc-head {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-weight: 600;
  color: var(--dcs-text-primary);
  margin-right: 8px;
}
.memcard .mc-row {
  display: flex;
  align-items: baseline;
  gap: 6px;
  flex-wrap: wrap;
  margin-top: 4px;
}
.memcard .mc-from {
  color: var(--dcs-text-placeholder);
  text-decoration: line-through;
}
.memcard .mc-arrow {
  color: var(--dcs-text-placeholder);
}
.memcard .mc-to {
  color: var(--dcs-text-primary);
  font-weight: 600;
}
.memcard .mc-hint {
  font-size: 11.5px;
  color: var(--dcs-text-placeholder);
}
.fua-t {
  margin-left: auto;
  font-size: 11px;
  color: var(--dcs-text-placeholder);
  font-variant-numeric: tabular-nums;
  user-select: none;
  white-space: nowrap;
}

/* 仅在有用量时将消耗、记忆和时间靠右成组。明细弹层仍用整条 .foot 定位。 */
.foot-meta {
  display: contents;
}
.foot.has-cost {
  row-gap: 2px;

  .foot-meta {
    margin-left: auto;
    display: flex;
    align-items: center;
    justify-content: flex-end;
    flex-wrap: wrap;
    column-gap: 12px;
    max-width: 100%;
  }
  .fua-mem,
  .fua-time {
    margin-left: 0;
    flex: none;
  }
  .fua-mem {
    max-width: 100%;
    white-space: normal;
  }
}
.cost-host {
  display: flex;
  flex: none;
}
.fua-cost {
  border: none;
  background: none;
  padding: 0;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  min-height: 32px;
  margin-left: 0;
  font: inherit;
  font-size: 12px;
  line-height: 18px;
  font-variant-numeric: tabular-nums;
  border-radius: var(--dcs-radius-md);
}
.fua-cost:focus-visible {
  outline: 2px solid var(--dcs-text-regular);
  outline-offset: 1px;
}
.cost-box {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 26px;
  padding: 0 6px;
  border-radius: var(--dcs-radius-md);
  color: var(--dcs-text-placeholder);
}
.cost-words {
  display: inline-flex;
  align-items: baseline;
  gap: 4px;
}
.cost-value {
  font-size: 13px;
  font-weight: 600;
  color: var(--dcs-text-regular);
}
.cost-arrow {
  transition: transform 0.15s;
}
.fua-cost:is(:hover, :focus-visible, [aria-expanded='true']) {
  .cost-box {
    background: var(--el-fill-color);
  }
  .cost-value {
    color: var(--dcs-text-primary);
  }
}
.fua-cost[aria-expanded='true'] .cost-arrow {
  transform: rotate(180deg);
}
.costpop {
  position: absolute;
  right: 0;
  bottom: calc(100% + 6px);
  max-width: 100%;
  background: var(--el-bg-color);
  border: 1px solid var(--dcs-border-color);
  border-radius: var(--dcs-radius-md);
  box-shadow: var(--el-box-shadow-light);
  padding: 10px 12px;
  width: 264px;
  z-index: 35;
  font-size: 12px;
  color: var(--dcs-text-regular);

  b {
    font-size: 13px;
    color: var(--dcs-text-primary);
  }
  .cr {
    display: flex;
    justify-content: space-between;
    gap: 12px;
    padding: 3px 0;
    font-variant-numeric: tabular-nums;

    span:first-child {
      color: var(--dcs-text-secondary);
    }
  }
  .cn {
    margin: 6px 0 0;
    font-size: 12px;
    line-height: 1.5;
    color: var(--dcs-text-placeholder);
  }
}
/* 窄屏只收紧留白，保留操作按钮的点击范围。 */
@media (max-width: 640px) {
  .foot.has-cost {
    column-gap: 0;
    padding-inline: 0;

    .foot-meta {
      column-gap: 6px;
    }
    .foot-meta.has-mem {
      width: 100%;
    }
    .fua-mem {
      margin-left: auto;
    }
  }
  .cost-box {
    padding: 0;
    gap: 2px;
  }
  .cost-words {
    gap: 2px;
    font-family: Arial, 'Microsoft YaHei', sans-serif;
  }
  .cost-value {
    font-size: 12px;
  }
}

/* 👎 问卷（原型 fbpop：236px，锚在踩钮上方） */
.fb-host {
  position: relative;
  display: flex;
}
.fbpop {
  position: absolute;
  right: 0;
  top: -6px;
  transform: translateY(-100%);
  background: var(--color-card, var(--el-bg-color));
  border: 1px solid var(--color-border, var(--dcs-border-color));
  border-radius: 10px;
  box-shadow: var(--el-box-shadow-light);
  padding: 10px 12px;
  width: 236px;
  z-index: 35;
  font-size: 12px;
  color: var(--dcs-text-regular);

  b {
    font-size: 13px;
    color: var(--dcs-text-primary);
  }
  .fr {
    display: flex;
    gap: 6px;
    align-items: center;
    padding: 3px 0;
    cursor: pointer;
    margin-top: 2px;

    input {
      accent-color: var(--el-color-primary);
    }
  }
  textarea {
    width: 100%;
    border: 1px solid var(--dcs-border-color-light);
    border-radius: 6px;
    font: inherit;
    font-size: 12px;
    padding: 4px 6px;
    margin-top: 6px;
    resize: none;
    height: 38px;
    outline: none;
    background: transparent;
    color: var(--dcs-text-regular);
  }
  .fb-btns {
    display: flex;
    justify-content: flex-end;
    gap: 6px;
    margin-top: 8px;

    button {
      border-radius: 6px;
      padding: 3px 10px;
      font-size: 12px;
      cursor: pointer;
      border: 1px solid var(--dcs-border-color-light);
      background: var(--el-bg-color);
      color: var(--dcs-text-regular);

      &:hover {
        border-color: var(--el-color-primary-light-5);
      }
    }
    .fb-go {
      background: var(--el-color-primary);
      border-color: var(--el-color-primary);
      color: var(--app-primary-ink);
    }
  }
}

/* 来源折叠条（原型 srcbar/srclist） */
.srcwrap {
  display: flex;
  flex-direction: column;
}
.srcbar {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--dcs-text-secondary);
  border: 1px solid var(--dcs-border-color);
  background: var(--color-card, var(--el-bg-color));
  border-radius: 999px;
  padding: 2px 12px 2px 10px;
  cursor: pointer;
  width: fit-content;

  &:hover {
    border-color: var(--el-color-primary);
    color: var(--el-color-primary);
  }
}
.srclist {
  /* 原型 L781-785：单个边框盒内平铺条目（非逐条成卡） */
  margin-top: 6px;
  display: flex;
  flex-direction: column;
  border: 1px solid var(--dcs-border-color);
  border-radius: 10px;
  padding: 6px 12px;

  .srcitem {
    padding: 7px 0;
    font-size: 12px;
    color: var(--dcs-text-regular);
    line-height: 1.6;

    & + .srcitem {
      border-top: 1px solid var(--dcs-border-color-lighter);
    }
  }

  .srcitem b {
    color: var(--el-color-primary);
    font-weight: 600;
  }
  .srcmeta {
    color: var(--dcs-text-placeholder);
    margin-left: 6px;
    font-size: 11px;
  }
  .srcexcerpt {
    color: var(--dcs-text-secondary);
    margin: 1px 0 5px;
    word-break: break-all;
  }
}

/* 追问 chips（原型 fu；UI 专项批1：间距上提 14px 与答案脱开（评审 10px 偏紧）+对比度提到正文灰） */
.fu {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 14px;
  padding: 0 2px;

  .chip {
    height: 28px;
    font-size: 12px;
    background: var(--el-bg-color);
    border: 1px solid var(--dcs-border-color-light);
    color: var(--dcs-text-regular);
    border-radius: 999px;
    padding: 0 13px;
    cursor: pointer;
    transition: 0.15s;

    &:hover {
      color: var(--el-color-primary);
      border-color: var(--el-color-primary-light-5);
      background: var(--el-color-primary-light-9);
    }
  }
}
/* 业务批(1015) Q6：联网搜索来源卡（cherry-studio/LobeChat 同款"底部折叠来源条"形态）
   2026-11-09 改回 ZCode 口径后只剩"真网页来源"一种，分组/只看被引用的样式一并删除 */
.src-row {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  text-align: left;
  padding: 6px 6px;
  border: 1px solid transparent;
  border-radius: 8px;
  background: none;
  cursor: pointer;
  font-size: 12px;
  color: var(--dcs-text-regular);

  &:hover,
  &.hot {
    background: var(--el-color-primary-light-9);
    border-color: var(--el-color-primary-light-7);
  }
  b {
    flex: none;
    color: var(--el-color-primary);
    font-weight: 600;
  }
  .src-fav {
    flex: none;
    width: 16px;
    height: 16px;
    border-radius: 4px;
    background: var(--el-color-primary-light-9);
    color: var(--el-color-primary);
    font-size: 10px;
    font-weight: 700;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    overflow: hidden;

    .src-favimg {
      width: 100%;
      height: 100%;
      object-fit: contain;
      display: block;
    }
  }
  .src-main {
    min-width: 0;
    display: flex;
    flex-direction: column;
  }
  .src-t {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .src-m {
    font-size: 11px;
    color: var(--dcs-text-placeholder);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
}
.cite-note {
  font-size: 11px;
  color: var(--dcs-text-secondary);
  padding-top: 6px;
  line-height: 1.4;
}
/* Q6 丙：正文里的 [n] —— 与来源列表互相跳转的锚点 */
:deep(.refn) {
  color: var(--el-color-primary);
  cursor: pointer;
  padding: 0 1px;
  border-radius: 3px;
  font-variant-numeric: tabular-nums;

  &:hover,
  &.hot {
    background: var(--el-color-primary-light-8);
  }
}
@media (prefers-reduced-motion: reduce) {
  .spin,
  .cursor,
  .tk-t.run,
  /* 2026-11-09 代码席 P2：Q1 新加的像素轨道也是无限动画，系统开了「减少动态效果」
     就该停——被它替换掉的 .spin 原本在这张名单里，不补等于无障碍退让能力回退 */
  .px i {
    animation: none;
  }
}
</style>

<style lang="scss">
/* 业务批(1015) Q5：生成汇报弹层 el-popover 内容——teleport 到 body，scoped 样式够不到，
 * 独立非 scoped 块（popper-class 锚定）；卡片语言与 .fbpop 同款 */
.dcs-rep-pop {
  .rep-inner {
    display: flex;
    flex-direction: column;
    gap: 6px;
    font-size: 13px;

    b {
      font-size: 13px;
      color: var(--dcs-text-primary, #303133);
    }
    .rep-row {
      display: flex;
      align-items: center;
      gap: 6px;
      width: 100%;
      border: 1px solid var(--el-border-color-lighter, #ebeef5);
      background: var(--color-surface, var(--el-fill-color-light, #f5f5f5));
      color: var(--el-text-color-regular, #606266);
      border-radius: 8px;
      padding: 6px 10px;
      cursor: pointer;
      font-size: 12px;
      text-align: left;

      &:hover:not(:disabled) {
        border-color: var(--el-color-primary-light-5, #a0cfff);
        color: var(--el-color-primary, #409eff);
      }
      &:disabled {
        opacity: 0.55;
        cursor: not-allowed;
      }
    }
  }
}
</style>
