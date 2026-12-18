import { reactive } from 'vue';
import { listAssistantMcpMembers, type AssistantMcpMemberRow } from '@/api/smartdock/assistant';
import { buildToolServerMap } from './trace';
import { currentScopeEpoch, isScopeEpochCurrent } from '@/utils/scopeContext';

/**
 * MCP 服务名目录（2026-12-11 批 3 Q10）：工具事件只带工具名、不带服务名，
 * 用成员只读清单（真实调用账本，近 90 天）做一次映射，让 MCP 调用能显示
 * 「MCP · filesystem」。拿不到清单或工具没调用过 → 映射缺失，行按普通工具降级。
 *
 * <p>不做定时刷新：清单在会话开始时拉一次；本轮新调用的工具在下一次进入时可见，
 * 比每回合打一次接口更稳（接口失败也不影响聊天主链）。</p>
 *
 * Q2/Q3 作用域集成分口：切作用域时 resetMcpCatalog() 清旧格映射并递增代号；
 * 旧在途响应的 epoch 已失效或代号已变 → 整包丢弃，不写进新作用域。
 */
const state = reactive({
  loaded: false,
  loading: false,
  toolServer: {} as Record<string, string>
});

let inflight: Promise<void> | null = null;
let generation = 0;

/** 切作用域/身份：清空旧作用域内存态，并让旧在途请求的结果作废 */
export function resetMcpCatalog(): void {
  generation += 1;
  inflight = null;
  state.loaded = false;
  state.loading = false;
  state.toolServer = {};
}

export function ensureMcpCatalog(force = false): Promise<void> {
  if (state.loaded && !force) {
    return Promise.resolve();
  }
  if (inflight) {
    return inflight;
  }
  const gen = generation;
  const epoch = currentScopeEpoch();
  state.loading = true;
  const request = listAssistantMcpMembers()
    .then((res) => {
      if (gen !== generation || !isScopeEpochCurrent(epoch)) {
        return; // 切作用域后迟到的旧响应丢弃
      }
      // request 拦截器已解包成 R 对象（与 McpPanel / 自动化编辑页同一取法）
      const rows = (res as unknown as { data?: AssistantMcpMemberRow[] })?.data ?? [];
      state.toolServer = buildToolServerMap(rows);
      state.loaded = true;
    })
    .catch(() => {
      if (gen !== generation || !isScopeEpochCurrent(epoch)) {
        return;
      }
      // 没权限 / 网络失败：保持空表，MCP 行降级为普通工具行。
      // 2026-12-11 审查 P2-6：失败不置 loaded，下一次进入会话还能重试；
      // 置 true 会让一次网络抖动把本会话的 MCP 标注永久降级。
      state.toolServer = {};
      state.loaded = false;
    })
    .finally(() => {
      if (gen === generation) {
        state.loading = false;
        if (inflight === request) {
          inflight = null;
        }
      }
    });
  inflight = request;
  return request;
}

export function mcpServerOf(toolName: string): string {
  return state.toolServer[toolName] ?? '';
}

export function useMcpCatalog() {
  return state;
}
