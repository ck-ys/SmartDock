/**
 * Q4.12 Admin 监控：标题改「应用监控」，去掉英文产品名与开发语气。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const page = fs.readFileSync(path.join(HERE, 'index.vue'), 'utf8').replace(/\r\n/g, '\n');

describe('Q4.12 应用监控页文案', () => {
  it('标题叫应用监控，不再出现 Admin监控 与 Spring Boot Admin', () => {
    expect(page).toContain('title="应用监控"');
    expect(page).not.toContain('Admin监控');
    expect(page).not.toContain('Spring Boot Admin');
  });

  it('空态与说明说人话，仍保留未接入与地址判断', () => {
    expect(page).toContain('未接入');
    expect(page).not.toContain('配置对应地址后，监控页会在这里打开');
    expect(page).toContain('VITE_APP_MONITOR_ADMIN');
  });
});
