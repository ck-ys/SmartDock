# SmartDock 运行代理（broker）（运行环境与文档工具链施工计划 W1，2026-12-08）
# 只认五件事：探活 / 领票 / 体检 / 跑脚本小房间 / 杀小房间；不接受自由路径、
# 自由镜像、自由容器名，不提供 build / exec / 通用代理。
#
# 安全边界不靠镜像，靠 compose：内部网络（tools_net, internal）、只读根、去能力、
# 禁提权、限资源。这里只保证「镜像里有一把 docker CLI 和一个 broker.py」——
# broker 要拿 docker CLI 替后端起沙箱，daemon 在宿主机，socket 挂不挂、给不给
# 写权限由 compose 决定。
#
# 内网可用 --build-arg 换镜像源：
#   --build-arg DOCKER_CLI_IMAGE=<源>/library/docker:27-cli
#   --build-arg BASE_IMAGE=<源>/library/python:3.12-slim
ARG DOCKER_CLI_IMAGE=docker:27-cli
ARG BASE_IMAGE=python:3.12-slim

FROM ${DOCKER_CLI_IMAGE} AS cli

FROM ${BASE_IMAGE}

# 只拷 docker 客户端二进制，不带 daemon
COPY --from=cli /usr/local/bin/docker /usr/local/bin/docker

ENV HOME=/tmp PYTHONUNBUFFERED=1

WORKDIR /app
# 进镜像的就是有单元测试的那一份（tests/ 直接 import 这个文件），不另留平行实现
COPY broker.py /app/broker.py

EXPOSE 8090

# 健康检查只看「进程活着 + 端口答话」（/v1/health 免鉴权）；Docker 通不通、
# 工具镜像在不在由 /v1/ping 如实上报，不在这里冒充健康
HEALTHCHECK --interval=30s --timeout=5s --start-period=5s --retries=3 \
  CMD ["python", "-c", "import sys, urllib.request; r = urllib.request.urlopen('http://127.0.0.1:8090/v1/health', timeout=3); sys.exit(0 if r.status == 200 else 1)"]

# 用户与资源限制交给 compose（内部网络 + 只读根 + 去能力 + 禁提权），镜像里不写死
ENTRYPOINT ["python", "/app/broker.py"]
