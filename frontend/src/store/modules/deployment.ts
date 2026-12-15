import { defineStore } from 'pinia';
import { computed, ref } from 'vue';
import { getDeployment, type DeploymentVo, type DeployMode } from '@/api/smartdock/deployment';

/**
 * 部署形态 store（工单 F2 §5）：只存 VO 与加载状态，不 import 路由 / 其它 store。
 * - fetch(force?)：单飞（并发调用共享同一个在飞请求）；失败不抛，置 error。
 * - apply(vo)：切换形态成功 / 向导确认后直接用后端返回的 VO 覆盖。
 */
export const useDeploymentStore = defineStore('deployment', () => {
  const vo = ref<DeploymentVo | null>(null);
  const loaded = ref(false);
  const loading = ref(false);
  const error = ref('');

  let inFlight: Promise<DeploymentVo | null> | null = null;

  const mode = computed<DeployMode | null>(() => vo.value?.mode ?? null);
  const setupPending = computed(() => vo.value?.setupPending === true);
  const canChange = computed(() => vo.value?.canChange === true);
  const isSolo = computed(() => vo.value?.mode === 'solo');
  const isShared = computed(() => vo.value?.mode === 'shared');
  const isOrg = computed(() => vo.value?.mode === 'org');

  /** 每次 reset 自增；在飞的请求回来时对不上号就作废，不把上一个账号的形态回填进来 */
  let epoch = 0;

  async function fetch(force = false): Promise<DeploymentVo | null> {
    if (!force && loaded.value) return vo.value;
    if (inFlight) return inFlight;

    const myEpoch = epoch;
    loading.value = true;
    error.value = '';
    inFlight = (async () => {
      try {
        const res = await getDeployment();
        if (myEpoch !== epoch) return null;
        const data = (res as unknown as { data?: DeploymentVo })?.data ?? null;
        if (data) {
          vo.value = data;
          loaded.value = true;
        }
        return data;
      } catch (e: any) {
        // 失败不抛：页面用 error 展示，轮询 / 首屏并发调用不产生未处理 rejection
        if (myEpoch === epoch) {
          error.value = String(e?.message || '部署形态读取失败');
        }
        return null;
      } finally {
        if (myEpoch === epoch) {
          loading.value = false;
          inFlight = null;
        }
      }
    })();
    return inFlight;
  }

  function apply(next: DeploymentVo) {
    vo.value = next;
    loaded.value = true;
    error.value = '';
  }

  /** 换人登录时清空：形态与 owner 按人走，上一个账号的不能留给下一个人（在飞的请求作废，不回填） */
  function reset() {
    epoch += 1;
    vo.value = null;
    loaded.value = false;
    loading.value = false;
    error.value = '';
    inFlight = null;
  }

  return {
    vo,
    loaded,
    loading,
    error,
    mode,
    setupPending,
    canChange,
    isSolo,
    isShared,
    isOrg,
    fetch,
    apply,
    reset
  };
});
