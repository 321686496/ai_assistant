#!/usr/bin/env bash
# 在业务机（59.80.19.15）上执行：把迁到中间件机的镜像同步过去并重启对端服务。
# 每次 CI 部署完业务机后都需要执行一次，否则 59.80.19.88 上跑的还是旧镜像。
#
# 前置：业务机到中间件机的 SSH 免密（deploy/infra/README 有说明）。
# 用法：bash sync-services.sh [镜像标签]    默认 local
set -euo pipefail

INFRA_HOST="${INFRA_HOST:-59.80.19.88}"
PREFIX="${V2_IMAGE_PREFIX:-ai-interview-v2}"
TAG="${1:-${V2_IMAGE_TAG:-local}}"
SERVICES=(knowledge-service payment-service)

# 业务机到中间件机的 SSH：默认用 root + 专用密钥（~/.ssh/config 里的 Host infra 同款）
SSH_KEY="${INFRA_SSH_KEY:-$HOME/.ssh/id_ed25519_infra}"
SSH_TARGET="${INFRA_SSH_TARGET:-root@${INFRA_HOST}}"
SSH_OPTS=(-o StrictHostKeyChecking=no -o BatchMode=yes -o ConnectTimeout=10)
if [[ -f "$SSH_KEY" ]]; then
  SSH_OPTS+=(-i "$SSH_KEY")
fi

for name in "${SERVICES[@]}"; do
  image="${PREFIX}/${name}:${TAG}"
  echo "==> 同步 ${image} 到 ${INFRA_HOST}"
  docker save "${image}" | gzip -1 | ssh "${SSH_OPTS[@]}" "$SSH_TARGET" 'gunzip | docker load'
done

echo "==> 重启对端服务"
ssh "${SSH_OPTS[@]}" "$SSH_TARGET" \
  "cd /opt/ai-interview-v2-infra && V2_IMAGE_TAG=${TAG} docker compose -f docker-compose.services.yml --env-file .env up -d"
echo "==> 完成"
