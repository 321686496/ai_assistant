"""WS 协议集成测试：FakeASR + FakeLLM 走完整实时链路。"""
import asyncio
import json
import time
import uuid

from starlette.testclient import TestClient

from app.services.asr import ASREvent, EV_OPEN, EV_SENTENCE


class FakeASR:
    instances: list["FakeASR"] = []

    def __init__(self, loop, out_queue, sample_rate=16000):
        self.out_queue = out_queue
        self.frames: list[bytes] = []
        self.finished = False
        FakeASR.instances.append(self)

    def start(self):
        self.out_queue.put_nowait(ASREvent(EV_OPEN))

    def send_audio(self, frame):
        self.frames.append(frame)

    def finish(self):
        self.finished = True

    def emit_sentence(self, text):
        self.out_queue.put_nowait(ASREvent(EV_SENTENCE, text=text, begin_ms=0, end_ms=1000))


class FakeLLM:
    def __init__(self):
        self.judge_calls = 0

    async def chat(self, messages, model=None, temperature=0.7, max_tokens=1024, json_mode=False):
        sys = messages[0]["content"]
        if "判定器" in sys:
            self.judge_calls += 1
            return json.dumps({"is_question": True, "question": "什么是闭包", "reason": "疑问句"})
        return json.dumps({
            "total_score": 80,
            "dimensions": [{"name": "内容准确性", "score": 25, "max": 30, "comment": "ok"}],
            "strengths": [], "improvements": [], "errors": [], "ideal_answers": [],
        })

    async def stream(self, messages, **kw):
        for d in ["闭包", "是指", "函数与环境"]:
            yield d

    async def embed(self, texts):
        return [[0.1, 0.1, 0.1] for _ in texts]


def _register(c, email):
    r = c.post("/api/auth/register", json={"email": email, "password": "password123"})
    return r.json()


def test_ws_full_flow(monkeypatch):
    from app.api import ws_interview
    from app.services import report as report_mod

    monkeypatch.setattr(ws_interview, "create_asr", lambda **kw: FakeASR(**kw))
    fake_llm = FakeLLM()
    monkeypatch.setattr(ws_interview, "get_llm", lambda: fake_llm)
    monkeypatch.setattr(report_mod, "LLMService", lambda: fake_llm)

    with TestClient(app:= __import__("app.main", fromlist=["app"]).app) as c:
        data = _register(c, "wsuser@test.com")
        token = data["token"]
        FakeASR.instances.clear()

        with c.websocket_connect(f"/ws/interview?token={token}") as ws:
            ws.send_json({"type": "start", "title": "WS测试"})
            msg = ws.receive_json()
            assert msg["type"] == "session_started" and msg["asr_ready"] is False
            interview_id = msg["interview_id"]

            msg = ws.receive_json()  # FakeASR start → OPEN → asr_ready
            assert msg["type"] == "session_started" and msg["asr_ready"] is True

            # 音频帧
            ws.send_bytes(b"\x00\x00" * 1600)

            # 两句话 → 防抖后判定为提问 → 流式回答
            session = None
            for _ in range(50):
                session = ws_interview.manager.get(interview_id)
                if session:
                    break
                time.sleep(0.05)
            assert session is not None
            session.asr.emit_sentence("面试官问：什么是闭包")
            session.asr.emit_sentence("请结合例子说明")

            types = []
            for _ in range(30):
                msg = ws.receive_json()
                types.append(msg["type"])
                if msg["type"] == "answer_done":
                    break
            assert "utterance" in types
            assert "answer_start" in types
            assert "answer_delta" in types
            assert "answer_done" in types
            assert fake_llm.judge_calls >= 1

            # 手动标记说话人
            uids = []
            for u in session.recent_utterances(10):
                uids.append(u.id)
            ws.send_json({"type": "mark_speaker", "utterance_ids": uids[:1], "speaker": "interviewer"})

            # 结束
            ws.send_json({"type": "stop"})
            msg = ws.receive_json()
            assert msg["type"] == "stopped"
            assert msg["duration_sec"] > 0

        # 报告异步生成
        deadline = time.time() + 10
        status = "none"
        while time.time() < deadline:
            r = c.get(f"/api/interviews/{interview_id}/report",
                      headers={"Authorization": f"Bearer {token}"})
            status = r.json().get("status")
            if status == "ready":
                break
            time.sleep(0.3)
        assert status == "ready", f"report status={status}"

        # 配额被扣减（100 秒以内的面试按 1 分钟计）
        me = c.get("/api/auth/me", headers={"Authorization": f"Bearer {token}"}).json()
        assert me["quota_minutes"] == data["user"]["quota_minutes"] - 1


def test_ws_quota_block(monkeypatch):
    from app.api import ws_interview

    monkeypatch.setattr(ws_interview, "create_asr", lambda **kw: FakeASR(**kw))
    monkeypatch.setattr(ws_interview, "get_llm", lambda: FakeLLM())

    with TestClient(app:= __import__("app.main", fromlist=["app"]).app) as c:
        data = _register(c, "wsquota@test.com")
        token = data["token"]

        # 清零配额
        from sqlalchemy import update

        from app.db import SessionFactory
        from app.models import User

        async def _zero():
            async with SessionFactory() as db:
                await db.execute(update(User).where(User.id == data["user"]["id"]).values(quota_minutes=0))
                await db.commit()

        asyncio.run(_zero())

        with c.websocket_connect(f"/ws/interview?token={token}") as ws:
            ws.send_json({"type": "start"})
            msg = ws.receive_json()
            assert msg["type"] == "error"
            assert msg["code"] == "quota_exhausted"


def test_ws_auth_required():
    with TestClient(__import__("app.main", fromlist=["app"]).app) as c:
        try:
            with c.websocket_connect("/ws/interview?token=bad") as ws:
                ws.receive_json()
            raised = False
        except Exception:  # noqa: BLE001
            raised = True
        assert raised
