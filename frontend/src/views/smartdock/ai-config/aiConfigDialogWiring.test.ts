/**
 * 工单 2（2026-12-27）结构与接线守卫：
 * - Q3：新增/编辑模型弹窗按走法重排（厂商+租户、模型名+获取模型、使用类型+接口格式、两个折叠、可用性+备注）
 * - AI-04：手机厂商下拉用间隔点；厂商详情行不露内部租户编号
 * - Q4：删除确认默认焦点在取消、确认按钮红字红边、危险按钮红字红边、钥匙状态中性色 + 文字说明
 * - WS-09：钥匙数量不用 emoji，改细线 Key 图标
 * - N-03：页头恢复一行说明
 * - Q8：筛选提交按钮叫「搜索」，「清空」只留给删数据
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { dialogSectionsToOpenOnInvalid, vendorStatusOf } from './aiConfigPure';

const page = readFileSync(resolve(__dirname, 'index.vue'), 'utf8');
const pure = readFileSync(resolve(__dirname, 'aiConfigPure.ts'), 'utf8');
const card = readFileSync(resolve(__dirname, 'ProviderKeysCard.vue'), 'utf8');

function blockBetween(source: string, startToken: string, endToken: string): string {
  const start = source.indexOf(startToken);
  expect(start).toBeGreaterThanOrEqual(0);
  const end = source.indexOf(endToken, start);
  expect(end).toBeGreaterThan(start);
  return source.slice(start, end);
}

const dialogStart = page.indexOf('<el-dialog', page.indexOf('v-model="dialog.visible"') - 200);
const dialogBlock = blockBetween(page.slice(dialogStart), '<el-dialog', '</el-dialog>');
const formBlock = blockBetween(dialogBlock, '<el-form ref="configFormRef"', '</el-form>');
const pos = (token: string) => formBlock.indexOf(token);

describe('Q3 新增/编辑模型弹窗按走法重排', () => {
  it('第一屏顺序：模型厂商→租户编号→模型名称→获取模型→使用类型→接口格式→两个折叠→可用性→备注', () => {
    expect(pos('label="模型厂商"')).toBeGreaterThanOrEqual(0);
    expect(pos('label="租户编号"')).toBeGreaterThan(pos('label="模型厂商"'));
    expect(pos('label="模型名称"')).toBeGreaterThan(pos('label="租户编号"'));
    expect(pos('handleProbeModels')).toBeGreaterThan(pos('label="模型名称"'));
    expect(pos('label="使用类型"')).toBeGreaterThan(pos('handleProbeModels'));
    expect(pos('label="接口格式"')).toBeGreaterThan(pos('label="使用类型"'));
    expect(pos('接入设置')).toBeGreaterThan(pos('label="接口格式"'));
    expect(pos('参数与计费（高级）')).toBeGreaterThan(pos('接入设置'));
    expect(pos('label="可用性"')).toBeGreaterThan(pos('参数与计费（高级）'));
    expect(pos('label="备注"')).toBeGreaterThan(pos('label="可用性"'));
  });

  it('获取模型紧邻模型名称、整窗只保留一个按钮；连通探测里不再重复', () => {
    const modelItem = blockBetween(formBlock.slice(pos('label="模型名称"')), 'label="模型名称"', '</el-form-item>');
    expect(modelItem).toContain('form.modelName');
    expect(modelItem).toContain('handleProbeModels');
    expect(modelItem).toContain('获取模型');
    expect(modelItem).toContain('点「获取模型」从该厂商拉取可选模型');
    expect((dialogBlock.match(/handleProbeModels/g) || []).length).toBe(1);
  });

  it('接入设置折叠含接入模板/Base URL/实际请求/API 钥匙+管理钥匙/连通探测（查余额、测速），不含获取模型', () => {
    const accessBlock = formBlock.slice(pos('接入设置'), pos('参数与计费（高级）'));
    for (const token of ['接入模板', 'label="Base URL"', 'apiPathPreview', 'label="API Key"', '管理钥匙', '连通探测', '查询余额', '测速']) {
      expect(accessBlock).toContain(token);
    }
    expect(accessBlock).not.toContain('获取模型');
    expect(accessBlock).not.toContain('handleProbeModels');
    expect(accessBlock).toContain('QuestionFilled');
    expect(accessBlock).toContain('api-key-help');
    expect(accessBlock).toContain('地址、钥匙沿用');
    // 顶部那条蓝色说明收进 API 钥匙旁，不再占顶部一大条
    expect(dialogBlock.slice(0, dialogBlock.indexOf('<el-form ref="configFormRef"'))).not.toContain('el-alert');
  });

  it('参数与计费（高级）折叠含模型参数 + 计费与余额（含官方价面板），不再叫「模型默认参数」', () => {
    const advBlock = formBlock.slice(formBlock.lastIndexOf('参数与计费（高级）'));
    for (const token of [
      '模型参数',
      '计费与余额',
      '上下文',
      '最大输出',
      '温度',
      '超时',
      '接口默认思考档',
      '计费模式',
      '调用单价',
      '每次服务费',
      '服务费率',
      '余额查询',
      '积分倍率',
      '官方 token 计费参数',
      '重新匹配',
      '保存价格参数'
    ]) {
      expect(advBlock).toContain(token);
    }
    expect(page).not.toContain('高级设置：模型默认参数');
    expect(page).not.toContain('模型默认参数');
    // 2026-12-30 定价中心：倍率入口必须指向定价中心且按平台管理员权限展示，不再跳旧积分套餐页
    expect(page).toContain("router.push('/tenant/pricing-center')");
    expect(page).toContain("checkPermi(['smartdock:pricing:manage'])");
    expect(page).not.toContain("router.push('/tenant/ai-credit')");
    expect(page).not.toContain('积分套餐 → 模型倍率');
  });

  it('字段一个不少：租户能力/接入/钥匙/参数/计费/可用性/备注都在同一张表单内', () => {
    for (const token of [
      'label="租户编号"',
      'label="模型厂商"',
      '接入模板',
      'label="使用类型"',
      'label="Base URL"',
      'label="接口格式"',
      'label="API Key"',
      'label="模型名称"',
      'label="上下文"',
      'label="最大输出"',
      'label="温度"',
      'label="超时"',
      'label="接口默认思考档"',
      'label="计费模式"',
      'label="服务费率"',
      'label="余额查询"',
      'label="可用性"',
      'label="备注"'
    ]) {
      expect(formBlock).toContain(token);
    }
    expect(dialogBlock).toContain('@click="submitForm"');
    expect(page).toContain('const creditPayload = { creditPricingMode:');
    expect(page).toContain('await addAiConfig({ ...form.value, ...creditPayload })');
    expect(page).toContain('originalConfig = { ...form.value }');
    expect(page).toContain('await updateAiConfig({ ...form.value, ...creditPayload, clearMaxTokens: form.value.maxTokens == null }, originalConfig)');
  });
});

describe('AI-04 手机厂商下拉与厂商详情租户编号', () => {
  it('手机厂商下拉用间隔点，不再套第二层括号；厂商详情行不露内部租户编号', () => {
    expect(page).toContain('return `${getProviderName(g.provider)} · ${vendorNavMetaText(g)}`;');
    expect(page).not.toContain('（${vendorNavMetaText(g)}）');
    expect(page).not.toContain('租户 {{ activeGroupKeysTenantId }}');
  });
});

describe('WS-09 钥匙徽标改用细线 Key 图标', () => {
  it('页面不出现 🔑 表情，厂商卡钥匙徽标改用 Element Plus 细线 Key 图标', () => {
    expect(page).not.toContain('🔑');
    expect(page).toMatch(/import \{[^}]*\bKey\b[^}]*\} from '@element-plus\/icons-vue'/);
    expect(page).toMatch(/vc-key-chip[\s\S]{0,400}<Key\s*\/>/);
  });
});

describe('Q4 删除防误触与危险语义', () => {
  it('模型/钥匙/搜索/价格删除确认统一走危险确认：autofocus=false、聚焦取消、确认按钮红字红边', () => {
    expect(page).toContain('ElMessageBox.confirm');
    expect(page).toContain('autofocus: false');
    expect(page).toContain("confirmButtonType: 'danger'");
    expect(page).toContain("confirmButtonClass: 'ai-confirm-danger is-plain'");
    expect(page).toContain("cancelButtonClass: 'ai-confirm-cancel'");
    expect(page).toContain('.el-message-box .ai-confirm-cancel');
    expect(page).toMatch(/const onRemoveSearch[\s\S]{0,500}confirmDanger\(/);
    expect(page).toMatch(/const onDeleteKey[\s\S]{0,500}confirmDanger\(/);
    expect(page).toMatch(/const handleDeletePrice[\s\S]{0,400}confirmDanger\(/);
    const handleDeleteBlock = blockBetween(page, 'const handleDelete = async', 'const handleTest = async');
    expect(handleDeleteBlock).toContain('confirmDanger(');
  });

  it('厂商删除弹窗：打开即聚焦取消，确认删除为红字红边危险按钮', () => {
    const vdBlock = blockBetween(page, 'vendor-del-dialog', '</el-dialog>');
    expect(vdBlock).toContain('@opened="focusVendorDeleteCancel"');
    expect(vdBlock).toContain('ref="vendorDeleteCancelRef"');
    expect(vdBlock).toMatch(/<el-button[\s\S]{0,120}type="danger"[\s\S]{0,160}plain[\s\S]{0,260}确认删除/);
  });

  it('危险入口统一红字红边：「删除这个厂商」「删除模型」下拉项与空态按钮', () => {
    expect((page.match(/class="vc-danger-item"/g) || []).length).toBeGreaterThanOrEqual(2);
    expect(page).toMatch(/删除这个厂商…[\s\S]{0,80}<\/el-dropdown-item>|class="vc-danger-item"[\s\S]{0,120}删除这个厂商…/);
    const emptyVendorBlock = blockBetween(page, 'class="vc-empty-vendor"', '<template v-else>');
    expect(emptyVendorBlock).toMatch(/<el-button[\s\S]{0,200}删除这个厂商…/);
    expect(emptyVendorBlock).toMatch(/type="danger"[\s\S]{0,120}plain|plain[\s\S]{0,120}type="danger"/);
    expect(page).toMatch(/\.vc-danger-item\s*\{[^}]*color:\s*var\(--el-color-danger\)/);
  });

  it('厂商列表钥匙圆点改中性色、状态用文字说清；钥匙 chip 不拿橙红当未探测', () => {
    expect(page).not.toContain('vendorDotClass');
    expect(page).not.toContain('vendorDotTip');
    expect(page).toContain('vendorStatusOf(g)');
    expect(page).toContain('vc-nav-status');
    expect(pure).toContain('export function vendorStatusOf');
    const dotCss = blockBetween(page, '.vc-dot {', '}');
    expect(dotCss).toMatch(/background:\s*var\(--app-faint\)/);
    expect(dotCss).not.toContain('el-color-warning');
    expect(dotCss).not.toContain('el-color-success');
  });

  it('最后一把钥匙不能删/停用时 hover 给说明「最后一把启用中的钥匙不能删除或停用」', () => {
    expect(page).toContain('最后一把启用中的钥匙不能删除或停用');
    expect(page).toContain('isLastEnabledKey(row)');
    expect(card).toContain('最后一把启用中的钥匙不能删除或停用');
  });
});

describe('N-03 页头补回一行说明', () => {
  it('AI 模型与钥匙 = 标题 + 一行说明 + 操作（OperationsPageHeader 风格）', () => {
    const header = blockBetween(page, '<OperationsPageHeader', '</OperationsPageHeader>');
    expect(header).toContain('title="AI 模型与钥匙"');
    expect(header).toContain('subtitle="管理 AI 模型配置、厂商接入与加密钥匙；保存即对助手生效"');
    expect(header).toContain('用量明细');
    expect(header).toContain('刷新');
  });
});

describe('Q8 筛选按钮词表', () => {
  it('AI 模型与钥匙筛选区提交叫「搜索」、清空筛选叫「重置」；清空不再用于删数据以外', () => {
    expect(page).toContain('>搜索</el-button>');
    expect(page).toMatch(/>重置<\/el-button>/);
    expect(page).not.toContain('应用筛选');
    expect(page).not.toContain('清空筛选');
    expect(page).not.toContain('>清空</el-button>');
  });
});

describe('新增/编辑模型校验失败时自动展开藏有错误的折叠区', () => {
  it('apiKey/baseUrl 在接入设置、上下文等在参数与计费（高级）；无字段或普通字段不展开', () => {
    expect(dialogSectionsToOpenOnInvalid({ apiKey: [], baseUrl: [] })).toEqual(['access']);
    expect(dialogSectionsToOpenOnInvalid({ contextWindow: [] })).toEqual(['advanced']);
    expect(dialogSectionsToOpenOnInvalid({ apiKey: [], contextWindow: [] })).toEqual(['access', 'advanced']);
    expect(dialogSectionsToOpenOnInvalid({ modelName: [] })).toEqual([]);
    expect(dialogSectionsToOpenOnInvalid(undefined)).toEqual([]);
  });

  it('submitForm 校验失败时按字段展开对应折叠，不让必填错误藏在收起面板里', () => {
    const submit = blockBetween(page, 'const submitForm = () => {', 'const handleDelete = async');
    expect(submit).toContain('dialogSectionsToOpenOnInvalid');
    expect(submit).toContain("accessOpen.value");
    expect(submit).toContain("advancedOpen.value");
  });

  it('折叠 item name 与展开代码/初始值同口径：两块默认收起，校验失败能真正展开高级区', () => {
    expect(formBlock).toContain('<el-collapse-item name="access">');
    expect(formBlock).toContain('<el-collapse-item name="advanced">');
    expect(formBlock).not.toContain('<el-collapse-item name="adv">');
    expect(page).toContain("countAdvancedCustom(form.value, inlinePriceForm.value) > 0 ? ['advanced'] : [];");
    expect(page).toContain('const accessOpen = ref<string[]>([]);');
    expect(page).toContain('const advancedOpen = ref<string[]>([]);');
    const confirm = blockBetween(page, 'const confirmDanger = async', 'const onRemoveSearch');
    expect(confirm).toContain('focusDangerCancel();');
    expect(confirm.indexOf('focusDangerCancel();')).toBeGreaterThan(confirm.indexOf('ElMessageBox.confirm('));
  });
});

describe('vendorStatusOf 厂商状态文字', () => {
  it('未设置钥匙 / 还没探测过余额 / 已接入，均用文字说清', () => {
    expect(vendorStatusOf({ keyRows: [], hasKeys: false, accessConfigured: false } as any)).toBe('未设置钥匙');
    expect(vendorStatusOf({ keyRows: [{ balanceStatus: null }], hasKeys: true, accessConfigured: true } as any)).toBe('还没探测过余额');
    expect(vendorStatusOf({ keyRows: [{ balanceStatus: 'OK' }], hasKeys: true, accessConfigured: true } as any)).toBe('已接入');
    expect(vendorStatusOf({ keyRows: [], hasKeys: false, accessConfigured: true } as any)).toBe('已接入');
  });
});
