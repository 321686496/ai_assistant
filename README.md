# AI 面试助手

面试实时助理平台：录音转写 → 判定面试官提问 → RAG 增强流式参考回答 → 整场归档 → 复盘评分报告（100 分制 + 错误点 + 理想答案）。支持多用户、配额付费墙、支付预留（微信/支付宝），可商用部署。

## 目录结构

```
backend/    FastAPI 后端（API + WebSocket 实时链路 + RAG + 报告）
web/        React 前端（登录/Live 实时面试/知识库/历史报告/账单）
mobile/     Flutter Android App（前台服务熄屏录音/实时面试/报告/知识库/会员）
deploy/     docker-compose.yml + Caddyfile + backup.sh（生产部署）
.trae/documents/  实施计划与设计文档
```

## 本地开发

### 后端

```bash
cd backend
python -m venv .venv
.venv\Scripts\activate            # Windows
pip install -r requirements.txt
copy .env.example .env            # 仅需关注数据库/JWT/管理员账号等引导项；AI 配置全部在管理后台填写
uvicorn app.main:app --reload --port 8100   # 本机 8000 被其他服务占用，统一用 8100
```

首次启动自动建表并创建管理员（见 `.env` 中 `ADMIN_EMAIL / ADMIN_PASSWORD`）与默认付费方案。

### 前端

```bash
cd web
npm install
npm run dev        # http://localhost:5173，已配置 /api /ws /pay 代理到 8100
```

### 移动端（Flutter Android）

```bash
cd mobile
flutter pub get
# 模拟器默认连 http://10.0.2.2:8100（宿主机 8100 端口后端）
# 真机调试改为局域网 IP：
flutter run --dart-define=API_BASE=http://192.168.x.x:8100
```

- 权限：首次进入实时面试页申请麦克风；Android 13+ 申请通知（前台服务常驻提示）
- 熄屏录音：自写 Kotlin 前台服务（`foregroundServiceType="microphone"`），AudioRecord 16kHz/单声道/PCM16，100ms/帧直推 WebSocket；断网自动指数退避重连并 `attach` 续传，断线期间音频本地缓冲约 60 秒
- 构建产物：`flutter build apk --debug`（已验证通过），输出在 `mobile/build/app/outputs/flutter-apk/`

### 测试

```bash
cd backend
.venv\Scripts\python.exe -m pytest tests -q
```

## 生产部署（Docker Compose + 自动 HTTPS）

前置：一台公网服务器（2C4G 起步），已安装 Docker 与 Docker Compose v2；一个解析到服务器的域名（麦克风权限要求 HTTPS，localhost 调试除外）。

### 1. 配置环境

```bash
cd deploy
cp ../backend/.env.example ../backend/.env
```

`.env` 必改项：

| 变量 | 说明 |
|---|---|
| `JWT_SECRET` | 改为 64 位随机十六进制（`openssl rand -hex 32`） |
| `ADMIN_PASSWORD` | 管理员初始密码 |

> AI 服务配置（LLM/Embedding 的 Key 与模型、阿里云百炼语音识别 Key）**不必写在 .env**——登录管理后台 →「系统配置」直接填写，持久化到数据库、优先于 .env 生效。.env 仅保留数据库连接、JWT、管理员账号等引导项。
>
> **知识库检索模式**（后台「系统配置 → 知识库检索模式」可切换）：`llm` = 大模型直接挑选相关片段，无需 Embedding 服务（默认）；`embedding` = 向量检索，需配置可用的 Embedding 模型。切换到 embedding 模式后，请到知识库页点「重建索引」为新模型生成向量。
>
> **语音识别模式**（后台「系统配置 → 语音识别模式」）：`dashscope` = 阿里云百炼实时流式（需百炼 APIKey，支持增量上屏）；`rest` = OpenAI 兼容 `/v1/audio/transcriptions` 整段转写（复用 LLM 的平台地址与 Key，模型名填「语音识别模型名」，如 `qwen3-asr-flash-realtime`；按静音自动切段，无增量上屏）。保存后下一场面试生效。

### 2. 启动

```bash
# 创建 deploy/.env（compose 变量）
cat > .env <<EOF
POSTGRES_PASSWORD=换一个强密码
SITE_ADDRESS=interview.example.com   # 留空或 :80 则仅 HTTP（本地调试）
EOF

docker compose up -d --build
```

- 数据库：PostgreSQL 16（数据在 `deploy/data/pg`）
- 音频与文件：`deploy/data/app`（audio 录音 + SQLite 兜底）
- HTTPS：Caddy 自动申请/续期证书，`/ws/*` WebSocket 自动升级
- 验证：`curl https://你的域名/api/healthz` 返回 `{"ok":true}`

> 想用 SQLite 单文件轻量部署：把 compose 中 backend 的 `DATABASE_URL` 改为 `sqlite+aiosqlite:////app/data/ai_interview.db` 并移除 postgres 服务即可。

### 3. 移动端发布包

```bash
cd mobile
flutter build apk --release --dart-define=API_BASE=https://你的域名
# 产物：build/app/outputs/flutter-apk/app-release.apk
```

### 4. 管理端

用管理员账号登录 Web 端，顶部导航出现「管理后台」：

- **平台概览**：注册用户 / 面试场次 / 付费订单 / 累计收入
- **用户管理**：禁用/启用、调整会员方案与配额（时长/复盘次数增减，均记入用量流水）
- **模拟面试场景**：内置 5 个场景（后端/前端/产品/行为/算法）首启自动生成；可新建岗位场景、编辑题目与评分参考要点、上下架、删除
- **会员方案**：套餐新建/编辑/上下架（价格、有效期、配额、卖点）
- **系统配置**：AI 服务密钥/模型名（LLM、Embedding、语音识别）存数据库并在后台可视化编辑，密钥脱敏回显；保存后 LLM 立即生效，语音识别下一场面试生效
- **用量流水**：全平台扣费/发放明细，支持按 user_id 过滤

## 模拟面试

- 用户在首页「模拟面试」选择场景 → AI 面试官按题目逐题提问 → 语音作答 → 答完点「下一题」→ 结束后基于**评分参考要点**生成复盘报告
- 模拟模式不展示实时参考回答（避免作弊）；断线重连自动同步出题进度
- 场景数据结构：`scenarios` 表，`questions` 为 `[{"q": 题目, "guide": 评分参考要点}]`；guide 仅用于报告评分，不下发用户端

## 备份与恢复

```bash
cd deploy && bash backup.sh     # 产出 backups/backup_时间戳.tar.gz，保留最近 30 份
```

内容：数据库（postgres `pg_dump -Fc` 或 SQLite `.backup` 快照）+ 全部面试录音。建议 crontab 每日执行（脚本头部有示例）。

恢复：

```bash
tar -xzf backups/backup_xxx.tar.gz -C /tmp/bak
# postgres：docker compose exec -T postgres pg_restore -U ai -d ai_interview --clean < /tmp/bak/tmp_xxx/db.pgdump
# sqlite：  用 /tmp/bak/tmp_xxx/db.sqlite 覆盖 deploy/data/app/ai_interview.db
# 音频：    tar -xzf /tmp/bak/tmp_xxx/audio.tar.gz -C deploy/data/app
```

## 支付预留（可商用）

- 抽象层：`backend/app/services/payment/base.py` —— `PaymentProvider`（`create_payment` / `verify_callback`），工厂按 `PAY_PROVIDER` 切换
- 现状：`dummy` 测试通道（后端内置占位收银台页，模拟支付成功回调）；`wechat` / `alipay` 占位已就位，接入时实现对应 Provider 即可，订单/回调幂等/权益发放（会员期叠加、配额累加）逻辑已完备
- 付费墙：开始面试扣 `quota_minutes`（不足返回 402），复盘报告每次扣 1 个 `report_credits`
- 接入微信支付：实现 `WechatPayProvider`（Native 下单 + v3 回调验签），回调路由复用 `POST /api/pay/callback/wechat`

## 常见问题

- **浏览器无法用麦克风**：必须 HTTPS（Caddy 已自动处理）；或本地 localhost 调试
- **Flutter 端**：Android 需前台服务（`microphone` 类型）保活熄屏录音；WebSocket 断线用 `attach` 携带 `last_utterance_seq` 续传；App 仅支持 Dart 2.19 兼容的旧版插件（本机为鸿蒙定制 Flutter 3.7.12），勿升级 http/flutter_secure_storage 等到要求 Dart 3 的版本
- **真机连不上后端**：开发期用 `--dart-define=API_BASE=http://局域网IP:8100`，并确保手机与电脑同网段；生产用 HTTPS 域名
- **数据在哪**：全部在 `deploy/data/`，迁移服务器直接打包该目录 + 备份包
- **注册开关**：商用可设 `REGISTRATION_ENABLED=false`，由后台开通账号
