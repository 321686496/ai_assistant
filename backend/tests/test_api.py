"""REST API 集成测试：注册/登录/付费墙/订单与 dummy 回调/配额发放。"""
import asyncio

from starlette.testclient import TestClient


def _client():
    from app.main import app

    return TestClient(app)


def _register(c, email="u1@test.com"):
    r = c.post("/api/auth/register", json={"email": email, "password": "password123", "nickname": "测试"})
    assert r.status_code == 200, r.text
    return r.json()


def test_health():
    with _client() as c:
        assert c.get("/api/healthz").json()["ok"] is True


def test_register_login_me_flow():
    with _client() as c:
        data = _register(c)
        assert data["user"]["email"] == "u1@test.com"
        assert data["user"]["quota_minutes"] > 0

        # 重复注册
        r = c.post("/api/auth/register", json={"email": "u1@test.com", "password": "password123"})
        assert r.status_code == 409

        # 登录
        r = c.post("/api/auth/login", json={"email": "u1@test.com", "password": "password123"})
        assert r.status_code == 200
        token = r.json()["token"]

        # me
        r = c.get("/api/auth/me", headers={"Authorization": f"Bearer {token}"})
        assert r.status_code == 200
        assert r.json()["plan"] == "free"

        # 错误密码
        r = c.post("/api/auth/login", json={"email": "u1@test.com", "password": "wrongpass"})
        assert r.status_code == 401


def test_admin_guard_and_seed():
    with _client() as c:
        r = c.post("/api/auth/login", json={"email": "admin@test.com", "password": "admin12345"})
        assert r.status_code == 200
        admin_token = r.json()["token"]
        h = {"Authorization": f"Bearer {admin_token}"}
        assert c.get("/api/admin/users", headers=h).status_code == 200
        assert c.get("/api/admin/users").status_code == 401

        # 普通用户访问管理端
        data = _register(c, "normal@test.com")
        h2 = {"Authorization": f"Bearer {data['token']}"}
        assert c.get("/api/admin/users", headers=h2).status_code == 403


def test_scenario_crud_and_public_list():
    """模拟面试场景：内置种子 + 管理 CRUD + 公开列表（要点不下发）。"""
    with _client() as c:
        # 种子：内置场景已写入
        data = _register(c, "sc-user@test.com")
        h2 = {"Authorization": f"Bearer {data['token']}"}
        r = c.get("/api/scenarios", headers=h2)
        assert r.status_code == 200, r.text
        public = r.json()
        assert len(public) >= 5
        assert all("guide" not in q for s in public for q in s["questions"])
        first = public[0]
        assert first["question_count"] == len(first["questions"])

        # 未登录不可见
        assert c.get("/api/scenarios").status_code == 401

        # 管理端 CRUD
        r = c.post("/api/auth/login", json={"email": "admin@test.com", "password": "admin12345"})
        h = {"Authorization": f"Bearer {r.json()['token']}"}

        r = c.post("/api/admin/scenarios", headers=h, json={
            "title": "测试场景 · 运营自建", "description": "测试", "category": "运营",
            "difficulty": "简单", "duration_min": 10, "sort": 99,
            "questions": [{"q": "测试题一", "guide": "要点A"}, {"q": "测试题二", "guide": ""}],
        })
        assert r.status_code == 200, r.text
        sid = r.json()["id"]

        r = c.get("/api/admin/scenarios", headers=h)
        assert any(s["id"] == sid for s in r.json())

        # 更新 + 下架 → 公开列表消失
        r = c.patch(f"/api/admin/scenarios/{sid}", headers=h, json={
            "title": "测试场景 · 改", "description": "", "category": "运营",
            "difficulty": "简单", "duration_min": 10, "sort": 99, "is_active": False,
            "questions": [{"q": "测试题一", "guide": "要点A"}],
        })
        assert r.status_code == 200, r.text
        public2 = c.get("/api/scenarios", headers=h2).json()
        assert all(s["id"] != sid for s in public2)

        # 恢复上架 + 删除
        r = c.patch(f"/api/admin/scenarios/{sid}", headers=h, json={
            "title": "测试场景 · 改", "description": "", "category": "运营",
            "difficulty": "简单", "duration_min": 10, "sort": 99, "is_active": True,
            "questions": [{"q": "测试题一", "guide": "要点A"}],
        })
        assert r.status_code == 200
        assert any(s["id"] == sid for s in c.get("/api/scenarios", headers=h2).json())

        r = c.delete(f"/api/admin/scenarios/{sid}", headers=h)
        assert r.status_code == 200
        assert all(s["id"] != sid for s in c.get("/api/scenarios", headers=h2).json())

        # 普通用户不可管理场景
        assert c.post("/api/admin/scenarios", headers=h2, json={}).status_code == 403


def test_admin_configs_db_persist():
    """系统配置：DB 覆盖 .env、密钥脱敏回显、普通用户 403、非法键忽略。"""
    with _client() as c:
        r = c.post("/api/auth/login", json={"email": "admin@test.com", "password": "admin12345"})
        h = {"Authorization": f"Bearer {r.json()['token']}"}

        # 保存配置（含密钥与普通项、一个非法键）
        r = c.put("/api/admin/configs", headers=h, json={
            "values": {"llm_model": "gpt-x-test", "dashscope_api_key": "sk-dbkey-1234567890", "hacker_key": "x"},
        })
        assert r.status_code == 200, r.text
        assert set(r.json()["changed"]) == {"llm_model", "dashscope_api_key"}

        # 读取：普通项回显明文，密钥脱敏且 is_set
        rows = {row["key"]: row for row in c.get("/api/admin/configs", headers=h).json()}
        assert rows["llm_model"]["value"] == "gpt-x-test"
        assert rows["dashscope_api_key"]["is_set"] is True
        assert "sk-dbkey-1234567890" not in rows["dashscope_api_key"]["value"]
        assert "•" in rows["dashscope_api_key"]["value"]
        assert "hacker_key" not in rows

        # 解析器读到 DB 覆盖值（ASR/LLM 消费点使用）
        from app.services import dbconfig
        assert dbconfig.cfg("llm_model") == "gpt-x-test"
        assert dbconfig.cfg("dashscope_api_key") == "sk-dbkey-1234567890"

        # 普通用户 403
        data = _register(c, "cfg-user@test.com")
        h2 = {"Authorization": f"Bearer {data['token']}"}
        assert c.get("/api/admin/configs", headers=h2).status_code == 403
        assert c.put("/api/admin/configs", headers=h2, json={"values": {}}).status_code == 403

        # 清除覆盖（空串）→ 回落环境默认（conftest 设置了 DASHSCOPE_API_KEY=test-key）
        r = c.put("/api/admin/configs", headers=h, json={"values": {"llm_model": "", "dashscope_api_key": ""}})
        assert r.status_code == 200
        assert dbconfig.cfg("dashscope_api_key") == "test-key"
        assert dbconfig.cfg("llm_model") == "deepseek-chat"  # Settings 默认


def test_pay_flow_and_grant():
    with _client() as c:
        data = _register(c, "buyer@test.com")
        h = {"Authorization": f"Bearer {data['token']}"}
        before = c.get("/api/auth/me", headers=h).json()

        plans = c.get("/api/pay/plans").json()
        assert len(plans) >= 1
        plan = plans[0]

        # 下单
        r = c.post("/api/pay/orders", json={"plan_code": plan["code"]}, headers=h)
        assert r.status_code == 200, r.text
        order = r.json()
        assert order["amount_cents"] == plan["price_cents"]
        assert order["pay_url"]

        # 回调发放
        r = c.post("/api/pay/callback/dummy", json={"order_id": order["id"]})
        assert r.status_code == 200, r.text

        after = c.get("/api/auth/me", headers=h).json()
        assert after["quota_minutes"] == before["quota_minutes"] + plan["quota_minutes"]
        assert after["report_credits"] == before["report_credits"] + plan["report_credits"]
        assert after["plan"] == plan["code"]

        # 重复回调幂等
        r = c.post("/api/pay/callback/dummy", json={"order_id": order["id"]})
        assert r.json().get("duplicate") is True
        again = c.get("/api/auth/me", headers=h).json()
        assert again["quota_minutes"] == after["quota_minutes"]


def test_report_quota_402_and_regen_ok():
    """付费墙：credits 清零后生成报告 402；dummy 充值后重生成成功。"""
    from app.db import SessionFactory
    from app.models import User
    from sqlalchemy import update

    with _client() as c:
        data = _register(c, "paid@test.com")
        h = {"Authorization": f"Bearer {data['token']}"}
        uid = data["user"]["id"]

        # 造一场已结束面试 + 一句转写
        iv_id = _make_finished_interview(uid)

        # 清零复盘额度
        async def _zero():
            async with SessionFactory() as db:
                await db.execute(update(User).where(User.id == uid).values(report_credits=0))
                await db.commit()

        asyncio.run(_zero())

        r = c.post(f"/api/interviews/{iv_id}/report", headers=h)
        assert r.status_code == 402, r.text

        # 充值 1 次
        plans = c.get("/api/pay/plans").json()
        plan = plans[0]
        order = c.post("/api/pay/orders", json={"plan_code": plan["code"]}, headers=h).json()
        assert c.post("/api/pay/callback/dummy", json={"order_id": order["id"]}).status_code == 200

        # mock LLM 后重生成
        from app.api import interviews as iv_mod
        from app.services import report as report_mod

        class FakeLLM:
            async def chat(self, messages, model=None, temperature=0.7, max_tokens=1024, json_mode=False):
                import json

                return json.dumps(_REPORT)

            async def stream(self, messages, **kw):
                yield "x"

            async def embed(self, texts):
                return [[0.1, 0.1, 0.1] for _ in texts]

        iv_mod.LLMService = lambda: FakeLLM()  # type: ignore
        report_mod.LLMService = lambda: FakeLLM()  # type: ignore

        r = c.post(f"/api/interviews/{iv_id}/report", headers=h)
        assert r.status_code == 200, r.text
        body = r.json()
        assert body["status"] == "ready"
        assert body["total_score"] == _REPORT["total_score"]

        r = c.get(f"/api/interviews/{iv_id}/report", headers=h)
        assert r.json()["status"] == "ready"


_REPORT = {
    "total_score": 82,
    "dimensions": [
        {"name": "内容准确性", "score": 25, "max": 30, "comment": "基本准确"},
        {"name": "结构与逻辑", "score": 20, "max": 25, "comment": "结构清晰"},
        {"name": "技术深度", "score": 16, "max": 20, "comment": "有深度"},
        {"name": "表达与流畅", "score": 12, "max": 15, "comment": "流畅"},
        {"name": "知识库契合", "score": 9, "max": 10, "comment": "契合"},
    ],
    "strengths": ["表达清楚"],
    "improvements": ["补充量化结果"],
    "errors": [{"quote": "闭包就是函数", "problem": "不完整", "correction": "闭包=函数+词法环境"}],
    "ideal_answers": [{"question": "什么是闭包", "ideal_answer": "闭包是…", "kb_refs": []}],
}


def _make_finished_interview(user_id: str) -> str:
    import time
    import uuid

    from app.db import SessionFactory
    from app.models import Interview, Report, Utterance

    iv_id = uuid.uuid4().hex

    async def _mk():
        async with SessionFactory() as db:
            db.add(Interview(
                id=iv_id, user_id=user_id, title="测试面试", status="finished",
                started_at=time.time() - 100, ended_at=time.time(),
                duration_sec=100.0, minutes_billed=2,
            ))
            db.add(Utterance(
                interview_id=iv_id, seq=1, speaker="interviewer",
                text="请介绍一下你自己", start_ms=0, end_ms=2000,
            ))
            db.add(Utterance(
                interview_id=iv_id, seq=2, speaker="me",
                text="我是一名工程师", start_ms=2100, end_ms=4000,
            ))
            await db.commit()

    asyncio.run(_mk())
    return iv_id
