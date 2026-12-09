/**
 * 运行环境页「怎么接上」那块话（写文件总板 v1.2 Q12-2，2026-12-06；20261209 换沙箱服务后改写）。
 *
 * 六种情形（后端 hintKind）：socket = 后端容器里没有 Docker 的控制通道，加两行；path = 会话文件夹目录在
 * 宿主机上不是同一个位置（本地路线），加一行；sandbox = 叫不到沙箱服务（OpenSandbox），起它再点「重新检测」；
 * image = 沙箱服务在但工具镜像不在服务器上，构建再点「重新检测」；digest = 配的镜像没按 digest 钉死，
 * 查镜像 ID 改配置；volume = 会话文件夹在宿主机上的位置没配 / 不在沙箱服务的允许清单里。
 * 没有控制通道那一套的文案照拍板示意图 12-2 逐字；目录对不上那一套是落地当天自抓的，句式跟着前一套；
 * 沙箱那几种照 20261209 运行环境与工具链板 STEP 3 改写。
 *
 * 方框里和「复制」按钮给的都是后端单独下发的 hintLines（只有要加的那几行）。以前方框里放的是整段说明、
 * 按钮也复制它——管理员粘进编排文件的是 5 行不是配置的句子（2026-12-06 真机截图自抓）。
 *
 * lead 是一句话拆成的几段：字符串照排，{ code } 排成行内代码（文件名 / 命令）。
 * 抽成纯函数便于单测（runtimeHint.test.ts 逐字钉住）；页面只管摆。
 */
export type HintLeadSeg = string | { code: string };

export interface RuntimeHintCopy {
  /** 行首加粗的几个字 */
  label: string;
  /** 一句话说明 */
  lead: HintLeadSeg[];
  /** 复制按钮上的字 */
  button: string;
  /** 复制成功后的提示 */
  copied: string;
  /** 方框下面的一句 */
  note: string;
  /** 代价提示条（加之前想清楚）；这一条不涉及代价就 null */
  cost: { head: string; text: string } | null;
}

export type RuntimeHintKind = 'socket' | 'path' | 'sandbox' | 'image' | 'digest' | 'volume' | null | undefined;

export function runtimeHintCopy(kind: RuntimeHintKind): RuntimeHintCopy {
  if (kind === 'sandbox') {
    return {
      label: '怎么接上：',
      lead: [
        '沙箱服务（OpenSandbox）还没起来，或者地址不对。在服务器的 ',
        { code: 'deploy/' },
        ' 目录执行 ',
        { code: 'docker compose --profile tools up -d opensandbox' },
        '，再回到这里点「重新检测」。'
      ],
      button: '复制这一条',
      copied: '已复制那一条',
      note: '起来后上面两栏会变成刚测的结果',
      cost: null
    };
  }
  if (kind === 'image') {
    return {
      label: '怎么接上：',
      lead: [
        '沙箱服务在，但工具镜像不在服务器上（跑脚本要用它）。在服务器的 ',
        { code: 'deploy/' },
        ' 目录执行 ',
        { code: 'docker compose --profile tools build tools' },
        '，再点「重新检测」。'
      ],
      button: '复制这一条',
      copied: '已复制那一条',
      note: '构建好后上面两栏会变成刚测的结果',
      cost: null
    };
  }
  if (kind === 'digest') {
    return {
      label: '怎么接上：',
      lead: [
        '沙箱服务在，但配的镜像没按 digest 钉死（同一个名字下次可能指向另一份镜像）。用 ',
        { code: "docker image inspect --format '{{.Id}}' smartdock-tools:1.0" },
        ' 查到镜像 ID，把后端的 ',
        { code: 'SMARTDOCK_RUNTIME_SANDBOX_IMAGE' },
        ' 写成 ',
        { code: 'sha256:<64 位十六进制>' },
        '，再点「重新检测」。'
      ],
      button: '复制这一条',
      copied: '已复制那一条',
      note: '钉死后上面两栏会变成刚测的结果',
      cost: null
    };
  }
  if (kind === 'volume') {
    return {
      label: '怎么接上：',
      lead: [
        '沙箱服务没拿到会话文件夹在宿主机上的位置。把后端的 ',
        { code: 'SMARTDOCK_RUNTIME_SANDBOX_HOST_WORKSPACE' },
        ' 设成宿主机上的会话文件夹路径，并在沙箱服务的 ',
        { code: 'config.toml' },
        ' 里把这个路径加进 ',
        { code: 'allowed_host_paths' },
        '（允许挂载的宿主目录清单），再点「重新检测」。'
      ],
      button: '复制这一行',
      copied: '已复制那一行',
      note: '配好后「运行小房间」那一行就会亮',
      cost: null
    };
  }
  if (kind === 'path') {
    return {
      label: '怎么接上：',
      lead: [
        '要跑脚本，后端的会话文件夹目录在宿主机和后端容器里得是同一个路径（小房间由宿主机的 Docker 起，它只认宿主机上的路径）。在 ',
        { code: 'deploy/docker-compose.yml' },
        ' 的 ',
        { code: 'backend' },
        ' 下面加这一行（冒号两边必须一字不差：右边是后端容器里的这个目录，改不了；左边是宿主机上的目录，Docker 只认宿主机上的路径，所以也得是它），再执行 ',
        { code: 'docker compose up -d' },
        '：'
      ],
      button: '复制这一行',
      copied: '已复制那一行',
      note: '加好后第 3 步会亮绿灯；只影响「跑脚本」，表格 / 文档照常能改',
      cost: null
    };
  }
  return {
    label: '怎么接上：',
    lead: [
      '在 ',
      { code: 'deploy/docker-compose.yml' },
      ' 的 ',
      { code: 'backend' },
      ' 下面加这两行（已经有 ',
      { code: 'volumes:' },
      ' 的话只加第二行），再执行 ',
      { code: 'docker compose up -d' },
      '：'
    ],
    button: '复制这两行',
    copied: '已复制那两行',
    note: '没接上之前：只有「跑脚本」用不了，表格 / 文档照常能改。',
    cost: {
      head: '加之前想清楚：',
      text: '接上之后，后端容器里能直接控制宿主机的 Docker——等于拿到了宿主机的最高权限。能进后端的人，就能管整台机器上的所有容器。'
    }
  };
}
