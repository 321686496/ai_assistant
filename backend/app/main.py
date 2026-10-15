"""FastAPI 应用装配：建表、种子数据、路由、CORS、静态托管。"""
import logging
from contextlib import asynccontextmanager
from pathlib import Path

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import HTMLResponse
from sqlalchemy import func, select
from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession

from .api import admin, auth, interviews, kb, pay, scenarios, ws_interview
from .config import get_settings
from .db import SessionFactory, engine
from .models import Base, Plan, Scenario, User
from .security import hash_password

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s %(levelname)s %(name)s: %(message)s",
)
logger = logging.getLogger("main")

DEFAULT_PLANS = [
    Plan(
        code="pro", name="专业版", description="适合密集面试季",
        price_cents=3900, duration_days=30, quota_minutes=600, report_credits=30,
        features=["600 分钟面试时长", "30 次复盘分析", "知识库无限文档", "实时参考回答"],
        sort=1,
    ),
    Plan(
        code="max", name="旗舰版", description="高频求职 / 团队共用",
        price_cents=9900, duration_days=30, quota_minutes=1800, report_credits=100,
        features=["1800 分钟面试时长", "100 次复盘分析", "知识库无限文档", "实时参考回答", "优先支持"],
        sort=2,
    ),
]


def _sc(title: str, description: str, category: str, difficulty: str, duration_min: int, sort: int,
        pairs: list[tuple[str, str]]) -> Scenario:
    """快捷构造场景：pairs = [(题目, 评分参考要点)]。"""
    return Scenario(
        title=title, description=description, category=category, difficulty=difficulty,
        duration_min=duration_min, sort=sort,
        questions=[{"q": q, "guide": g} for q, g in pairs],
    )


# 内置模拟面试场景（首启种子写入，后台可编辑/下架/删除）
DEFAULT_SCENARIOS = [
    _sc("后端工程师 · 技术一面", "数据库 / 缓存 / 排查思路 / 系统设计，一面的标准难度",
        "后端开发", "中等", 30, 1, [
            ("请介绍一下你最熟悉的技术栈，以及用它做过最有挑战的项目",
             "背景-职责-方案-结果的结构化表达，突出量化成果与个人贡献"),
            ("讲讲 MySQL 索引的底层数据结构，为什么用 B+ 树而不是哈希表或红黑树",
             "B+ 树矮胖少 IO、叶子节点链表利于范围查询；哈希不支持范围与排序；红黑树层数深"),
            ("什么是事务？隔离级别有哪些，分别解决什么问题",
             "ACID；读未提交/读已提交/可重复读/串行化与脏读、不可重复读、幻读的对应关系"),
            ("线上接口突然变慢，你会如何排查",
             "监控定位→日志→慢查询/EXPLAIN→线程池与 GC→下游依赖，有层次有闭环，不说空话"),
            ("Redis 为什么快？持久化方式有哪些，各自的优缺点",
             "内存+单线程+IO 多路复用；RDB 快照与 AOF 日志在恢复速度、数据安全上的权衡"),
            ("如何设计一个短链接服务",
             "发号器/哈希映射、302 跳转、缓存、碰撞处理、过期与访问统计"),
            ("你有什么想问我们的吗", "反问体现思考深度：业务方向、团队构成、技术挑战"),
        ]),
    _sc("前端工程师 · 技术面", "JS 基础 / 渲染原理 / 框架思想 / 性能优化",
        "前端开发", "中等", 25, 2, [
            ("谈谈你对闭包的理解，举一个实际应用场景",
             "词法作用域与变量驻留；防抖节流/柯里化等应用；注意内存泄漏风险"),
            ("浏览器从输入 URL 到页面渲染发生了什么",
             "DNS→TCP/TLS→HTTP→DOM/CSSOM→渲染树→布局绘制；可延伸缓存与重排重绘"),
            ("虚拟 DOM 和 diff 算法解决什么问题？key 的作用是什么",
             "声明式到命令式的映射、最小化真实 DOM 操作；key 保证复用与正确更新"),
            ("说说事件循环，宏任务和微任务的区别",
             "调用栈→Web API→任务队列；Promise 微任务先于 setTimeout 宏任务执行"),
            ("首屏加载慢如何优化",
             "体积（压缩/按需/Tree-shaking）、加载策略（懒加载/预加载/CDN/SSR）、缓存三层面"),
            ("跨域是什么？解决方案有哪些",
             "同源策略动机；CORS 简单/预检请求；开发代理、网关、WebSocket 等替代方案"),
            ("你有什么想问我们的吗", "反问体现思考深度"),
        ]),
    _sc("产品经理 · 综合面", "需求能力 / 数据思维 / 产品价值观 / 开放题",
        "产品", "中等", 25, 3, [
            ("介绍一个你做过的需求，从发现到上线的完整过程",
             "问题定义→调研→方案→优先级→跟进→复盘，用数据佐证每个决策"),
            ("你如何理解用户价值和商业价值的平衡",
             "结合案例说明取舍逻辑，不空谈概念"),
            ("如果核心数据指标突然下跌 20%，你会怎么排查",
             "先核实统计口径→按渠道/版本/人群/端拆维度→外部因素→回溯产品改动"),
            ("给你一个新功能，你如何决定做不做",
             "需求真伪验证、ROI 评估、MVP 最小验证、竞品与数据支撑"),
            ("微信为什么不做消息已读回执",
             "社交压力与隐私、产品克制；考察产品价值观而非标准答案"),
            ("你有什么想问我们的吗", "反问体现思考深度"),
        ]),
    _sc("行为面试 · 通用素质面", "自我介绍 / STAR 案例 / 动机与规划，适用于所有岗位",
        "通用", "简单", 20, 4, [
            ("请做一个 2 分钟左右的自我介绍",
             "与岗位强相关的经历+亮点+动机，结构清晰不超时"),
            ("讲一个你攻克过的最难的问题（STAR 法）",
             "情境-任务-行动-结果完整，突出个人贡献与思考过程"),
            ("讲一次你和同事发生分歧的经历，最后怎么解决的",
             "对事不对人、数据与事实说话、达成共识并有反思"),
            ("你最大的缺点是什么",
             "真实且不影响核心能力，附正在采取的改进动作，避免套路化"),
            ("为什么选择我们公司和这个岗位",
             "展示对公司的了解程度，动机与岗位要求匹配"),
            ("未来 3-5 年的职业规划是什么",
             "与岗位成长路径一致，务实不浮夸"),
            ("你有什么想问我们的吗", "反问体现思考深度"),
        ]),
    _sc("算法工程师 · 机器学习面", "项目深挖 / 基础理论 / 大模型 / 实验设计",
        "算法", "困难", 30, 5, [
            ("介绍一个你做过的 ML 项目，重点讲特征工程和模型选型",
             "业务问题→数据→特征→模型→评估→上线全链路，量化业务收益"),
            ("过拟合怎么判断，有哪些应对手段",
             "训练/验证曲线判断；正则化、Dropout、早停、数据增强、交叉验证"),
            ("L1 和 L2 正则化的区别及各自的效果",
             "L1 产生稀疏解可用于特征选择，L2 平滑权重；能从几何或梯度角度解释"),
            ("讲讲 Transformer 的注意力机制",
             "QKV 与缩放点积、多头注意力的意义、位置编码、计算复杂度"),
            ("类别极不均衡的分类问题怎么处理",
             "重采样/类权重/Focal Loss；评估用 AUC、F1 而非准确率"),
            ("A/B 实验怎么设计？指标不显著怎么办",
             "假设检验、样本量与显著性/功效；分层分析找细分人群，警惕多重检验"),
            ("你有什么想问我们的吗", "反问体现思考深度"),
        ]),
]


async def seed(db: AsyncSession) -> None:
    s = get_settings()
    admin = (await db.execute(select(User).where(User.email == s.admin_email.lower()))).scalar_one_or_none()
    if admin is None:
        db.add(User(
            email=s.admin_email.lower(),
            password_hash=hash_password(s.admin_password),
            nickname="管理员",
            plan="admin",
            quota_minutes=s.admin_quota_minutes,
            report_credits=s.admin_report_credits,
            is_admin=True,
        ))
        logger.info("admin seeded: %s", s.admin_email)
    for plan in DEFAULT_PLANS:
        exists = (await db.execute(select(Plan).where(Plan.code == plan.code))).scalar_one_or_none()
        if exists is None:
            db.add(plan)
    # 模拟面试场景种子：仅当场景表为空时写入，避免覆盖运营改动
    scenario_count = (await db.execute(select(func.count(Scenario.id)))).scalar() or 0
    if scenario_count == 0:
        for sc in DEFAULT_SCENARIOS:
            db.add(sc)
        logger.info("scenarios seeded: %s", len(DEFAULT_SCENARIOS))
    await db.commit()


async def _light_migrate() -> None:
    """轻量迁移：为老库补新列。列已存在时报错，静默忽略。"""
    async with engine.begin() as conn:
        for stmt in (
            "ALTER TABLE interviews ADD COLUMN scenario_id VARCHAR(32) DEFAULT ''",
        ):
            try:
                await conn.execute(text(stmt))
            except Exception:  # noqa: BLE001
                pass


@asynccontextmanager
async def lifespan(app: FastAPI):
    s = get_settings()
    s.ensure_dirs()
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    await _light_migrate()
    async with SessionFactory() as db:
        await seed(db)
    from .services import dbconfig
    await dbconfig.load_overrides()
    logger.info("app started on %s:%s", s.app_host, s.app_port)
    yield


app = FastAPI(title="AI 面试助手", version="1.0.0", lifespan=lifespan)

app.add_middleware(
    CORSMiddleware,
    allow_origins=get_settings().cors_origin_list or ["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

app.include_router(auth.router)
app.include_router(interviews.router)
app.include_router(kb.router)
app.include_router(pay.router)
app.include_router(scenarios.router)
app.include_router(admin.router)
app.include_router(ws_interview.router)


@app.get("/api/healthz")
async def healthz():
    return {"ok": True}


@app.get("/pay/dummy", response_class=HTMLResponse, include_in_schema=False)
async def dummy_pay_page(order_id: str = ""):
    """dummy 支付占位页：真实通道接入后由微信/支付宝托管页面替代。"""
    return HTMLResponse(f"""<!doctype html><html lang="zh"><head><meta charset="utf-8">
<title>测试支付</title><style>body{{font-family:system-ui;display:flex;align-items:center;justify-content:center;height:100vh;background:#f5f6f8}}
.card{{background:#fff;padding:40px;border-radius:16px;box-shadow:0 8px 30px rgba(0,0,0,.08);text-align:center}}
button{{margin-top:20px;padding:12px 40px;border:0;border-radius:8px;background:#4f6ef7;color:#fff;font-size:16px;cursor:pointer}}</style></head>
<body><div class="card"><h2>测试支付通道</h2><p>订单号：{order_id}</p>
<p style="color:#999">生产环境将替换为微信支付/支付宝收银台</p>
<button onclick="pay()">模拟支付成功</button></div>
<script>async function pay(){{const r=await fetch('/api/pay/callback/dummy',{{method:'POST',headers:{{'Content-Type':'application/json'}},body:JSON.stringify({{order_id:'{order_id}'}})}});if(r.ok)document.querySelector('h2').textContent='支付成功';else document.querySelector('h2').textContent='支付失败';}}</script>
</body></html>""")


# 生产：托管 web 构建产物（存在时启用，SPA fallback）
def _find_web_dist() -> "Path | None":
    here = Path(__file__).resolve()
    candidates = (
        get_settings().data_dir.parent / "web" / "dist",  # Docker 布局 /app/web/dist
        here.parents[2] / "web" / "dist",                 # 源码布局 仓库根/web/dist
    )
    for cand in candidates:
        if cand.is_dir():
            return cand
    return None


_web_dist = _find_web_dist()
if _web_dist is not None:
    from fastapi.staticfiles import StaticFiles

    class SPAStaticFiles(StaticFiles):
        """静态托管 + SPA 路由回退：未命中文件时返回 index.html。"""

        async def get_response(self, path: str, scope):
            from starlette.exceptions import HTTPException as StarletteHTTPException

            try:
                return await super().get_response(path, scope)
            except StarletteHTTPException as exc:
                if exc.status_code == 404:
                    return await super().get_response("index.html", scope)
                raise

    app.mount("/", SPAStaticFiles(directory=str(_web_dist), html=True), name="web")
