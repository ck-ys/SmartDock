# 文档转换工人（第一期）

一个容器同时只做一件转换：向后端领活 → 下载原文件 → LibreOffice 无头转 PDF → 交回。
后端默认不启用（`assistant.conversion.enabled=false`），起工人前先看 `docs/deploy.md` 的
「文档转换（可选）」一节。

```bash
cd deploy
docker compose --profile conversion up -d --build
docker compose --profile conversion up -d --scale converter=2
```

资源与安全边界都在 `docker-compose.yml` 的 `converter` 服务里：3 GB 内存 / 1.25 CPU /
pids 256 / shm 512 MB / 只读根 / tmpfs 1 GB / UID 10001 / 去能力 / 禁提权 / 只接
`converter_net`（`internal: true`，没有外网）。

工人协议（后端内部接口，需 `SMARTDOCK_CONVERTER_TOKEN`；`tests/test_protocol_guard.py` 会拿后端控制器源码逐条对账）：

| 方法 | 路径 | 作用 |
|---|---|---|
| GET | `/assistant/conversion/internal/claim?workerId=&wait=25` | 长轮询领活，没有返回 `{"task":null}` |
| POST | `/assistant/conversion/internal/heartbeat` | 10 秒心跳（带内存 / CPU / 今日件数，顺带续租） |
| GET | `/assistant/conversion/internal/{id}/source?workerId=` | 流式下载原文件 |
| POST | `/assistant/conversion/internal/{id}/complete?workerId=` | multipart 交回 PDF（字段名 `file`） |
| POST | `/assistant/conversion/internal/{id}/fail` | 回报失败 `{workerId, code, message}`（还有次数会重排） |

环境变量（都在 `docker-compose.yml` 的 `converter` 服务里给）：

| 变量 | 默认 | 说明 |
|---|---|---|
| `BACKEND_URL` | `http://backend:8080` | 后端内部地址 |
| `SMARTDOCK_CONVERTER_TOKEN` | 无（必填） | 与后端之间的内部令牌，缺失退出码 2、不对退出码 3 |
| `CONVERTER_WORKER_ID` | 容器主机名 | 工人编号，也是任务租约的主人 |
| `CONVERTER_JOBS_PER_LIFE` | `20` | 做满多少件就退出换干净容器；`0` = 不回收 |
| `CONVERTER_TMP_DIR` | `/tmp` | 临时目录（镜像里是 tmpfs）；只有单测会改它 |

单元测试（不起网络、不需要 LibreOffice）：

```bash
cd deploy/converter
python -m unittest discover -s tests -v
```
