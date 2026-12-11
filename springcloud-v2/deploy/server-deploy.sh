#!/usr/bin/env bash
# 服务器端部署脚本：从 Gitee 拉取指定提交并用 Docker Compose 构建、启动
# 用法：./server-deploy.sh <40位提交SHA>
set -euo pipefail

COMMIT_SHA="${1:-}"
if [[ ! "$COMMIT_SHA" =~ ^[0-9a-f]{40}$ ]]; then
  echo "[deploy] 参数错误：需要完整的 40 位提交 SHA，收到 '${COMMIT_SHA}'" >&2
  exit 2
fi

# 运行配置来自服务器本地文件，不进入仓库
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ENV_FILE="${DEPLOY_ENV_FILE:-$SCRIPT_DIR/.env}"
if [[ ! -f "$ENV_FILE" ]]; then
  echo "[deploy] 缺少环境文件：$ENV_FILE" >&2
  exit 3
fi
# shellcheck disable=SC1090
set -a
source "$ENV_FILE"
set +a

GITEE_REPOSITORY="${GITEE_REPOSITORY:?请在环境文件中设置 GITEE_REPOSITORY}"
REPO_DIR="${REPO_DIR:-/opt/ai-interview-v2/src}"
COMPOSE_PROJECT="${COMPOSE_PROJECT:-ai-interview-v2}"
GATEWAY_PORT="${GATEWAY_PORT:-8080}"

mkdir -p "$(dirname "$REPO_DIR")"
if [[ ! -d "$REPO_DIR/.git" ]]; then
  echo "[deploy] 首次克隆 $GITEE_REPOSITORY -> $REPO_DIR"
  git clone --no-checkout "$GITEE_REPOSITORY" "$REPO_DIR"
fi

cd "$REPO_DIR"

# 并发部署会互相覆盖工作区，用锁串行化
LOCK_FILE="${DEPLOY_LOCK_FILE:-/tmp/ai-interview-v2-deploy.lock}"
exec 9>"$LOCK_FILE"
if ! flock -n 9; then
  echo "[deploy] 已有部署任务在运行，退出" >&2
  exit 4
fi

echo "[deploy] 拉取提交 $COMMIT_SHA"
git remote set-url origin "$GITEE_REPOSITORY"
git fetch --prune --tags origin "+refs/heads/*:refs/remotes/origin/*"
if ! git cat-file -e "${COMMIT_SHA}^{commit}" 2>/dev/null; then
  # 分支未包含该提交时尝试直接按 SHA 拉取
  git fetch origin "$COMMIT_SHA" || true
fi
if ! git cat-file -e "${COMMIT_SHA}^{commit}" 2>/dev/null; then
  echo "[deploy] Gitee 中不存在提交 $COMMIT_SHA，请确认 GitHub 与 Gitee 已同步" >&2
  exit 5
fi

git checkout --force --detach "$COMMIT_SHA"
echo "[deploy] 当前检出：$(git rev-parse HEAD)"

DEPLOY_DIR="$REPO_DIR/springcloud-v2/deploy"
COMPOSE_FILE="$DEPLOY_DIR/docker-compose.yml"
COMPOSE=(docker compose --env-file "$ENV_FILE" -p "$COMPOSE_PROJECT" -f "$COMPOSE_FILE")

# 国内服务器直连 Docker Hub 容易超时：先经镜像加速站拉取基础镜像，再打回 compose 使用的标准标签
INFRA_REGISTRY="${INFRA_REGISTRY:-docker.m.daocloud.io}"
pull_infra_image() {
  local full="$1" short="$2"
  if docker image inspect "$short" >/dev/null 2>&1; then
    return 0
  fi
  echo "[deploy] 拉取基础镜像 $short（经由 $INFRA_REGISTRY）"
  if docker pull "$full"; then
    docker tag "$full" "$short"
  else
    echo "[deploy] 警告：$short 拉取失败，稍后由 compose 再尝试" >&2
  fi
}
pull_infra_image "$INFRA_REGISTRY/library/postgres:17-alpine" postgres:17-alpine
pull_infra_image "$INFRA_REGISTRY/library/redis:7-alpine" redis:7-alpine
pull_infra_image "$INFRA_REGISTRY/minio/minio:latest" minio/minio:latest
pull_infra_image "$INFRA_REGISTRY/library/rabbitmq:4-management-alpine" rabbitmq:4-management-alpine
pull_infra_image "$INFRA_REGISTRY/nacos/nacos-server:v3.1.1" nacos/nacos-server:v3.1.1
pull_infra_image "$INFRA_REGISTRY/library/caddy:2-alpine" caddy:2-alpine

echo "[deploy] 构建镜像（标签：$COMMIT_SHA）"
export V2_IMAGE_TAG="$COMMIT_SHA"
"${COMPOSE[@]}" build

# knowledge-service / payment-service 运行在中间件机，不在本机 compose 中，需单独构建后同步
MIGRATED_SERVICES=(knowledge-service payment-service)
for svc in "${MIGRATED_SERVICES[@]}"; do
  echo "[deploy] 构建迁出服务镜像：$svc"
  docker build -f "$DEPLOY_DIR/Dockerfile.java" \
    --build-arg "SERVICE_DIR=$svc" \
    -t "${V2_IMAGE_PREFIX:-ai-interview-v2}/${svc}:${COMMIT_SHA}" \
    "$REPO_DIR/springcloud-v2"
done

echo "[deploy] 启动基础设施与业务服务"
"${COMPOSE[@]}" up -d --remove-orphans

echo "[deploy] 等待网关健康检查"
health_url="http://127.0.0.1:${GATEWAY_PORT}/actuator/health"
for i in $(seq 1 36); do
  if curl -fsS --max-time 5 "$health_url" | grep -q '"status":"UP"'; then
    echo "[deploy] 部署成功：$COMMIT_SHA"
    "${COMPOSE[@]}" ps
    # 迁出服务需要把新镜像同步到中间件机，否则对端仍在跑旧镜像
    if [[ "${SYNC_MIGRATED_SERVICES:-1}" == "1" ]]; then
      if bash "$DEPLOY_DIR/infra/sync-services.sh" "$COMMIT_SHA"; then
        echo "[deploy] 迁出服务已同步到中间件机"
      else
        echo "[deploy] 警告：迁出服务同步失败，请在业务机手动执行 $DEPLOY_DIR/infra/sync-services.sh $COMMIT_SHA" >&2
      fi
    fi
    exit 0
  fi
  sleep 5
done

echo "[deploy] 网关健康检查超时：$health_url" >&2
"${COMPOSE[@]}" ps >&2 || true
"${COMPOSE[@]}" logs --tail=80 api-gateway >&2 || true
exit 6
