# springcloud-v2 部署说明

## 发布链路

1. 本地把同一提交推送到 Gitee 与 GitHub。
2. GitHub Actions（`.github/workflows/deploy.yml`）在 `master` 更新后通过 SSH 调用服务器脚本。
3. 服务器用 Gitee Deploy Key 拉取**该提交 SHA**，在本机执行 `docker compose build` 并启动。
4. Caddy 监听 `HTTP_PORT`（默认 80，生产为 **18080**，因 80/443 被云安全组禁用）：`/api/*`、`/ws/*` 转发到 Gateway，其余请求转发到 Web。

流水线只传提交 SHA，因此 Gitee 与 GitHub 必须包含同一个提交；Gitee 缺少该提交时部署脚本会直接失败。

## 服务器初始化（仅首次）

```bash
bash server-setup.sh
```

作用：修复 CentOS 8 EOL 软件源（阿里云 Vault）、安装 Docker 与 Compose 插件、配置镜像加速与交换分区、创建 `/opt/ai-interview-v2`。

## 服务器文件布局

```
/opt/ai-interview-v2/
├── .env          # 运行配置与密钥，权限 600，不入库
├── deploy.sh     # 由 springcloud-v2/deploy/server-deploy.sh 复制而来
└── src/          # 脚本自动从 Gitee 拉取的源码
```

`server-deploy.sh` 通过自身所在目录查找 `.env`，因此复制到 `/opt/ai-interview-v2/deploy.sh` 后应把配置放在 `/opt/ai-interview-v2/.env`。配置项参考 `server.env.example`。

## 凭据配置

### 服务器 → Gitee（拉取源码）

```bash
ssh-keygen -t ed25519 -f /root/.ssh/gitee_deploy -N ''
cat /root/.ssh/gitee_deploy.pub
```

把公钥加入 Gitee 仓库「设置 → 部署公钥管理」，权限制读。`/root/.ssh/config` 中为 `gitee.com` 指定该私钥。

### GitHub Actions → 服务器

仓库 Secrets 需要：

| 名称 | 说明 |
| --- | --- |
| `DEPLOY_HOST` | 服务器 IP |
| `DEPLOY_USER` | 登录用户（root） |
| `DEPLOY_SSH_PRIVATE_KEY` | 部署私钥内容 |
| `DEPLOY_PORT` | 可选，默认 22 |
| `DEPLOY_SCRIPT` | 可选，默认 `/opt/ai-interview-v2/deploy.sh` |

对应公钥追加到服务器 `/root/.ssh/authorized_keys`。

## 手动部署与回滚

```bash
bash /opt/ai-interview-v2/deploy.sh <40位提交SHA>
```

部署固定在传入的 SHA。回滚就是再次执行脚本并传入上一个可用提交的 SHA。

## 基础设施独立部署

基础中间件与注册中心已从业务机拆出，独立部署在 `59.80.19.88`：

| 组件 | 位置 | 端口 |
| --- | --- | --- |
| PostgreSQL / Redis / RabbitMQ / Qdrant / Nacos | `59.80.19.88`（`deploy/infra/docker-compose.yml`） | 5432 / 6379 / 5672（15672 管理台）/ 6333、6334 / 8848（9848 为客户端 gRPC）/ 18081（Nacos 控制台，映射容器内 8080） |
| knowledge-service / payment-service | `59.80.19.88`（`deploy/infra/docker-compose.services.yml`） | 8085 / 8087 |
| MinIO / 其余业务服务 / Caddy | `59.80.19.15` | 内部 + 18080 |

业务机通过 `.env` 中的 `INFRA_HOST` 指向中间件机（现为 `59.80.19.88`），compose 的 `NACOS_SERVER_ADDR`、`DB_URL`、`RABBITMQ_ADDRESSES`、`KNOWLEDGE_SERVICE_URL` 均由该变量拼接。

中间件机上的操作：

```bash
cd /opt/ai-interview-v2-infra
docker compose --env-file .env up -d                                        # 中间件 + Nacos
docker compose -f docker-compose.services.yml --env-file .env up -d         # 迁出的两个微服务
```

### Nacos 控制台访问

Nacos 3.x 的控制台与 8848 主端口解耦，容器内监听 8080。云服务器 80/443/8080 属备案管控端口，
因此宿主机映射为 **18081**：

- 控制台地址：`http://59.80.19.88:18081/`（Nacos 3.x 控制台根路径是 `/`，访问 `/nacos` 会报 500）
- 账号密码：中间件机 `/opt/ai-interview-v2-infra/.env` 中的 `NACOS_USERNAME` / `NACOS_PASSWORD`
- 云安全组需放行 TCP 18081，源地址只填管理员办公 IP，不要 `0.0.0.0/0`
- 中间件机 `DOCKER-USER` 链（`firewall.sh`）需同步放行管理员 IP 到 18081，并重启 `infra-firewall.service`
- 端口可用 `.env` 的 `NACOS_CONSOLE_PORT` 调整，容器内 8080 不变

### 跨机注册与调用

两台机器不在同一内网，容器内网 IP 互不可达，因此：

1. 迁到 `59.80.19.88` 的服务用 `SPRING_CLOUD_NACOS_DISCOVERY_IP=59.80.19.88` 覆盖注册地址，端口即宿主机发布端口。
2. 业务机上的 `user-service`、`ai-service` 需要被对端调用，同样用 `PUBLIC_HOST=59.80.19.15` 覆盖注册地址，并发布 8082 / 8084。
3. `payment-service → user-service`、`knowledge-service → ai-service` 的调用因此走公网 IP，由安全组 + `DOCKER-USER` 按源地址限制。

### 镜像同步

`server-deploy.sh` 除了构建本机 compose 中的服务，还会额外构建 `knowledge-service`、`payment-service`，并在网关健康检查通过后自动执行 `deploy/infra/sync-services.sh <提交SHA>` 完成同步。同步失败只告警不中断部署，此时手动补执行即可：

```bash
# 业务机执行（需要业务机 → 中间件机 SSH 免密，见 firewall.sh 同目录）
bash /opt/ai-interview-v2/src/springcloud-v2/deploy/infra/sync-services.sh [标签]
```

不需要自动同步时可在部署前设置 `SYNC_MIGRATED_SERVICES=0`。

### 安全约束（两台机器不在同一内网，只能走公网）

1. 云安全组只对业务机放行中间件端口，源地址 `59.80.19.15/32`；反向只对中间件机放行 8082 / 8084，源地址 `59.80.19.88/32`；Nacos 控制台 18081 仅对管理员办公 IP 放行。
2. 机器上用 `DOCKER-USER` 链再兜一层，`infra-firewall.service` 开机自动重放规则（脚本 `/opt/ai-interview-v2-infra/firewall.sh`）。规则必须用 `-i <公网网卡>` 限定来源接口，否则会连容器之间的访问一起拦掉。
3. 数据库账号密码、`JWT_SECRET`、`GATEWAY_SIGNATURE_SECRET`、`INTERNAL_TOKEN`、`NACOS_*` 在两台机器的 `.env` 中必须完全一致。

## 资源要求

业务机（`59.80.19.15`）4G 内存跑 7 个 Java 服务 + MinIO + Web + Caddy；中间件机（`59.80.19.88`）4G 内存跑 PostgreSQL/Redis/RabbitMQ/Qdrant/Nacos + 2 个 Java 服务。单服务堆内存由 `JAVA_TOOL_OPTIONS` 限制在 `-Xmx256m`，两台的剩余内存都只剩数百 MB，继续扩容前优先迁移服务或下调堆上限。
