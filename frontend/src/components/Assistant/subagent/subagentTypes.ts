/**
 * 子智能体工作台共享类型（WP-E 只读消费后端契约 §4.4）。
 *
 * 后端契约字段与 `@/api/smartdock/assistant/subagent` 逐字一致（WP-D 创建）；
 * 这里只做视图层别名，不复制字段、不运行期依赖。
 */
import type {
  SubagentRunVo,
  SubagentEventVo,
  SubagentDirectoryVo,
  SubagentEventsVo,
  SubagentStopVo
} from '@/api/smartdock/assistant/subagent';

export type RunVo = SubagentRunVo;
export type EventVo = SubagentEventVo;
export type DirectoryVo = SubagentDirectoryVo;
export type EventsVo = SubagentEventsVo;
export type StopVo = SubagentStopVo;

export type SubagentStatus =
  | 'running'
  | 'waiting'
  | 'blocked'
  | 'completed'
  | 'failed'
  | 'cancelled'
  | 'lost';

export interface SubagentEventsResponse {
  events: EventVo[];
  nextSeq?: number;
  status?: string;
  done?: boolean;
}

export interface SubagentStopResponse {
  runId?: string;
  status?: string;
  message?: string;
}

export type SubagentTodoStatus = 'pending' | 'in_progress' | 'completed';

export interface SubagentTodoView {
  content: string;
  status: SubagentTodoStatus;
  priority: string;
}

export type SubagentDiffType = 'add' | 'del' | 'same';

export interface SubagentDiffRow {
  type: SubagentDiffType;
  text: string;
}

export interface SubagentEditedFile {
  path: string;
  added: number;
  removed: number;
  version?: number | null;
  diff: SubagentDiffRow[];
}

export interface SubagentToolLine {
  kind: 'tool';
  key: string;
  tool: string;
  argsSummary: string;
  status: 'run' | 'ok' | 'err';
  durationMs?: number;
  summary?: string;
}

export interface SubagentTextLine {
  kind: 'text';
  key: string;
  text: string;
}

export interface SubagentResultLine {
  kind: 'result';
  key: string;
  text: string;
}

export interface SubagentErrorLine {
  kind: 'error';
  key: string;
  text: string;
}

export type SubagentTimelineItem = SubagentToolLine | SubagentTextLine | SubagentResultLine | SubagentErrorLine;

export interface SubagentDispatchResult {
  status?: string;
  runId?: string;
  name?: string;
  message?: string;
  resultSummary?: string;
}

export interface SubagentDispatchArgs {
  name?: string;
  task?: string;
}

export type SubagentTone = 'blue' | 'green' | 'orange' | 'purple' | 'cyan';

export type SubagentDotKind = 'run' | 'done' | 'fail' | 'wait' | 'off';

export interface SidePaneTab {
  key: string;
  kind: 'files' | 'review' | 'directory' | 'child';
  runId?: string;
  label: string;
  closable: boolean;
}
