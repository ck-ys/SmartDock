import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';

/**
 * Q1-1 + Q2-1 接线守卫（规则与预算页 = 模型设置）：
 * 允许用户自选默认开；开放表空范围显示全部可选行勾选；不可选行复选框禁用并标缺什么价；
 * 绿色提示条说明新加模型自动出现并默认打勾。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const admin = fs.readFileSync(path.resolve(HERE, 'index.vue'), 'utf8');

function fnBody(source: string, start: string, end: string): string {
  const from = source.indexOf(start);
  const to = source.indexOf(end, from + start.length);
  expect(from).toBeGreaterThanOrEqual(0);
  expect(to).toBeGreaterThan(from);
  return source.slice(from, to);
}

describe('规则与预算页 Q1-1 + Q2-1 接线守卫', () => {
  it('Q1-1：允许用户自选模型默认开（初值 1，未返回时兜底 1，显式 0 仍按服务端覆盖）', () => {
    expect(admin).toContain("const settingAllowSwitch = ref('1');");
    const load = fnBody(admin, 'async function loadModelSection(', 'async function refreshCapability(');
    expect(load).toContain("settingAllowSwitch.value = sv?.allowUserSwitch ?? '1';");
  });

  it('Q1-1：开关开态文案不再承诺展示单价、关闭态是计划口径，旧「默认关，防钱包被烧」已移除', () => {
    const switchAt = admin.indexOf('v-model="allowSwitchOn"');
    expect(switchAt).toBeGreaterThanOrEqual(0);
    const noteStart = admin.indexOf('<span class="cell-note">', switchAt);
    const noteEnd = admin.indexOf('</span>', noteStart);
    expect(noteStart).toBeGreaterThan(switchAt);
    expect(noteEnd).toBeGreaterThan(noteStart);
    const note = admin.slice(noteStart, noteEnd);
    expect(note).toContain('已允许（默认开）：成员在聊天输入条可换模型');
    expect(note).not.toContain('换之前就能看到单价');
    expect(note).toContain('未允许：所有用户固定用上面的助手默认模型');
    expect(note).not.toContain('默认关，防钱包被烧');
  });

  it('Q1-1：空范围显示全部可选行勾选，显式范围按清单过滤后恢复（modelOptions 先就绪再 parseScope）', () => {
    const load = fnBody(admin, 'async function loadModelSection(', 'async function refreshCapability(');
    const optionsAt = load.indexOf('modelOptions.value = o?.data ?? [];');
    const parseAt = load.indexOf('parseScope(sv?.switchScope);');
    expect(optionsAt).toBeGreaterThanOrEqual(0);
    expect(parseAt).toBeGreaterThan(optionsAt);

    const parse = fnBody(admin, 'function parseScope(', 'function gotoPricePage(');
    expect(parse).toContain('Array.isArray(arr) && arr.length > 0');
    expect(parse).toContain('const visible = new Set(modelOptions.value.map((o) => String(o.configId)));');
    expect(parse).toContain('scopeChecked.value = new Set(arr.map(String).filter((id) => visible.has(id)));');
    expect(parse).toContain('modelOptions.value.filter((o) => scopeSelectable(o)).map((o) => String(o.configId))');
  });

  it('Q2-1：开放表复选框按可选状态禁用（无默认模型也不可改，不可选且未勾禁用，已勾旧项可取消）', () => {
    const tableAt = admin.indexOf('class="scope-table"');
    expect(tableAt).toBeGreaterThanOrEqual(0);
    const disabledAt = admin.indexOf(
      ':disabled="scopeSaving || !modelForm.assistantDefaultConfigId || (!scopeSelectable(row) && !scopeChecked.has(String(row.configId)))"',
      tableAt
    );
    expect(disabledAt).toBeGreaterThan(tableAt);
    const toggle = fnBody(admin, 'function toggleScope(', 'async function saveScope(');
    expect(toggle).toContain('if (!modelForm.assistantDefaultConfigId) return;');
  });

  it('2027-01-01 审查回修：保存成功后按服务端规范化 switchScope 回填，取消最后一项不会停在 0 勾选', () => {
    const save = fnBody(admin, 'async function saveScope(', 'function parseScope(');
    expect(save).toContain("Object.prototype.hasOwnProperty.call(res.data, 'switchScope')");
    expect(save).toContain('parseScope(res.data.switchScope);');
    expect(save).toContain('parseScope(s?.data?.switchScope);');
  });

  it('2027-01-01 审查回修：已勾但不可选的旧项标红（行类 + 危险标签），仍可取消', () => {
    const fn = fnBody(admin, 'function scopeLegacyChecked(', 'function creditPriceMain(');
    expect(fn).toContain('scopeChecked.value.has(String(o.configId)) && !scopeSelectable(o)');
    expect(admin).toContain("return scopeLegacyChecked(row as AiConfigVO) ? 'legacy-blocked-row' : '';");
    expect(admin).toContain(":type=\"scopeLegacyChecked(row) ? 'danger' : 'warning'\"");
    expect(admin).toContain('background: var(--el-color-danger-light-9);');
  });

  it('Q2-1：不可选标签三支文案带「不可选 · 」前缀（缺积分价 / 缺人民币价 / 其它）', () => {
    const fn = fnBody(admin, 'function scopeBlockLabel(', 'function scopeBlockShort(');
    expect(fn).toContain("if (o.blockReasonCode === 'CREDIT_PRICE_MISSING') return '不可选 · 缺积分价';");
    expect(fn).toContain("if (o.blockReasonCode === 'CNY_PRICE_MISSING') return '不可选 · 缺人民币价';");
    expect(fn).toContain("return '不可选';");
  });

  it('Q1-1：green 提示条在 scope-box 的 scope-head 下方、开放表上方，文案已按审查纠正为不夸大', () => {
    const boxAt = admin.indexOf('<div v-if="allowSwitchOn" class="scope-box">');
    expect(boxAt).toBeGreaterThanOrEqual(0);
    const headAt = admin.indexOf('class="scope-head"', boxAt);
    const headEnd = admin.indexOf('</div>', headAt);
    const tipAt = admin.indexOf('新加的模型如果已经配好价格，会自动出现在这里并默认打勾；后来才补价格的，在表里勾一下即可。', boxAt);
    const tableAt = admin.indexOf('class="scope-table"', boxAt);
    expect(headAt).toBeGreaterThan(boxAt);
    expect(tipAt).toBeGreaterThan(headEnd);
    expect(tableAt).toBeGreaterThan(tipAt);
    expect(admin).not.toContain('配好价格后成员马上能选。');
  });
});
