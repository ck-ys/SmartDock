# SmartDock 工具镜像（运行环境与文档工具链 · 施工计划 2026-12-08 第 4.2 节 W2）
# 里面装「助手写脚本会用到的」文档与数据工具；自检脚本 check_tools.py 一项一项报在不在，
# 七条黄金场景（/opt/smartdock/scenarios/）在镜像里逐条跑通，证明这套工具真的能用。
# 安全边界不靠镜像，靠起小房间时的加固参数：非 root（本文件 USER 65534）、限内存、限时；
# 断网 / 只读根 / tmpfs / 去能力是本地路线那一套，OpenSandbox 路线实测没有（见 deploy/opensandbox/README.md）。
# 换源构建（内网 / 拉不动官方源时）：
#   --build-arg BASE_IMAGE=<镜像源>/library/python:3.12-slim
#   --build-arg APT_MIRROR=<Debian 镜像源主机，如 mirrors.aliyun.com/debian>（空＝官方源 deb.debian.org）
#   --build-arg PIP_INDEX_URL=<PyPI 镜像>（默认阿里云 PyPI 镜像，空串不合法时 pip 会报错，属预期）
ARG BASE_IMAGE=python:3.12-slim
FROM ${BASE_IMAGE}

ARG APT_MIRROR=
ARG PIP_INDEX_URL=https://mirrors.aliyun.com/pypi/simple/

ENV LANG=C.UTF-8 LC_ALL=C.UTF-8 HOME=/tmp PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1

# APT_MIRROR 非空时把 Debian 源换成可达镜像（bookworm 及之后是 deb822 的 debian.sources，老版本回退 sources.list）；
# --no-install-recommends + 装完清列表，镜像尽量小；中文字体必须有，否则转出来的 PDF 里中文是方块。
# 白名单里的命令镜像里必须真有（W3c）：后端命令白名单 41 条，缺了哪条都是给模型挖必败的坑——
# 工具说明写着「能用」，一跑就 command not found。基底（python:3.12-slim，Debian 13）自带 29 条，
# 实测缺的 12 条全靠这一行装：nodejs（node）/ file / bsdextrautils（column）/ zip / unzip / jq / pandoc /
# poppler-utils（pdftotext / pdfinfo / pdftoppm）/ libreoffice-*（soffice / libreoffice）。
# 2026-12-08 主审在真基底上逐条 command -v 量出来的；改白名单要同批改这一行，
# deploy/tools/tests/test_whitelist_sync.py 两边对不上就红，镜像自检也会把缺的命令报进缺件卡。
RUN if [ -n "$APT_MIRROR" ]; then \
      for f in /etc/apt/sources.list.d/debian.sources /etc/apt/sources.list; do \
        if [ -f "$f" ]; then sed -i "s|deb.debian.org|${APT_MIRROR}|g" "$f"; fi; \
      done; \
    fi \
 && apt-get update \
 && apt-get install -y --no-install-recommends \
      libreoffice-calc libreoffice-writer libreoffice-impress libreoffice-core \
      fonts-noto-cjk fonts-dejavu-core \
      pandoc poppler-utils jq git ca-certificates zip unzip \
      nodejs file bsdextrautils \
 && rm -rf /var/lib/apt/lists/*

# Python 库版本钉死（2026-12-08 查 PyPI 稳定版：pandas 3.1.2 / openpyxl 3.1.5 / python-docx 1.2.0 / python-pptx 1.0.2）
RUN pip install --no-cache-dir -i ${PIP_INDEX_URL} \
      pandas==3.1.2 openpyxl==3.1.5 python-docx==1.2.0 python-pptx==1.0.2

# 自检脚本 + 命令名单 + 七条黄金场景（镜像里：python3 /opt/smartdock/check_tools.py 与
# python3 /opt/smartdock/scenarios/run_golden.py；check_tools.py 逐条查 whitelist.txt 里的命令在不在）
COPY scripts/check_tools.py /opt/smartdock/check_tools.py
COPY whitelist.txt /opt/smartdock/whitelist.txt
COPY scenarios/ /opt/smartdock/scenarios/

# 非 root：65534(nobody)——两条路线都靠这一行；本地路线根只读时家目录落在 /tmp（tmpfs）
USER 65534:65534
WORKDIR /work

# 不带命令 docker run 时打一份自检（缺件退出码 1）；平时跑脚本用 sh -c <命令> 进来，不受它影响
CMD ["python3", "/opt/smartdock/check_tools.py"]
