# 沙箱服务（OpenSandbox）

运行环境（「跑脚本」工具）的生产路线（运行环境与工具链板 R16-2 / R13，2026-12-09）。

**谁在跑什么**：全机只有这个服务握宿主机的 `docker.sock`；后端不装 docker 客户端、不接控制通道，
体检和跑脚本都通过官方 Java SDK（`com.alibaba.opensandbox:sandbox:1.3.0`）交给它。
镜像、加固参数（非 root / 限内存 / 进程数 / 去能力）、挂哪个目录、任务限时，都由后端决定；
它只负责按请求起沙箱、跑命令、把输出流回来、跑完拆掉。

## 起它

```bash
cd deploy
cp opensandbox/config.toml.example opensandbox/config.toml
# 改三处：api_key / allowed_host_paths / （一般不用动）max_sandbox_timeout_seconds
# 在 .env 里填同一把钥匙、固定镜像的 digest、宿主目录：
#   SMARTDOCK_RUNTIME_SANDBOX_URL=http://172.17.0.1:8080
#   SMARTDOCK_RUNTIME_SANDBOX_API_KEY=<和 config.toml 的 api_key 一样>
#   SMARTDOCK_RUNTIME_SANDBOX_IMAGE=sha256:<64 位十六进制>
#   SMARTDOCK_RUNTIME_SANDBOX_HOST_WORKSPACE=/绝对路径/assistant-workspace
docker compose --profile tools build tools
docker image inspect --format '{{.Id}}' smartdock-tools:1.0   # 这个值就是 digest
docker compose --profile tools -f docker-compose.yml -f docker-compose.local-sandbox.yml up -d opensandbox
```

**2026-12-10 起按 bridge 形态起**：server 从 `internal` 的 `tools_net` 移到默认 bridge，并发布
`0.0.0.0:8080`；后端用 `http://172.17.0.1:8080`（bridge 网关）。默认 compose 的
`http://opensandbox:8080` 只适合「后端也在同一个 internal 网络」的旧形态；server 报给后端的
沙箱 endpoint 是 `host_ip:port`，端口没发布时后端够不到，别直接照抄。8080 不要对公网开放；
Windows 原生后端、`eip`、防火墙和完整排错见 [`docs/sandbox.md`](../../docs/sandbox.md)。

## 为什么要按 digest 钉死镜像

非 root（`USER 65534`）和能力清零（`CapEff=0`）是**镜像本身**的属性（工具镜像的 Dockerfile 里定的），
不是 server 给的。只写 `smartdock-tools:1.0` 这种名字，下次构建 / 拉取可能换成另一份镜像，
这两道墙就静默失效。后端只接受 `sha256:<64 位>` 或 `仓库名@sha256:<64 位>` 两种形状，
配错了体检第 2 步直接不过，并写明怎么改。

## 体检不过时看哪里

管理台「AI 助手管理 → 运行环境」点「重新检测」：

| 第几步 | 页面说什么 | 多半是什么 |
|--------|-----------|-----------|
| 1 | 连不上沙箱服务 / 不认这把钥匙 | 服务没起、地址不对，或后端钥匙和 `config.toml` 的 `api_key` 不是同一把 |
| 2 | 工具镜像不在服务器上 | 没 `docker compose --profile tools build tools`，或镜像名 / digest 填错 |
| 2 | 镜像没按 digest 钉死 | `SMARTDOCK_RUNTIME_SANDBOX_IMAGE` 写成了 tag |
| 2 | 会话文件夹在宿主机上的位置没配 / 不允许挂这个宿主目录 | `SMARTDOCK_RUNTIME_SANDBOX_HOST_WORKSPACE` 没填，或不在 `allowed_host_paths` 里 |
| 3 | 小房间跑通了但文件没原样回来 | 宿主目录和后端容器里的会话文件夹不是同一份（看 compose 的 bind mount） |

## 实测口径（2026-12-09，测试机）

- server `release-1.1.0` + execd `release-1.3.0` + Java SDK `1.3.0` 配套；
- 沙箱里量的六道墙（2026-12-09 实测）：非 root ✓（靠工具镜像的 `USER 65534`）、去能力 ✓（同上，CapEff 全 0）、
  内存上限 ✓（512 MiB，但这个版本还给 1 GiB 交换分区）、进程数上限 ✓（4096，不是 128）、
  断网 ✗、只读根 ✗——后两道这个版本没有，页面「加固清单」如实标 ✗，不写成有；
- execd 每 3 秒发一次 ping/pong，静默的长命令不会被读超时误判成断线；
- 输出截断、并发槽位（2 个）、路径校验、孤儿清扫都在 Java 侧；旧的运行代理已整棵删除。
