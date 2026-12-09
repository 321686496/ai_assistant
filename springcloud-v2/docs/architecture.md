# v2 架构

v2 由 Spring Cloud 微服务、Next.js Web、Flutter Android 和 Docker Compose 开发环境组成，与仓库根目录旧版独立构建和部署。服务通过 API Gateway 对外提供 `/api/v2` API，并使用 Nacos 服务发现；面试实时连接使用 WebSocket。

## 服务边界

- `api-gateway`：HTTP 与 WebSocket 路由入口
- `auth-service`：认证边界
- `user-service`：用户资料与用量边界
- `interview-service`：面试会话与实时连接边界
- `ai-service`：AI 能力边界
- `knowledge-service`：知识库边界
- `report-service`：报告边界
- `payment-service`：支付边界
- `admin-service`：管理边界
- `common`：跨服务 API 响应基础类型与路径常量，不持有业务实体

服务间数据通过明确 API 或消息传递；服务使用独立运行时配置。开发环境基础设施包括 PostgreSQL、Redis、MinIO、RabbitMQ 和 Nacos。生产凭据必须由部署环境提供，不提交到版本库。

## 客户端与部署

客户端统一经 Gateway 访问后端。Compose 用于本地编排基础设施与服务容器，Caddy 提供 HTTP 反向代理入口。旧版数据不会自动导入；迁移工具的范围和原则见 `tools/legacy-migration/README.md`。
