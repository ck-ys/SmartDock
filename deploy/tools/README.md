# SmartDock 工具镜像（deploy/tools）

给助手跑脚本用的「工具间」：一个装好文档与数据工具的镜像。安全边界**不靠镜像**——
非 root、去能力、限内存、进程数上限这些墙由沙箱服务起一次性小房间时加（非 root 与去能力靠镜像的
`USER 65534` 自带；见 `deploy/opensandbox/`）；断网、只读根这个版本没有，管理台「加固清单」会如实标 ✗。
镜像只负责「工具有没有、好不好使」。

## 镜像里有什么

| 类别 | 内容 |
|---|---|
| 基底 | `python:3.12-slim`（当前基于 Debian 13；可 `--build-arg BASE_IMAGE=` 换源）。**换基底大版本后要重量「基底自带哪些命令」**：`tests/test_whitelist_sync.py` 的 `BASE_IMAGE_HAS` 是 2026-12-08 在真镜像上逐条 `command -v` 量的 29 条，不是猜的 |
| Office | LibreOffice 三件套（calc / writer / impress）+ core |
| 字体 | Noto Sans CJK（中文字体，缺了转出来是方块）、DejaVu |
| 文档工具 | pandoc、poppler-utils（pdftotext / pdfinfo）、jq |
| 压缩包 | zip、unzip（助手跑脚本解包 / 打包用；后端白名单里也有这两条） |
| 其他 | git、ca-certificates |
| Python 库 | pandas 3.1.2、openpyxl 3.1.5、python-docx 1.2.0、python-pptx 1.0.2（版本钉死，2026-12-08 查 PyPI 稳定版） |
| 自检 | `/opt/smartdock/check_tools.py`——13 个条目逐项报在不在，缺任何一项整体 `ok:false`、退出码 1，**绝不抛异常** |
| 名单对账 | `whitelist.txt` 抄自后端命令白名单（`CommandScreening`），`tests/test_whitelist_sync.py` 盯两边不重不漏；后端加了命令、镜像没跟就红 |
| 场景 | `/opt/smartdock/scenarios/`——七条黄金场景与跑批入口 |
| 默认用户 | `65534:65534`（nobody）；`WORKDIR /work`；`HOME=/tmp` |

## 怎么构建

```sh
# 推荐（随 compose 一起，默认不起、只在 --profile tools 时构建/启动）
cd deploy && docker compose --profile tools build tools

# 或直接构建
docker build -t smartdock-tools:1.0 ./tools

# 内网 / 官方源拉不动时换源
docker build -t smartdock-tools:1.0 \
  --build-arg BASE_IMAGE=<镜像源>/library/python:3.12-slim \
  --build-arg APT_MIRROR=<Debian镜像源，如 mirrors.aliyun.com/debian> \
  --build-arg PIP_INDEX_URL=<PyPI镜像> ./tools
```

## 自检

```sh
docker run --rm smartdock-tools:1.0            # 不带命令 → 默认打自检
# 管理台体检第 3 步也会对镜像跑一次 python3 /opt/smartdock/check_tools.py（结果进缺件卡）
```

输出一行 JSON：`{"ok":true,"items":[{"key","label","present","version","impact"},...]}`。
13 个条目：python / pandas / openpyxl / python-docx / python-pptx / libreoffice /
cjk-fonts / pandoc / poppler / jq / git / zip / unzip。**再加上**：`whitelist.txt` 里的每一条
命令也逐条查（缺了各报一条 `cmd-<名字>`）——白名单与镜像对不上时，页面上的缺件卡会直接点名。

## 七条黄金场景怎么跑

每条场景一个目录（`scenarios/s0X_*/`），统一三个入口：

| 脚本 | 干什么 | 约定 |
|---|---|---|
| `make.py <root>` | 造输入（固定随机种子，数据完全确定） | 写 `<root>/input/` |
| `solve.py <root>` | 参考解法 | 读 `<root>/input/`，写 `<root>/out/`；stdout 末行 JSON `{"rows":n,...}` |
| `verify.py <root>` | 校验产物（自己重算或对 make 出的 expected.json） | 全过退出 0 且 stdout 恰一行 JSON；失败退出 1、stderr 人话原因 |

| 场景 | 内容 | 校验要点 |
|---|---|---|
| s04_merge_xlsx | 三个 xlsx 合并成一张（1200+800+500 行） | 行数=三表之和；列头顺序不变；抽 5 行逐格相等 |
| s05_docx_to_pdf | docx → PDF 且中文正常 | PDF >1 页（pdfinfo）；pdftotext 抽得出两句中文原句（不是方块） |
| s06_clean_csv | 5000 行 CSV 清洗去重（重复 300、空值行 200、日期两种写法） | 行数=4500；无空值；日期统一 YYYY-MM-DD；全量逐格比对 |
| s07_chunk_aggregate | 10 万行 × 6 列分块统计 | 合计与一次性读入重算一致（容差 0.01 元）；行数、耗时、峰值内存（maxrss）写进报告 |
| s08_swap_pptx_image | pptx 换一张图 | 新图字节=新图文件；位置尺寸与旧图分毫不差（容差 0 EMU） |
| s09_docx_table_to_xlsx | docx 里 6 行 × 4 列的表落到 xlsx | 行列数一致；逐格相等 |
| s10_rename_zip | 12 个中文名文件批量改名 + 打包 zip | zip 12 条目、名字全是新名；解出逐字节相等 |

跑法三选一：

```sh
# 1) 镜像里直接跑（/work 可写；GOLDEN_ROOT 默认 /work/golden）
docker run --rm -v "$PWD/evidence:/work" smartdock-tools:1.0 \
  python3 /opt/smartdock/scenarios/run_golden.py

# 2) 服务器上一条命令（用最严的一套加固参数起一次性容器；推荐）
./run-on-host.sh smartdock-tools:1.0 /tmp/golden-evidence

# 3) 本机开发（装了 pandas 等四个库就能跑大部分；s05 要 LibreOffice 只能在服务器跑）
GOLDEN_ROOT=/tmp/golden python scenarios/run_golden.py
```

跑完的报告是一行 JSON：`{"total":7,"passed":n,"failed":m,"items":[...]}`——
行数、耗时都是真跑出来的；产物留在 `GOLDEN_ROOT/out/<场景>/`；失败条目的现场保留在
`GOLDEN_ROOT/work/<场景>/` 便于排查。

## 与后端单测的分工（第 1–3 条在哪验）

黄金场景只有 4–10 这七条。第 1–3 条（改一列另存 / 全文替换另存 / PDF 抽要点存 Word）
是**固定文档动作**，由后端单测 `WorkspaceDocToolsTest` 覆盖，不在这里重做——
工具镜像验证的是「写脚本的路线」，固定动作验证的是「不用写脚本的路线」，两条线互补。

## 本机开发与测试

```sh
cd deploy/tools && python -m unittest discover -s tests -v
```

`tests/test_scenarios_local.py`（标准库 unittest）把 4 / 6 / 7 / 8 / 9 / 10 六条场景的
make → solve → verify 在临时目录里各跑一遍，并验证每条 verify 对被篡改的产物会拒绝；
第 5 条要 LibreOffice，本机没有 → 自动 skip（写明到服务器上跑）；pandas 等导入不了也
是 skip 而不是报错。本机跑一遍应当是 `Ran 21 tests … OK (skipped=5)`：4 条是因为本机没装
pandas，1 条是因为本机没有 LibreOffice（`soffice`）。

`tests/test_whitelist_sync.py` 是名单 ↔ 镜像的对账：白名单与后端 `CommandScreening` 逐条同序、
不重不漏；每条命令要么在 `BASE_IMAGE_HAS`（基底自带，真镜像上量过）要么在 `APT_PACKAGE_OF`
（Dockerfile 的 apt-get 里有提供它的包）；映射表里不留已经离名单的命令；名单文件真的被拷进镜像；
以及「名单里放一条不存在的命令，自检必须报出来并退出 1」（防自检本身失效）。
