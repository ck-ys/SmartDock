# SmartDock 运行代理（broker）

一句话：后端容器里没有 docker、也不给它 socket；助手要跑脚本时，由本服务在宿主机上
起一个**用完即删的加固小房间**（默认不联网、非 root、只挂本会话的目录、限时限量），
把活干完、把输出带回。它是新的最高权限点，所以协议先于代码定死（施工计划 3.2 节），
六条规矩全部有单测钉着。

## 它只认六件事（多一件都不做）

| 接口 | 鉴权 | 干什么 |
|---|---|---|
| `GET /v1/health` | 无 | 进程活着（compose 健康检查用） |
| `GET /v1/ping`（带 `?quick=1` 是快路，见下） | 长期密钥 | 报家底：Docker 版本、工具镜像在不在、缺件清单、并发占用、这台机器的磁盘/内存/CPU |
| `POST /v1/ticket` | 长期密钥 | 领票（64 位十六进制，30 秒有效、只能用一次、绑定一个任务号） |
| `POST /v1/probe` | 票 | 体检：起两趟小房间，量六道墙 + 验会话目录进得去出得来 |
| `POST /v1/run` | 票 | 跑脚本：起小房间执行一条命令，回退出码 / 输出 / 是否超时 / 是否疑似内存超限 |
| `POST /v1/kill` | 票 | 强拆指定任务的小房间（只对 `sd-job-<任务号>` 动手） |

不提供：build、exec、通用代理、自由路径、自由镜像、自由容器名。请求体多出来的字段
（换镜像、要 root、多挂目录这类）一律 400，不是忽略。

## `/v1/ping` 的两条路

| | 慢路（体检用，不带参数） | 快路（用前探活用，`?quick=1`） |
|---|---|---|
| Docker 版本、镜像在不在 | 现敲两条快命令 | 同样现敲（这是「通不通」的底线） |
| 工具自检（缺件清单）、宿主机的数 | 过期了就地重量，拿到的永远是新鲜的 | 只给缓存：没量过就如实报 `toolsChecked:false`、`host.*` 为 `null`，同时请后台去量 |
| 耗时 | 自检要起一趟小房间，几秒 | 三条快命令，毫秒级 |

后端每次跑脚本前的用前探活只给 3 秒，所以走快路；以前两条路是同一条，自检缓存一过期，
第一次用前探活会被自检容器堵过 3 秒，后端就把运行环境判成「不可用」并把跑脚本摘掉。
**读 `missing` / `readyTools` 之前先看 `toolsChecked`**：`false` 表示还没量过，那两个数组是空的，
别当成「不缺件」。

## 错误码

应答一律是 `{ok:false, error:<码>, message:<人话>}`。带 ★ 的码在 `/v1/run` 上出现时，**小房间一定还没起来**
（全是 broker 在起容器之前查出来的）；后端据此决定要不要补一刀 `kill`——不带 ★ 的码说不准起没起，后端会先尽力杀。

| 码 | HTTP | 什么时候 |
|---|---|---|
| ★ `UNAUTHORIZED` | 401 | 没带凭据 / 长期密钥不对（ping、领票） |
| ★ `TICKET_EXPIRED` / `TICKET_USED` / `TICKET_MISMATCH` | 401 / 401 / 403 | 票过期、已用过、和任务号对不上 |
| ★ `BAD_REQUEST` | 400 | 请求体不是 JSON 对象、缺字段 / 多字段、`jobId` 形状不对、`command` 为空、`timeoutSeconds` 不在 1–`BROKER_MAX_TIMEOUT`、请求体超过 256 KB |
| ★ `PATH_FORBIDDEN` | 403 | `dir` 不是写死的那个形状（带 `..`、出根目录、指向别的会话目录） |
| ★ `NOT_FOUND` | 404 | 没有这个接口 |
| ★ `BUSY` | 409 | 小房间满了（`BROKER_MAX_JOBS`，体检也占名额） |
| ★ `IMAGE_MISSING` | 409 | 工具镜像还没构建 |
| ★ `PATH_UNMAPPED` | 409 | 后端容器的会话文件夹根目录没挂在任何卷上（换算不出宿主机路径） |
| ★ `DOCKER_ERROR` | 502 | broker 那边连不上 Docker、查挂载表失败、体检小房间没回话 / 超时（`/v1/run` 上只会在起容器之前出现） |
| `INTERNAL` | 500 | broker 自己出错了——说不准小房间起没起 |

## 为什么后端不用挂 docker socket

后端只看得到容器内的路径（如 `/app/data/assistant-workspace`），宿主机路径它不知道。
broker 跟后端只隔一个 compose 内部网络，靠两件事把两边接上：

1. **挂载表换算**：`docker inspect --format '{{json .Mounts}}' <BROKER_SOURCE_CONTAINER>`
   查后端容器的挂载表（缓存 30 秒），取「目标路径盖住请求目录的最长前缀」那条，
   宿主机路径 = `Source + 余下部分`。命名卷、宿主目录都行，后端不用改卷。
   盖不住 → `PATH_UNMAPPED`，人话提示给后端容器的根挂一个卷。
2. **路径写死**：`dir` 必须恰好等于 `<BROKER_WORKSPACE_ROOT>/tmp/exec-<jobId>`（跑）
   或 `…/tmp/probe-<jobId>`（体检），jobId 是 12 位小写十六进制。带 `..`、出根目录、
   指向别的会话目录 → `PATH_FORBIDDEN`。

所以后端进程永远够不着 Docker 的控制通道；够不着这件事本身就是加固清单的第 1 行。

## 小房间的墙（写死在代码里，测试逐字钉）

```
--network none --user 65534:65534 --memory 768m --memory-swap 768m --cpus 1 --pids-limit 128
--cap-drop ALL --security-opt no-new-privileges --read-only
--tmpfs /tmp:size=64m,mode=1777,noexec --env HOME=/tmp
--mount type=bind,src=<宿主机路径>,dst=/work --workdir /work
```

- 超时：`timeoutSeconds + 15` 秒后 `docker rm -f` 强拆，回 `timedOut=true`。
- 退出码 137 且不是我们杀的 → `oomSuspected=true`（多半是内存超限）。
- 内存是硬上限：`--memory-swap` 永远与 `--memory` 相等，小房间一点交换分区都不给。只写 `--memory` 的话
  Docker 默认还允许容器再用等量的交换分区（768 MB 的房间实际能用 1536 MB，还把宿主机往交换分区里挤）。
- `stdout` / `stderr` 各最多回 64 KB。
- 容器名只由 broker 拼：`sd-job-<jobId>`、`sd-probe-<随机 hex12>`。
- 并发：`BROKER_MAX_JOBS`（默认 2）是全局信号量，体检也占名额，满了 `BUSY`。
- 回收：启动时删掉所有带 `smartdock.broker=1` 标签的容器；之后每 60 秒删一次带
  `smartdock.sandbox=1` 标签、起了超过 15 分钟的容器。

## 环境变量

| 变量 | 必填 | 默认 | 说明 |
|---|---|---|---|
| `SMARTDOCK_BROKER_TOKEN` | 是（≥16 字符） | — | 长期共享密钥；短于 16 字符拒绝启动（退出码 2）。只用于 ping 和领票 |
| `BROKER_IMAGE` | 是 | — | 跑脚本用的工具镜像名（如 `smartdock-tools:1.0`） |
| `BROKER_SOURCE_CONTAINER` | 是 | — | 后端容器名；broker 靠查它的挂载表换算宿主机路径 |
| `BROKER_WORKSPACE_ROOT` | 否 | `/app/data/assistant-workspace` | 会话文件夹根目录（**按后端容器内看到的路径填**） |
| `BROKER_MAX_JOBS` | 否 | `2` | 全局并发上限（体检也占名额） |
| `BROKER_MEMORY` | 否 | `768m` | 单个小房间内存上限（硬上限，不给交换分区） |
| `BROKER_CPUS` | 否 | `1` | 单个小房间 CPU 上限 |
| `BROKER_PIDS` | 否 | `128` | 单个小房间进程数上限 |
| `BROKER_MAX_TIMEOUT` | 否 | `600` | 单趟 timeoutSeconds 的上限 |
| `BROKER_PORT` | 否 | `8090` | 监听端口（只在 compose 内部网络里） |
| `BROKER_TICKET_TTL_SECONDS` | 否 | `30` | 票的有效期 |

## 跑测试

```bash
cd deploy/broker && python -m unittest discover -s tests -v
```

测试不起 socket、不开端口：协议规矩全在 `Broker` 的 `handle_*` 方法上，docker 用
`FakeDocker` 顶替。46 条用例：W1 原有的 29 条 ＋ 主审加的 17 条（快路、缓存、输出限长、
逗号、连接超时这 9 条，加之前其中 4 败 4 错；2026-12-08 在 12 上实测后又加 3 条；收口前
再加 5 条——内存上限必须连 `--memory-swap` 一起钉住、坏掉的 Bearer 头算没凭据、报告里的
黄金场景脚本与代理用同一套加固参数）。

**替身不解析 Go 模板，所以单测抓不到「`--format` 模板写错」**：`docker version` 的模板原先写成
`{{.ServerVersion}}`（那是 `docker info` 的字段名），单测全绿、真机 `/v1/ping` 一律 `DOCKER_ERROR`。
现在测试里的替身只认真 Docker 上量过的模板（`VERIFIED_FORMATS` 表，引擎 26.1.4 ＋ 命令行 27.5.1 实测），
broker 里写了表外的模板测试就红。**换 Docker 版本、或 broker 新增 docker 命令之后，装完先打一次
`/v1/ping`：回 `ok:true` 且 `docker.serverVersion` 有值才算起来**——这一步单测替代不了。

12 上同一次实测还量出一个顺序问题：**先起 broker、后建工具镜像**时，自检缓存里那句「缺工具镜像」
会留 5 分钟，页面一边说镜像在、一边说缺件。现在这份缓存在镜像出现后作废、马上重量。

## 部署

`deploy/docker-compose.yml` 里 `broker` 服务挂 `profiles: ["tools"]`，默认不起；
没配 broker 的部署（本地路线）行为与以前完全一致。安全边界不靠镜像，靠 compose：
内部网络、只读根、去能力、禁提权。
