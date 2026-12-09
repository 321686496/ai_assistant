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

## 资源要求

整套服务（9 个 Java 服务 + PostgreSQL + Redis + RabbitMQ + MinIO + Nacos + Web + Caddy）在 4G 内存的单机上属于紧平衡状态，已通过 `JAVA_TOOL_OPTIONS` 限制单服务堆内存。若并发测试明显卡顿，优先升级内存到 8G 以上。
