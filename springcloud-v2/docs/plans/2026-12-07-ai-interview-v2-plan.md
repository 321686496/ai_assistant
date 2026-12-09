# Spring Cloud v2 后续实施路线图

## 项目隔离

仓库根目录下的 `original/` 与 `springcloud-v2/` 是两个并列、独立的项目。旧版的修改、构建和部署在 `original/` 内完成；新版的修改、构建和部署在 `springcloud-v2/` 内完成。

## 已搭建

- Spring Boot 多模块服务与 API Gateway
- 认证、用户配额、面试 WebSocket 协议服务
- AI、知识库、报告、支付、管理后台接口骨架
- Next.js Web 页面骨架
- Flutter Android 导航和页面骨架
- JSON 数据迁移 dry-run 工具
- PostgreSQL、Redis、MinIO、RabbitMQ、Nacos 的 Compose 配置

## 后续实施顺序

1. 在 Java 21 环境中编译全部 Maven 模块并修复编译问题。
2. 为后端服务接入持久化存储、鉴权、服务间调用和异步消息。
3. 按原版逐页复刻 Next.js 页面与交互，接通 REST 与实时 WebSocket。
4. 将 Flutter 页面接入 v2 API，迁移原生录音前台服务与断线续传。
5. 为每个服务配置可构建镜像，完善 Compose 启动依赖和健康检查。
6. 在两套项目目录内分别运行构建与集成验收，确认旧版独立运行不受影响。

## 运行边界

- 新版从 `springcloud-v2/` 作为工作目录运行命令。
- 旧版从 `original/` 作为工作目录运行命令。
- 新版的数据库、缓存、对象存储、消息队列和配置中心与旧版隔离。
- 不把两个项目的依赖清单、构建目录、环境变量文件或部署配置交叉引用。
