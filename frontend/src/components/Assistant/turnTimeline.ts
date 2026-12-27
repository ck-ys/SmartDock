/**
 * 过程行时间线（2026-12-20 拍板 Q1–Q5/Q7；2026-12-27 Q9 过程行重构）：纯函数。
 *
 * 一条时间线：正文段、思考段、工具步按事件 seq 升序交错；
 * 连续「思考 + 普通工具」≥2 并成一行（group），组内保留原始先后顺序（items）；
 * 遇到正文 / 待办 / 子智能体 / 特殊工具即断开（不并组）。
 * 旧数据无 seq 的排最后（稳定保序）；legacy 思考段 seq=-1 置顶。
 */
import type { AssistantStep, TextSeg, ThinkSeg } from './useAssistant';
import { toolCategory } from './trace';
import { knowledgeStepSummary } from './knowledgeRefs';
import { isDocToolboxReadAction, isTurnFileWriteStep } from './turnFiles';
import { stepFilePath } from './turnStats';

export type TlGroupEntry =
  | { kind: 'think'; seg: ThinkSeg }
  | { kind: 'step'; step: AssistantStep };

export type TlItem =
  | { kind: 'text'; seg: TextSeg; seq: number }
  | { kind: 'think'; seg: ThinkSeg; seq: number }
  | { kind: 'group'; gid: string; steps: AssistantStep[]; items: TlGroupEntry[]; seq: number }
  | { kind: 'single'; step: AssistantStep; seq: number }
  | { kind: 'todo'; step: AssistantStep; seq: number }
  | { kind: 'subagent'; step: AssistantStep; seq: number };

export interface TimelineInput {
  textSegs?: TextSeg[] | null;
  thinkSegs?: ThinkSeg[] | null;
  steps: AssistantStep[];
  /** WP-E 旧入口保留兼容；Q9-08 起 dispatch_subagent 一律渲染摘要行（抽屉 / 会话页同样生效） */
  subagentMode?: boolean;
  /** 特殊工具（被挡卡 / 技能安装卡 / MCP）：单独成行且断开两边 */
  isSpecial: (s: AssistantStep) => boolean;
}

function seqOfStep(s: AssistantStep): number {
  return typeof s.seq === 'number' ? s.seq : Number.MAX_SAFE_INTEGER;
}

export function buildTimeline(input: TimelineInput): TlItem[] {
  const raw: TlItem[] = [];
  for (const seg of input.thinkSegs ?? []) {
    raw.push({ kind: 'think', seg, seq: typeof seg.seq === 'number' ? seg.seq : -1 });
  }
  for (const step of input.steps) {
    const seq = seqOfStep(step);
    if (step.name === 'dispatch_subagent') {
      raw.push({ kind: 'subagent', step, seq });
    } else if (step.name === 'todo_write') {
      raw.push({ kind: 'todo', step, seq });
    } else {
      // 普通工具与特殊工具都先按单步行进 raw；特殊工具在合并阶段由 isSpecial 拦住（不并组、断开两边）
      raw.push({ kind: 'single', step, seq });
    }
  }
  for (const seg of input.textSegs ?? []) {
    raw.push({ kind: 'text', seg, seq: typeof seg.seq === 'number' ? seg.seq : Number.MAX_SAFE_INTEGER });
  }
  const sorted = raw.slice().sort((a, b) => a.seq - b.seq);
  const out: TlItem[] = [];
  const isMergeable = (it: TlItem): boolean => {
    if (it.kind === 'think') {
      return true;
    }
    return it.kind === 'single' && !input.isSpecial(it.step) && it.step.name !== 'todo_write';
  };
  for (let i = 0; i < sorted.length; ) {
    const cur = sorted[i];
    if (!isMergeable(cur)) {
      out.push(cur);
      i++;
      continue;
    }
    // 收集连续「思考或普通工具」（排序后相邻，中间没有正文 / 待办 / 子智能体 / 特殊工具）
    let j = i + 1;
    while (j < sorted.length && isMergeable(sorted[j])) {
      j++;
    }
    const entries: TlGroupEntry[] = [];
    const steps: AssistantStep[] = [];
    for (let k = i; k < j; k++) {
      const it = sorted[k];
      if (it.kind === 'think') {
        entries.push({ kind: 'think', seg: it.seg });
      } else if (it.kind === 'single') {
        entries.push({ kind: 'step', step: it.step });
        steps.push(it.step);
      }
    }
    const size = j - i;
    if (size === 1) {
      out.push(cur);
    } else if (steps.length === 0) {
      // 连续多个思考段（无工具）不并组，维持原逐段排在时间线
      for (let k = i; k < j; k++) {
        out.push(sorted[k]);
      }
    } else {
      // 多审 P2-1：gid 不带排序下标——时间线前面插入/删除一项时组键不变，展开态与
      // autoFailOpened 记忆不会丢、DOM 不重建（同 thread 内步骤 id 唯一即可作键）
      out.push({ kind: 'group', gid: `g:${steps[0].id}`, steps, items: entries, seq: cur.seq });
    }
    i = j;
  }
  return out;
}

/** Q9-14：思考收起态只显最新一行非空摘要 */
export function thinkLatestLine(text: string): string {
  const lines = (text || '')
    .split(/\r?\n/)
    .map((s) => s.trim())
    .filter(Boolean);
  return lines.length ? lines[lines.length - 1] : '';
}

/** 文件类行（读取/写入/编辑）：单步文件行带文件图标 + 文件名 */
export function isFileRowStep(step: AssistantStep): boolean {
  return step.name === 'read_file' || isTurnFileWriteStep(step) || isDocToolboxReadAction(step);
}

function isFileWriteStep(step: AssistantStep): boolean {
  return isTurnFileWriteStep(step);
}

/** 图标优先级（Q7-1）：有改文件 → pencil，否则有执行 → terminal，再否则 search；不用 layers */
export function groupIconKind(steps: AssistantStep[]): 'pencil' | 'terminal' | 'search' {
  const ok = steps.filter((s) => s.status !== 'err' && s.status !== 'denied' && s.status !== 'stopped');
  if (ok.some((s) => isFileWriteStep(s))) {
    return 'pencil';
  }
  if (ok.some((s) => toolCategory(s.name) === 'exec')) {
    return 'terminal';
  }
  return 'search';
}

export function groupFailCount(steps: AssistantStep[]): number {
  return steps.filter((s) => s.status === 'err').length;
}

/** 纯改文件组（Q3-1）：全是文件写步骤（失败的写文件也算），才在行里列文件名 */
export function isPureFileGroup(steps: AssistantStep[]): boolean {
  if (!steps.length) {
    return false;
  }
  return steps.every((s) => isFileWriteStep(s));
}

/** 纯改文件组里成功写入的文件名（去重、按出现顺序），最多显示 max 个（默认 3），其余折 +N */
export function groupFilePaths(steps: AssistantStep[], max = 3): { shown: string[]; rest: number } {
  if (!isPureFileGroup(steps)) {
    return { shown: [], rest: 0 };
  }
  const seen = new Set<string>();
  const all: string[] = [];
  for (const s of steps) {
    if (s.status === 'err') {
      continue;
    }
    const p = stepFilePath(s);
    if (p && !seen.has(p)) {
      seen.add(p);
      all.push(p);
    }
  }
  const shown = all.slice(0, Math.max(0, max));
  return { shown, rest: Math.max(0, all.length - shown.length) };
}

/** 步骤前动词（ZCode 字样）：已完成态用「已…」；运行中 / 失败 / 已停止 / 已拒绝不冒充完成（Q9-15） */
export function kidVerbOf(step: AssistantStep): string {
  if (step.status === 'run' || step.status === 'err' || step.status === 'stopped' || step.status === 'denied') {
    return runningVerbOf(step);
  }
  if (step.name === 'read_file' || isDocToolboxReadAction(step)) {
    return '已读取';
  }
  if (step.name === 'write_file') {
    return '已写入';
  }
  if (step.name === 'edit_file') {
    return '已编辑';
  }
  if (step.name === 'knowledge_search') {
    return '已查询知识库';
  }
  if (step.name === 'web_search' || /^search_/.test(step.name)) {
    return '已搜索';
  }
  const cat = toolCategory(step.name);
  if (cat === 'exec') {
    return '已执行';
  }
  if (cat === 'read') {
    return '已查阅';
  }
  if (cat === 'write') {
    return '已修改';
  }
  return step.verb || step.name;
}

/** 运行中当前步骤写法（Q6-1）：修改 / 写入 / 编辑 / 读取 / 执行 / 查阅 / 搜索 */
export function runningVerbOf(step: AssistantStep): string {
  if (step.name === 'edit_file') {
    return '修改';
  }
  if (step.name === 'write_file') {
    return '写入';
  }
  if (step.name === 'read_file' || isDocToolboxReadAction(step)) {
    return '读取';
  }
  if (step.name === 'knowledge_search') {
    return '查询知识库';
  }
  if (step.name === 'web_search' || /^search_/.test(step.name)) {
    return '搜索';
  }
  const cat = toolCategory(step.name);
  if (cat === 'exec') {
    return '执行';
  }
  if (cat === 'read') {
    return '查阅';
  }
  if (cat === 'write') {
    return '修改';
  }
  return step.verb || step.name;
}

/** 单步行字样（Q9-01）：文件行只写动词（文件名另列）；非文件行保留目标（已执行 命令 / 已搜索 关键词），
 *  不再只剩「已执行 1 命令」。查询知识库 / 询问保持专门口径。 */
export function singleSummaryText(step: AssistantStep): string {
  if (isFileRowStep(step)) {
    return kidVerbOf(step);
  }
  if (step.name === 'knowledge_search') {
    return step.resultFull ? knowledgeStepSummary(step.resultFull, step.name) : '查询知识库';
  }
  if (step.name === 'ask_user') {
    return '已询问';
  }
  const verb = kidVerbOf(step);
  const target = stepTargetText(step);
  if (target && target !== verb && target !== step.verb && target !== '调用工具') {
    return `${verb} ${target}`;
  }
  return verb;
}

function parseArgsObj(argsText: string): Record<string, unknown> | null {
  try {
    const o = JSON.parse(argsText || '{}');
    return o && typeof o === 'object' && !Array.isArray(o) ? (o as Record<string, unknown>) : null;
  } catch {
    return null;
  }
}

/** 单步行/明细行的目标文本：命令、查询词、路径；取不到退回步骤动词 */
export function stepTargetText(step: AssistantStep): string {
  const a = parseArgsObj(step.argsText);
  const pick = (...keys: string[]): string => {
    for (const k of keys) {
      const v = a?.[k];
      if (typeof v === 'string' && v.trim()) {
        return v.trim();
      }
    }
    return '';
  };
  const cat = toolCategory(step.name);
  if (cat === 'exec') {
    const cmd = pick('command', 'script', 'cmd');
    if (cmd) {
      return cmd;
    }
  }
  if (step.name === 'knowledge_search' || step.name === 'web_search' || /^search_/.test(step.name)) {
    const q = pick('query', 'pattern', 'keyword');
    if (q) {
      return q;
    }
  }
  // DSFlash D-02：grep/glob 的关键词在 pattern / glob 里，path 只是搜索目录，不能把目录当目标
  if (/^(grep|glob)_/.test(step.name)) {
    const q = pick('pattern', 'glob', 'query', 'keyword', 'path');
    if (q) {
      return q;
    }
  }
  if (isFileRowStep(step)) {
    const p = stepFilePath(step) || pick('path', 'file_path', 'filePath', 'file');
    if (p) {
      return p;
    }
  }
  const p = pick('path', 'query', 'keyword', 'name', 'title');
  if (p) {
    return p;
  }
  return step.verb || step.name;
}
