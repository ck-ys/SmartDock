# dock-ssh-mcp

SmartDock **云服务器专用** SSH MCP server（stdio）。让 AI 助手通过 `.zcode/config.json` 里填的账号密码（或私钥）操作云主机：
查连通性、执行命令、上传交付包、下载日志/备份。

> 与 DCS 的 `dcs-ssh` 分开：本包只服务 SmartDock 云服务器，不硬编码任何主机或口令。
> 凭据只写进 **gitignored** 的 `.zcode/config.json` → `mcp.servers.cloud-ssh.env`，永不进 git。

## 工具清单

| 工具 | 权限 | 用途 |
|---|---|---|
| `cloud_info` | 只读 | 检查 SSH 连通性，回显主机名 / 系统 / Docker / 内存磁盘 / 时区 / 主机指纹 |
| `cloud_run` | 可写（危险命令需 `confirm: true`） | 在云服务器执行一条 shell 命令，回显 stdout / stderr / exit |
| `cloud_upload` | 可写（覆盖远端文件） | SFTP 上传本地文件到云服务器（部署交付包用） |
| `cloud_download` | 远端只读、写本地 | SFTP 下载云服务器文件到本地（拉日志/备份用） |

行为约定：
- 命令超时默认 120 秒（可传 `timeoutSec`，夹在 5–600）；stdout 展示上限 30KB、stderr 4KB，超出会标「已截断」。
- 危险命令（`rm -rf`、`mkfs`、`reboot`、删库、清 Redis、`docker compose down`、`systemctl stop/disable`、`kill -9` 等）不带 `confirm: true` 会被拒绝。
- 主机指纹：`CLOUD_SSH_HOST_FINGERPRINT` 未填时首次连接会回显实际 `SHA256:...` 指纹（TOFU）；确认无误后建议写回配置钉住，之后不匹配会拒绝连接。
- 审计日志：包根目录 `audit.log`（可用 `CLOUD_SSH_AUDIT_LOG` 改路径），每次调用一行；`KEY=VALUE` 形式的 password/token/secret/api_key 会自动打码，但**不要**在命令里写明文口令。

## 配置（由用户自己填账号密码）

在仓库根 `.zcode/config.json` 的 `mcp.servers` 下已有 `cloud-ssh` 条目，填 `env` 里这几项（`args` 里的 `<仓库根目录>` 替换成你的实际仓库根目录，统一用正斜杠，指向构建过 `dist/` 的那份工作树或主仓）：

```json
{
  "cloud-ssh": {
    "type": "stdio",
    "command": "node",
    "args": ["<仓库根目录>/tools/mcp/dock-ssh-mcp/dist/index.js"],
    "env": {
      "CLOUD_SSH_HOST": "<云服务器公网 IP 或域名>",
      "CLOUD_SSH_PORT": "22",
      "CLOUD_SSH_USER": "root",
      "CLOUD_SSH_PASSWORD": "<SSH 密码>",
      "CLOUD_SSH_KEY_PATH": "",
      "CLOUD_SSH_KEY_PASSPHRASE": "",
      "CLOUD_SSH_HOST_FINGERPRINT": ""
    }
  }
}
```

| 变量 | 缺省 | 说明 |
|---|---|---|
| `CLOUD_SSH_HOST` | 必填 | 云服务器公网 IP 或域名 |
| `CLOUD_SSH_PORT` | `22` | SSH 端口 |
| `CLOUD_SSH_USER` | `root` | SSH 用户（Ubuntu 镜像常见为 `ubuntu`，用 `root` 需确认 sshd 允许） |
| `CLOUD_SSH_PASSWORD` | 空 | 密码认证；与私钥二选一 |
| `CLOUD_SSH_KEY_PATH` | 空 | 私钥文件路径；填了则优先用私钥 |
| `CLOUD_SSH_KEY_PASSPHRASE` | 空 | 私钥口令（可选） |
| `CLOUD_SSH_HOST_FINGERPRINT` | 空 | 可选，`SHA256:...`；设置后强制校验主机指纹 |

改完 `.zcode/config.json` 后**重新打开/重载 ZCode 会话**才会加载新 MCP 工具。

## 构建

`dist/` 不入 git，clone 后先构建一次（Node >= 20.19）：

```bash
cd tools/mcp/dock-ssh-mcp
npm install
npm run build
npm test
```

## 安全提醒

- 本 MCP 只在本机以 stdio 运行，主动连出到云服务器 22 端口；不要在云服务器上为它额外开端口。
- 密码/私钥只放 `.zcode/config.json`；不要写进任何 git 跟踪文件、聊天记录、拍板页或命令参数。
- 建议云安全组 22 端口仅放行你自己的来源 IP；长期更推荐 SSH 密钥登录。
