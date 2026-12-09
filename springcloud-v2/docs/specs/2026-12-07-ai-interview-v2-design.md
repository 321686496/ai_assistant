# AI 面试助手 Spring Cloud 版设计方案

## 1. 目标

将原版与新版作为两个并列且独立的项目维护：仓库根目录下 `original/` 保存原有 FastAPI、React、Flutter 和部署项目；`springcloud-v2/` 保存 Spring Cloud、Next.js 和 Flutter 新版。两套项目分别构建、配置、运行与部署，不共享依赖目录、环境文件或运行时基础设施。

新版的目标是逐页、逐流程对照原版复刻功能与 UI；当前已搭建骨架和部分 API，尚未完成全量业务迁移与 UI 对照验收。

## 2. 项目边界

```text
repository/
├── original/
│   ├── backend/       # FastAPI
│   ├── web/           # React + Vite
│   ├── mobile/        # Flutter Android
│   ├── deploy/        # 原版部署配置
│   └── README.md
└── springcloud-v2/
    ├── services/      # Spring Cloud Maven 多模块
    ├── infrastructure/
    ├── web/            # Next.js
    ├── mobile/         # Flutter Android
    ├── deploy/         # 新版独立部署
    ├── tools/legacy-migration/
    ├── docs/
    └── README.md
```

Spring Cloud 版使用独立数据库、对象存储、缓存、消息队列和配置中心，不依赖原版运行时数据。旧数据迁移通过独立工具完成，支持校验、失败统计和重复导入保护。

## 3. 技术基线

- Java 21
- Spring Boot 3.5.x 最新稳定版
- 对应 Spring Cloud 2025.x
- Spring Cloud Gateway 与 Nacos
- Spring Security + JWT
- PostgreSQL、Redis、MinIO、RabbitMQ
- Next.js + TypeScript
- Flutter Android + Kotlin 前台录音服务
- Docker Compose

## 4. 服务职责

- `api-gateway`：统一入口、路由、鉴权、CORS、限流与 WebSocket 转发
- `auth-service`：注册、登录、JWT、角色与登录设备
- `user-service`：用户资料、会员、配额与用量流水
- `interview-service`：面试会话、实时协议、录音关联和模拟面试流程
- `ai-service`：ASR、LLM、流式回答、问题判断和 AI 配置
- `knowledge-service`：文档上传、解析、切片、索引和检索
- `report-service`：评分、复盘、理想答案和报告归档
- `payment-service`：套餐、订单、支付回调和权益发放
- `admin-service`：平台概览、用户、场景、套餐、系统配置和流水

## 5. 接口与实时协议

统一 API 前缀：

- `/api/v2/auth/*`
- `/api/v2/users/*`
- `/api/v2/interviews/*`
- `/api/v2/knowledge/*`
- `/api/v2/reports/*`
- `/api/v2/payments/*`
- `/api/v2/admin/*`

WebSocket 路径 `/ws/interview/{sessionId}`，命令包括 `start`、`attach`、`ping`、`pause`、`resume`、`stop`、`ask_now`、`scenario_next`、`mark_speaker`。音频协议目标为 16kHz、单声道、PCM16，并保留序号、断线续传、增量 ASR 和流式回答能力。

## 6. 客户端范围

Next.js 目标页面：公开首页、登录、注册、工作台、实时面试、复盘报告、知识库、会员、账号和管理后台。

Flutter Android 目标能力：登录、工作台、实时面试、前台服务录音、熄屏录音、WebSocket 重连、本地缓冲、复盘报告、知识库、会员和账号。

验收以原版页面、字段、交互、状态、错误提示和响应式行为逐项对照为准。当前新版骨架不代表已经完成 UI 或功能等价。

## 7. 迁移与部署

- 迁移工具位于 `springcloud-v2/tools/legacy-migration/`，默认 dry-run；导入必须通过新版服务 API。
- Compose 配置位于 `springcloud-v2/deploy/`，运行时不连接原版基础设施。
- 原版部署仅使用 `original/deploy/` 内配置。
