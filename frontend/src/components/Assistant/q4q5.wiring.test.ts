import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (name: string) => fs.readFileSync(path.resolve(HERE, name), 'utf8');
const flat = (src: string) => src.replace(/\s+/g, ' ');

describe('Q4/Q5 前端接线守卫（同时锁住 Q1 预查与 Q6 灰字不被回退）', () => {
  it('useAssistant：quota_daily 识别/不自动重试/issue 拉取 + Q5 scope key + Q1 预查', () => {
    const src = read('useAssistant.ts');
    expect(src).toContain('export function isQuotaDailyError');
    expect(src).toContain("turn.issueCode = 'quota_daily'");
    expect(src).toContain('!isQuotaDaily');
    expect(src).toContain("quota_daily: {");
    expect(src).toContain("scopedAssistantKey('modelPin', currentIdentity, currentScope)");
    expect(src).not.toContain("scopedAssistantKey('modelPin', currentIdentity, currentScope, state.threadId)");
    expect(src).toContain('getRunIssue(runId)');
    // Q1 系统先查知识库逻辑保留
    expect(src).toContain("name === 'knowledge_pre_search'");
    expect(src).toContain('turn.knowledgePreSearch = true');
    expect(src).toContain('knowledgePreSearch?: boolean');
  });

  it('TurnBlock：quota_daily 三行卡/条件默认按钮/事件与禁用 + Q1 状态行与尾注', () => {
    const src = read('TurnBlock.vue');
    const text = flat(src);
    expect(src).toContain('quotaDaily');
    expect(text).toContain('这轮没等到回答：这个模型今天的免费次数已用完（明天恢复）');
    expect(text).toContain('为什么等没用：这不是请求太快，等 60 秒再点还是失败');
    expect(text).toContain('出路：先');
    expect(text).toContain('换一个模型');
    expect(text).toContain('选好后再点');
    expect(text).not.toContain('选个别的模型');
    expect(text).toContain('换一个模型');
    expect(text).toContain('用默认模型再问一次');
    expect(text).toContain('查看服务商原文');
    expect(src).toContain("emit('open-model-picker')");
    expect(src).toContain("emit('resend-run', turn.question)");
    expect(src).toContain("emit('retry-with-default', turn.question)");
    expect(src).toContain('canUseDefaultModel');
    expect(src).toContain('currentIsDefault');
    expect(src).toContain(':disabled="threadBusy"');
    expect(src).toContain("'open-model-picker': []");
    expect(src).toContain("'retry-with-default': [text: string]");
    expect(src).toContain('issueAdmin');
    // Q1 保留
    expect(src).toContain('knowledgePreSearchStatusText');
    expect(src).toContain('knowledgePreSearchFootnote');
    expect(src).toContain('turn.knowledgePreSearch');
  });

  it('Composer：Q5 新 key（无 tid）/ 默认与上次使用标签 / 说明行 / Q4 openModelPicker / Q6 灰字', () => {
    const src = read('Composer.vue');
    expect(src).toContain("scopedAssistantKey('modelPin', identity.value, getActiveScope())");
    expect(src).not.toContain('modelPinKey(tid)');
    expect(src).not.toContain('modelPinKey(props.state.threadId)');
    const readPin = src.slice(src.indexOf('function readPin()'), src.indexOf('function pickModel('));
    expect(readPin).not.toContain('props.state.threadId');
    expect(readPin).toContain('adoptLegacyModelPin(modelPinKey(), localStorage)');
    expect(readPin).toContain('localStorage.removeItem(key)');
    expect(readPin).toContain('modelPinKey()');
    expect(readPin).toContain('healModelPin');
    const pick = src.slice(src.indexOf('function pickModel('), src.indexOf('/** 输入条弹层互斥'));
    expect(pick).toContain('nextModelPin');
    expect(pick).toContain('localStorage.setItem(modelPinKey()');
    expect(pick).toContain('localStorage.removeItem(modelPinKey())');

    expect(src).toContain('function openModelPicker(');
    expect(src).toContain('pickerHintMode');
    expect(src).toContain('modelPickerHint');
    expect(src).toContain('modelRowTag');
    expect(src).toContain('modelRowTagLabel');
    expect(src).toContain('zpicker-hint');
    expect(src).toContain('mtag-def');
    expect(src).toContain('mtag-last');
    expect(src).toContain('上次使用');
    expect(src).toContain("'model-state': [");
    expect(src).toContain("emit('model-state'");
    const exposed = src.slice(src.indexOf('defineExpose({'));
    expect(exposed).toContain('openModelPicker');
    expect(exposed).toContain('switchToDefault');
    expect(src).toContain('currentIsDefaultModel');
    expect(src).toContain('canUseDefaultModel');

    // Q6 审慎灰字保留；390 两行高度 42px 依赖 640 断点的 1.75 行高
    expect(src).toContain('data-cautious-hint');
    expect(src).toContain('data-cautious-detail');
    expect(src).toContain('cautiousHintText(props.cautiousExpert)');
    const flatSrc = flat(src);
    expect(flatSrc).toContain('.cautious-hint { line-height: 1.75; }');
    expect(flatSrc).toContain('.cautious-hint .ch-detail { line-height: 1.75; }');
  });

  it('MsgFlow：把 Q4 事件与默认模型状态透传给 TurnBlock', () => {
    const src = read('MsgFlow.vue');
    expect(src).toContain('canUseDefaultModel');
    expect(src).toContain('currentIsDefault');
    expect(src).toContain("'open-model-picker': []");
    expect(src).toContain("'retry-with-default': [text: string]");
    expect(src).toContain("@open-model-picker=\"emit('open-model-picker')\"");
    expect(src).toContain("@retry-with-default=\"(t) => emit('retry-with-default', t)\"");
    expect(src).toContain(':can-use-default-model="canUseDefaultModel"');
    expect(src).toContain(':current-is-default="currentIsDefault"');
  });

  it('Workspace：Q4 事件接到 Composer、Q5 模型状态联动、Q6 提醒与灰字保留', () => {
    const src = read('AssistantWorkspace.vue');
    expect(src).toContain('@model-state="onComposerModelState"');
    expect(src).toContain('@open-model-picker="onOpenModelPickerFromCard"');
    expect(src).toContain("@retry-with-default=\"onRetryWithDefault\"");
    expect(src).toContain(':can-use-default-model="composerModelState.canUseDefault"');
    expect(src).toContain(':current-is-default="composerModelState.currentIsDefault"');
    expect(src).toContain('composerRef.value?.openModelPicker');
    expect(src).toContain('composerRef.value?.switchToDefault');
    expect(src).toContain('function onRetryWithDefault');
    expect(src).toContain('CautiousExpertReminder');
    expect(src).toContain(':cautious-expert="selectedExpert"');
    expect(src).toContain('@cautious-detail="openCautiousReminder"');
  });

  it('AssistantDrawer：同样接上 Q4 打开选择器 / 切默认重发，避免抽屉里按钮空转', () => {
    const src = read('AssistantDrawer.vue');
    expect(src).toContain('@model-state="onComposerModelState"');
    expect(src).toContain('@open-model-picker="onOpenModelPickerFromCard"');
    expect(src).toContain("@retry-with-default=\"onRetryWithDefault\"");
    expect(src).toContain('composerRef.value?.openModelPicker');
    expect(src).toContain('composerRef.value?.switchToDefault');
  });

  it('workspaceDock：quota_daily 不出底部横幅', () => {
    const src = read('workspaceDock.ts');
    expect(src).toContain("'quotaDaily'");
    expect(src).toContain("'quota_daily'");
  });
});
