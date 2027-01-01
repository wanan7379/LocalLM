# LocalLM 聚合服务容器镜像
# 构建：docker build -t locallm:0.10.1 --build-arg VERSION=0.10.1 .
FROM ubuntu:24.04

ARG VERSION=0.10.1
ARG DEB_URL=https://github.com/wanan7379/LocalLM/releases/download/v${VERSION}/LocalLM-${VERSION}-linux-x64.deb

ENV DEBIAN_FRONTEND=noninteractive \
    LOCALLM_PORT=8080 \
    LOCALLM_HOME=/data \
    LOCALLM_GPU=0

RUN apt-get update \
 && apt-get install -y --no-install-recommends \
      ca-certificates curl libvulkan1 libgomp1 libstdc++6 libgcc-s1 zlib1g \
 && rm -rf /var/lib/apt/lists/*

# 直接用发行 deb，自带 JRE 17、llama-server（CPU + Vulkan）与 whisper-cli
RUN curl -fL --retry 3 -o /tmp/locallm.deb "$DEB_URL" \
 && dpkg -i /tmp/locallm.deb \
 && rm -f /tmp/locallm.deb \
 && mkdir -p /data/models /data/logs

COPY entrypoint.sh /usr/local/bin/locallm-entrypoint
RUN chmod 755 /usr/local/bin/locallm-entrypoint

VOLUME ["/data"]
EXPOSE 8080 8081 8082

HEALTHCHECK --interval=30s --timeout=5s --start-period=20s --retries=3 \
  CMD curl -fsS "http://127.0.0.1:${LOCALLM_PORT}/health" || exit 1

ENTRYPOINT ["/usr/local/bin/locallm-entrypoint"]
