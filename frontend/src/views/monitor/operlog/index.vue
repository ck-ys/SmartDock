<template>
  <div class="dcs-ops-page">
    <OperationsPageHeader title="操作日志" subtitle="查看后台操作记录、操作人与耗时" />
    <transition :enter-active-class="proxy?.animate.searchAnimate.enter" :leave-active-class="proxy?.animate.searchAnimate.leave">
      <div v-show="showSearch" class="mb-[10px]">
        <el-card shadow="hover">
          <!-- 2026-12-26 Q6-1：筛选一条——主条只留操作人/操作时间，其余条件收进「更多筛选」 -->
          <el-form ref="queryFormRef" :model="queryParams" :inline="true" class="ops-filter-form">
            <el-form-item label="操作人" prop="operName">
              <el-input v-model="queryParams.operName" placeholder="请输入操作人" clearable @keyup.enter="handleQuery" />
            </el-form-item>
            <el-form-item label="操作时间">
              <el-date-picker
                v-model="dateRange"
                class="operlog-date"
                value-format="YYYY-MM-DD HH:mm:ss"
                type="daterange"
                range-separator="-"
                start-placeholder="开始日期"
                end-placeholder="结束日期"
                :default-time="[new Date(2000, 1, 1, 0, 0, 0), new Date(2000, 1, 1, 23, 59, 59)]"
              ></el-date-picker>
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
                    <el-form-item label="操作地址" prop="operIp" label-position="top">
                      <el-input v-model="queryParams.operIp" placeholder="请输入操作地址" clearable @keyup.enter="handleQuery" />
                    </el-form-item>
                    <el-form-item label="系统模块" prop="title" label-position="top">
                      <el-input v-model="queryParams.title" placeholder="请输入系统模块" clearable @keyup.enter="handleQuery" />
                    </el-form-item>
                    <el-form-item label="类型" prop="businessType" label-position="top">
                      <el-select v-model="queryParams.businessType" placeholder="操作类型" clearable>
                        <el-option v-for="dict in sys_oper_type" :key="dict.value" :label="dict.label" :value="dict.value" />
                      </el-select>
                    </el-form-item>
                    <el-form-item label="状态" prop="status" label-position="top">
                      <el-select v-model="queryParams.status" placeholder="操作状态" clearable>
                        <el-option v-for="dict in sys_common_status" :key="dict.value" :label="dict.label" :value="dict.value" />
                      </el-select>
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
        <el-row :gutter="10" class="mb8">
          <el-col :span="1.5">
            <el-button v-hasPermi="['monitor:operlog:remove']" type="danger" plain icon="Delete" :disabled="multiple" @click="handleDelete()">
              删除
            </el-button>
          </el-col>
          <el-col :span="1.5">
            <el-button v-hasPermi="['monitor:operlog:remove']" type="danger" plain icon="WarnTriangleFilled" @click="handleClean">清空日志</el-button>
          </el-col>
          <el-col :span="1.5">
            <el-button v-hasPermi="['monitor:operlog:export']" type="warning" plain icon="Download" @click="handleExport">导出</el-button>
          </el-col>
          <right-toolbar v-model:show-search="showSearch" :columns="columns" :search="true" @query-table="getList"></right-toolbar>
        </el-row>
      </template>

      <ListState :loading="loading && !operlogList.length" :error="listError" :empty="false" @retry="getList">
      <!-- 2026-11-13 题 2：窄屏收列后仍可能横向滚动，先告诉用户还能滑 -->
      <p v-if="isNarrow" class="table-scroll-hint">表格可左右滑动，右侧还有列</p>
      <div class="dcs-ops-table-wrap">
        <el-table
          ref="operLogTableRef"
          v-loading="loading"
          :data="operlogList"
          border
          class="ui-table"
          :default-sort="defaultSort"
          @selection-change="handleSelectionChange"
          @sort-change="handleSortChange"
        >
          <el-table-column type="selection" width="46" align="center" />
          <!-- U-05(2026-10-26 拍板A)：19 位雪花 ID 低价值，默认收进列设置；开回时定宽+省略+悬浮看全文 -->
          <el-table-column
            v-if="!isNarrow && columns[0].visible"
            label="日志编号"
            align="center"
            prop="operId"
            width="150"
            :show-overflow-tooltip="true"
          />
          <el-table-column v-if="columns[1].visible" label="系统模块" align="center" prop="title" min-width="120" :show-overflow-tooltip="true" />
          <el-table-column v-if="columns[2].visible" label="操作类型" align="center" prop="businessType" width="96">
            <template #default="scope">
              <dict-tag :options="sys_oper_type" :value="scope.row.businessType" />
            </template>
          </el-table-column>
          <el-table-column
            v-if="columns[3].visible"
            label="操作人"
            align="center"
            width="100"
            prop="operName"
            :show-overflow-tooltip="true"
            sortable="custom"
            :sort-orders="['descending', 'ascending']"
          />
          <el-table-column v-if="!isNarrow && columns[4].visible" label="部门" align="center" prop="deptName" width="115" :show-overflow-tooltip="true" />
          <el-table-column v-if="!isNarrow && columns[5].visible" label="操作地址" align="center" prop="operIp" width="126" :show-overflow-tooltip="true" />
          <el-table-column v-if="columns[6].visible" label="操作状态" align="center" prop="status" width="88">
            <template #default="scope">
              <span class="status-text" :class="`status-text--${operlogStatusMeta(scope.row.status).tone}`">
                <span class="status-dot" aria-hidden="true" />{{ operlogStatusMeta(scope.row.status).label }}
              </span>
            </template>
          </el-table-column>
          <el-table-column v-if="columns[7].visible" label="操作日期" align="center" prop="operTime" width="165" sortable="custom" :sort-orders="['descending', 'ascending']">
            <template #default="scope">
              <span>{{ proxy.parseTime(scope.row.operTime) }}</span>
            </template>
          </el-table-column>
          <el-table-column
            v-if="!isNarrow && columns[8].visible"
            label="消耗时间"
            align="right"
            class-name="ui-num"
            prop="costTime"
            width="105"
            :show-overflow-tooltip="true"
            sortable="custom"
            :sort-orders="['descending', 'ascending']"
          >
            <template #default="scope">
              <span>{{ scope.row.costTime }}毫秒</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" align="center" width="72" class-name="small-padding fixed-width">
            <template #default="scope">
              <el-tooltip content="查看详情" placement="top">
                <el-button v-hasPermi="['monitor:operlog:query']" link type="primary" icon="View" @click="handleView(scope.row)"> </el-button>
              </el-tooltip>
            </template>
          </el-table-column>
          <template #empty>
            <div class="ui-empty">暂无操作日志</div>
          </template>
        </el-table>
      </div>
      </ListState>

      <pagination v-show="total > 0" v-model:page="queryParams.pageNum" v-model:limit="queryParams.pageSize" :total="total" @pagination="getList" />
    </el-card>
    <!-- 操作日志详细 -->
    <OperInfoDialog ref="operInfoDialogRef" />
  </div>
</template>

<script setup name="Operlog" lang="ts">
import { list, delOperlog, cleanOperlog } from '@/api/monitor/operlog';
import { OperLogForm, OperLogQuery, OperLogVO } from '@/api/monitor/operlog/types';
import OperInfoDialog from './oper-info-dialog.vue';
import OperationsPageHeader from '@/components/OperationsPageHeader/index.vue';
import ListState from '@/components/ListState/index.vue';
import { defaultOperlogColumnVisibility, operlogStatusMeta } from './operlogDisplay';
import { countOperLogMoreFilters } from './filterBar';
import { buildDeleteConfirmMessage } from '../../system/deleteConfirm';

const { proxy } = getCurrentInstance() as ComponentInternalInstance;
const { sys_oper_type, sys_common_status } = toRefs<any>(proxy?.useDict('sys_oper_type', 'sys_common_status'));

/**
 * 2026-11-13 题 2（P1-13）：手机/平板（≤992）收列——日志编号/部门/操作地址/消耗时间 4 列隐藏，
 * 表宽从 ~1120px 收到 ~590px；被收掉的字段点行内「详细」进详情弹窗照样能看。
 */
const { width: viewportWidth } = useWindowSize();
const isNarrow = computed(() => Number(viewportWidth.value ?? 1440) <= 992);

const operlogList = ref<OperLogVO[]>([]);
const loading = ref(true);
const listError = ref(false);
const showSearch = ref(true);
const ids = ref<Array<number | string>>([]);
const selectedRows = ref<OperLogVO[]>([]);
const multiple = ref(true);
const total = ref(0);
const dateRange = ref<[string, string]>(['', '']);
const defaultSort = ref<any>({ prop: 'operTime', order: 'descending' });

/** 默认列显隐：日志编号属低价值列默认收起（列设置可开回） */
const columnVisibility = defaultOperlogColumnVisibility();
const columns = ref<FieldOption[]>([
  { key: 0, label: '日志编号', visible: columnVisibility.logId, children: [] },
  { key: 1, label: '系统模块', visible: columnVisibility.title, children: [] },
  { key: 2, label: '操作类型', visible: columnVisibility.businessType, children: [] },
  { key: 3, label: '操作人', visible: columnVisibility.operName, children: [] },
  { key: 4, label: '部门', visible: columnVisibility.deptName, children: [] },
  { key: 5, label: '操作地址', visible: columnVisibility.operIp, children: [] },
  { key: 6, label: '操作状态', visible: columnVisibility.status, children: [] },
  { key: 7, label: '操作日期', visible: columnVisibility.operTime, children: [] },
  { key: 8, label: '消耗时间', visible: columnVisibility.costTime, children: [] }
]);

const operLogTableRef = ref<ElTableInstance>();
const queryFormRef = ref<ElFormInstance>();
const moreFilterPopoverRef = ref();

const data = reactive<PageData<OperLogForm, OperLogQuery>>({
  form: {
    operId: undefined,
    tenantId: undefined,
    title: '',
    businessType: 0,
    businessTypes: undefined,
    method: '',
    requestMethod: '',
    operatorType: 0,
    operName: '',
    deptName: '',
    operUrl: '',
    operIp: '',
    operLocation: '',
    operParam: '',
    jsonResult: '',
    status: 0,
    errorMsg: '',
    operTime: '',
    costTime: 0
  },
  queryParams: {
    pageNum: 1,
    pageSize: 10,
    operIp: '',
    title: '',
    operName: '',
    businessType: '',
    status: '',
    orderByColumn: defaultSort.value.prop,
    isAsc: defaultSort.value.order
  },
  rules: {}
});

const { queryParams, form } = toRefs(data);

/** 已收起的生效条件数量：操作地址 / 系统模块 / 类型 / 状态（主条已有操作人+操作时间） */
const moreFilterCount = computed(() =>
  countOperLogMoreFilters({
    operIp: queryParams.value.operIp,
    title: queryParams.value.title,
    businessType: queryParams.value.businessType,
    status: queryParams.value.status
  })
);

/** 清空勾选：表格被错误态卸载时 selection-change 不会触发，避免 ids 残留导致误删 */
const clearSelection = () => {
  ids.value = [];
  selectedRows.value = [];
  multiple.value = true;
};
/** 查询登录日志 */
const getList = async () => {
  loading.value = true;
  listError.value = false;
  clearSelection();
  try {
    const res = await list(proxy?.addDateRange(queryParams.value, dateRange.value));
    operlogList.value = res.rows ?? [];
    total.value = res.total ?? 0;
  } catch (e) {
    console.warn('[monitor/operlog] 操作日志加载失败:', e);
    listError.value = true;
    operlogList.value = [];
    total.value = 0;
  } finally {
    loading.value = false;
  }
};
/** 操作日志类型字典翻译 */
const typeFormat = (row: OperLogForm) => {
  return proxy?.selectDictLabel(sys_oper_type.value, row.businessType);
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
  queryParams.value.operIp = '';
  queryParams.value.title = '';
  queryParams.value.businessType = '';
  queryParams.value.status = '';
  queryParams.value.pageNum = 1;
  // 排序条件跟着回默认（表格在时 sort() 触发 sort-change 会再写一遍同样的值）
  queryParams.value.orderByColumn = defaultSort.value.prop;
  queryParams.value.isAsc = defaultSort.value.order;
  if (!operLogTableRef.value) {
    // 加载失败 / 空数据态下表格没挂载，sort() 不会触发 sort-change：直接拉一次，否则「重置」没反应
    getList();
    return;
  }
  operLogTableRef.value.sort(defaultSort.value.prop, defaultSort.value.order);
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
/** 多选框选中数据 */
const handleSelectionChange = (selection: OperLogVO[]) => {
  ids.value = selection.map((item) => item.operId);
  selectedRows.value = selection;
  multiple.value = !selection.length;
};
/** 排序触发事件 */
const handleSortChange = (column: any) => {
  queryParams.value.orderByColumn = column.prop;
  queryParams.value.isAsc = column.order;
  getList();
};

const operInfoDialogRef = ref<InstanceType<typeof OperInfoDialog>>();
/** 详细按钮操作 */
const handleView = (row: OperLogVO) => {
  operInfoDialogRef.value.openDialog(row);
};

/** 删除按钮操作 */
const handleDelete = async (row?: OperLogVO) => {
  const operIds = row?.operId || ids.value;
  const targets = (row ? [row] : selectedRows.value).map((item) => ({
    id: item.operId,
    name: item.operName || item.title
  }));
  await proxy?.$modal.confirm(buildDeleteConfirmMessage('操作日志', targets));
  await delOperlog(operIds);
  await getList();
  proxy?.$modal.msgSuccess('删除成功');
};

/** 清空按钮操作 */
const handleClean = async () => {
  await proxy?.$modal.confirm('是否确认清空所有操作日志数据项?');
  await cleanOperlog();
  await getList();
  proxy?.$modal.msgSuccess('清空成功');
};

/** 导出按钮操作 */
const handleExport = () => {
  proxy?.download(
    'monitor/operlog/export',
    {
      ...queryParams.value
    },
    `config_${new Date().getTime()}.xlsx`
  );
};
onMounted(() => {
  getList();
});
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

/* 桌面列宽预算：默认可见列合计 1033px，表格按容器自适应，不再钉死 1120px 最小宽 */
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
.status-text--danger {
  color: var(--app-danger-text, var(--el-color-danger));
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

/* 2026-12-26 Q6-1：筛选一条 + 更多筛选弹层（沿用 --app-* / --dcs-* 令牌） */
.operlog-date {
  width: 260px;
  max-width: 100%;
}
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
.more-filter-grid :deep(.el-input) {
  width: 100%;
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
