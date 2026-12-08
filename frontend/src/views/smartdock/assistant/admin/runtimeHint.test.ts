import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { runtimeHintCopy, type HintLeadSeg } from './runtimeHint';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = fs.readFileSync(path.resolve(HERE, 'index.vue'), 'utf8');

const plain = (segs: HintLeadSeg[]) => segs.map((s) => (typeof s === 'string' ? s : s.code)).join('');
const codes = (segs: HintLeadSeg[]) => segs.filter((s): s is { code: string } => typeof s === 'object').map((s) => s.code);

/**
 * 运行环境页「怎么接上」那块话（写文件总板 v1.2 Q12-2，文案照拍板示意图 12-2 逐字）。
 *
 * 2026-12-06 在 12 的真机截图上自抓：按钮写着「复制这两行」，点下去复制的是整段 5 行说明文字——
 * 管理员粘进编排文件，得到一堆不是配置的句子。这里钉两件事：文案逐字；页面上方框和「复制」给的都是
 * 后端单独下发的 hintLines（只有要加的那几行），不再是整段 hint。
 */
describe('runtimeHintCopy 没有 Docker 的控制通道（拍板示意图 12-2）', () => {
  const c = runtimeHintCopy('socket');

  it('一句话说明 + 行内代码，逐字', () => {
    expect(c.label).toBe('怎么接上：');
    expect(plain(c.lead)).toBe(
      '在 deploy/docker-compose.yml 的 backend 下面加这两行（已经有 volumes: 的话只加第二行），再执行 docker compose up -d：'
    );
    expect(codes(c.lead)).toEqual(['deploy/docker-compose.yml', 'backend', 'volumes:', 'docker compose up -d']);
  });

  it('按钮 / 复制后的提示 / 方框下面那一句', () => {
    expect(c.button).toBe('复制这两行');
    expect(c.copied).toBe('已复制那两行');
    expect(c.note).toBe('没接上之前：只有「跑脚本」用不了，表格 / 文档照常能改。');
  });

  it('代价紧跟在那两行下面（板上原文：必须写在那两行的旁边，不能只写在文档里）', () => {
    expect(c.cost).not.toBeNull();
    expect(c.cost?.head).toBe('加之前想清楚：');
    expect(c.cost?.text).toBe(
      '接上之后，后端容器里能直接控制宿主机的 Docker——等于拿到了宿主机的最高权限。能进后端的人，就能管整台机器上的所有容器。'
    );
  });

  it('没说种类（后端没给 hintKind）按「没有控制通道」写', () => {
    expect(runtimeHintCopy(null)).toEqual(c);
    expect(runtimeHintCopy(undefined)).toEqual(c);
  });
});

describe('runtimeHintCopy 会话文件夹目录在宿主机上不是同一个位置', () => {
  const c = runtimeHintCopy('path');

  it('加一行：说清是哪一个文件、哪一行、冒号两边怎么写', () => {
    expect(c.label).toBe('怎么接上：');
    expect(plain(c.lead)).toBe(
      '要跑脚本，后端的会话文件夹目录在宿主机和后端容器里得是同一个路径（小房间由宿主机的 Docker 起，它只认宿主机上的路径）。在 deploy/docker-compose.yml 的 backend 下面加这一行（冒号两边必须一字不差：右边是后端容器里的这个目录，改不了；左边是宿主机上的目录，Docker 只认宿主机上的路径，所以也得是它），再执行 docker compose up -d：'
    );
    expect(codes(c.lead)).toEqual(['deploy/docker-compose.yml', 'backend', 'docker compose up -d']);
    expect(c.button).toBe('复制这一行');
    expect(c.copied).toBe('已复制那一行');
    expect(c.note).toBe('加好后第 3 步会亮绿灯；只影响「跑脚本」，表格 / 文档照常能改');
  });

  it('这一条不涉及控制通道，不挂代价条', () => {
    expect(c.cost).toBeNull();
  });
});

/**
 * 20261208-runenv 施工计划 4.4 加的两种：broker 路线的「叫不到运行代理」与「工具镜像没构建」。
 * 句式照现有两种（一句话拆 lead、命令行内代码、方框和「复制」只给 hintLines）；逐字钉住。
 */
describe('runtimeHintCopy broker：叫不到运行代理（20261208-runenv 施工计划 4.4）', () => {
  const c = runtimeHintCopy('broker');

  it('一句话说明 + 行内代码，逐字', () => {
    expect(c.label).toBe('怎么接上：');
    expect(plain(c.lead)).toBe(
      '运行代理（broker）还没起来，或者地址不对。在服务器的 deploy/ 目录执行 docker compose --profile tools up -d --build，再回到这里点「重新检测」。'
    );
    expect(codes(c.lead)).toEqual(['deploy/', 'docker compose --profile tools up -d --build']);
  });

  it('按钮 / 复制后的提示 / 方框下面那一句；这条不挂代价条', () => {
    expect(c.button).toBe('复制这一条');
    expect(c.copied).toBe('已复制那一条');
    expect(c.note).toBe('起来后上面两栏会变成刚测的结果');
    expect(c.cost).toBeNull();
  });
});

describe('runtimeHintCopy image：工具镜像没构建（其余同 broker）', () => {
  const c = runtimeHintCopy('image');

  it('一句话说明 + 行内代码，逐字', () => {
    expect(c.label).toBe('怎么接上：');
    expect(plain(c.lead)).toBe(
      '运行代理在，但工具镜像还没构建（跑脚本要用它）。在服务器的 deploy/ 目录执行 docker compose --profile tools build tools，再点「重新检测」。'
    );
    expect(codes(c.lead)).toEqual(['deploy/', 'docker compose --profile tools build tools']);
  });

  it('按钮 / 复制后的提示与 broker 同；这条不挂代价条', () => {
    expect(c.button).toBe('复制这一条');
    expect(c.copied).toBe('已复制那一条');
    expect(c.cost).toBeNull();
  });

  it('方框下面那一句说的是「构建」——镜像是构建出来的，不是「起来」的', () => {
    expect(c.note).toBe('构建好后上面两栏会变成刚测的结果');
    expect(c.note).not.toBe(runtimeHintCopy('broker').note);
  });
});

/**
 * broker 路线第五种（主审对账 2026-12-08）：运行代理换算不出会话文件夹目录在宿主机上的位置（多半是没挂卷）。
 * 修法是挂一个卷——左边放哪都行，运行代理自己换算。不能复用「path」那一套（「两边得是同一个路径」）：
 * 那是本地路线的病，broker 路线下这句话是错的，等于让管理员去做一件不必要的事。
 */
describe('runtimeHintCopy volume：会话文件夹目录没挂在卷上（broker 路线）', () => {
  const c = runtimeHintCopy('volume');

  it('一句话说明 + 行内代码，逐字', () => {
    expect(c.label).toBe('怎么接上：');
    expect(plain(c.lead)).toBe(
      '后端的会话文件夹目录得挂在一个卷上。在 deploy/docker-compose.yml 的 backend 下面加这一行，再执行 docker compose up -d：'
    );
    expect(codes(c.lead)).toEqual(['deploy/docker-compose.yml', 'backend', 'docker compose up -d']);
    expect(plain(c.lead)).not.toContain('同一个路径');
  });

  it('按钮 / 复制后的提示 / 方框下面那一句；这条不挂代价条', () => {
    expect(c.button).toBe('复制这一行');
    expect(c.copied).toBe('已复制那一行');
    // 上面那句只留「做什么」（390 档命令行才落在首屏里）；左右两边怎么写放在方框下面
    expect(c.note).toBe('挂了卷，运行代理才查得到这个目录在宿主机上的位置。冒号右边是后端容器里的目录（改不了），左边放哪都行、运行代理会自己换算；加好后点「重新检测」，「运行小房间」那一行就会亮');
    expect(c.note).toContain('左边放哪都行');
    expect(c.cost).toBeNull();
  });
});

describe('页面上方框和「复制」给的都是要加的那几行', () => {
  it('方框里只放 hintLines（以前放的是整段说明 hint）', () => {
    expect(SRC).toContain('<pre>{{ rtHintLines }}</pre>');
    expect(SRC).not.toMatch(/<pre[^>]*>\{\{\s*rt\??\.hint\s*\}\}<\/pre>/);
  });

  it('「复制」按钮传的也是 hintLines，不再是整段说明', () => {
    expect(SRC).toContain('copyText(rtHintLines, rtHintCopy.copied)');
    expect(SRC).not.toMatch(/copyText\(\s*rt\??\.hint\b/);
  });

  it('hintLines 取后端单独下发的；旧后端没这个字段时才退回整段说明', () => {
    expect(SRC).toContain("rt.value?.hintLines || rt.value?.hint || ''");
  });

  it('按后端说的种类挑文案（目录对不上那一套不能被写成「加两行」）', () => {
    expect(SRC).toContain('runtimeHintCopy(rt.value?.hintKind)');
  });

  it('代价条单独一块，有代价才出现', () => {
    expect(SRC).toMatch(/<div v-if="rt\?\.hint && rtHintCopy\.cost" class="rt-warn">/);
    expect(SRC).toContain('{{ rtHintCopy.cost.text }}');
  });
});
