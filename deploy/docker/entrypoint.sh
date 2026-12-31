#!/bin/sh
# 容器入口：无界面启动多实例 + 统一入口网关
set -eu

DATA="${LOCALLM_HOME:-/data}"
mkdir -p "$DATA/models" "$DATA/logs"

JAVA=/usr/lib/locallm/runtime/bin/java
[ -x "$JAVA" ] || JAVA=java

# 没有模型时仍然启动网关（/v1/models 为空），方便先探活再挂模型
exec "$JAVA" \
  -Djava.awt.headless=true \
  -Dlocallm.home="$DATA" \
  -Dlocallm.bin=/usr/lib/locallm/bin \
  -cp /usr/lib/locallm/LocalLM.jar \
  io.locallm.desktop.ServerMain
