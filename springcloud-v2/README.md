# AI 面试助手 Spring Cloud 版

本目录是独立的新版本项目，与同级 `original/` 原版项目完全分开。服务、基础设施、客户端、部署和迁移工具均以本目录为根。当前包含可运行的 Java 微服务（认证、用户配额、面试、知识库、报告、支付、AI、后台）与 Gateway、Docker Compose 基础设施配置、Next.js Web 客户端、Flutter 客户端工程，以及旧数据迁移 dry-run 工具。

## Monorepo 结构

本目录是一个多语言 monorepo，统一入口位于根目录：

- `pom.xml`：Maven 聚合器，一次构建 `services/` 下全部 Java 模块以及 `tools/legacy-migration`。
- `package.json`：npm workspace 根配置，`web/` 为工作区成员，依赖与锁文件统一收敛到本目录。
- `mobile/`：Flutter 工程，通过根级脚本调用，不参与 npm workspace。

根目录常用命令：

```sh
npm install          # 安装 workspace 依赖
npm run dev          # 启动 Web 开发服务
npm run build        # 构建 Web
npm run java:build   # 构建全部 Java 模块
npm run java:test    # 运行全部 Java 测试
npm run java:validate # 校验 Maven 聚合结构
npm run mobile:analyze
npm run compose:up   # 启动本地基础设施
```

## 目录与已实现范围

- `services/`：Java 21、Spring Boot 3.5.x 微服务：`api-gateway`、`auth-service`、`user-service`、`interview-service`、`ai-service`、`knowledge-service`、`report-service`、`payment-service`、`admin-service`，以及共享模块 `common`、`common-web`、`common-feign`；通过 Nacos 注册发现，Gateway 配置 HTTP 与 WebSocket 转发。
- `infrastructure/`：基础设施相关配置。
- `web/`：Next.js Web 客户端工程。
- `mobile/`：Flutter Android 客户端工程。
- `deploy/`：PostgreSQL、Redis、MinIO、RabbitMQ、Nacos 及服务的 Docker Compose 配置，Caddy 可选。
- `tools/legacy-migration/`：读取 JSON 的迁移校验与资源清单工具；仅 dry-run 或输出待通过服务 API 导入的清单，不写数据库。
- `docs/`：v2 架构说明。

## 启动前提

需要 Java 21、Maven、Node.js/npm，以及使用移动端时的 Flutter SDK。Maven 编译配置要求 Java 21；在 Java 17 环境会因 `release version 21 not supported` 无法构建。

安装依赖并在本目录统一构建：

```sh
npm install
npm run java:build
```

准备本地基础设施时，将 `deploy/.env.example` 复制为 `deploy/.env` 并按需修改凭据，然后在本目录运行：

```sh
npm run compose:up
```

服务镜像需先构建或准备好。

## 客户端构建与检查

Web 由 npm workspace 管理，统一在本目录执行 `npm run dev`、`npm run build`，无需进入 `web/`。Flutter 工程独立于 npm workspace，在本目录执行 `npm run mobile:pub` 与 `npm run mobile:analyze`。

## 迁移工具

在本目录执行如下命令（输入文件为 JSON 数组，每条记录包含 `batchId`、`resourceType`、`recordId`、`payload`）：

```sh
mvn -f tools/legacy-migration/pom.xml test
mvn -f tools/legacy-migration/pom.xml spring-boot:run -Dspring-boot.run.arguments="--input=legacy-export.json"
mvn -f tools/legacy-migration/pom.xml spring-boot:run -Dspring-boot.run.arguments="--input=legacy-export.json --import"
```

默认模式为 `--dry-run`，统计 users、interviews、knowledgeDocuments、reports，并列出 invalidRecords。`--import` 仅输出有效资源清单，表示后续应通过目标服务 API 导入；首版不会连接服务或写入数据库。重复 `batchId` 会作为无效记录报告。

## 已实现接口概览

- 认证：注册、登录、刷新令牌、当前用户资料。
- 用户：会员档案、配额查询与后台调整、面试/报告幂等扣减与退款、使用记录。
- 面试：场次创建与查询、WebSocket 实时问答、音频分片、收尾结算。
- 知识库：文档上传/删除/检索、模式切换、内部检索接口。
- 报告：生成任务、查询、内部报告查询与后台聚合。
- 支付：套餐列表、下单、订单查询、占位渠道回调（幂等发放权益）、内部统计与套餐运营。
- 后台：平台概览（含订单/收入）、用户管理、会员方案、面试场景、系统配置、AI 配置。

## 当前限制

- Java 21 是 Maven 编译要求；若当前环境只有 Java 17，Maven 测试/构建会在编译时被 `release version 21 not supported` 阻塞，需切换到 JDK 21 后再执行。
- `payment-service` 默认使用 `dummy` 占位支付通道：`payUrl` 为空串，前端打开本地 `/pay/dummy` 收银台，再由回调接口完成发放。
- AI 相关能力在未配置 `AI_API_KEY` 时使用占位/降级实现，不影响本地联调。
