<template>
  <el-card shadow="never" class="dcs-ops-table-card">
    <div class="ui-toolbar">
      <el-form :model="queryParams" :inline="true" class="search-form" @submit.prevent>
        <el-form-item label="租户ID">
          <el-input v-model="queryParams.tenantId" placeholder="请输入租户ID" clearable style="width: 200px" @keyup.enter="handleQuery" />
        </el-form-item>
        <el-form-item label="订单状态">
          <el-select v-model="queryParams.status" clearable placeholder="全部" style="width: 130px" @change="handleQuery">
            <el-option label="待支付" value="PENDING" />
            <el-option label="已支付" value="PAID" />
            <el-option label="已关闭" value="CLOSED" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button :icon="Search" @click="handleQuery">搜索</el-button>
          <el-button :icon="RefreshLeft" @click="resetQuery">重置</el-button>
        </el-form-item>
      </el-form>
      <div class="ab-toolbar-actions">
        <el-button type="primary" :icon="Plus" @click="openCreate">申请充值</el-button>
        <el-button :icon="Refresh" @click="getList">刷新</el-button>
      </div>
    </div>

    <div v-if="!loading && orderList.length === 0" class="ui-empty">
      <p class="ui-empty__title">暂无充值申请</p>
      <p class="ui-empty__hint">可先提交一笔充值申请，填写金额与付款凭证号，等待负责人或平台管理员确认入账。</p>
      <div class="ui-empty__actions">
        <el-button :icon="Plus" @click="openCreate">申请充值</el-button>
      </div>
    </div>

    <div v-if="loading || orderList.length > 0" class="ui-table-wrap">
      <el-table v-loading="loading" :data="orderList" class="ui-table dcs-table-only">
        <el-table-column label="订单号" prop="orderNo" min-width="200" show-overflow-tooltip />
        <el-table-column label="租户ID" prop="tenantId" min-width="150" show-overflow-tooltip />
        <el-table-column label="钱包ID" prop="walletId" min-width="172" align="center">
          <template #default="{ row }"
            ><span class="dcs-ops-id">{{ row.walletId }}</span></template
          >
        </el-table-column>
        <el-table-column label="渠道" width="110" align="center">
          <template #default="{ row }">
            <span class="ui-pill">{{ channelLabel(row.channel) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="金额" width="140" align="right">
          <template #default="{ row }">
            <span class="amount">{{ money(row.amount) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="100" align="center">
          <template #default="{ row }">
            <span class="ui-pill" :class="statusPillClass(row.status)">{{ statusLabel(row.status) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="支付时间" width="170">
          <template #default="{ row }">{{ row.payTime || '--' }}</template>
        </el-table-column>
        <el-table-column label="凭证号" prop="voucherNo" min-width="150" show-overflow-tooltip>
          <template #default="{ row }">{{ row.voucherNo || '--' }}</template>
        </el-table-column>
        <el-table-column label="创建时间" prop="createTime" width="170" />
        <el-table-column label="备注" prop="remark" min-width="150" show-overflow-tooltip>
          <template #default="{ row }">{{ row.remark || '--' }}</template>
        </el-table-column>
        <el-table-column label="操作" width="160" align="center" fixed="right">
          <template #default="{ row }">
            <template v-if="row.status === 'PENDING'">
              <el-button
                v-hasPermi="['smartdock:payment-order:confirm']"
                link
                type="primary"
                @click="onConfirm(row)"
                >确认入账</el-button
              >
              <el-button v-hasPermi="['smartdock:payment-order:close']" link type="danger" @click="onClose(row)">关闭</el-button>
            </template>
            <span v-else class="text-muted">--</span>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- U-09：≤992 充值订单表格改卡片（9 列约 1370px） -->
    <div v-if="orderList.length > 0" class="dcs-mobile-list">
      <div v-for="row in orderList" :key="row.orderId" class="dcs-mobile-card">
        <div class="dcs-card-head">
          <span class="dcs-card-title">{{ row.orderNo }}</span>
          <span class="dcs-card-badge"
            ><span class="ui-pill" :class="statusPillClass(row.status)">{{ statusLabel(row.status) }}</span></span
          >
        </div>
        <div class="dcs-card-meta">
          <span class="ui-pill">{{ channelLabel(row.channel) }}</span>
          <span class="amount">{{ money(row.amount) }}</span>
          <span>租户 {{ row.tenantId }}</span>
        </div>
        <div class="dcs-card-foot">
          <span class="dcs-card-time"
            >创建 {{ row.createTime }} · 支付 {{ row.payTime || '—' }}<template v-if="row.voucherNo"> · 凭证号 {{ row.voucherNo }}</template
            ><template v-if="row.remark"> · {{ row.remark }}</template></span
          >
          <div v-if="row.status === 'PENDING'" class="dcs-card-actions">
            <el-button v-hasPermi="['smartdock:payment-order:confirm']" link type="primary" @click="onConfirm(row)">确认入账</el-button>
            <el-button v-hasPermi="['smartdock:payment-order:close']" link type="danger" @click="onClose(row)">关闭</el-button>
          </div>
        </div>
      </div>
    </div>

    <pagination v-show="total > 0" :total="total" v-model:page="queryParams.pageNum" v-model:limit="queryParams.pageSize" @pagination="getList" />

    <!-- 申请充值（Q4-1：创建 PENDING 订单，确认入账前不会加钱） -->
    <el-dialog v-model="createDialog.visible" title="申请充值" width="640px" append-to-body>
      <p class="form-hint">提交后订单为「待确认」，由负责人或平台管理员核对凭证后确认入账；确认前不会加钱。</p>
      <el-form ref="formRef" :model="createDialog.form" :rules="rules" label-width="90px">
        <el-form-item label="钱包" prop="walletId">
          <el-select
            v-model="createDialog.form.walletId"
            filterable
            :loading="walletLoading"
            placeholder="请选择要充值的钱包"
            style="width: 100%"
          >
            <el-option v-for="w in walletOptions" :key="w.walletId" :label="walletOptionLabel(w)" :value="String(w.walletId)" />
          </el-select>
          <p v-if="walletError" class="form-hint">
            钱包列表暂时读不到，<el-button link type="primary" @click="loadWalletOptions">重试</el-button>
          </p>
        </el-form-item>
        <el-form-item label="金额" prop="amount">
          <el-input-number v-model="createDialog.form.amount" :min="0.01" :precision="2" :step="100" controls-position="right" style="width: 100%" />
        </el-form-item>
        <el-form-item label="渠道" prop="channel">
          <el-select v-model="createDialog.form.channel" style="width: 100%">
            <el-option label="手工(MANUAL)" value="MANUAL" />
          </el-select>
        </el-form-item>
        <el-form-item label="凭证号" prop="voucherNo">
          <el-input
            v-model="createDialog.form.voucherNo"
            maxlength="64"
            clearable
            placeholder="转账回单号 / 流水号"
          />
        </el-form-item>
        <el-form-item label="备注" prop="remark">
          <el-input v-model="createDialog.form.remark" type="textarea" :rows="2" maxlength="200" show-word-limit placeholder="可选，例如付款账户或到账说明" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="createDialog.submitting" @click="submitCreate">提交申请</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup lang="ts">
/**
 * 充值订单页签（菜单IA重组批2，2026-10-16）：自 wallet-payment-order/index.vue 迁移。
 * 升级项：金额 ¥ 千分位 · 零数据时统计带降级为一条人话摘要条（emit 空 metrics 隐藏四格 0）。
 */
import { Plus, Search, Refresh, RefreshLeft } from '@element-plus/icons-vue';
import type { FormInstance, FormRules } from 'element-plus';
import type { OperationsMetric } from '@/components/OperationsPageHeader/index.vue';
import {
  listWalletPaymentOrder,
  addWalletPaymentOrder,
  confirmWalletPaymentOrder,
  closeWalletPaymentOrder,
  listTenantWallet,
  type TenantWalletVO,
  type WalletPaymentOrderVO
} from '@/api/smartdock/account-billing';
import { orderStatusPill, orderStatusText } from '@/utils/walletStatus';
import { buildOrderMetrics } from '../orderMetrics';
import { buildOrderApplyPayload, validateApplyAmount, validateRemark, validateVoucherNo, validateWalletId, walletOptionLabel } from '../orderForm';

defineOptions({ name: 'AccountBillingOrdersTab' });

const emit = defineEmits<{ metrics: [m: OperationsMetric[]] }>();

// 深审回修(P2-1)+深扫回修(P1-4): 页签切换后旧组件 in-flight 响应不再 emit，防统计带被旧页签数字串档；
// keep-alive 路由缓存下切走只 deactivate 不 unmount，守卫须同时挂 onDeactivated
let metricsDisposed = false;
onUnmounted(() => {
  metricsDisposed = true;
});
onDeactivated(() => {
  metricsDisposed = true;
});
onActivated(() => {
  metricsDisposed = false;
});

const { proxy } = getCurrentInstance() as ComponentInternalInstance;

const loading = ref(false);
const orderList = ref<WalletPaymentOrderVO[]>([]);
const total = ref(0);
const queryParams = reactive({
  pageNum: 1,
  pageSize: 10,
  tenantId: '',
  status: ''
});

const channelLabel = (c: string) => {
  const map: Record<string, string> = { MANUAL: '手工', WECHAT: '微信', ALIPAY: '支付宝', BALANCE: '余额' };
  return map[c] || c || '--';
};

/** Q12：订单状态话术与配色统一走 utils/walletStatus（唯一权威，别在本页再写一套映射） */
const statusLabel = (s: string) => orderStatusText(s).label;
const statusPillClass = (s: string) => orderStatusPill(s);

const money = (value?: number) => `¥${Number(value || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;

const emitMetrics = () => {
  if (metricsDisposed) return;
  // Q3.4：0 条订单不出 4 张 0 指标卡（buildOrderMetrics 返回空数组，只留表格区空态）
  emit('metrics', buildOrderMetrics(total.value, orderList.value));
};

const getList = async () => {
  loading.value = true;
  try {
    // 当前页最后一条被删/关单后，页码可能落在末页之后：夹回末页再读，避免空态与总数并存
    for (;;) {
      const res: any = await listWalletPaymentOrder(queryParams);
      orderList.value = res.rows || [];
      total.value = res.total || 0;
      const lastPage = Math.max(1, Math.ceil(total.value / (queryParams.pageSize || 10)));
      if (orderList.value.length === 0 && total.value > 0 && queryParams.pageNum > lastPage) {
        queryParams.pageNum = lastPage;
        continue;
      }
      break;
    }
    emitMetrics();
  } finally {
    loading.value = false;
  }
};

const handleQuery = () => {
  queryParams.pageNum = 1;
  getList();
};

const resetQuery = () => {
  queryParams.tenantId = '';
  queryParams.status = '';
  queryParams.pageNum = 1;
  getList();
};

// 申请充值（Q4-1：金额 + 凭证号 → PENDING 订单；Q3.5：钱包从下拉选，沿用现有钱包数据）
const formRef = ref<FormInstance>();
const walletOptions = ref<TenantWalletVO[]>([]);
const walletLoading = ref(false);
const walletError = ref(false);
const WALLET_PAGE_SIZE = 100;
const loadWalletOptions = async () => {
  walletLoading.value = true;
  walletError.value = false;
  try {
    const collected: TenantWalletVO[] = [];
    for (let pageNum = 1; pageNum <= 1000; pageNum++) {
      const res: any = await listTenantWallet({ pageNum, pageSize: WALLET_PAGE_SIZE });
      const batch = res.rows || [];
      collected.push(...batch);
      const total = Number(res.total || 0);
      if (batch.length < WALLET_PAGE_SIZE || (total > 0 && collected.length >= total)) break;
    }
    walletOptions.value = collected;
  } catch {
    walletOptions.value = [];
    walletError.value = true;
  } finally {
    walletLoading.value = false;
  }
};
const createDialog = reactive({
  visible: false,
  submitting: false,
  form: {
    walletId: '' as string,
    amount: 100,
    channel: 'MANUAL',
    voucherNo: '',
    remark: ''
  }
});
/** 人话校验规则：纯函数在 orderForm.ts，提示语不出现技术字段名 */
const ruleOf = (validate: (value: unknown) => string, trigger: 'blur' | 'change' = 'blur', required = true) => ({
  required,
  trigger,
  validator: (_rule: unknown, value: unknown, callback: (error?: Error) => void) => {
    const message = validate(value);
    if (message) callback(new Error(message));
    else callback();
  }
});
const rules: FormRules = {
  walletId: [ruleOf(validateWalletId)],
  amount: [ruleOf(validateApplyAmount)],
  channel: [{ required: true, message: '请选择充值渠道', trigger: 'change' }],
  voucherNo: [ruleOf(validateVoucherNo)],
  remark: [ruleOf(validateRemark, 'blur', false)]
};

const openCreate = () => {
  createDialog.form = { walletId: '', amount: 100, channel: 'MANUAL', voucherNo: '', remark: '' };
  createDialog.visible = true;
  loadWalletOptions();
  nextTick(() => formRef.value?.clearValidate());
};

const submitCreate = async () => {
  if (!formRef.value) return;
  await formRef.value.validate();
  createDialog.submitting = true;
  try {
    await addWalletPaymentOrder(buildOrderApplyPayload(createDialog.form));
    proxy?.$modal.msgSuccess('充值申请已提交，等待确认入账');
    createDialog.visible = false;
    getList();
  } finally {
    createDialog.submitting = false;
  }
};

// 确认入账（仅 owner / 平台管理员可见；二次确认前不入账）
const onConfirm = async (row: WalletPaymentOrderVO) => {
  try {
    await proxy?.$modal.confirm(
      `确认订单「${row.orderNo}」已收到 ${money(row.amount)} 款项并确认入账？确认后钱包余额会立即增加，且不可撤销。`
    );
  } catch {
    return;
  }
  try {
    await confirmWalletPaymentOrder(row.orderId);
    proxy?.$modal.msgSuccess('已确认入账');
    getList();
  } catch {
    // 接口错误由拦截器统一提示
  }
};

// 关闭未支付订单
const onClose = async (row: WalletPaymentOrderVO) => {
  try {
    await proxy?.$modal.confirm(`确认关闭订单「${row.orderNo}」?关闭后无法继续支付`);
  } catch {
    return;
  }
  try {
    await closeWalletPaymentOrder(row.orderId);
    proxy?.$modal.msgSuccess('订单已关闭');
    getList();
  } catch {
    // 接口错误由拦截器统一提示
  }
};

onMounted(getList);
</script>

<style scoped>
/* 筛选条与表格同卡：容器留给 .ui-toolbar（1px 底线 + 控件高 36），这里只排左右两栏 */
.ui-toolbar {
  justify-content: space-between;
  align-items: flex-start;
}
.search-form {
  flex: 1 1 520px;
  min-width: 0;
  margin: 0;
}
.search-form :deep(.el-form-item) {
  margin-bottom: 8px;
}
.ab-toolbar-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}
.form-hint {
  margin: 0 0 12px;
  color: var(--app-muted);
  font-size: var(--dcs-font-sm);
  line-height: 1.5;
}
/* 375：表格外层容器可横滚，父链 min-width:0 */
.dcs-ops-table-card {
  min-width: 0;
}
.ui-table-wrap {
  width: 100%;
  min-width: 0;
  overflow-x: auto;
}
/* 表格规格走 Element Plus 变量：表头无底带 / 行线令牌 / 行 hover 中性底 / 冻结列无阴影 */
.ui-table {
  --el-table-text-color: var(--app-muted);
  --el-table-header-text-color: var(--app-faint);
  --el-table-header-bg-color: transparent;
  --el-table-bg-color: transparent;
  --el-table-tr-bg-color: transparent;
  --el-table-row-hover-bg-color: var(--app-raised);
  --el-table-current-row-bg-color: var(--app-raised);
  --el-table-fixed-box-shadow: none;
  --el-table-fixed-left-column: none;
  --el-table-fixed-right-column: none;
}
.ui-table :deep(.el-table__empty-text) {
  width: 100%;
  line-height: 1.6;
}
.amount {
  color: var(--app-text);
  font-weight: 600;
}
.text-muted {
  color: var(--app-faint);
}
</style>
