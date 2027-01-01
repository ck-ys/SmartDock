<template>
  <div class="dcs-ops-page risk-rules">
    <OperationsPageHeader
      title="规则配置"
      subtitle="按事件类型配置单次分值、统计窗口与 L1-L4 阈值；累计分达到阈值即定级，阈值须逐级递增。"
      eyebrow="风控与审计"
    >
      <template #actions>
        <el-button :icon="Refresh" @click="loadRules">刷新</el-button>
        <el-button v-hasPermi="['smartdock:risk:rule:edit']" type="primary" :icon="Plus" @click="openAdd">新增规则</el-button>
      </template>
    </OperationsPageHeader>

    <el-card shadow="never" class="risk-list-card">
      <el-alert type="info" :closable="false" class="mb-3" show-icon title="计分规则说明">
        <div class="rule-guide">
          <p>单次分值=该事件每发生一次贡献的分；累计到窗口内上限后按 L1→L4 阈值逐级定风险（阈值须递增）。</p>
          <p>窗口(分钟)=该事件类型的计数窗口；全局汇总策略行是全部事件总分的聚合窗口（兜底定级）。</p>
        </div>
      </el-alert>

      <div v-if="!isMobile" class="dcs-ops-table-wrap">
        <el-table v-loading="loading" :data="rules" class="ui-table risk-table" :row-class-name="rowClassName">
          <el-table-column label="事件类型" min-width="140">
            <template #default="{ row }">
              <span v-if="row._dirty" class="dirty-dot" title="有未保存的修改"></span>
              <span class="ui-pill ui-pill--muted">{{ riskRuleEventTypeText(row.eventType, row.ruleScope) }}</span>
              <div class="rule-scope">{{ riskRuleScopeText(row.ruleScope) }}</div>
            </template>
          </el-table-column>
          <el-table-column label="说明" min-width="180" show-overflow-tooltip>
            <template #default="{ row }">{{ riskRuleDescriptionText(row.description, row.ruleScope) }}</template>
          </el-table-column>

          <el-table-column label="单次分值" width="110" align="center">
            <template #default="{ row }">
              <span v-if="row.ruleScope === 'GLOBAL'" class="rule-na">不适用</span>
              <el-input-number v-else v-model="row.weight" :min="1" :max="20" :controls="false" class="cell-w-72" @change="markDirty(row)" />
            </template>
          </el-table-column>

          <el-table-column label="窗口(分钟)" width="120" align="center">
            <template #default="{ row }">
              <el-input-number v-model="row.windowMinutes" :min="1" :max="10080" :controls="false" class="cell-w-82" @change="markDirty(row)" />
            </template>
          </el-table-column>

          <el-table-column v-for="f in ['thresholdL1', 'thresholdL2', 'thresholdL3', 'thresholdL4']" :key="f" :width="82" align="center">
            <template #header>
              <span>L{{ f.slice(-1) }}<HelpHint :content="'累计分达到该值触发 L' + f.slice(-1) + ' 风险级，须大于前一级阈值'" /></span>
            </template>
            <template #default="{ row }">
              <!-- placeholder 显示前级阈值, 直观传达递增约束(K3 P2-1) -->
              <el-input-number
                v-model="row[f]"
                :min="1"
                :max="100"
                :controls="false"
                :placeholder="f === 'thresholdL1' ? '≥1' : '> ' + (row['thresholdL' + (Number(f.slice(-1)) - 1)] ?? '—')"
                class="cell-w-64"
                :class="{ 'threshold-error': !!thresholdError(row) }"
                @change="markDirty(row)"
              />
            </template>
          </el-table-column>

          <el-table-column label="启用" width="100" align="center">
            <template #default="{ row }">
              <button
                type="button"
                class="ui-pill rule-toggle"
                :class="row.enabled === '1' ? 'ui-pill--pos' : 'ui-pill--muted'"
                :disabled="row._toggling"
                :aria-label="row.enabled === '1' ? '停用规则' : '启用规则'"
                @click="onToggleEnabled(row, row.enabled === '1' ? '0' : '1')"
              >
                {{ row.enabled === '1' ? '已启用' : '已停用' }}
              </button>
            </template>
          </el-table-column>

          <el-table-column label="操作" width="150" align="center" fixed="right">
            <template #default="{ row }">
              <el-tooltip v-if="thresholdError(row)" :content="thresholdError(row)" placement="top">
                <el-icon class="threshold-warn"><WarningFilled /></el-icon>
              </el-tooltip>
              <el-button
                v-hasPermi="['smartdock:risk:rule:edit']"
                :type="row._dirty ? 'primary' : 'default'"
                link
                :disabled="!row._dirty || !!thresholdError(row)"
                :loading="row._saving"
                @click="onSave(row)"
                >保存</el-button
              >
              <el-button v-if="row.ruleScope !== 'GLOBAL'" v-hasPermi="['smartdock:risk:rule:edit']" type="danger" link @click="onDelete(row)">
                删除
              </el-button>
            </template>
          </el-table-column>
          <template #empty>
            <div class="ui-empty">
              <p class="ui-empty__title">暂无风控规则</p>
              <p class="ui-empty__hint">新增规则后，命中事件会按分值累计并逐级定风险</p>
            </div>
          </template>
        </el-table>
      </div>

      <!-- 2026-12-27 M390-02：手机档固定操作列会把「说明」夹成一两个字，改成卡片逐项展示；桌面 1440 仍用上表 -->
      <div v-else v-loading="loading" class="rule-cards">
        <div v-if="!loading && rules.length === 0" class="ui-empty">
          <p class="ui-empty__title">暂无风控规则</p>
          <p class="ui-empty__hint">新增规则后，命中事件会按分值累计并逐级定风险</p>
        </div>
        <article v-for="row in rules" :key="row.ruleId" class="rule-card">
          <div class="rule-card__head">
            <span v-if="row._dirty" class="dirty-dot" title="有未保存的修改"></span>
            <span class="ui-pill ui-pill--muted">{{ riskRuleEventTypeText(row.eventType, row.ruleScope) }}</span>
            <span class="rule-scope">{{ riskRuleScopeText(row.ruleScope) }}</span>
            <button
              type="button"
              class="ui-pill rule-toggle"
              :class="row.enabled === '1' ? 'ui-pill--pos' : 'ui-pill--muted'"
              :disabled="row._toggling"
              :aria-label="row.enabled === '1' ? '停用规则' : '启用规则'"
              @click="onToggleEnabled(row, row.enabled === '1' ? '0' : '1')"
            >
              {{ row.enabled === '1' ? '已启用' : '已停用' }}
            </button>
          </div>
          <p class="rule-card__desc">{{ riskRuleDescriptionText(row.description, row.ruleScope) }}</p>
          <div class="rule-card__grid">
            <div class="rule-card__field">
              <span>单次分值</span>
              <span v-if="row.ruleScope === 'GLOBAL'" class="rule-na">不适用</span>
              <el-input-number v-else v-model="row.weight" :min="1" :max="20" :controls="false" @change="markDirty(row)" />
            </div>
            <div class="rule-card__field">
              <span>窗口(分钟)</span>
              <el-input-number v-model="row.windowMinutes" :min="1" :max="10080" :controls="false" @change="markDirty(row)" />
            </div>
            <div v-for="f in ['thresholdL1', 'thresholdL2', 'thresholdL3', 'thresholdL4']" :key="f" class="rule-card__field">
              <span>L{{ f.slice(-1) }} 阈值</span>
              <el-input-number
                v-model="row[f]"
                :min="1"
                :max="100"
                :controls="false"
                :placeholder="f === 'thresholdL1' ? '≥1' : '> ' + (row['thresholdL' + (Number(f.slice(-1)) - 1)] ?? '—')"
                :class="{ 'threshold-error': !!thresholdError(row) }"
                @change="markDirty(row)"
              />
            </div>
          </div>
          <div class="rule-card__actions">
            <el-tooltip v-if="thresholdError(row)" :content="thresholdError(row)" placement="top">
              <el-icon class="threshold-warn"><WarningFilled /></el-icon>
            </el-tooltip>
            <el-button
              v-hasPermi="['smartdock:risk:rule:edit']"
              :type="row._dirty ? 'primary' : 'default'"
              link
              :disabled="!row._dirty || !!thresholdError(row)"
              :loading="row._saving"
              @click="onSave(row)"
              >保存</el-button
            >
            <el-button v-if="row.ruleScope !== 'GLOBAL'" v-hasPermi="['smartdock:risk:rule:edit']" type="danger" link @click="onDelete(row)">
              删除
            </el-button>
          </div>
        </article>
      </div>

      <!-- Req 7.2: 新增规则对话框; 事件类型改可建词下拉(2026-08-23, 替代手输英文枚举) -->
      <el-dialog v-model="addDialog.visible" title="新增风控规则" width="760px">
        <el-form :model="addDialog.form" label-width="110px">
          <el-form-item label="事件类型" required>
            <el-select
              v-model="addDialog.form.eventType"
              filterable
              allow-create
              default-first-option
              placeholder="选择已有类型，或输入新类型（大写字母、数字、下划线）"
              style="width: 100%"
            >
              <el-option v-for="t in eventTypeOptions" :key="t" :label="riskRuleEventTypeText(t)" :value="t" />
            </el-select>
          </el-form-item>
          <el-form-item label="说明">
            <el-input v-model="addDialog.form.description" placeholder="可选" />
          </el-form-item>
          <el-form-item label="单次分值">
            <el-input-number v-model="addDialog.form.weight" :min="1" :max="20" :controls="false" />
          </el-form-item>
          <el-form-item label="窗口(分钟)">
            <el-input-number v-model="addDialog.form.windowMinutes" :min="1" :max="10080" :controls="false" />
          </el-form-item>
          <el-form-item label="L1 阈值">
            <el-input-number v-model="addDialog.form.thresholdL1" :min="1" :max="100" :controls="false" placeholder=">=1" />
          </el-form-item>
          <el-form-item label="L2">
            <el-input-number
              v-model="addDialog.form.thresholdL2"
              :min="1"
              :max="100"
              :controls="false"
              :placeholder="`> ${addDialog.form.thresholdL1}`"
            />
          </el-form-item>
          <el-form-item label="L3">
            <el-input-number
              v-model="addDialog.form.thresholdL3"
              :min="1"
              :max="100"
              :controls="false"
              :placeholder="`> ${addDialog.form.thresholdL2}`"
            />
          </el-form-item>
          <el-form-item label="L4">
            <el-input-number
              v-model="addDialog.form.thresholdL4"
              :min="1"
              :max="100"
              :controls="false"
              :placeholder="`> ${addDialog.form.thresholdL3}`"
            />
          </el-form-item>
          <el-form-item label="启用">
            <el-switch v-model="addDialog.form.enabled" active-value="1" inactive-value="0" />
          </el-form-item>
        </el-form>
        <template #footer>
          <el-button @click="addDialog.visible = false">取消</el-button>
          <el-button type="primary" :loading="addDialog.submitting" @click="submitAdd">保存</el-button>
        </template>
      </el-dialog>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { Refresh, Plus, WarningFilled } from '@element-plus/icons-vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import OperationsPageHeader from '@/components/OperationsPageHeader/index.vue';
import { listRules, updateRule, addRule, deleteRule, toggleRuleEnabled } from '@/api/smartdock/risk';
import { EVENT_TYPE_LABELS, type RiskRuleVO } from '@/api/smartdock/risk/types';
import HelpHint from '@/components/HelpHint/index.vue';
import { riskRuleDescriptionText, riskRuleEventTypeText, riskRuleScopeText } from './riskRulePresentation';

defineOptions({ name: 'RiskRules' });

const { proxy } = getCurrentInstance() as any;

/** 2026-12-27 M390-02：手机档（≤992）改卡片展示，桌面 1440 保持原表格 */
const { width: viewportWidth } = useWindowSize();
const isMobile = computed(() => Number(viewportWidth.value ?? 1440) <= 992);

const ruleValues = ({ weight, windowMinutes, thresholdL1, thresholdL2, thresholdL3, thresholdL4 }: RiskRuleVO) => ({
  weight,
  windowMinutes,
  thresholdL1,
  thresholdL2,
  thresholdL3,
  thresholdL4
});
type RuleRow = RiskRuleVO & { _saving: boolean; _toggling: boolean; _dirty: boolean; _orig: ReturnType<typeof ruleValues> };
const rules = ref<RuleRow[]>([]);
const loading = ref(false);

/** 新增规则的事件类型选项: 字典枚举 ∪ 已有规则类型(allow-create 支持自定义新枚举) */
const eventTypeOptions = computed(() => {
  const set = new Set<string>([...Object.keys(EVENT_TYPE_LABELS), ...rules.value.map((r) => r.eventType)]);
  return [...set];
});

const loadRules = async () => {
  loading.value = true;
  try {
    const r: any = await listRules();
    if (r.code === 200) {
      // _orig 快照用于脏标记: 行内编辑改动未保存时与已保存行视觉区分(2026-08-23)
      rules.value = (r.data || []).map((x: RiskRuleVO) => ({
        ...x,
        _saving: false,
        _toggling: false,
        _dirty: false,
        _orig: ruleValues(x)
      }));
    }
  } finally {
    loading.value = false;
  }
};

/** 行内编辑变更后重算脏态(与加载快照逐字段比对) */
const markDirty = (row: RuleRow) => {
  const keys = Object.keys(row._orig) as (keyof RuleRow['_orig'])[];
  row._dirty = keys.some((key) => row[key] !== row._orig[key]);
};

/**
 * 校验 L1<L2<L3<L4 阈值递增关系。
 * 风险分随累计递增，阈值必须严格递增才能正确分级（L1 触发低风险、L4 触发极高危）。
 * 返回错误消息；返回空字符串表示校验通过(2026-08-23 起供行内红框+tooltip可视化复用)。
 */
const validateThresholds = (row: RiskRuleVO): string => {
  const { thresholdL1, thresholdL2, thresholdL3, thresholdL4 } = row;
  if (thresholdL1 >= thresholdL2) return `L1 阈值(${thresholdL1}) 必须小于 L2(${thresholdL2})`;
  if (thresholdL2 >= thresholdL3) return `L2 阈值(${thresholdL2}) 必须小于 L3(${thresholdL3})`;
  if (thresholdL3 >= thresholdL4) return `L3 阈值(${thresholdL3}) 必须小于 L4(${thresholdL4})`;
  return '';
};
const thresholdError = (row: RiskRuleVO) => validateThresholds(row);

/** GLOBAL 聚合行铺浅底+粗上边线, 与普通规则行视觉区分(K3 P1-4, 克制企业风) */
const rowClassName = ({ row }: { row: RiskRuleVO }) => (row.ruleScope === 'GLOBAL' ? 'global-aggregate-row' : '');

const onSave = async (row: RuleRow) => {
  // 保存前校验 L1<L2<L3<L4 递增关系
  const err = validateThresholds(row);
  if (err) {
    ElMessage.error(err);
    return;
  }
  if (row._saving) return;
  const { ruleId, eventType, ruleScope, enabled, description } = row;
  const submitted = ruleValues(row);
  row._saving = true;
  try {
    // 请求拦截器已提示失败，保留草稿供重试。
    const r: any = await updateRule({ ruleId, eventType, ruleScope, enabled, description, ...submitted }).catch(() => null);
    if (!r) return;
    if (r.code === 200) {
      // 只确认发出请求时的值，保留其他行以及等待期间继续输入的内容。
      row._orig = submitted;
      markDirty(row);
      const others = rules.value.filter((item) => item !== row && item._dirty).length;
      ElMessage.success(others && !row._dirty ? `本行已保存，另有 ${others} 行未保存` : '规则已更新');
    } else {
      ElMessage.error(r.msg || '保存失败');
    }
  } finally {
    row._saving = false;
  }
};

/**
 * 启用开关切换回调（B 档新增）。
 * 走 PATCH 单字段接口，避免回填全部阈值字段；切换失败时回滚前端状态。
 */
const onToggleEnabled = async (row: RuleRow, val: '0' | '1') => {
  // 药丸按钮不经过 el-switch 的 v-model 预写，先落 UI 态再调接口；失败时下方回滚
  row.enabled = val;
  row._toggling = true;
  try {
    const r: any = await toggleRuleEnabled(row.ruleId, val);
    if (r.code === 200) {
      ElMessage.success(val === '1' ? '已启用' : '已禁用');
    } else {
      row.enabled = val === '1' ? '0' : '1';
      ElMessage.error(r.msg || '切换失败');
    }
  } catch {
    row.enabled = val === '1' ? '0' : '1';
    ElMessage.error('切换失败');
  } finally {
    row._toggling = false;
  }
};

// Req 7.2: 新增规则
const addDialog = reactive({
  visible: false,
  submitting: false,
  form: {
    eventType: '',
    description: '',
    weight: 5,
    windowMinutes: 60,
    thresholdL1: 5,
    thresholdL2: 15,
    thresholdL3: 30,
    thresholdL4: 50,
    enabled: '1'
  } as Record<string, any>
});
const openAdd = () => {
  addDialog.form = {
    eventType: '',
    ruleScope: 'EVENT',
    description: '',
    weight: 5,
    windowMinutes: 60,
    thresholdL1: 5,
    thresholdL2: 15,
    thresholdL3: 30,
    thresholdL4: 50,
    enabled: '1'
  };
  addDialog.visible = true;
};
const submitAdd = async () => {
  if (!addDialog.form.eventType || !addDialog.form.eventType.trim()) {
    ElMessage.warning('请填写事件类型');
    return;
  }
  addDialog.submitting = true;
  try {
    const r: any = await addRule(addDialog.form as Parameters<typeof addRule>[0]);
    if (r.code === 200) {
      ElMessage.success('规则已新增');
      addDialog.visible = false;
      await loadRules();
    } else {
      ElMessage.error(r.msg || '新增失败');
    }
  } finally {
    addDialog.submitting = false;
  }
};
const onDelete = async (row: RiskRuleVO) => {
  await ElMessageBox.confirm(`确认删除规则「${riskRuleEventTypeText(row.eventType, row.ruleScope)}」？`, '删除确认', { type: 'warning' });
  const r: any = await deleteRule(row.ruleId);
  if (r.code === 200) {
    ElMessage.success('规则已删除');
    await loadRules();
  }
};

onMounted(loadRules);
</script>

<style scoped lang="scss">
.risk-list-card {
  min-width: 0;

  :deep(.el-card__body) {
    min-width: 0;
    padding: 16px;
  }
}

/* 表格只覆盖 Element Plus 变量与行线，不重写组件内部结构 */
.risk-table {
  --el-table-header-bg-color: transparent;
  --el-table-tr-bg-color: transparent;
  --el-table-header-text-color: var(--app-faint);
  --el-table-text-color: var(--app-muted);
  --el-table-row-hover-bg-color: var(--app-raised);
}

.rule-guide p {
  margin: 2px 0;
  font-size: 12px;
  line-height: 1.7;
}

.rule-scope {
  margin-top: 4px;
  color: var(--app-faint);
  font-size: 12px;
}

.rule-na {
  color: var(--app-faint);
}

.cell-w-64 {
  width: 64px;
}
.cell-w-72 {
  width: 72px;
}
.cell-w-82 {
  width: 82px;
}

.rule-toggle {
  border: 0;
  font-family: inherit;
  cursor: pointer;

  &:disabled {
    cursor: progress;
  }
}

:deep(.global-aggregate-row) {
  background: var(--app-raised);

  td {
    border-top: 1px solid var(--app-control);
  }
}

.dirty-dot {
  display: inline-block;
  width: 8px;
  height: 8px;
  margin-right: 6px;
  border-radius: 50%;
  background: var(--dcs-color-warning);
  vertical-align: middle;
}

.threshold-error :deep(.el-input__wrapper) {
  box-shadow: 0 0 0 1px var(--dcs-color-danger) inset;
}

.threshold-warn {
  color: var(--dcs-color-danger);
  margin-right: 4px;
  vertical-align: middle;
}

/* 2026-12-27 M390-02：手机档规则卡片（只在窄屏条件渲染出 DOM，桌面不出现） */
.rule-cards {
  display: flex;
  flex-direction: column;
  gap: var(--dcs-space-md);
  padding: var(--dcs-space-md);
}

.rule-card {
  display: flex;
  flex-direction: column;
  gap: var(--dcs-space-sm);
  min-width: 0;
  padding: var(--dcs-space-md);
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: transparent;
}

.rule-card__head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--dcs-space-sm);
}

.rule-card__desc {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-base);
  line-height: 1.55;
  overflow-wrap: anywhere;
}

.rule-card__grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--dcs-space-sm) var(--dcs-space-md);
}

.rule-card__field {
  display: flex;
  flex-direction: column;
  gap: var(--dcs-space-xs);
  min-width: 0;
  color: var(--app-faint);
  font-size: var(--dcs-font-sm);
}

.rule-card__field :deep(.el-input-number) {
  width: 100%;
}

.rule-card__actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: var(--dcs-space-sm);
  padding-top: var(--dcs-space-sm);
  border-top: 1px solid var(--app-rule);
}
</style>
