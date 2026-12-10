# Gitee GitHub CI/CD 部署实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 建立 GitHub Actions 触发、服务器从私有 Gitee 拉取固定提交并通过 Docker Compose 部署 springcloud-v2 的发布流程。

**Architecture:** GitHub Actions 在目标分支更新后通过 SSH 调用服务器部署脚本，仅传递提交 SHA。服务器使用 Gitee Deploy Key 拉取对应提交，使用多阶段 Dockerfile 构建 Java 服务和 Next.js Web 镜像，再以生产 Compose 启动基础设施、微服务、网关和 Caddy。仓库和运行密钥均通过平台密钥或服务器本地环境文件管理，不写入 Git。

**Tech Stack:** GitHub Actions、Gitee Git、OpenSSH、Docker Compose、Maven、JDK 21、Next.js、Caddy、PostgreSQL、Nacos、RabbitMQ、Redis、MinIO。

## Global Constraints

- Gitee 与 GitHub 仓库必须设为私有。
- 服务器部署必须固定到 GitHub Actions 传入的提交 SHA，禁止服务器直接拉取最新代码。
- 服务器密码、Gitee Token、SSH 私钥、JWT/数据库/AI 密钥不得提交到仓库。
- GitHub Actions 使用 SSH 私钥连接服务器；服务器使用独立 Gitee Deploy Key 拉取源码。
- Docker 构建必须兼容 Java 21 与 Next.js standalone 产物。
- 部署脚本必须在提交校验失败时停止，并在 Compose 启动后检查网关健康状态。

---

### Task 1: 添加多阶段构建和生产 Compose

**Files:**
- Create: `springcloud-v2/deploy/Dockerfile.java`
- Create: `springcloud-v2/web/Dockerfile`
- Modify: `springcloud-v2/deploy/docker-compose.yml`
- Modify: `springcloud-v2/web/next.config.mjs`
- Create: `springcloud-v2/deploy/.env.example`

**Interfaces:**
- `Dockerfile.java` 接收 `SERVICE_DIR`，输出对应 Spring Boot 模块的可运行镜像。
- Web 镜像监听 `3000`，通过 `NEXT_PUBLIC_API_BASE_URL` 配置浏览器 API 地址。
- Compose 通过 `V2_IMAGE_PREFIX` 和 `V2_IMAGE_TAG` 选择本次提交镜像，并启动 `web` 与 `caddy`。

- [ ] 检查所有服务模块均有 Spring Boot 主类和可执行 jar 配置。
- [ ] 创建 Java 多阶段 Dockerfile：Maven/JDK 21 构建，JRE 21 运行，按 `SERVICE_DIR` 复制 jar。
- [ ] 创建 Next.js standalone Dockerfile，安装锁定依赖、构建并运行 `node server.js`。
- [ ] 将 Compose 业务服务改为 `build`/`image` 可部署配置，加入 web 服务和 Caddy 上游。
- [ ] 添加不含敏感值的服务器环境变量示例。
- [ ] 运行 `docker compose config` 或等效静态 YAML 检查。

### Task 2: 添加服务器部署脚本和服务器配置说明

**Files:**
- Create: `springcloud-v2/deploy/server-deploy.sh`
- Create: `springcloud-v2/deploy/server.env.example`
- Create: `springcloud-v2/deploy/README.md`

**Interfaces:**
- `server-deploy.sh <commit-sha>`：在服务器上从 `GITEE_REPOSITORY` 拉取固定 SHA，随后执行 Compose 构建和启动。
- 服务器本地 `.env` 提供 Gitee SSH URL、部署目录、数据库、JWT、AI 和外部端口配置。

- [ ] 校验参数为完整 40 位 SHA，并拒绝空值或非法字符。
- [ ] 使用临时 fetch ref 拉取 SHA，校验 `git rev-parse` 等于目标 SHA。
- [ ] 使用锁文件防止并发部署，失败时保留上一个 Compose 运行状态。
- [ ] 执行 `docker compose --env-file` 构建并启动，并检查 gateway health endpoint。
- [ ] 说明服务器初始化、Gitee Deploy Key、GitHub Actions 公钥和密钥变量配置。

### Task 3: 添加 GitHub Actions 发布工作流

**Files:**
- Create: `.github/workflows/deploy.yml`
- Create: `scripts/deploy-server.ps1`

**Interfaces:**
- 工作流触发 `master` 推送和手动 dispatch。
- 工作流调用服务器 `server-deploy.sh` 并传入 `${{ github.sha }}`。
- GitHub Secrets：`DEPLOY_HOST`、`DEPLOY_USER`、`DEPLOY_SSH_PRIVATE_KEY`。

- [ ] 工作流设置 checkout、SSH known_hosts、固定 SHA 调用和失败日志。
- [ ] 将服务器地址、用户和私钥全部从 Secrets 读取。
- [ ] 手动 dispatch 支持可选 SHA，但默认使用触发提交。
- [ ] 本地脚本只保存服务器地址、用户、部署路径，不保存密码或私钥。
- [ ] 使用 actionlint 或 YAML 解析器检查工作流格式。

### Task 4: 远端仓库私有化与发布

**Files:**
- Modify: `.git/config`（仅本地远端，不提交）
- Modify: `springcloud-v2/deploy/server.env`（仅服务器，不提交）

**Interfaces:**
- Gitee：`git@gitee.com:huangh-gitee/ai_interview_assistant.git`。
- GitHub：`git@github.com:321686496/ai_assistant.git`。

- [ ] 通过仓库管理权限将 Gitee 和 GitHub 设置为私有并读取回状态确认。
- [ ] 确认 Gitee Deploy Key 可读取私有仓库。
- [ ] 确认 GitHub Actions SSH 公钥可登录服务器。
- [ ] 仅提交 v2 与部署相关文件，审查待提交文件清单，避免误提交密钥、日志和旧版删除变更。
- [ ] 将相同提交推送到 Gitee 与 GitHub。

### Task 5: 线上部署验证

**Files:**
- None

- [ ] 检查 GitHub Actions job 状态和部署日志。
- [ ] 检查服务器 Compose 服务状态、网关健康检查和 Web 首页响应。
- [ ] 验证支付回调免登录路径与基础 API 路由可达。
- [ ] 记录线上入口、部署提交 SHA 和回滚命令。
