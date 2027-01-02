import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (name: string) => fs.readFileSync(path.resolve(HERE, name), 'utf8');

/**
 * 外接知识库（二期之二 WP4-B）前端接线守卫（node 环境读源码）：
 * 解析纯函数接入 useAssistant / TurnBlock / turnTimeline；来源卡只用纯文本 + http/https 白名单；
 * 未知编号不做死链；降级 / 阻断 / 空结果状态有对应 UI。
 */
describe('知识库对话引用接线守卫', () => {
  it('useAssistant：knowledge_search 解析、只在 OK 合并、状态记录与 run 错误识别', () => {
    const src = read('useAssistant.ts');
    expect(src).toContain("from './knowledgeRefs'");
    expect(src).toContain('parseKnowledgeSearchResult');
    expect(src).toContain('mergeKnowledgeReferences');
    expect(src).toContain('knowledgeStatusFromRunError');
    // 2026-12-27 对齐 ZCode 工作包 B：ACT 词典挪到 toolVerbs.ts 纯模块，useAssistant 原样转出
    expect(read('toolVerbs.ts')).toContain("knowledge_search: '查询知识库'");
    expect(src).toContain('export { ACT };');
    expect(src).toContain("s.name === 'knowledge_search'");
    expect(src).toContain("kRes.status === 'OK'");
    expect(src).toContain("kRes.status === 'BLOCKED'");
    expect(src).toContain('turn.knowledgeStatus = kbStatus');
    expect(src).toContain('knowledgeSources?: KnowledgeReference[]');
    expect(src).toContain('knowledgeStatus?: KnowledgeSearchStatus | null');
  });

  it('Q1 系统先查：useAssistant 监听 knowledge_pre_search，TurnBlock 按预查标记展示专用状态行 / 尾注', () => {
    const ua = read('useAssistant.ts');
    expect(ua).toContain("name === 'knowledge_pre_search'");
    expect(ua).toContain('parseKnowledgePreSearchEvent');
    expect(ua).toContain('turn.knowledgePreSearch = true');
    expect(ua).toContain('knowledgePreSearch?: boolean');
    expect(ua).toContain('knowledgePreSearch: false');

    const refs = read('knowledgeRefs.ts');
    expect(refs).toContain('export function parseKnowledgePreSearchEvent');
    expect(refs).toContain('export function knowledgePreSearchStatusText');
    expect(refs).toContain('export function knowledgePreSearchFootnote');
    expect(refs).toContain('已查知识库 · 命中');
    expect(refs).toContain('未命中相关资料');
    expect(refs).toContain('本回答引用了知识库');
    expect(refs).toContain('以下内容来自模型通用知识');

    const tb = read('TurnBlock.vue');
    expect(tb).toContain('knowledgePreSearchStatusText');
    expect(tb).toContain('knowledgePreSearchFootnote');
    expect(tb).toContain('turn.knowledgePreSearch');
    expect(tb).toContain('class="kb-presearch"');
    expect(tb).toContain('class="kb-footnote"');
    // 既有模型自查链路的文案与阻断卡仍保留（不被预查专用文案顶掉）
    expect(tb).toContain('KNOWLEDGE_UNAVAILABLE_TEXT');
    expect(tb).toContain('KNOWLEDGE_BLOCKED_TEXT');
    expect(tb).toContain('KNOWLEDGE_EMPTY_TEXT');
  });

  it('md.linkRefs：支持已知编号集合，只包集合内编号（未知编号保留文本）', () => {
    const src = read('md.ts');
    expect(src).toContain('max: number | Iterable<number>');
    expect(src).toContain('allow = (n) => set.has(n)');
    expect(src).toContain('allow(n) ?');
  });

  it('TurnBlock：来源卡组件、[n] 有效编号、降级 / 阻断 / 空结果提示与固定文案', () => {
    const src = read('TurnBlock.vue');
    expect(src).toContain("import KnowledgeSources from './KnowledgeSources.vue'");
    expect(src).toContain('<knowledge-sources v-if="hasFoot && knowledgeItems.length"');
    expect(src).toContain(':hot-ref="hotRef"');
    expect(src).toContain('const refTargets = computed<number[] | number>');
    expect(src).toContain('linkRefs(props.turn.answerHtml, refTargets.value)');
    expect(src).toContain('linkRefs(renderMd(seg.text), refTargets.value)');
    expect(src).toContain("turn.knowledgeStatus === 'DEGRADED'");
    expect(src).toContain("turn.knowledgeStatus === 'BLOCKED'");
    expect(src).toContain("turn.knowledgeStatus === 'EMPTY'");
    expect(src).toContain('KNOWLEDGE_UNAVAILABLE_TEXT');
    expect(src).toContain('KNOWLEDGE_BLOCKED_TEXT');
    expect(src).toContain('KNOWLEDGE_EMPTY_TEXT');
    expect(src).toContain("turn.knowledgeStatus !== 'BLOCKED'");
    expect(src).toContain('.ks-card[data-ref="${n}"]');
    expect(src).toContain('knowledgeStepSummary');
  });

  it('KnowledgeSources：纯文本插值、无 v-html/innerHTML，URL 再过 safeHttpUrl 白名单', () => {
    const src = read('KnowledgeSources.vue');
    expect(src).toContain("import { safeHttpUrl");
    expect(src).toContain('safeHttpUrl(it.sourceUrl)');
    expect(src).toMatch(/\{\{\s*it\.fileName\s*\}\}/);
    expect(src).toMatch(/\{\{\s*snippetOf\(it\)\s*\}\}/);
    expect(src).not.toMatch(/\bv-html\s*=/);
    expect(src).not.toMatch(/\.innerHTML\s*=/);
    expect(src).toContain('rel="noopener noreferrer"');
    expect(src).toContain('grid-template-columns: repeat(auto-fit, minmax(min(260px, 100%), 1fr))');
    expect(src).toContain('@media (max-width: 560px)');
  });

  it('工具步骤：trace 归类为查阅、turnTimeline 显示「查询知识库」与条数', () => {
    const trace = read('trace.ts');
    expect(trace).toContain('/^knowledge_search$/');
    const tl = read('turnTimeline.ts');
    expect(tl).toContain("from './knowledgeRefs'");
    expect(tl).toContain("step.name === 'knowledge_search'");
    expect(tl).toContain('已查询知识库');
    expect(tl).toContain('knowledgeStepSummary(step.resultFull, step.name)');
  });

  it('跨栈契约：后端 KnowledgeSearchTools 工具名 / 状态 / 引用字段与前端解析一致', () => {
    const repoRoot = path.resolve(HERE, '../../../..');
    const backend = fs.readFileSync(
      path.resolve(
        repoRoot,
        'backend/ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/engine/tools/KnowledgeSearchTools.java'
      ),
      'utf8'
    );
    const refs = read('knowledgeRefs.ts');
    expect(backend).toContain('TOOL_NAME = "knowledge_search"');
    expect(backend).toContain('@Tool(name = TOOL_NAME');
    expect(refs).toContain("KNOWLEDGE_TOOL = 'knowledge_search'");
    expect(read('toolVerbs.ts')).toContain("knowledge_search: '查询知识库'");
    expect(read('trace.ts')).toContain('/^knowledge_search$/');

    for (const status of ['OK', 'EMPTY', 'DEGRADED', 'BLOCKED']) {
      expect(backend).toContain(`STATUS_${status} = "${status}"`);
      expect(refs).toContain(status);
    }
    for (const field of ['index', 'fileName', 'snippet', 'page', 'kbName', 'score']) {
      expect(backend).toContain(`r.put("${field}"`);
      expect(refs).toContain(field);
    }
    expect(backend).toContain('out.put("tool", TOOL_NAME)');
    expect(backend).toContain('out.putArray("references")');
  });
});
