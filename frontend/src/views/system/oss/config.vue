<template>
  <div class="dcs-ops-page" :class="{ 'oss-config-embedded': props.embedded }">
    <OperationsPageHeader v-if="!props.embedded" title="文件配置管理" subtitle="存储桶与访问配置" />
    <transition :enter-active-class="proxy?.animate.searchAnimate.enter" :leave-active-class="proxy?.animate.searchAnimate.leave">
      <div v-show="showSearch" class="mb-[10px]">
        <el-card shadow="hover">
          <el-form ref="queryFormRef" :model="queryParams" :inline="true">
            <el-form-item label="配置标识" prop="configKey">
              <el-input v-model="queryParams.configKey" placeholder="请输入配置标识" clearable @keyup.enter="handleQuery" />
            </el-form-item>
            <el-form-item label="存储桶" prop="bucketName">
              <el-input v-model="queryParams.bucketName" placeholder="请输入存储桶" clearable @keyup.enter="handleQuery" />
            </el-form-item>
            <el-form-item label="是否默认" prop="status">
              <el-select v-model="queryParams.status" placeholder="请选择状态" clearable>
                <el-option key="0" label="是" value="0" />
                <el-option key="1" label="否" value="1" />
              </el-select>
            </el-form-item>
            <el-form-item>
              <el-button type="primary" icon="search" @click="handleQuery">搜索</el-button>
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
            <el-button v-hasPermi="['system:ossConfig:add']" type="primary" plain icon="Plus" @click="handleAdd">新增</el-button>
          </el-col>
          <el-col :span="1.5">
            <el-button v-hasPermi="['system:ossConfig:edit']" type="success" plain icon="Edit" :disabled="single" @click="handleUpdate()"
              >修改</el-button
            >
          </el-col>
          <el-col :span="1.5">
            <el-button v-hasPermi="['system:ossConfig:remove']" type="danger" plain icon="Delete" :disabled="multiple" @click="handleDelete()">
              删除
            </el-button>
          </el-col>
          <right-toolbar v-model:show-search="showSearch" @query-table="getList"></right-toolbar>
        </el-row>
      </template>

      <p class="mobile-scroll-hint">← 左右滑动查看全部列 →</p>
      <div class="mobile-table-fade">
        <div class="dcs-ops-table-wrap">
          <el-table v-loading="loading" border class="ui-table" :data="ossConfigList" @selection-change="handleSelectionChange">
            <el-table-column type="selection" width="55" align="center" />
            <el-table-column v-if="columns[0].visible" label="主键" align="center" prop="ossConfigId" />
            <el-table-column v-if="columns[1].visible" label="配置标识" align="center" prop="configKey" />
            <el-table-column v-if="columns[2].visible" label="访问地址" align="center" prop="endpoint" width="200" />
            <el-table-column v-if="columns[3].visible" label="自定义访问域名" align="center" prop="domain" width="200" />
            <el-table-column v-if="columns[4].visible" label="存储桶" align="center" prop="bucketName" min-width="120" class-name="oss-bucket-col" />
            <el-table-column v-if="columns[5].visible" label="路径前缀" align="center" prop="prefix" />
            <el-table-column v-if="columns[6].visible" label="区域" align="center" prop="region" />
            <el-table-column v-if="columns[7].visible" label="访问权限" align="center" prop="accessPolicy" width="120" class-name="oss-policy-col">
              <template #default="scope">
                <span v-if="scope.row.accessPolicy === '0'" class="ui-pill ui-pill--warn">{{ ossAccessPolicyLabel(scope.row.accessPolicy) }}</span>
                <span v-else-if="scope.row.accessPolicy === '1'" class="ui-pill ui-pill--pos">{{ ossAccessPolicyLabel(scope.row.accessPolicy) }}</span>
                <span v-else class="ui-pill ui-pill--muted">{{ ossAccessPolicyLabel(scope.row.accessPolicy) }}</span>
              </template>
            </el-table-column>
          <el-table-column v-if="columns[8].visible" label="是否默认" align="center" prop="status">
            <template #default="scope">
              <el-switch v-model="scope.row.status" active-value="0" inactive-value="1" @change="handleStatusChange(scope.row)"></el-switch>
            </template>
          </el-table-column>
          <el-table-column label="操作" align="center" width="150" class-name="small-padding">
            <template #default="scope">
              <el-tooltip content="修改" placement="top">
                <el-button v-hasPermi="['system:ossConfig:edit']" link type="primary" icon="Edit" @click="handleUpdate(scope.row)"></el-button>
              </el-tooltip>
              <el-tooltip content="删除" placement="top">
                <el-button v-hasPermi="['system:ossConfig:remove']" link type="primary" icon="Delete" @click="handleDelete(scope.row)"></el-button>
              </el-tooltip>
            </template>
          </el-table-column>
          <template #empty>
            <div class="ui-empty">暂无对象存储配置</div>
          </template>
        </el-table>
        </div>
      </div>

      <pagination v-show="total > 0" v-model:page="queryParams.pageNum" v-model:limit="queryParams.pageSize" :total="total" @pagination="getList" />
    </el-card>
    <!-- 添加或修改对象存储配置对话框 -->
    <el-dialog v-model="dialog.visible" :title="dialog.title" width="760px" append-to-body>
      <el-form ref="ossConfigFormRef" :model="form" :rules="rules" label-width="120px">
        <el-form-item label="配置标识" prop="configKey">
          <el-input v-model="form.configKey" placeholder="请输入配置标识" />
        </el-form-item>
        <el-form-item label="访问地址" prop="endpoint">
          <el-input v-model="form.endpoint" placeholder="请输入访问地址">
            <template #prefix>
              <span class="prefix-protocol">{{ protocol }}</span>
            </template>
          </el-input>
        </el-form-item>
        <el-form-item label="自定义访问域名" prop="domain">
          <el-input v-model="form.domain" placeholder="请输入自定义访问域名">
            <template #prefix>
              <span class="prefix-protocol">{{ protocol }}</span>
            </template>
          </el-input>
        </el-form-item>
        <el-form-item label="访问密钥 ID" prop="accessKey">
          <el-input v-model="form.accessKey" placeholder="请输入访问密钥 ID" />
        </el-form-item>
        <el-form-item label="访问密钥" prop="secretKey">
          <el-input v-model="form.secretKey" placeholder="请输入访问密钥" show-password />
        </el-form-item>
        <el-form-item label="存储桶" prop="bucketName">
          <el-input v-model="form.bucketName" placeholder="请输入存储桶" />
        </el-form-item>
        <el-form-item label="路径前缀" prop="prefix">
          <el-input v-model="form.prefix" placeholder="请输入路径前缀" />
        </el-form-item>
        <el-form-item label="是否HTTPS">
          <el-radio-group v-model="form.isHttps">
            <el-radio v-for="dict in sys_yes_no" :key="dict.value" :value="dict.value">{{ dict.label }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="访问权限">
          <el-radio-group v-model="form.accessPolicy">
            <el-radio value="0">私有读</el-radio>
            <el-radio value="1">公开读</el-radio>
            <el-radio value="2">自定义</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="区域" prop="region">
          <el-input v-model="form.region" placeholder="请输入区域" />
        </el-form-item>
        <el-form-item label="备注" prop="remark">
          <el-input v-model="form.remark" type="textarea" placeholder="请输入内容" />
        </el-form-item>
      </el-form>
      <template #footer>
        <div class="dialog-footer">
          <el-button :loading="buttonLoading" type="primary" @click="submitForm">确 定</el-button>
          <el-button @click="cancel">取 消</el-button>
        </div>
      </template>
    </el-dialog>
  </div>
</template>

<script setup name="OssConfig" lang="ts">
import { listOssConfig, getOssConfig, delOssConfig, addOssConfig, updateOssConfig, changeOssConfigStatus } from '@/api/system/ossConfig';
import { OssConfigForm, OssConfigQuery, OssConfigVO } from '@/api/system/ossConfig/types';
import OperationsPageHeader from '@/components/OperationsPageHeader/index.vue';
import { buildDeleteConfirmMessage } from '../deleteConfirm';
import { ossAccessPolicyLabel } from './ossConfigDisplay';

/** 作为文件管理页内签嵌入时不重复页头、不叠加页边距；独立访问时仍显示页头 */
const props = withDefaults(defineProps<{ embedded?: boolean }>(), { embedded: false });

const { proxy } = getCurrentInstance() as ComponentInternalInstance;
const { sys_yes_no } = toRefs<any>(proxy?.useDict('sys_yes_no'));

const ossConfigList = ref<OssConfigVO[]>([]);
const buttonLoading = ref(false);
const loading = ref(true);
const showSearch = ref(true);
const ids = ref<Array<number | string>>([]);
const selectedRows = ref<OssConfigVO[]>([]);
const single = ref(true);
const multiple = ref(true);
const total = ref(0);

const queryFormRef = ref<ElFormInstance>();
const ossConfigFormRef = ref<ElFormInstance>();

const dialog = reactive<DialogOption>({
  visible: false,
  title: ''
});

// 列显隐信息
const columns = ref<FieldOption[]>([
  { key: 0, label: `主键`, visible: false },
  { key: 1, label: `配置标识`, visible: true },
  { key: 2, label: `访问地址`, visible: true },
  { key: 3, label: `自定义访问域名`, visible: true },
  { key: 4, label: `存储桶`, visible: true },
  { key: 5, label: `路径前缀`, visible: true },
  { key: 6, label: `区域`, visible: true },
  { key: 7, label: `访问权限`, visible: true },
  { key: 8, label: `状态`, visible: true }
]);

const initFormData: OssConfigForm = {
  ossConfigId: undefined,
  configKey: '',
  accessKey: '',
  secretKey: '',
  bucketName: '',
  prefix: '',
  endpoint: '',
  domain: '',
  isHttps: 'N',
  accessPolicy: '1',
  region: '',
  status: '1',
  remark: ''
};
const data = reactive<PageData<OssConfigForm, OssConfigQuery>>({
  form: { ...initFormData },
  // 查询参数
  queryParams: {
    pageNum: 1,
    pageSize: 10,
    configKey: '',
    bucketName: '',
    status: ''
  },
  rules: {
    configKey: [{ required: true, message: '配置标识不能为空', trigger: 'blur' }],
    accessKey: [
      { required: true, message: '访问密钥 ID 不能为空', trigger: 'blur' },
      {
        min: 2,
        max: 200,
        message: '访问密钥 ID 长度必须介于 2 和 200 之间',
        trigger: 'blur'
      }
    ],
    secretKey: [
      { required: true, message: '访问密钥不能为空', trigger: 'blur' },
      {
        min: 2,
        max: 100,
        message: '访问密钥长度必须介于 2 和 100 之间',
        trigger: 'blur'
      }
    ],
    bucketName: [
      { required: true, message: '存储桶不能为空', trigger: 'blur' },
      {
        min: 2,
        max: 100,
        message: '存储桶长度必须介于 2 和 100 之间',
        trigger: 'blur'
      }
    ],
    endpoint: [
      { required: true, message: '访问地址不能为空', trigger: 'blur' },
      {
        min: 2,
        max: 100,
        message: '访问地址长度必须介于 2 和 100 之间',
        trigger: 'blur'
      }
    ],
    accessPolicy: [{ required: true, message: '访问权限不能为空', trigger: 'blur' }]
  }
});

const { queryParams, form, rules } = toRefs(data);

const protocol = computed(() => (form.value.isHttps === 'Y' ? 'https://' : 'http://'));

/** 查询对象存储配置列表 */
const getList = async () => {
  loading.value = true;
  const res = await listOssConfig(queryParams.value);
  ossConfigList.value = res.rows;
  total.value = res.total;
  loading.value = false;
};
/** 取消按钮 */
const cancel = () => {
  dialog.visible = false;
  reset();
};
/** 表单重置 */
const reset = () => {
  form.value = { ...initFormData };
  ossConfigFormRef.value?.resetFields();
};
/** 搜索按钮操作 */
const handleQuery = () => {
  queryParams.value.pageNum = 1;
  getList();
};
/** 重置按钮操作 */
const resetQuery = () => {
  queryFormRef.value?.resetFields();
  handleQuery();
};
/** 选择条数  */
const handleSelectionChange = (selection: OssConfigVO[]) => {
  ids.value = selection.map((item) => item.ossConfigId);
  selectedRows.value = selection;
  single.value = selection.length != 1;
  multiple.value = !selection.length;
};
/** 新增按钮操作 */
const handleAdd = () => {
  reset();
  dialog.visible = true;
  dialog.title = '添加对象存储配置';
};
/** 修改按钮操作 */
const handleUpdate = async (row?: OssConfigVO) => {
  reset();
  const ossConfigId = row?.ossConfigId || ids.value[0];
  const res = await getOssConfig(ossConfigId);
  Object.assign(form.value, res.data);
  dialog.visible = true;
  dialog.title = '修改对象存储配置';
};
/** 提交按钮 */
const submitForm = () => {
  ossConfigFormRef.value?.validate(async (valid: boolean) => {
    if (valid) {
      buttonLoading.value = true;
      if (form.value.ossConfigId) {
        await updateOssConfig(form.value).finally(() => (buttonLoading.value = false));
      } else {
        await addOssConfig(form.value).finally(() => (buttonLoading.value = false));
      }
      proxy?.$modal.msgSuccess('新增成功');
      dialog.visible = false;
      await getList();
    }
  });
};
/** 状态修改  */
const handleStatusChange = async (row: OssConfigVO) => {
  const text = row.status === '0' ? '启用' : '停用';
  try {
    await proxy?.$modal.confirm('确认要"' + text + '""' + row.configKey + '"配置吗?');
    await changeOssConfigStatus(row.ossConfigId, row.status, row.configKey);
    await getList();
    proxy?.$modal.msgSuccess(text + '成功');
  } catch {
    return;
  } finally {
    row.status = row.status === '0' ? '1' : '0';
  }
};
/** 删除按钮操作 */
const handleDelete = async (row?: OssConfigVO) => {
  const ossConfigIds = row?.ossConfigId || ids.value;
  const targets = (row ? [row] : selectedRows.value).map((item) => ({
    id: item.ossConfigId,
    name: item.bucketName || item.configKey
  }));
  await proxy?.$modal.confirm(buildDeleteConfirmMessage('OSS配置', targets));
  loading.value = true;
  await delOssConfig(ossConfigIds).finally(() => (loading.value = false));
  await getList();
  proxy?.$modal.msgSuccess('删除成功');
};

onMounted(() => {
  getList();
});
</script>

<style lang="scss" scoped>
.oss-config-embedded {
  padding: 0;
}

.prefix-protocol {
  color: var(--app-faint);
}

.dcs-ops-table-wrap :deep(.el-table) {
  min-width: 860px;
}

/* Q7.1：手机档宽表右侧渐隐，提示还有列可横滑 */
.mobile-table-fade {
  position: relative;
}

@media (max-width: 992px) {
  .mobile-table-fade::after {
    content: '';
    position: absolute;
    top: 0;
    right: 0;
    bottom: 0;
    width: 24px;
    pointer-events: none;
    background: linear-gradient(to right, transparent, var(--app-surface));
  }
}

/* 2026-12-27 板 Q6 OSS-01：桶名称与「桶权限类型」表头不折行 */
.dcs-ops-table-wrap :deep(.oss-bucket-col .cell),
.dcs-ops-table-wrap :deep(.oss-policy-col .cell) {
  white-space: nowrap;
}
</style>
