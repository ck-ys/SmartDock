import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.join(HERE, '..', '..', '..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8').replace(/\r\n/g, '\n');

describe('Q3.8 任务调度中心页头与空态去重', () => {
  const page = read('views/monitor/snailjob/index.vue');

  it('「当前部署未接入任务调度中心」只在空态出现一次，保留联系部署管理员那句', () => {
    expect((page.match(/当前部署未接入任务调度中心/g) || []).length).toBe(1);
    expect(page).toContain('当前部署未接入任务调度中心；请联系部署管理员配置地址。');
  });

  it('有地址时页头提示仍保留', () => {
    expect(page).toContain('若长时间无法打开或空白，请确认任务调度中心服务已部署并可访问。');
  });
});
