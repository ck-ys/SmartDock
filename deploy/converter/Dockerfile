# SmartDock 文档转换工人（Docker 转换运行时设计页第一期，2026-12-06）
# 只做一件事：把 PPT / PPTX 转成 PDF。镜像里带 LibreOffice、中文字体；
# 安全边界不靠镜像，靠 compose：断网、非 root、只读根、tmpfs、去能力、限资源。
# 内网可用 --build-arg BASE_IMAGE=<镜像源>/library/python:3.12-slim 换成可达镜像源
ARG BASE_IMAGE=python:3.12-slim
FROM ${BASE_IMAGE}

ENV LANG=C.UTF-8 LC_ALL=C.UTF-8 HOME=/tmp

# --no-install-recommends + 清 apt 列表，镜像尽量小；中文字体必须有，否则转出来是方框
RUN apt-get update \
 && apt-get install -y --no-install-recommends \
      libreoffice-impress libreoffice-core \
      fonts-noto-cjk fonts-dejavu-core \
 && rm -rf /var/lib/apt/lists/*

RUN pip install --no-cache-dir requests==2.32.3

# 非 root：UID 10001（设计页 §08）。根文件系统只读，家目录用 /tmp（tmpfs）
RUN useradd -u 10001 -M -s /usr/sbin/nologin worker
WORKDIR /app
# 进镜像的就是有单元测试的那一份（tests/ 直接 import 这个文件），不另留平行实现
COPY worker.py /app/worker.py
USER 10001

ENTRYPOINT ["python", "/app/worker.py"]
