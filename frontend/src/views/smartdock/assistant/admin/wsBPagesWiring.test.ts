import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { compileTemplate, parse } from '@vue/compiler-sfc';
import {
  creditPriceText,
  cnyPriceText,
  modelIdDisplayName,
  subagentModelDisplayLabel,
  thinkingTierSummary,
  tokenCountText
} from './displayCopy';
import { SCENE_TOOLS, sceneRows, toolBusinessLabel, toolWhyLabel } from './toolScene';
import { formatTableCounts } from '../audit/auditView';

/**
 * WS-B 11 条缺陷守卫（2026-12-29 页面缺陷审查 Q2.1–Q2.9、Q4.17、Q7.2）。
 * 纯函数行为断言 + 源码接线断言；纯函数覆盖新输入场景，不依赖浏览器。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC_ROOT = path.resolve(HERE, '../../../..');
const read = (rel: string) => fs.readFileSync(path.join(SRC_ROOT, rel), 'utf8').replace(/\r\n/g, '\n');

const settingsSrc = () => read('views/smartdock/agent/settings.vue');
const adminSrc = () => read('views/smartdock/assistant/admin/index.vue');
const agentsPaneSrc = () => read('views/smartdock/assistant/admin/components/AdminAgentsPane.vue');
const auditSrc = () => read('views/smartdock/assistant/audit/index.vue');

describe('Q2.2 运行健康 chips 选择器命中（不再嵌在 .adm-card 下）', () => {
  it('index.vue 样式里 .health-grid/.health-chips/.hchip 不再嵌套在 .adm-card.health-card 内', () => {
    const src = adminSrc();
    expect(src).not.toMatch(/&\.health-card\s*\{/);
    // 仅检查 <style> 区块，避免匹配到模板里 class="adm-card model-card ... health-card" 之类无关组合
    const styles = src.slice(src.indexOf('<style'));
    expect(styles).not.toMatch(/\.adm-card\s*(?:\{|&\s*\.?)[\s\S]{0,40}?\.health-card/);
    // .hchip 作为顶层规则存在并带胶囊样式（inline-flex + 圆角 + 内边距）
    const chipRule = src.match(/^\s*\.hchip\s*\{([^}]*)\}/m);
    expect(chipRule, '顶层 .hchip 规则存在').not.toBeNull();
    expect(chipRule![1]).toContain('display: inline-flex');
    expect(chipRule![1]).toMatch(/border-radius:\s*var\(/);
    expect(chipRule![1]).toMatch(/padding:\s*4px 10px/);
    // .health-card 外层 margin 规则存在
    expect(src).toMatch(/\.health-card\s*\{[^}]*margin-bottom/);
  });
});

describe('Q2.3 写操作审计不再被改道 / 不再高亮被改道的能力中心', () => {
  it('settingsRedirects 不把 audit 指到能力中心或被改道的 /agent/caps', () => {
    const src = read('router/settingsRedirects.ts');
    const branch = src.slice(src.indexOf("if (cleanPath === '/ai/assistant-caps') {"), src.indexOf('return null;', src.indexOf("if (cleanPath === '/ai/assistant-caps') {")));
    const auditBranch = branch.slice(branch.indexOf("q.s === 'audit'"), branch.indexOf("q.s === 'audit'") + 120);
    expect(auditBranch).not.toContain("'/agent/caps'");
    expect(auditBranch).not.toContain("assistant-caps");
    expect(src).toContain("{ path: '/ai/assistant-admin', query: { tab: 'ops' } }");
    // 期望菜单 11936 remark 以有效可见叶子路径开头（/ai/assistant-admin；…），由 WS-G SQL 落地
    expect(src).toContain("path: '/ai/assistant-admin'");
    expect(src).toContain("query: { tab: 'ops' }");
  });
});

describe('Q2.4 记忆页叫法统一为工作台「设置 → 记忆」', () => {
  it('TenantMemoryAdmin 首行与底部统一口径，不出现「各人可在「记忆」页查看和删除」', () => {
    const src = read('views/smartdock/assistant/memory/TenantMemoryAdmin.vue');
    expect(src).not.toContain('各人可在「记忆」页查看和删除自己的记忆');
    const hits = src.match(/成员在工作台『设置 → 记忆』查看和修改/g) ?? [];
    expect(hits.length).toBeGreaterThanOrEqual(2);
  });

  it('个人记忆页保留「去后台记忆页开启」（管理员可配时）', () => {
    const src = read('views/smartdock/assistant/memory/index.vue');
    expect(src).toContain('去后台记忆页开启');
    expect(src).toContain('v-if="canAdmin"');
  });
});

describe('Q2.5 文档转换不出现配置键 assistant.conversion.enabled', () => {
  it('文档转换独立页与管理页「存储与转换」都不再出现该配置键', () => {
    expect(read('views/smartdock/assistant/conversion/index.vue')).not.toContain('assistant.conversion.enabled');
    expect(adminSrc()).not.toContain('assistant.conversion.enabled');
    expect(read('views/smartdock/assistant/conversion/index.vue')).toContain('文档转换功能未开启');
  });
});

describe('Q2.6 能力与权限：内部工具名改中文业务名、4 项占位说明换成真实说明', () => {
  it('11 个内部工具名全部有中文业务名，toolWhyLabel 去掉英文前缀', () => {
    const eleven = [
      'convert_document', 'doc_toolbox', 'edit_file', 'execute', 'glob_files', 'grep_files',
      'job_output', 'list_files', 'read_attachment', 'read_file', 'write_file'
    ];
    for (const name of eleven) {
      expect(toolBusinessLabel(name)).not.toBe(name);
      expect(toolBusinessLabel(name)).toMatch(/[一-龥]/);
    }
    expect(toolBusinessLabel('read_file')).toBe('读文件');
    expect(toolBusinessLabel('write_file')).toBe('写文件');
    expect(toolBusinessLabel('execute')).toBe('运行命令');
    for (const r of sceneRows('chat').filter((x) => !x.given)) {
      expect(r.why).not.toMatch(/^[a-z][a-z0-9_]*：/);
      for (const t of SCENE_TOOLS) expect(r.why).not.toContain(t.name);
    }
    expect(toolWhyLabel('read_file：本会话文件夹还没有文件')).toBe('读文件：本会话文件夹还没有文件');
    expect(toolWhyLabel('未知原因 keep-as-is')).toBe('未知原因 keep-as-is');
  });

  it('index.vue 工具面渲染走中文名转换；4 项未登记工具在 CAP_DESC 补真实说明且不留占位句', () => {
    const src = adminSrc();
    expect(src).toContain('toolBusinessLabel');
    expect(src).toContain('toolWhyLabel');
    expect(src).not.toContain('这项能力没有额外说明。');
    const block = src.match(/const CAP_DESC: Record<string, string> = \{([\s\S]*?)\n\};/)!;
    expect(block).not.toBeNull();
    for (const tool of ['convert_document', 'job_output', 'knowledge_search', 'memory_read']) {
      expect(block[1]).toMatch(new RegExp(`^\\s*${tool}:\\s*'[^']{10,}'`, 'm'));
    }
  });
});

describe('Q2.7 4 个内置办公技能 SKILL.md description 译中文', () => {
  const repoRoot = path.resolve(SRC_ROOT, '../..');
  it.each(['xlsx', 'pptx', 'pdf', 'docx'])('%s/SKILL.md frontmatter 完整、description 为中文', (skill) => {
    const md = fs.readFileSync(
      path.join(repoRoot, `backend/ruoyi-modules/ruoyi-assistant/src/main/resources/skills/${skill}/SKILL.md`),
      'utf8'
    );
    expect(md.startsWith('---\n')).toBe(true);
    expect(md).toContain(`\nname: ${skill}\n`);
    expect(md).toContain('license: Complete terms in LICENSE.txt\n---');
    const line = md.split('\n').find((l) => l.startsWith('description:'))!;
    expect(line).toBeTruthy();
    const value = line.slice('description:'.length).trim().replace(/^"|"$/g, '');
    expect(value).toMatch(/[一-龥]/);
    expect(value).not.toContain('Use this skill');
    // frontmatter 只有 name / description / license 三个字段
    const fm = md.split('---')[1].trim().split('\n');
    expect(fm.map((l) => l.split(':')[0])).toEqual(['name', 'description', 'license']);
  });
});

describe('Q2.8 规则与预算 / 智能体与专家内部词改人话', () => {
  it('思考档位 low/high/max → 中文名，摘要不含英文档位码', () => {
    const summary = thinkingTierSummary({ FAST: 'low', BALANCED: 'high', DEEP: 'max' }, [
      { key: 'FAST', label: '快速' },
      { key: 'BALANCED', label: '平衡' },
      { key: 'DEEP', label: '深入' }
    ]);
    expect(summary).toBe('快速：轻量 · 平衡：深度 · 深入：最高');
    expect(summary).not.toMatch(/\b(low|high|max)\b/);
    expect(thinkingTierSummary({ FAST: 'low' }, [{ key: 'FAST', label: '快速' }])).toBe('快速：轻量');
  });

  it('token 窗口与触发线用中文万位表述，不用 179K / 200K', () => {
    expect(tokenCountText(200000)).toBe('20 万');
    expect(tokenCountText(179000)).toBe('约 17.9 万');
    expect(tokenCountText(1000000)).toBe('100 万');
    expect(tokenCountText(0)).toBe('—');
    const src = adminSrc();
    expect(src).not.toContain('原生档位：');
    expect(src).not.toContain('fmtK(compactionPolicy');
    expect(src).not.toContain('200K');
  });

  it('历史价 / CNY 改中文表述，不出现「历史价换算」「沿用人民币价 × 100」「CNY ¥」', () => {
    const c = creditPriceText({ currency: 'CNY', inputPricePerMillion: 2 });
    expect(c.main).toBe('按人民币价折算');
    expect(c.sub).not.toContain('× 100');
    expect(c.main + c.sub).not.toContain('历史价');
    const r = cnyPriceText({ currency: 'CNY', inputPricePerMillion: 2, outputPricePerMillion: 8 });
    expect(r.main).toBe('¥2 / ¥8');
    expect(cnyPriceText({ currency: 'USD', inputPricePerMillion: 1 }).sub).toContain('美元');
    const src = adminSrc();
    expect(src).not.toContain('历史价换算');
    expect(src).not.toContain('沿用人民币价');
    expect(src).not.toContain('CNY ¥');
  });

  it('模型 ID openrouter/free、auto/... 显示为人话名称', () => {
    expect(modelIdDisplayName('openrouter/free')).toBe('OpenRouter 免费模型');
    expect(modelIdDisplayName('auto/hy4flash-free')).toBe('自动免费模型');
    const autoDeep = modelIdDisplayName('auto/deepseek-v4.1-flash');
    expect(autoDeep).not.toContain('auto/');
    expect(autoDeep).toContain('DeepSeek');
    expect(modelIdDisplayName('deepseek-v4.1-flash')).toBe('DeepSeek V4.1 Flash');
    expect(subagentModelDisplayLabel({ label: 'auto/deepseek-v4.1-flash · MAGPIE', modelName: 'auto/deepseek-v4.1-flash', provider: 'MAGPIE' }))
      .not.toMatch(/auto\/|MAGPIE/);
    const src = agentsPaneSrc();
    expect(src).not.toContain('{{ m.label || m.modelName }}');
    expect(src).toContain('subagentModelDisplayLabel');
    expect(src).toContain('return modelIdDisplayName(raw) || raw');
    expect(src).not.toContain("raw.includes('/') ? modelIdDisplayName(raw) : raw");
  });
});

describe('Q2.9 运行与存储主视图只留人话，技术细节收进「检测详情」折叠区', () => {
  it('paneHeadNote 不含 docs/sandbox.md；宿主层不含 digest / 宿主路径 / 原始报错，均进检测详情折叠区', () => {
    const pane = read('views/smartdock/assistant/admin/runtimePane.ts');
    expect(pane).not.toContain('docs/sandbox.md');
    const src = adminSrc();
    expect(src).not.toContain('当前未启用文档转换（assistant.conversion.enabled 关闭）');
    expect(src).toContain('检测详情');
    // 折叠区组件存在，且放在主视图沙箱卡之后
    const detailIdx = src.indexOf('data-runtime-detail');
    const cardStart = src.indexOf('<SectionCard v-if="rtPane === \'sandbox\'"');
    const cardEnd = src.indexOf('</SectionCard>', cardStart);
    expect(detailIdx).toBeGreaterThan(cardEnd);
    const colsIdx = src.indexOf('class="rt-cols"', cardStart);
    expect(detailIdx).toBeGreaterThan(colsIdx);
    const cardBlock = src.slice(cardStart, cardEnd);
    expect(cardBlock).not.toContain('rtHostLayer');
    expect(cardBlock).not.toContain('rtProcLayer');
    expect(cardBlock).not.toContain('rtMissing.command');
    // 「怎么接上」主卡不放技术说明（含 digest 的 sha256 文案），完整 lead 只进检测详情折叠区
    const hintStart = src.indexOf('<SectionCard v-if="rt?.hint" title="怎么接上"');
    const hintEnd = src.indexOf('</SectionCard>', hintStart);
    expect(hintStart).toBeGreaterThan(-1);
    expect(src.slice(hintStart, hintEnd)).not.toContain('rtHintCopy.lead');
    const detailEnd = src.indexOf('</details>', detailIdx);
    expect(src.slice(detailIdx, detailEnd)).toContain('rtHintCopy.lead');
    // 会话文件存储位置主视图不直接印 /opt/... 绝对路径
    expect(src).not.toContain('<span class="sadm-val">{{ wsInfo?.basePath ?? \'—\' }}</span>');
  });

  it('主视图过滤函数把 /opt/、sha256、docker 进程说明与文档路径归到详情而不是主卡', async () => {
    const { runtimeMainLayer, runtimeDetailRows } = await import('./displayCopy');
    const hostLayer = {
      key: 'host',
      title: '沙箱服务',
      badge: '在应答',
      tone: 'ok' as const,
      note: '由沙箱服务（OpenSandbox）报告；后端只发 HTTP，不直接碰宿主机的 Docker。',
      rows: [
        { key: 'server', label: '沙箱服务', value: '在应答（OpenSandbox）', state: 'pass' as const },
        { key: 'image', label: '固定镜像', value: '按 digest 钉死：sha256:f9e980446fca…', state: 'plain' as const },
        { key: 'host-workspace', label: '宿主目录', value: '/opt/smartdock-5188/data/assistant-workspace', state: 'plain' as const },
        { key: 'sandbox', label: '运行小房间', value: '上次检测真跑通一趟（退出码 0）', state: 'pass' as const },
        { key: 'reason', label: '原始报错', value: 'docker: command not found', state: 'fail' as const }
      ]
    };
    const main = runtimeMainLayer(hostLayer);
    const mainText = JSON.stringify(main) + JSON.stringify(runtimeDetailRows(hostLayer, true));
    const mainOnly = JSON.stringify(main);
    expect(mainOnly).not.toMatch(/\/opt\/|sha256|docker|socket|docs\/sandbox\.md/);
    expect(mainOnly).not.toContain('原始报错');
    expect(mainOnly).toContain('沙箱服务');
    expect(mainOnly).toContain('运行小房间');
    // 详情里保留完整原始信息供排查
    const detailText = JSON.stringify(runtimeDetailRows(hostLayer, true));
    expect(detailText).toContain('/opt/smartdock-5188/data/assistant-workspace');
    expect(detailText).toContain('sha256:f9e980446fca');
    expect(mainText).toBeTruthy();
  });

  it('进程层主视图也不露 docker 说明 / 宿主路径 / socket，技术行只进检测详情', async () => {
    const { runtimeMainLayer, runtimeDetailRows } = await import('./displayCopy');
    const processLayer = {
      key: 'process',
      title: '这个服务进程',
      badge: '自己没有 docker',
      tone: 'muted' as const,
      note: '后端跑在容器里，这个镜像里没有 docker 命令，也没接控制通道。',
      rows: [
        {
          key: 'sandbox-reachable',
          label: '能叫到沙箱服务',
          value: '地址与钥匙都配好了；跑脚本本来就走它，不直接碰宿主机的 socket。',
          state: 'pass' as const
        },
        {
          key: 'workspace-mapping',
          label: '会话目录由沙箱服务挂进小房间',
          value: '我们看到的 /opt/smartdock-5188/data/workspace，挂进小房间时换成宿主机的同一份（/opt/smartdock-5188/data/workspace）。',
          state: 'pass' as const
        },
        { key: 'no-direct-docker', label: '本进程直接用 docker', value: '不做，也不需要。', state: 'skip' as const }
      ]
    };
    const main = runtimeMainLayer(processLayer);
    const mainOnly = JSON.stringify(main);
    expect(mainOnly).not.toMatch(/\/opt\/|sha256|docker|socket|docs\/sandbox\.md/);
    expect(main!.title).toBe('运行助手的服务');
    expect(main!.note).not.toContain('docker');
    expect(main!.rows.map((r) => r.key)).not.toContain('no-direct-docker');
    expect(main!.rows.find((r) => r.key === 'workspace-mapping')!.value).toBe('会话文件夹能原样带进小房间（内容一致）');
    const detail = JSON.stringify(runtimeDetailRows(processLayer));
    expect(detail).toContain('/opt/smartdock-5188/data/workspace');
    expect(detail).toContain('本进程直接用 docker');
  });

  it('admin/index.vue 模板可编译（v-if/v-else 相邻，折叠区搬位不破坏模板）', () => {
    const parsed = parse(adminSrc(), { filename: 'index.vue' });
    expect(parsed.errors.map((e) => e.message)).toEqual([]);
    const res = compileTemplate({ source: parsed.descriptor.template!.content, filename: 'index.vue', id: 'wsb' });
    expect(res.errors.map((e) => (typeof e === 'string' ? e : e.message))).toEqual([]);
  });
});

describe('Q4.17 清理报告「表计数」显示中文名，不显示英文表名', () => {
  it('16+ 张内部表名全部映射成中文', () => {
    const tables = [
      'assistant_message', 'assistant_conversation', 'assistant_attachment', 'assistant_compaction',
      'assistant_run_issue', 'assistant_memory', 'assistant_memory_auto_task', 'assistant_memory_consolidation_batch',
      'assistant_memory_pref', 'assistant_user_pref', 'notice', 'automation', 'automation_run',
      'assistant_subagent_run', 'assistant_subagent_event', 'assistant_web_search_log'
    ];
    const out = formatTableCounts(Object.fromEntries(tables.map((t) => [t, 0])));
    expect(out).not.toContain('assistant_');
    expect(out).not.toContain('_');
    expect(out).toContain('助手消息 0');
    expect(out).toContain('联网搜索日志 0');
  });
});

describe('Q7.2 写操作审计 1440 下「结果摘要」列不被视口裁切（列宽几何断言）', () => {
  it('固定列宽 + 结果摘要最小宽 ≤ 1440 桌面可见宽度（1141px），最后一列表头 right ≤ 1440', () => {
    const src = auditSrc();
    const tableMatch = src.match(/<el-table v-loading="loading" :data="rows"[\s\S]*?<\/el-table>/);
    expect(tableMatch, '写操作审计表格存在').not.toBeNull();
    const cols = [...tableMatch![0].matchAll(/<el-table-column\b([^>]*)>/g)].map((m) => m[1]);
    expect(cols.length).toBe(8);
    let fixedSum = 0;
    let resultMinWidth = 0;
    for (const attrs of cols) {
      const w = attrs.match(/(?:^|\s)width="(\d+)"/);
      const mw = attrs.match(/min-width="(\d+)"/);
      if (w) fixedSum += Number(w[1]);
      if (mw && attrs.includes('label="结果摘要"')) resultMinWidth = Number(mw[1]);
    }
    // 1440 视口下可见表格宽度实测为 1141px（审计报告原始探针值）；左边缘 x = 1440 - 1141 = 299
    const visibleWidth = 1141;
    const tableLeft = 1440 - visibleWidth;
    expect(fixedSum + resultMinWidth).toBeLessThanOrEqual(visibleWidth);
    // 结果摘要吃掉剩余宽度后，最右表头 right = 表格左缘 + 可见宽（无横向溢出）
    const lastHeaderRight = tableLeft + Math.max(fixedSum + resultMinWidth, visibleWidth);
    expect(lastHeaderRight).toBeLessThanOrEqual(1440);
  });
});
