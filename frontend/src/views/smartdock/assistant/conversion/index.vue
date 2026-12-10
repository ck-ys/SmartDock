<template>
  <div class="cv-page">
    <header class="cv-head">
      <div class="cv-title">
        <h2>文档转换</h2>
        <span class="cv-tag" :class="tone">{{ ov?.statusText ?? '加载中' }}</span>
        <span v-if="ov && !ov.queueHealthy" class="cv-tag warn">门铃降级为数据库轮询</span>
      </div>
      <div class="cv-actions">
        <el-button
          v-hasPermi="['smartdock:conversion:manage']"
          :disabled="!ov || !ov.enabled || saving"
          @click="togglePause"
        >
          {{ ov?.paused ? '恢复接单' : '暂停接单' }}
        </el-button>
        <el-button :loading="manualLoading" @click="refresh">刷新</el-button>
      </div>
    </header>

    <p v-if="error" class="cv-error">{{ error }}</p>

    <template v-if="ov">
      <p v-if="!ov.enabled" class="cv-hint">
        文档转换默认关闭。管理员按部署文档起转换工人、并把 <code>assistant.conversion.enabled</code>
        打开后，这里才会显示运行池；服务端不会自动装 Docker、也不会自动拉镜像。
      </p>

      <section class="cv-stats">
        <div class="cv-stat">
          <span class="cv-label">运行池</span>
          <strong>{{ ov.workers.length }} / 2</strong>
          <span class="cv-sub">在线工人</span>
        </div>
        <div class="cv-stat">
          <span class="cv-label">排队</span>
          <strong>{{ ov.queued }}</strong>
          <span class="cv-sub">最久等 {{ ov.oldestQueuedSeconds }} 秒</span>
        </div>
        <div class="cv-stat">
          <span class="cv-label">今日完成</span>
          <strong>{{ ov.doneToday }}</strong>
          <span class="cv-sub">失败 {{ ov.failedToday }} · 死信 {{ ov.deadLetters }}</span>
        </div>
        <div class="cv-stat">
          <span class="cv-label">平均耗时</span>
          <strong>{{ shortMs(ov.avgDurationMs) }}</strong>
          <span class="cv-sub">p95 {{ shortMs(ov.p95DurationMs) }}</span>
        </div>
      </section>

      <section class="cv-block">
        <h3>运行池 <span class="cv-count">{{ ov.workers.length }} / 2</span></h3>
        <p v-if="!ov.workers.length" class="cv-empty">
          没有工人心跳。检查是否按部署文档起了 <code>--profile conversion</code> 的工人；
          这里不会替你启动容器。
        </p>
        <div v-else class="cv-workers">
          <article v-for="w in ov.workers" :key="w.workerId" class="cv-worker">
            <div class="cv-worker-head">
              <strong>{{ w.workerId }}</strong>
              <span class="cv-tag" :class="w.status === 'BUSY' ? 'busy' : 'idle'">
                {{ w.status === 'BUSY' ? '转换中' : '空闲' }}
              </span>
            </div>
            <p class="cv-worker-meta">
              内存 {{ w.memUsedMb ?? 0 }} MB / 3 GB · CPU {{ w.cpuPercent ?? 0 }}% · 心跳
              {{ w.heartbeatAgeSeconds }} 秒前
            </p>
            <p class="cv-worker-meta">
              <template v-if="w.currentTaskId">当前任务 #{{ w.currentTaskId }} · {{ w.message || '—' }}</template>
              <template v-else>当前无任务 · 今日完成 {{ w.doneToday }} 件</template>
            </p>
          </article>
        </div>
      </section>

      <section class="cv-block">
        <h3>队列通道</h3>
        <div class="cv-channel">
          <span class="cv-channel-name">{{ ov.provider }}（当前）</span>
          <span class="cv-sub">
            任务单在数据库；队列只负责敲门。切换通道要改配置并重启后端，进行中的任务不受影响，
            没处理的消息由 5 秒补扫捡起。
          </span>
        </div>
      </section>

      <section class="cv-block">
        <h3>最近任务</h3>
        <el-table class="cv-table" :data="ov.tasks" size="small" empty-text="还没有转换任务">
          <el-table-column label="时间" width="104">
            <template #default="{ row }">{{ clock(row.createTime) }}</template>
          </el-table-column>
          <el-table-column label="用户" width="100">
            <template #default="{ row }">用户 #{{ row.userId ?? '—' }}</template>
          </el-table-column>
          <el-table-column label="文件" min-width="220">
            <template #default="{ row }">
              <div class="cv-file">{{ row.sourceName }}</div>
              <div class="cv-sub">{{ row.sourcePath }}</div>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="120">
            <template #default="{ row }">
              <span class="cv-tag" :class="taskTone(row.status)">{{ row.statusText }}</span>
              <span v-if="row.status === 'QUEUED' && row.attempts > 0" class="cv-sub">
                第 {{ row.attempts + 1 }} 次
              </span>
            </template>
          </el-table-column>
          <el-table-column label="耗时" width="90">
            <template #default="{ row }">{{ row.durationMs == null ? '—' : shortMs(row.durationMs) }}</template>
          </el-table-column>
          <el-table-column label="说明" min-width="180">
            <template #default="{ row }">
              <span v-if="row.errorMessage" class="cv-error-text">{{ row.errorMessage }}</span>
              <span v-else-if="row.resultPath" class="cv-sub">结果：{{ row.resultPath }}</span>
              <span v-else class="cv-sub">—</span>
            </template>
          </el-table-column>
          <!-- 操作列钉在最右（第二轮多审代 m4 席 P2-5）：手机上表格横向滚动，不钉的话「重试 / 取消」要滚到头才看得见 -->
          <el-table-column label="操作" width="120" fixed="right">
            <template #default="{ row }">
              <el-button
                v-if="row.status === 'FAILED'"
                v-hasPermi="['smartdock:conversion:manage']"
                link
                type="primary"
                @click="retry(row.id)"
              >
                重试
              </el-button>
              <el-button
                v-else-if="row.status === 'QUEUED'"
                v-hasPermi="['smartdock:conversion:manage']"
                link
                type="danger"
                @click="cancel(row.id)"
              >
                取消
              </el-button>
              <span v-else class="cv-sub">—</span>
            </template>
          </el-table-column>
        </el-table>
        <!-- 手机档（≤900px）不横滑：一条任务一张卡，时间 / 用户 / 耗时 / 说明 / 操作都在卡里看全（Q2-1） -->
        <p v-if="!ov.tasks.length" class="cv-empty cv-cards">还没有转换任务</p>
        <div v-else class="cv-cards">
          <article v-for="row in ov.tasks" :key="row.id" class="cv-card">
            <div class="cv-card-head">
              <div class="cv-card-file">
                <div class="cv-file">{{ row.sourceName }}</div>
                <div class="cv-sub">{{ row.sourcePath }}</div>
              </div>
              <span class="cv-tag" :class="taskTone(row.status)">{{ row.statusText }}</span>
            </div>
            <div class="cv-card-meta">
              <span><em>时间</em>{{ clock(row.createTime) }}</span>
              <span><em>用户</em>#{{ row.userId ?? '—' }}</span>
              <span><em>耗时</em>{{ row.durationMs == null ? '—' : shortMs(row.durationMs) }}</span>
              <span v-if="row.status === 'QUEUED' && row.attempts > 0"><em>重试</em>第 {{ row.attempts + 1 }} 次</span>
            </div>
            <p v-if="row.errorMessage" class="cv-card-note cv-error-text">{{ row.errorMessage }}</p>
            <p v-else-if="row.resultPath" class="cv-card-note cv-sub">结果：{{ row.resultPath }}</p>
            <div v-if="row.status === 'FAILED' || row.status === 'QUEUED'" class="cv-card-actions">
              <el-button
                v-if="row.status === 'FAILED'"
                v-hasPermi="['smartdock:conversion:manage']"
                link
                type="primary"
                @click="retry(row.id)"
              >
                重试
              </el-button>
              <el-button
                v-else
                v-hasPermi="['smartdock:conversion:manage']"
                link
                type="danger"
                @click="cancel(row.id)"
              >
                取消
              </el-button>
            </div>
          </article>
        </div>
      </section>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import {
  adminCancelConversion,
  adminRetryConversion,
  getConversionOverview,
  setConversionPaused,
  type ConversionAdminVo
} from '@/api/smartdock/assistant/conversion';
import { fileErrorMessage } from '@/api/smartdock/assistant/fileErrorMessage';
import { isBusinessErrorCode } from '@/utils/businessError';

const ov = ref<ConversionAdminVo | null>(null);
/** 只在手动点「刷新」时转圈：5 秒一轮的自动刷新也转的话，按钮会规律地闪 */
const manualLoading = ref(false);
const saving = ref(false);
const error = ref('');
let timer: ReturnType<typeof setInterval> | null = null;

const tone = computed(() => {
  switch (ov.value?.status) {
    case 'RUNNING':
      return 'ok';
    case 'PAUSED':
    case 'SLOW':
      return 'warn';
    case 'NO_WORKER':
      return 'bad';
    default:
      return 'muted';
  }
});

function taskTone(status: string): string {
  if (status === 'DONE') return 'ok';
  if (status === 'FAILED') return 'bad';
  if (status === 'RUNNING') return 'busy';
  if (status === 'QUEUED') return 'warn';
  return 'muted';
}

function shortMs(ms: number | null | undefined): string {
  if (ms == null || ms <= 0) return '—';
  return ms >= 1000 ? `${(ms / 1000).toFixed(1)}s` : `${ms}ms`;
}

/** 今天的任务只写「时:分」；不是今天的在前面带上「月-日」——昨天的失败任务和今天的同一时刻长得一样，排障会看串 */
function clock(ts: number | null): string {
  if (!ts) return '—';
  const d = new Date(ts);
  const hm = `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`;
  const today = new Date();
  const sameDay =
    d.getFullYear() === today.getFullYear() && d.getMonth() === today.getMonth() && d.getDate() === today.getDate();
  return sameDay ? hm : `${d.getMonth() + 1}-${String(d.getDate()).padStart(2, '0')} ${hm}`;
}

function startPolling() {
  stopPolling();
  timer = setInterval(() => void load(), 5000);
}

function stopPolling() {
  if (timer) clearInterval(timer);
  timer = null;
}

async function load(manual = false) {
  if (manual) {
    manualLoading.value = true;
  }
  try {
    ov.value = await getConversionOverview();
    error.value = '';
  } catch (e) {
    if (isBusinessErrorCode(e, 401)) {
      // 登录过期 / 被顶号：停表，别拿失效的令牌每 5 秒打一次；手动点「刷新」会重新起
      stopPolling();
    }
    // 这个接口是静默通道（每 5 秒一轮，不该弹红条），失败原因由页面自己写出来：
    // 业务错误的后端原话在 message 上，真实 HTTP 错误的在响应体里——直接读 e.message 可能是英文
    error.value = await fileErrorMessage(e, '管理数据加载失败');
  } finally {
    manualLoading.value = false;
  }
}

/** 手动刷新：也负责把停掉的轮询重新起起来 */
async function refresh() {
  startPolling();
  await load(true);
}

async function togglePause() {
  if (!ov.value) return;
  const toPaused = !ov.value.paused;
  saving.value = true;
  try {
    await setConversionPaused(toPaused);
    ElMessage.success(toPaused ? '已暂停接单' : '已恢复接单');
    await load();
  } catch (e) {
    // 这个接口是静默通道（每 5 秒一轮的页面不该弹全局红条）——request 层不弹，失败就得这里自己说一句。
    // 第三轮多审 hy4fh P2-1：原来这里是空的，失败时按钮转一下圈就没了，管理员以为已经暂停、其实还在接单。
    // 业务错误的后端原话在 message 上，真实 HTTP 错误的在响应体里
    ElMessage.error(await fileErrorMessage(e, toPaused ? '暂停没成功，请稍后再试' : '恢复没成功，请稍后再试'));
  } finally {
    saving.value = false;
  }
}

async function retry(id: number) {
  try {
    await adminRetryConversion(id);
    ElMessage.success('已重新排队');
    await load();
  } catch {
    // 这两个接口不是静默通道：失败提示由 request 层统一弹（后端人话）；这里再弹一遍会双弹
  }
}

async function cancel(id: number) {
  // 排队中的任务点一下「取消」就作废了：先问一句（第二轮多审代 m4 席 P2-4 留下的一半）。
  // 这里的动作本身就是「取消」，所以两个按钮不能叫「取消 / 取消」：确认键写明「取消这一单」，退出键是「先不取消」
  try {
    await ElMessageBox.confirm('取消这条排队中的转换？取消后这一单不再执行，需要的话重新提交。', '取消这一单？', {
      confirmButtonText: '取消这一单',
      cancelButtonText: '先不取消',
      type: 'warning'
    });
  } catch {
    return; // 点了「先不取消」或关掉确认框：什么都不做
  }
  try {
    await adminCancelConversion(id);
    ElMessage.success('已取消');
    await load();
  } catch {
    // 同 retry：失败提示由 request 层统一弹
  }
}

onMounted(() => {
  void load();
  startPolling();
});

onBeforeUnmount(() => {
  stopPolling();
});
</script>

<style scoped lang="scss">
/* 状态色跟着主题翻转：亮色是深字浅底，深色换成亮字深底（第二轮多审代 m4 席 P1-2）。
   写死的浅色 hex 在深色主题下不跟着变——错误文字对深底的对比度只有 2.8:1，几乎看不清。
   两套都按「字 / 底」算过对比度：亮色 5.07–6.19，深色 8.10–9.55（都要 ≥ 4.5） */
.cv-page {
  --cv-ok-fg: #18794e;
  --cv-ok-bd: #b6e2c8;
  --cv-ok-bg: #f0faf4;
  --cv-warn-fg: #8a5a00;
  --cv-warn-bd: #ecd6a6;
  --cv-warn-bg: #fdf8e9;
  --cv-bad-fg: #b42318;
  --cv-bad-bd: #f3c0bb;
  --cv-bad-bg: #fdf2f1;
  --cv-busy-fg: #1d4ed8;
  --cv-busy-bd: #c5d7f8;
  --cv-busy-bg: #f2f6ff;
  --cv-err-fg: #b42318;
  padding: 16px 20px 40px;
  color: var(--dcs-text-primary);
}

html.dark .cv-page {
  --cv-ok-fg: #6ee7a8;
  --cv-ok-bd: #2b5a44;
  --cv-ok-bg: #0f2e1f;
  --cv-warn-fg: #f5c66b;
  --cv-warn-bd: #6b5424;
  --cv-warn-bg: #2f2712;
  --cv-bad-fg: #ff9a92;
  --cv-bad-bd: #6e2b26;
  --cv-bad-bg: #341614;
  --cv-busy-fg: #9db9ff;
  --cv-busy-bd: #2c4470;
  --cv-busy-bg: #141f3a;
  --cv-err-fg: #ff9a92;
}

.cv-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 14px;

  h2 {
    margin: 0;
    font-size: var(--dcs-font-2xl);
    font-weight: 600;
  }
}

.cv-title {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.cv-tag {
  display: inline-flex;
  align-items: center;
  flex: none;
  white-space: nowrap;
  height: 20px;
  padding: 0 8px;
  border-radius: 4px;
  border: 1px solid var(--dcs-border-color);
  font-size: var(--dcs-font-sm);
  color: var(--dcs-text-regular);

  &.ok {
    color: var(--cv-ok-fg);
    border-color: var(--cv-ok-bd);
    background: var(--cv-ok-bg);
  }
  &.warn {
    color: var(--cv-warn-fg);
    border-color: var(--cv-warn-bd);
    background: var(--cv-warn-bg);
  }
  &.bad {
    color: var(--cv-bad-fg);
    border-color: var(--cv-bad-bd);
    background: var(--cv-bad-bg);
  }
  &.busy {
    color: var(--cv-busy-fg);
    border-color: var(--cv-busy-bd);
    background: var(--cv-busy-bg);
  }
  &.idle,
  &.muted {
    color: var(--dcs-text-regular);
    background: var(--dcs-bg-fill-light);
  }
}

.cv-actions {
  display: flex;
  gap: 8px;
}

.cv-hint,
.cv-empty,
.cv-sub {
  font-size: var(--dcs-font-sm);
  color: var(--dcs-text-secondary);
  line-height: 1.7;
}

.cv-error {
  color: var(--cv-err-fg);
  font-size: var(--dcs-font-base);
}

.cv-stats {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px;
  margin-bottom: 16px;
}

.cv-stat {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 12px 14px;
  border: 1px solid var(--dcs-border-color);
  border-radius: 8px;
  background: var(--dcs-bg-card);

  strong {
    font-size: var(--dcs-font-2xl);
    font-weight: 600;
  }
}

.cv-label {
  font-size: var(--dcs-font-sm);
  color: var(--dcs-text-secondary);
}

.cv-block {
  margin-bottom: 18px;

  h3 {
    display: flex;
    align-items: center;
    gap: 8px;
    margin: 0 0 8px;
    font-size: var(--dcs-font-lg);
    font-weight: 600;
  }
}

.cv-count {
  font-size: var(--dcs-font-sm);
  color: var(--dcs-text-secondary);
  font-weight: 400;
}

.cv-workers {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

.cv-worker {
  padding: 12px 14px;
  border: 1px solid var(--dcs-border-color);
  border-radius: 8px;
  background: var(--dcs-bg-card);
}

.cv-worker-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 6px;
}

.cv-worker-meta {
  margin: 0;
  font-size: var(--dcs-font-sm);
  color: var(--dcs-text-regular);
  line-height: 1.7;
}

.cv-channel {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 12px 14px;
  border: 1px solid var(--dcs-border-color);
  border-radius: 8px;
  background: var(--dcs-bg-card);
}

.cv-channel-name {
  font-size: var(--dcs-font-base);
  font-weight: 500;
}

.cv-file {
  font-size: var(--dcs-font-base);
}

.cv-error-text {
  font-size: var(--dcs-font-sm);
  color: var(--cv-err-fg);
}

/* 手机档任务卡（Q2-1）：桌面显示表格，≤900px 换成卡片列表，避免横向滚动 */
.cv-cards {
  display: none;
}

.cv-card {
  padding: 12px 14px;
  border: 1px solid var(--dcs-border-color);
  border-radius: 8px;
  background: var(--dcs-bg-card);

  & + & {
    margin-top: 10px;
  }
}

.cv-card-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 8px;
}

.cv-card-file {
  min-width: 0;

  .cv-file,
  .cv-sub {
    overflow-wrap: anywhere;
  }
}

.cv-card-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 14px;
  font-size: var(--dcs-font-sm);
  color: var(--dcs-text-regular);
  line-height: 1.7;

  em {
    margin-right: 4px;
    font-style: normal;
    color: var(--dcs-text-secondary);
  }
}

.cv-card-note {
  margin: 6px 0 0;
  overflow-wrap: anywhere;
}

.cv-card-actions {
  display: flex;
  justify-content: flex-end;
  gap: 4px;
  margin-top: 6px;
}

code {
  padding: 0 4px;
  border-radius: 4px;
  background: var(--dcs-bg-fill-light);
  font-size: var(--dcs-font-sm);
}

@media (max-width: 900px) {
  .cv-stats {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .cv-workers {
    grid-template-columns: minmax(0, 1fr);
  }
  .cv-table {
    display: none;
  }
  .cv-cards {
    display: block;
  }
}
</style>
