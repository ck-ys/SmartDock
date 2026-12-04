import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * 助手提示容器的挂载守卫（2026-12-03 G11 量测时实测抓到）
 *
 * 助手域所有提示都走 toastStore 这一份模块级单例，由 AssistantToasts 渲染——容器没人挂，提示就静默丢掉。
 * 容器原先只挂在壳层抽屉里（components/Assistant/index.vue → AssistantDrawer），
 * 而 /agent 是「不套业务壳层」的独立分区：实测 /agent 上容器 0 个，共享代码里 76 处 pushToast
 * （翻到头「没有更早的消息了」、失败、忙、「先建一条任务」…）在工作台里全不显示。
 *
 * 落点只有一处：独立页自己挂。公共积木 AssistantWorkspace 不能挂——它还被壳内的
 * /ai/assistant 会话页复用，那一页已有抽屉那一份，再挂一条提示会显示两遍。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (rel) => fs.readFileSync(path.resolve(HERE, rel), 'utf8');

describe('助手提示容器：每个宿主恰好一份', () => {
  it('/agent 独立分区的页面自己挂了 <assistant-toasts>', () => {
    expect(read('./index.vue')).toMatch(/<assistant-toasts\s*\/>/);
  });

  it('壳层仍经抽屉挂容器（/ai/assistant 会话页、业务各页都靠这一份）', () => {
    expect(read('../../../components/Assistant/AssistantDrawer.vue')).toMatch(/<assistant-toasts/);
  });

  it('公共积木 AssistantWorkspace 不挂容器（否则壳内会话页一条提示显示两遍）', () => {
    expect(read('../../../components/Assistant/AssistantWorkspace.vue')).not.toMatch(/<assistant-toasts/);
  });
});
