# SmartDock 后端镜像（批7）：JDK21 + 强制 GMT+8（时区自检铁律）
FROM bellsoft/liberica-openjdk-rocky:21.0.8-cds

RUN mkdir -p /app/logs /app/temp
WORKDIR /app

ENV SERVER_PORT=8080 LANG=C.UTF-8 LC_ALL=C.UTF-8 \
    TZ=Asia/Shanghai JAVA_OPTS=""

EXPOSE ${SERVER_PORT}

# 写文件总板 v1.2 Q12-2 / STEP 6（2026-12-06）：运行环境（跑脚本）要 docker 客户端。
# 只装客户端（docker-ce-cli），不装守护进程，也不装 buildx / compose 插件；没接控制通道时它只会报
# 「连不上 Docker 服务」，管理台「运行环境」页会说明原因并给出要加的两行。
# 基础镜像是最小化的 Rocky 9（只有 microdnf，没有 dnf）。这一步放在拷 jar 之前：换 jar 重新构建时直接走缓存。
# 构建机要能访问至少一个 docker 软件源：DOCKER_CE_MIRRORS 里的地址按顺序试，哪个把客户端装上就用哪个。
# 默认国内镜像站打头（稳定），官方源兜底（国外环境）；多个地址必须用引号包住，否则 ARG 只取第一个。
# 签名钥匙按指纹钉死：不管从哪个软件源拿，钥匙不是 Docker 官方那一把就立刻停下（不换下一个源），
# 没签过的包装不进来。
# 构建机不通外网、或不需要跑脚本：--build-arg INSTALL_DOCKER_CLI=false
# （这样出来的镜像用不了运行环境，页面上第一步会显示没找到 docker 命令）。
ARG INSTALL_DOCKER_CLI=true
ARG DOCKER_CE_MIRRORS="https://mirrors.aliyun.com/docker-ce/linux/centos https://mirrors.tuna.tsinghua.edu.cn/docker-ce/linux/centos https://download.docker.com/linux/centos"
RUN set -eu; \
    if [ "$INSTALL_DOCKER_CLI" != "true" ]; then \
      echo "WARN: 按 INSTALL_DOCKER_CLI=false 跳过了 docker 客户端，这个镜像用不了运行环境（跑脚本）"; \
      exit 0; \
    fi; \
    ok=""; tried=""; \
    for base in $DOCKER_CE_MIRRORS; do \
      tried="$tried $base"; \
      if ! curl -fsSL --retry 2 --retry-all-errors --retry-delay 2 -m 30 "$base/gpg" -o /etc/pki/rpm-gpg/RPM-GPG-KEY-docker-ce; then \
        echo "软件源连不上，换下一个：$base"; \
        continue; \
      fi; \
      fp="$(gpg --show-keys --with-colons /etc/pki/rpm-gpg/RPM-GPG-KEY-docker-ce | grep '^fpr:' | head -1 | cut -d: -f10)"; \
      if [ "$fp" != "060A61C51B558A7F742B77AAC52FEB6B621E9F35" ]; then \
        echo "ERROR: 软件源 $base 给的签名钥匙不对（指纹 $fp），不是 Docker 官方那一把，已停下"; \
        exit 1; \
      fi; \
      { echo '[docker-ce-stable]'; \
        echo 'name=Docker CE Stable - $basearch'; \
        echo 'baseurl='"$base"'/$releasever/$basearch/stable'; \
        echo 'enabled=1'; \
        echo 'gpgcheck=1'; \
        echo 'gpgkey=file:///etc/pki/rpm-gpg/RPM-GPG-KEY-docker-ce'; \
      } > /etc/yum.repos.d/docker-ce.repo; \
      if microdnf install -y --setopt=install_weak_deps=0 docker-ce-cli; then ok="$base"; break; fi; \
      echo "从这个软件源没装上，换下一个：$base"; \
    done; \
    if [ -z "$ok" ]; then \
      echo "ERROR: docker 客户端没装上，试过的软件源：$tried"; \
      echo "       有自己的软件源：加 --build-arg DOCKER_CE_MIRRORS=<地址1> <地址2>；不需要跑脚本：加 --build-arg INSTALL_DOCKER_CLI=false 跳过这一步"; \
      exit 1; \
    fi; \
    microdnf clean all; \
    rm -rf /var/cache/dnf /var/cache/yum; \
    echo "docker 客户端装自 $ok：$(docker --version)"

ADD backend/ruoyi-admin/target/ruoyi-admin.jar ./app.jar

SHELL ["/bin/bash", "-c"]

# exec 让 java 顶替 shell 成为 PID1, docker stop 的 SIGTERM 才能直达(全审 P1)
ENTRYPOINT ["/bin/bash", "-c", "exec java -Djava.security.egd=file:/dev/./urandom -Dserver.port=${SERVER_PORT} -Duser.timezone=GMT+8 -Dfile.encoding=UTF-8 -Dsun.jnu.encoding=UTF-8 -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/app/logs -XX:+ExitOnOutOfMemoryError -XX:MaxMetaspaceSize=512m -XX:+UseZGC -XX:+ZGenerational ${JAVA_OPTS} -jar app.jar"]
