# 运行环境（沙箱）：让助手安全地跑脚本

> 这是「跑脚本」能力的部署与使用说明，覆盖 **Windows 10/11（Docker Desktop + 原生后端）** 与 **Linux 服务器（Docker Compose）**。
> 整套系统的部署见 [deploy.md](deploy.md)，工作台怎么用见 [usage.md](usage.md)。

## 0. 它是什么

<p>
  <a href="https://github.com/opensandbox-group/OpenSandbox" target="_blank" rel="noopener"><img src="images/opensandbox-logo.svg" width="24" height="24" alt="OpenSandbox logo"></a>
  <sub>OpenSandbox 服务路线使用开源项目 <a href="https://github.com/opensandbox-group/OpenSandbox">OpenSandbox</a>（Apache-2.0，官方站点 <a href="https://open-sandbox.ai">open-sandbox.ai</a>）。</sub>
</p>

运行环境有两条路线，隔离能力不一样，先分清：

- **OpenSandbox 服务路线**（本文 §1–§4 讲的路线）：后端不直接碰宿主机的 Docker，把任务交给一个单独的 **OpenSandbox 服务**；这个服务按请求起一个一次性的「小房间」（工具镜像），跑完命令、把输出流回来，然后把房间拆掉。
- **本机 Docker 路线**（没配沙箱服务时，后端直接敲 `docker` 命令）：断网、只读根、进程上限 128 都有，但需要后端能连上宿主机的 Docker（docker 命令 / 控制通道）。

OpenSandbox 服务路线的边界：

- 全机只有 OpenSandbox 服务握宿主机的 `docker.sock`；后端只发 HTTP。
- 小房间默认：非 root（`65534`，靠镜像的 `USER`）、系统权限清零、1 CPU / 512 MiB 内存、4096 个进程上限。
- **OpenSandbox 服务路线当前版本没有断网、根目录只读这两道墙**：页面「加固清单」会如实标 ✗，本机 Docker 路线则有这两道；不要把它当成完整隔离。
- 本机 Docker 路线的加固参数是 `--network none --read-only --pids-limit 128 --memory 512m --cpus 1 --cap-drop ALL --security-opt no-new-privileges`（`RuntimeExecTool`），不要拿 OpenSandbox 路线的缺失项当成所有沙箱都一样。
- 工具镜像里带 Python 3.12、pandas / openpyxl / python-docx / python-pptx、LibreOffice、中文字体、pandoc、poppler、jq、git、zip/unzip。

下面 §1 起按 OpenSandbox 服务路线讲两种部署形态，先选一种，不要混：

| 形态 | 后端在哪 | 适合 | 本文对应章节 |
|---|---|---|---|
| Windows 本机 | 原生 8090 | 本机开发、调试 | §2 |
| Linux 服务器 | Docker Compose 容器 | 团队/生产部署 | §3 |

## 1. 两种形态都要准备的东西

- Docker Engine 24+ / Docker Compose **v2.24+**（override 里的 `!reset` 需要；更老的 Compose 请用 `docker run` 单独起 server）。
  Windows 用 Docker Desktop，并确认是 **Linux containers**（WSL2 后端）。
- 端口 `8080` 空闲；本机演示建议内存 ≥ 4 GB，磁盘 ≥ 4 GB（三件镜像合计约 3 GB）。
- 一个**宿主目录**给沙箱读写会话文件（不在仓库内）。下文一律写作 `<宿主目录>`，请替换成你的实际目录；形状示例：
  - Windows：`X:\path\to\smartdock-sandbox`
  - Linux：`/srv/smartdock/assistant-workspace`
- 一把随机钥匙：

  ```bash
  openssl rand -hex 16
  ```

  这把钥匙同时写进 server 的 `api_key` 和后端的 `SMARTDOCK_RUNTIME_SANDBOX_API_KEY`，两边必须一模一样。

## 2. Windows 10/11：Docker Desktop + 原生后端（2026-12-10 本机实测）

这条路的形态是：**后端原生跑在 8090，OpenSandbox server 在 Docker 里，server 发布 `0.0.0.0:8080`，沙箱里的 execd 从 `172.17.0.1:8080` 回连 server**。

### 2.1 准备三件镜像

```bash
docker pull opensandbox/server:release-1.1.0
docker pull sandbox-registry.cn-zhangjiakou.cr.aliyuncs.com/opensandbox/execd:release-1.3.0
```

工具镜像 `smartdock-tools:1.0` 是**本地构建**的，不在 registry。两条路选一条：

**A. 从已经有这个镜像的机器搬（本文实测路线，镜像 ID 不变）**

在源机器上：

```bash
docker save smartdock-tools:1.0 | gzip -1 > smartdock-tools-1.0.tar.gz
```

把文件拷到本机，然后：

```bash
docker load -i smartdock-tools-1.0.tar.gz
docker image inspect --format '{{.Id}}' smartdock-tools:1.0
```

记下最后一条命令输出的 `sha256:...`，后面填进后端环境变量。

> **Docker 版本差异（实测）**：同一份镜像，在 Docker 20.10（测试机）上 `docker image inspect` 显示的是
> 镜像配置 digest（`sha256:f9e980...`）；在 Docker 29（本机 Docker Desktop）上显示的是 manifest digest
> （`sha256:2d9b47...`）。**两边内容相同，但后端必须填「本机 `docker image inspect` 实际输出」的那个值**，
> 否则 server 会报「工具镜像不在服务器上」。

**B. 本机重新构建（同一份 Dockerfile，镜像 ID 会不同）**

```bash
cd deploy
docker compose --profile tools build tools
docker image inspect --format '{{.Id}}' smartdock-tools:1.0
```

构建要能访问 apt / pip 源；连不上官方源的机器在 `.env` 里设 `TOOLS_APT_MIRROR` / `TOOLS_PIP_INDEX_URL` / `TOOLS_BASE_IMAGE`。

### 2.2 生成本地配置

```bash
cd deploy
cp opensandbox/config.toml.example opensandbox/config.toml
```

改 `opensandbox/config.toml` 四处：

```toml
[server]
host = "0.0.0.0"
port = 8080
api_key = "<上面生成的随机钥匙>"
max_sandbox_timeout_seconds = 14400
# 原生后端在 Windows 上通过 127.0.0.1 访问 server 的宿主端口；
# 不设这一行，server 会把 endpoint 报成 172.17.0.1，Windows 宿主机够不到。
eip = "127.0.0.1"

[runtime]
type = "docker"
execd_image = "sandbox-registry.cn-zhangjiakou.cr.aliyuncs.com/opensandbox/execd:release-1.3.0"

[docker]
network_mode = "bridge"
# 沙箱里的 execd 回连 server 用；以 `docker network inspect bridge` 的 Gateway 为准，
# Docker Desktop 默认是 172.17.0.1。
host_ip = "172.17.0.1"

[storage]
# 路径替换成你的 <宿主目录>；Windows 下 TOML 里反斜杠要写两个（如 "X:\\path\\to\\smartdock-sandbox"）
allowed_host_paths = ["<宿主目录>"]
```

创建宿主目录：

```powershell
New-Item -ItemType Directory -Force <宿主目录>
```

> `config.toml` 里有钥匙，`deploy/.gitignore` 已忽略它；不要提交。

### 2.3 起 server

```bash
cd deploy
docker compose --profile tools -f docker-compose.yml -f docker-compose.local-sandbox.yml up -d opensandbox
```

这条 override 把仓里 `opensandbox` 服务从 `tools_net` 改到默认 bridge，并发布 `0.0.0.0:8080`。
仓里正式 compose 的 `opensandbox` 是 `internal` 网络且不发布端口；后端能通过 `opensandbox:8080`
连上它，但 server 报给后端的沙箱 endpoint 是 `host_ip:port`，这个端口没发布到宿主机，
三步体检第 2 步会超时。

验证：

```bash
curl http://127.0.0.1:8080/health
# {"status":"healthy"}

# 从 bridge 里的小容器回连，模拟沙箱 execd
docker run --rm --entrypoint sh opensandbox/server:release-1.1.0 -c \
  "python -c \"import urllib.request; print(urllib.request.urlopen('http://172.17.0.1:8080/health', timeout=3).read().decode())\""
# {"status":"healthy"}
```

### 2.4 防火墙：8080 只给本机和 Docker bridge

`0.0.0.0:8080` 会绑到所有网卡。**必须**用 Windows 防火墙挡掉局域网入站（用管理员 PowerShell）：

```powershell
New-NetFirewallRule -DisplayName 'SmartDock OpenSandbox 8080 (block LAN)' `
  -Direction Inbound -Action Block -Protocol TCP -LocalPort 8080 `
  -RemoteAddress LocalSubnet -Profile Any
```

验证：

- 本机 `curl http://127.0.0.1:8080/health` 仍为 200；
- 从同一局域网的另一台机器 `curl http://<你的局域网IP>:8080/health` 应超时/拒绝；
- Docker bridge 里的回连仍为 200（见 §2.3）。

> `LocalSubnet` 只挡同网段。如果这台机器还会接公网 / 不可信 Wi-Fi，把规则改成
> `-RemoteAddress Any` 并复测本机与 bridge 仍通，或者干脆不要把 8080 暴露在这类网络。

> **为什么不能只绑 `127.0.0.1`**：本机实测过 `127.0.0.1:8080`，局域网确实进不来，但沙箱里的 execd
> 从 `172.17.0.1:8080` 回连会 `Connection refused`，三步体检第 2 步过不了。所以必须 `0.0.0.0` + 防火墙。

### 2.5 后端切到本机 server

后端启动前设置（不要写进源码）：

```bash
SMARTDOCK_RUNTIME_SANDBOX_URL=http://127.0.0.1:8080
SMARTDOCK_RUNTIME_SANDBOX_API_KEY=<和 config.toml 的 api_key 一样>
SMARTDOCK_RUNTIME_SANDBOX_IMAGE=sha256:<本机 docker image inspect 的输出>
SMARTDOCK_RUNTIME_SANDBOX_HOST_WORKSPACE=<宿主目录>
ASSISTANT_COMPACTION_WORKSPACE_DIR=<宿主目录>
```

三个路径必须是同一个目录：

1. 后端自己的会话文件夹根目录 `assistant.compaction.workspace-dir`；
2. 后端告诉 server 的宿主目录 `SMARTDOCK_RUNTIME_SANDBOX_HOST_WORKSPACE`；
3. server 的 `allowed_host_paths`。

后两个还必须**字符串一致**（`HOST_WORKSPACE` 与 `allowed_host_paths` 的条目）。启动后端后打开
「管理 → 运行与存储」，点「重新检测」：

- 第 1 步：连得上沙箱服务；
- 第 2 步：能按固定镜像起房；
- 第 3 步：小房间跑得通，文件进得去出得来。

三步全绿后，把「允许助手跑脚本」打开。

### 2.6 第一次跑脚本

在工作台里对助手说：

> 用脚本跑 `echo hello-from-sandbox`

预期：工具卡片显示在沙箱里执行；输出 `hello-from-sandbox`；会话文件目录里能看到这次任务的临时文件。
再让它写一个文件到会话目录，然后在 `<宿主目录>` 下确认文件真的回来了。

### 2.7 本机实测的六道墙（OpenSandbox 服务路线，2026-12-10）

| 墙 | 结果 | 怎么量的 |
|---|---|---|
| 非 root | ✓ | 小房间里 `id` = `uid=65534(nobody)` |
| 系统权限清零 | ✓ | `/proc/self/status` 的 `CapEff: 0000000000000000` |
| 内存上限 | ✓ | cgroup `memory.max` = 536870912（512 MiB） |
| 进程数上限 | ✓ | cgroup `pids.max` = 4096 |
| 断网 | ✗ | 小房间能解析并连到外网（`www.baidu.com:80` 可连） |
| 根目录只读 | ✗ | `/proc/mounts` 里 `/` 是 `rw` |

> 上表是 OpenSandbox 服务路线的实测口径；本机 Docker 路线的断网、只读根、进程上限 128 由 `RuntimeExecTool` 的 `docker run` 参数保证。
>
> **断网墙 2026-12-17 复测未通过**：按 OpenSandbox 1.1.0 官方 egress 配置（`[egress]` 侧车 + 创建时 `networkPolicy` 默认拒绝）在 3.10 内核的 CentOS 7 测试机上实测，egress 侧车装不上网络规则、带 `networkPolicy` 的沙箱创建返回 500；配置已恢复，断网与只读根仍按 ✗ 如实标。按 Q4 退路退回「检测 + 默认拦 + 强行开留痕」的兜底方案（待后续施工），不宣称已补墙。代码里保留默认关闭的 `assistant.runtime.sandbox-network-policy` 配置位，开启不改变现状口径。

另外，「后端进程碰不到 Docker 控制通道」在本机是 **✗**：原生后端所在用户能直接跑 `docker`，
这是本机开发形态的已知差异；生产建议后端在容器里、不装 docker 客户端。页面会如实标出来。

### 2.8 排错

| 现象 | 多半是什么 | 怎么办 |
|---|---|---|
| `curl 127.0.0.1:8080/health` 不通 | server 没起 / 端口冲突 | `docker ps`、`docker logs smartdock-opensandbox`；`docker compose ... down` 后重起 |
| 第 1 步过、第 2 步「Sandbox health check timed out」 | 原生后端够不到 server 报的 endpoint | 确认 `[server] eip = "127.0.0.1"`；确认 `host_ip` 是 `docker network inspect bridge` 的 Gateway |
| 第 2 步「工具镜像不在服务器上」 | `SMARTDOCK_RUNTIME_SANDBOX_IMAGE` 不是本机实际 ID | 重新 `docker image inspect --format '{{.Id}}' smartdock-tools:1.0`，填输出 |
| 第 2 步「没按 digest 钉死」 | 填了 tag | 必须 `sha256:<64 位>` 或 `repo@sha256:<64 位>` |
| 第 3 步「文件没原样回来」 | 三处目录不一致 | 对齐 `workspace-dir`、`HOST_WORKSPACE`、`allowed_host_paths` |
| 局域网能访问 8080 | 防火墙规则没生效 | 用管理员 PowerShell 重加 §2.4 的规则；从另一台机器复测 |
| 8080 被占用 | 旧容器/旧进程 | `docker ps -a`、`netstat -ano`（找 8080 那行），先清旧实例 |

## 3. Linux 服务器：Docker Compose

Linux 上推荐把后端也放在 compose 里；后端在容器里，够得到默认 bridge 网关，所以**不需要** `eip`。
测试机上验证过的形态是：

- server 容器在默认 **bridge** 网络，发布 `0.0.0.0:8080`；
- 后端容器也在 bridge，`SMARTDOCK_RUNTIME_SANDBOX_URL=http://172.17.0.1:8080`；
- `config.toml` 的 `[docker] host_ip = "172.17.0.1"`，`allowed_host_paths` 是宿主目录；
- 工具镜像 digest 填后端环境变量。

> **不要直接照抄仓里默认的 `opensandbox` 服务**：它在 `internal: true` 的 `tools_net` 上且不发布端口；
> 后端能连上它，但 server 报的沙箱 endpoint 是 `host_ip:port`，后端/沙箱侧够不到，三步体检第 2 步会超时。
> Linux 单机也建议用 `deploy/docker-compose.local-sandbox.yml` 这份 override（bridge + 8080），
> 或者按上面的形态单独起 server。生产多机/自定义网络部署前，先在后端容器里
> `curl http://172.17.0.1:8080/health` 验证回连。

### 3.1 步骤

```bash
cd deploy
cp opensandbox/config.toml.example opensandbox/config.toml
# 改 api_key / allowed_host_paths；host_ip 用 docker network inspect bridge 的 Gateway；
# 后端在容器里时不要设 eip（让它报 172.17.0.1）
```

```bash
# 三件镜像
docker pull opensandbox/server:release-1.1.0
docker pull sandbox-registry.cn-zhangjiakou.cr.aliyuncs.com/opensandbox/execd:release-1.3.0
docker compose --profile tools build tools
docker image inspect --format '{{.Id}}' smartdock-tools:1.0
```

```bash
# 起 server（bridge + 8080）
docker compose --profile tools -f docker-compose.yml -f docker-compose.local-sandbox.yml up -d opensandbox
```

在 `deploy/.env` 里填：

```bash
SMARTDOCK_RUNTIME_SANDBOX_URL=http://172.17.0.1:8080
SMARTDOCK_RUNTIME_SANDBOX_API_KEY=<和 config.toml 一样>
SMARTDOCK_RUNTIME_SANDBOX_IMAGE=sha256:<工具镜像 ID>
SMARTDOCK_RUNTIME_SANDBOX_HOST_WORKSPACE=/srv/smartdock/assistant-workspace
ASSISTANT_COMPACTION_WORKSPACE_DIR=/srv/smartdock/assistant-workspace
```

然后 `docker compose up -d backend`，到「管理 → 运行与存储」点「重新检测」。

### 3.2 Linux 特有的三件事

1. **目录权限**：小房间是 `65534`，宿主目录必须让它可写：

   ```bash
   mkdir -p /srv/smartdock/assistant-workspace
   chown -R 65534:65534 /srv/smartdock/assistant-workspace
   ```

   后端容器用户也要能写这个目录。compose 默认后端以 root 跑，没问题；如果改成非 root，
   把它和 `65534` 放进同一组，或给目录加 ACL。

2. **SELinux**（CentOS/RHEL/Fedora）：如果目录在 SELinux  enforcing 下，挂载会被拒；给目录打容器标签：

   ```bash
   chcon -Rt container_file_t /srv/smartdock/assistant-workspace
   # 或在 compose 的 volume 末尾加 :z
   ```

3. **防火墙**：只允许本机、Docker bridge（`172.17.0.0/16`）和后端访问 8080，不要对公网开放。
   `ufw` 示例：

   ```bash
   # 默认入站拒绝；只加允许规则。以前放行过 8080 的先删：ufw delete allow 8080/tcp
   ufw allow from 172.17.0.0/16 to any port 8080 proto tcp
   ufw allow from 127.0.0.1 to any port 8080 proto tcp
   ```

   `firewalld` 用 rich rule 同理。加完从另一台机器复测应不通。

> rootless Docker 没有在本页实测；它可能改变 bridge 网关、端口发布和 `docker.sock` 路径。
> 用 rootless 时先按 §3.1 起 server，再在后端容器里验证 `curl http://172.17.0.1:8080/health`；
> 不通就把 `host_ip` 改成 rootless 网络实际的网关，并确认 `allowed_host_paths` 的权限。

## 4. 升级与卸载

**升级**：

1. 拉新 server / execd 镜像，重新构建或搬运 tools 镜像；
2. 用新的 `docker image inspect` 输出更新 `SMARTDOCK_RUNTIME_SANDBOX_IMAGE`；
3. `docker compose ... up -d --force-recreate opensandbox`，重启后端；
4. 到运行环境页点「重新检测」，三步全绿再打开开关。

**卸载**：

```bash
cd deploy
docker compose --profile tools -f docker-compose.yml -f docker-compose.local-sandbox.yml down
# 不加 -v：保留数据卷；确认不要数据后再 down -v
docker rmi smartdock-tools:1.0 opensandbox/server:release-1.1.0 \
  sandbox-registry.cn-zhangjiakou.cr.aliyuncs.com/opensandbox/execd:release-1.3.0
```

宿主目录里的会话文件不会自动删；确认不需要后再手动清理。钥匙作废后，记得把后端环境变量和
`config.toml` 一起换掉。

## 5. 安全边界（先读再开）

- **`docker.sock` = 宿主 root**：OpenSandbox server 是这套栈里唯一握它的服务；不要把这个 socket 再挂给别的容器。
- **8080 不要对公网开放**：API key 只保护接口，health 是匿名可读；用防火墙限制来源。
- **宿主目录只给会话文件夹**：`allowed_host_paths` 不要写 `/`、`/home`、仓库根；只写沙箱需要读写的那一个目录。
- **断网/只读根看路线**：OpenSandbox 服务路线当前没有断网与只读根；本机 Docker 路线有 `--network none --read-only`、进程上限 128。两条路线都不应被当成能跑完全不可信代码的强隔离；高风险脚本仍应人工审核。
- **产物出箱按不可信**：离开沙箱的文件 / 脚本 / 钩子 / 配置一律按不可信数据处理——只按会话文件夹现有类型白名单收文件，不自动执行沙箱带回的脚本或钩子，不覆盖上传原件；完整三档底线与守卫见 [设计取舍](design-decisions.md) 第 31 条。
- **观测**：沙箱创建失败、超时、退出码、带回文件数写进后端结构化日志；日志不写钥匙与主机路径细节。
- **钥匙轮换**：换 `config.toml` 的 `api_key` 和后端环境变量，重启 server 和后端；旧钥匙作废。

### 5.1 明确的边界（本仓不做 / 只写边界）

下面这些是 OpenSandbox 有、但本仓当前**不做**或不接的能力，写进边界，避免误以为可用：

- **多租户沙箱**：OpenSandbox 的多租户（`[tenants]` + namespace 隔离）只在 Kubernetes 上支持，Docker 路线会被直接拒绝。本仓当前是 Docker 路线 + 全局一份运行环境总开关；要有多租户沙箱等于迁 Kubernetes，不在当前范围内。
- **凭据保险库 / 出网凭据代理**：当前沙箱内没有任何密钥，运行期也不装依赖；本仓不接入凭据保险库，也不把出网凭据放进环境变量——以后若要出网凭据，只走代理注入。
- **暂停 / 恢复 / 快照 / 续期 / 预热池**：本仓是一问一跑、跑完即毁的短命命令，不保留内存与磁盘状态；不做暂停、恢复、快照、自动续期，也不做常驻预热池（先量冷启动耗时，未量之前不引入常驻沙箱）。
- **版本线**：当前钉 OpenSandbox server `release-1.1.0` + execd `release-1.3.0`；需要升级版本时另开题评估，不在其他改动里顺手升级。

## 6. 验收清单

| 检查 | 命令 | 期望 |
|---|---|---|
| server 活着 | `curl http://127.0.0.1:8080/health` | `{"status":"healthy"}` |
| 沙箱侧回连 | bridge 容器访问 `http://172.17.0.1:8080/health` | 200 |
| 局域网被挡 | 另一台机器访问 `http://<你的IP>:8080/health` | 超时/拒绝 |
| 镜像已钉 | 运行环境页「固定镜像」 | `sha256:...` |
| 宿主目录 | 运行环境页「宿主目录」 | 与 `HOST_WORKSPACE` 一致 |
| 三步体检 | 运行环境页「重新检测」 | 三步全绿，状态「可用」 |
| 文件往返 | 让助手在会话目录写文件，宿主目录能看到 | 文件存在、内容一致 |

## 7. 实测边界（别把没验的写成验过）

- **2026-12-10 本机 Windows 实测**：server `release-1.1.0` + execd `release-1.3.0` + tools `smartdock-tools:1.0`；
  `eip=127.0.0.1`、`host_ip=172.17.0.1`、`0.0.0.0:8080` + Windows 防火墙；原生后端 8090；三步体检全绿；
  六道墙如上表；文件往返通过。
- **2026-12-09 测试机 Linux 参照**：server + execd + tools 同版本，server 在 bridge、`0.0.0.0:8080`，
  后端容器用 `http://172.17.0.1:8080`；六道墙同上。
- **未单独实测**：Linux 原生后端（理论上与 Windows 一样加 `eip=127.0.0.1`）、rootless Docker、
  SELinux 各发行版差异、完整 compose 的 `tools_net` 内部网络形态（本文明确不推荐直接照抄）。
  这些场景按上面的验证命令先探，再决定是否改 `host_ip` / `eip` / 网络。
