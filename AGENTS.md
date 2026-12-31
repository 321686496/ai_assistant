# AGENTS.md · AI 面试助手

## 适用范围与项目概述

- 本文件适用于整个仓库。开始工作前检查目标目录是否有更具体的 `AGENTS.md`；编辑器专属规则见 `.agent/rules/project_rules.md` 和 `.agents/rules/project_rules.md`。具体实现以当前源码、构建配置和实际部署配置为准，历史设计稿用于理解背景，不代替现状核对。
- AI 面试助手 v2 覆盖求职准备、简历与岗位管理、题库练习、实时面试辅助、复盘报告，以及会员配额和后台运营。当前应用代码和构建入口均在 `springcloud-v2/`。
- 后端使用 Java 21、Maven、Spring Boot 3.5 / Spring Cloud 和 Nacos；Web 使用 Next.js 14 App Router、React 18 和 TypeScript；移动端是独立的 Flutter Android 工程。客户端通过 Gateway 访问 `/api/v2`，实时面试走 WebSocket；容器由 Docker Compose 编排，Caddy 负责应用侧反向代理。

## 仓库地图

```text
.
├── AGENTS.md                          # 仓库级协作和发布规则
├── .github/workflows/deploy.yml       # 生产部署工作流 deploy-v2
├── .agent/、.agents/                  # 编辑器规则和项目技能，不是应用源码
├── docs/superpowers/                  # 需求设计和实施计划
├── scripts/                           # 仓库级运维辅助脚本
└── springcloud-v2/                    # 应用 monorepo 根目录
    ├── pom.xml                        # Java 聚合入口（微服务、迁移工具）
    ├── package.json、package-lock.json # npm workspace 与共享锁文件
    ├── services/                      # Gateway、业务微服务和 Java 共享模块
    ├── web/
    │   ├── app/                       # 页面、布局、共享组件及全局样式
    │   ├── lib/                       # API、会话、音频和 WebSocket 客户端
    │   └── public/                    # 静态资源
    ├── mobile/                        # Flutter：lib/{core,pages,services,state}、android/
    ├── deploy/                        # Compose、Caddy、服务器脚本及 infra/ 配置
    ├── docs/                          # v2 架构说明、设计与计划
    └── tools/legacy-migration/        # 旧数据校验和导入清单，不直接写数据库
```

常用定位入口：

| 改动范围 | 从哪里找 |
| --- | --- |
| HTTP / WebSocket 对外路由 | `services/api-gateway/src/main/resources/application.yml` |
| 登录、账户、配额、会员与管理 | `auth-service`、`user-service`、`payment-service`、`admin-service` |
| 实时面试、AI、知识库与复盘报告 | `interview-service`、`ai-service`、`knowledge-service`、`report-service` |
| 简历、岗位、求职流程与 Offer | `career-service`；Web 对应 `web/app/` 下的 `resumes`、`positions`、`pipeline`、`offers` |
| 题库、练习与评测 | `question-service`；Web 对应 `web/app/practice/`、`web/app/review/` |
| Java 公共契约与基础设施 | `common`、`common-web`、`common-feign`；不要放业务实体 |

表中的 Java 模块均在 `springcloud-v2/services/`，Web 路径相对 `springcloud-v2/`。更详细的入口见 [v2 README](springcloud-v2/README.md)、[架构说明](springcloud-v2/docs/architecture.md) 和 [部署说明](springcloud-v2/deploy/README.md)。

## 通用开发规则

1. **先确认范围，再编辑。** 查看 `git status --short --branch` 和相关 diff，读目标模块与相邻测试。保留用户已有改动；不批量格式化、不顺手重构、不无故升级依赖。若同一文件有交叉改动，不能安全区分时先说明，不覆盖或夹带。
2. **沿用模块边界和已有实现。** 服务间通过已有 API、Feign 或消息契约通信，不跨服务直接访问数据表。修改接口时检查 Gateway、调用方、鉴权、错误格式和兼容性；影响 Web 与移动端的契约不能只验证一端。
3. **数据库变更新增迁移。** 服务的迁移通常在 `src/main/resources/db/migration/`；新增下一版本的 Flyway 脚本，不修改已在目标环境执行的迁移。验证从旧结构升级，而不只验证空库初始化；有数据丢失风险时，先明确备份、迁移和回滚方案。
4. **按现有客户端约定开发。** Web 优先复用 `app/components/`、`lib/api.ts`、`lib/session.ts` 和 `lib/interview-ws.ts`；不要在页面中硬编码线上域名或 API/WS 前缀。改导航、静态资源、登录跳转或实时连接时，同时考虑根路径和 `/aiinterview` 部署。Flutter 按 `mobile/pubspec.yaml` 的 Dart 2.19 约束开发，未经需求确认不引入 Dart 3 专用语法或依赖。
5. **不提交敏感数据或本地产物。** 真实 `.env`、部署凭据、令牌、用户简历、面试录音、调试日志和构建产物不入库；示例环境文件只放占位值。暂存时明确文件或补丁范围，不使用 `git add .` 混入其他需求。与接口、配置或部署相关的说明变化随相应代码更新。

## 本地开发与验证

除另行注明外，下列命令从 `springcloud-v2/` 执行。前置工具为 JDK 21、Maven、Node.js 20+ / npm；移动端使用满足 `pubspec.yaml` 的 Flutter SDK；需要联调时使用 Docker Compose 和本地环境配置。

| 场景 | 命令与检查 |
| --- | --- |
| Web 开发、构建 | `npm ci` 安装锁定依赖，`npm run dev` 启动，`npm run build` 验证构建；根据改动验证页面状态、关键操作和路径前缀。 |
| Java 单模块 | `mvn -pl services/question-service -am test`（将模块替换为目标服务）；缺陷修复优先补回归测试。 |
| Java 跨模块 | `npm run java:test` 运行全量测试；`npm run java:build` 用于打包，默认跳过测试，不能代替测试。 |
| Flutter | `npm run mobile:pub`、`npm run mobile:analyze`；若有相关测试，在 `mobile/` 执行 `flutter test`。涉及录音、权限和后台行为时，在适用的 Android 设备上验证。 |
| 本地基础设施 | 从 `deploy/.env.example` 准备本地 `deploy/.env`，用 `docker compose --env-file deploy/.env -f deploy/docker-compose.yml config --quiet` 检查配置，必要时执行 `npm run compose:up` 联调。 |
| 仅文档和规则 | 核对引用路径、命令及 diff；不要求运行与文档无关的全量构建。 |

完成时说明修改文件、执行的验证及结果；未运行的检查应说明原因。构建、测试或生产验证未完成时，不把它们写成已通过。

## 需求完成后的双端推送与生产发布

1. **改动完成并验证后，主动发布。** 每次完成一个实现类需求（功能、修复、重构或影响线上的配置变更），运行与改动范围匹配的测试、构建或检查，核对待提交内容，再将本次需求独立提交。不要提交无关改动、本地工作记录、临时文件或密钥。若用户明确要求只改本地或暂缓发布，以用户当次要求为准；若验证失败或无法确认提交范围，先报告并停止发布。
2. **同一提交先推 Gitee、再推 GitHub。** 发布分支为 `master`。确认远端映射仍为 `origin`（Gitee）和 `github`（GitHub），并核对待推送的提交范围，避免夹带未获准上线的本地提交。先执行 `git push origin master`，成功后再执行 `git push github master`，并核对两端的发布提交 SHA 一致。不要强推或绕过分支保护；远端拒绝、分支分叉或任一端失败时，报告已推送的一端和失败原因，不宣称发布完成。
3. **使用现有 CI/CD。** GitHub Actions 的 `deploy-v2` 工作流由 `master` 上 `springcloud-v2/**` 或 `.github/workflows/deploy.yml` 的变动触发，生产服务器按 GitHub Actions 传入的 SHA 从 Gitee 拉取并部署。未命中路径条件的改动不会自动部署；若该需求仍需上线，先确认两端已有该 SHA，再通过现有工作流的 `workflow_dispatch` 指定该 SHA 触发。仅修改说明或协作规则时，不为此手动触发生产部署。
4. **验证上线结果。** 确认工作流结果并对线上入口 `https://www.iwtle.top/aiinterview` 及受影响功能进行冒烟验证。涉及 Web 发布时，确认路径版前端随目标提交更新并保留 Caddy 原有路由；腾讯云仅运行现有 Nginx HTTPS 反向代理，不在其上部署前端、服务或隧道，不影响原站和 `/wechatassistant`。汇报提交 SHA、双端推送、流水线和线上验证结果；只推送成功或暂时无法核验时，不得当作已上线。

现有工作流部署服务器应用，不分发 Flutter APK；移动端发版单独验证和汇报。也不要把工作流成功等同于路径版 Web 已更新：应核验该入口对应的版本，未更新时单独报告。
