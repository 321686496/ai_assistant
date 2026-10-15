"""/ws/interview：实时面试会话编排（系统枢纽）。

上行：JSON 控制消息 + 二进制 PCM 帧
下行：session_started / asr_partial / utterance / answer_* / stopped / error / pong
断线：SESSION_KEEPALIVE_SEC 内可 attach 续传；超时安全收尾（扣费、状态 finished）
"""
import asyncio
import logging
import math
import time
import uuid
from dataclasses import dataclass, field

from fastapi import APIRouter, WebSocket, WebSocketDisconnect
from sqlalchemy import select, update
from sqlalchemy.ext.asyncio import AsyncSession

from ..config import get_settings
from ..db import SessionFactory
from ..deps import get_current_user_ws_token
from ..models import Answer, Interview, KbChunk, Scenario, Utterance, User
from ..schemas import WSUp, down
from ..services import dbconfig
from ..services.asr import ASRClient, ASREvent, EV_CLOSED, EV_COMPLETE, EV_ERROR, EV_OPEN, EV_PARTIAL, EV_SENTENCE, create_asr
from ..services.audio_store import WavWriter
from ..services.coach import Coach
from ..services.llm import LLMService
from ..services.quota import QuotaError, check_can_start_interview, settle_interview
from ..services.rag import Retriever, smart_search
logger = logging.getLogger("ws")
router = APIRouter(tags=["ws"])

RECENT_KEEP = 64


@dataclass
class InterviewSession:
    interview_id: str
    user: User
    ws: WebSocket
    loop: asyncio.AbstractEventLoop
    wav: WavWriter
    asr: ASRClient
    coach: Coach
    llm: LLMService
    events: asyncio.Queue = field(default_factory=asyncio.Queue)
    seq: int = 0
    paused: bool = False
    ended: bool = False
    asr_ready: bool = False
    scenario: dict = field(default_factory=dict)  # {id, title, questions:[{q,guide}]}，空=普通旁听模式
    scenario_idx: int = 0  # 下一道待推送题目的下标
    started_at_ts: float = 0.0
    _recent: list[Utterance] = field(default_factory=list)
    _default_speaker: str = "unknown"
    _keepalive_task: asyncio.Task | None = None

    # ---- 提供给 Coach 的接口 ----
    @property
    def settings(self):
        return get_settings()

    def recent_utterances(self, limit: int) -> list[Utterance]:
        return self._recent[-limit:]

    async def send(self, type: str, **payload) -> None:
        try:
            await self.ws.send_text(down(type, **payload))  # type: ignore[arg-type]
        except Exception:  # noqa: BLE001
            pass

    async def mark_speaker_auto(self, interviewer_ids: list[str]) -> None:
        for u in self._recent:
            if u.id in interviewer_ids:
                u.speaker = "interviewer"
        self._default_speaker = "me"
        try:
            async with SessionFactory() as db:
                await db.execute(
                    update(Utterance)
                    .where(Utterance.interview_id == self.interview_id, Utterance.id.in_(interviewer_ids))
                    .values(speaker="interviewer")
                )
                await db.commit()
        except Exception:  # noqa: BLE001
            logger.exception("persist speaker failed")

    async def save_utterance(self, utt: Utterance) -> None:
        self._recent.append(utt)
        if len(self._recent) > RECENT_KEEP:
            self._recent = self._recent[-RECENT_KEEP:]
        async with SessionFactory() as db:
            db.add(Utterance(
                id=utt.id, interview_id=utt.interview_id, seq=utt.seq, speaker=utt.speaker,
                text=utt.text, start_ms=utt.start_ms, end_ms=utt.end_ms,
            ))
            await db.commit()

    async def save_answer(self, answer: Answer) -> None:
        async with SessionFactory() as db:
            db.add(Answer(
                id=answer.id, interview_id=answer.interview_id, question_refs=answer.question_refs,
                question_text=answer.question_text, answer_text=answer.answer_text,
                rag_refs=answer.rag_refs, latency_ms=answer.latency_ms, created_at=answer.created_at,
            ))
            await db.commit()

    async def retrieve_for_question(self, question: str, max_chars: int) -> tuple[str, list[dict]]:
        try:
            async with SessionFactory() as db:
                q = select(KbChunk)
                if dbconfig.cfg("kb_retrieval_mode") != "llm":  # LLM 模式不依赖向量，取全部片段
                    q = q.where(KbChunk.embed_model == Retriever.model_key())
                rows = (await db.execute(q)).scalars().all()
                if not rows:
                    return "", []
                hits = await smart_search(self.llm, list(rows), question, top_k=dbconfig.cfg_num("rag_top_k"), min_score=dbconfig.cfg_num("rag_min_score"))
        except Exception:  # noqa: BLE001
            logger.exception("rag search failed")
            return "", []
        parts, refs, total = [], [], 0
        for h in hits:
            content = h["content"][: max(0, max_chars - total)] if total < max_chars else ""
            if not content:
                break
            parts.append(content)
            refs.append({"chunk_id": h["chunk_id"], "heading": h["heading_path"], "score": h["score"]})
            total += len(content)
        return "\n---\n".join(parts), refs


class SessionManager:
    def __init__(self) -> None:
        self.sessions: dict[str, InterviewSession] = {}
        self._lock = asyncio.Lock()

    async def put(self, session: InterviewSession) -> None:
        async with self._lock:
            old = self.sessions.get(session.interview_id)
            self.sessions[session.interview_id] = session
        if old and old is not session:
            await _finalize(old, status="failed", reason="replaced")

    def get(self, interview_id: str) -> InterviewSession | None:
        return self.sessions.get(interview_id)

    async def remove(self, interview_id: str) -> None:
        async with self._lock:
            self.sessions.pop(interview_id, None)


manager = SessionManager()
_llm_singleton: LLMService | None = None


def get_llm() -> LLMService:
    global _llm_singleton
    if _llm_singleton is None:
        _llm_singleton = LLMService()
    return _llm_singleton


def reset_llm() -> None:
    """配置变更后丢弃 LLM 单例，下次取用时按新配置重建。"""
    global _llm_singleton
    _llm_singleton = None


# ---------- 模拟面试出题 ----------
async def _push_question(session: InterviewSession) -> None:
    """把当前题目作为面试官发言写入转写并下发；题目推完发 scenario_done。"""
    questions = session.scenario.get("questions") or []
    idx = session.scenario_idx
    if idx >= len(questions):
        await session.send("scenario_done", total=len(questions))
        return
    item = questions[idx]
    text = str(item.get("q", "")).strip() if isinstance(item, dict) else str(item).strip()
    now_ms = int((time.time() - session.started_at_ts) * 1000)
    session.seq += 1
    utt = Utterance(
        id=uuid.uuid4().hex, interview_id=session.interview_id, seq=session.seq,
        speaker="interviewer", text=text, start_ms=now_ms, end_ms=now_ms,
    )
    await session.save_utterance(utt)
    await session.send(
        "utterance", utterance_id=utt.id, seq=utt.seq, text=utt.text,
        start_ms=utt.start_ms, end_ms=utt.end_ms, speaker="interviewer", final=True,
    )
    await session.send("scenario_question", index=idx + 1, total=len(questions), text=text, utterance_id=utt.id)
    session.scenario_idx += 1


# ---------- 收尾 ----------
async def _finalize(session: InterviewSession, *, status: str, reason: str = "") -> None:
    if session.ended:
        return
    session.ended = True
    session.coach.cancel()
    session.asr.finish()
    # 等 ASR 收尾（最多 3s）
    try:
        await asyncio.wait_for(session.events.join(), timeout=3)
    except (asyncio.TimeoutError, Exception):  # noqa: BLE001
        pass
    audio_bytes = session.wav.finish()
    try:
        async with SessionFactory() as db:
            iv = (await db.execute(select(Interview).where(Interview.id == session.interview_id))).scalar_one_or_none()
            if iv is None:
                return
            if iv.status == "finished":
                return  # 已收尾（幂等）
            iv.status = status
            iv.ended_at = time.time()
            iv.duration_sec = round(iv.ended_at - iv.started_at, 1)
            iv.audio_bytes = audio_bytes
            await db.flush()
            if status == "finished" and iv.user_id:
                try:
                    user = (await db.execute(select(User).where(User.id == iv.user_id))).scalar_one_or_none()
                    if user:
                        await settle_interview(db, iv.user_id, iv)
                except Exception:  # noqa: BLE001
                    logger.exception("settle error")
            await db.commit()
    except Exception:  # noqa: BLE001
        logger.exception("finalize db error")
    finally:
        await manager.remove(session.interview_id)
    if reason == "stopped":
        duration = 0.0
        try:
            async with SessionFactory() as db:
                iv = (await db.execute(select(Interview).where(Interview.id == session.interview_id))).scalar_one_or_none()
                if iv and iv.duration_sec:
                    duration = iv.duration_sec
        except Exception:  # noqa: BLE001
            pass
        await session.send("stopped", interview_id=session.interview_id, duration_sec=duration)


async def _schedule_report(interview_id: str, user_id: str) -> None:
    """停止后自动生成复盘报告（异步任务，失败静默落状态）。"""
    from ..services.report import generate_report

    try:
        async with SessionFactory() as db:
            try:
                await generate_report(db, get_llm(), user_id, interview_id)
                logger.info("auto report ready: %s", interview_id)
            except QuotaError as e:
                logger.info("auto report skipped (%s): %s", e.code, interview_id)
            except Exception:  # noqa: BLE001
                logger.exception("auto report failed: %s", interview_id)
    except Exception:  # noqa: BLE001
        logger.exception("report task crashed")


# ---------- ASR 事件消费 ----------
async def _consume_asr_events(session: InterviewSession) -> None:
    while not session.ended:
        ev: ASREvent = await session.events.get()
        session.events.task_done()
        try:
            if ev.type == EV_OPEN:
                session.asr_ready = True
                await session.send("session_started", interview_id=session.interview_id, asr_ready=True)
            elif ev.type == EV_PARTIAL:
                await session.send("asr_partial", text=ev.text)
            elif ev.type == EV_SENTENCE:
                session.seq += 1
                utt = Utterance(
                    id=uuid.uuid4().hex,
                    interview_id=session.interview_id,
                    seq=session.seq,
                    speaker=session._default_speaker,
                    text=ev.text,
                    start_ms=ev.begin_ms,
                    end_ms=ev.end_ms,
                )
                await session.save_utterance(utt)
                await session.send(
                    "utterance", utterance_id=utt.id, seq=utt.seq, text=utt.text,
                    start_ms=utt.start_ms, end_ms=utt.end_ms, speaker=utt.speaker, final=True,
                )
                if not session.scenario:
                    session.coach.on_utterance(utt)  # 模拟面试不触发参考回答判定
            elif ev.type == EV_ERROR:
                await session.send("error", code="asr_failed", message=ev.message)
            elif ev.type in (EV_COMPLETE, EV_CLOSED):
                pass
        except Exception:  # noqa: BLE001
            logger.exception("consume asr event error")


# ---------- WS 入口 ----------
@router.websocket("/ws/interview")
async def ws_interview(ws: WebSocket):
    token = ws.query_params.get("token", "")
    try:
        user = await get_current_user_ws_token(token)
    except Exception:  # noqa: BLE001
        await ws.close(code=4401)
        return

    await ws.accept()
    settings = get_settings()
    session: InterviewSession | None = None
    consumer: asyncio.Task | None = None

    try:
        while True:
            msg = await ws.receive()
            if msg["type"] == "websocket.disconnect":
                break

            # ASGI 收到的客户端消息统一是 websocket.receive，按 text/bytes 区分
            if msg["type"] == "websocket.receive" and msg.get("text") is not None:
                try:
                    up = WSUp.model_validate_json(msg["text"])
                except Exception:  # noqa: BLE001
                    await ws.send_text(down("error", code="bad_request", message="无效消息"))
                    continue

                if up.type == "ping":
                    await ws.send_text(down("pong"))
                    continue

                if up.type == "start":
                    if session is not None:
                        await ws.send_text(down("error", code="already_started", message="会话已存在"))
                        continue
                    scenario_data: dict = {}
                    async with SessionFactory() as db:
                        fresh = (await db.execute(select(User).where(User.id == user.id))).scalar_one()
                        try:
                            await check_can_start_interview(db, fresh)
                        except QuotaError as e:
                            await ws.send_text(down("error", code=e.code, message=e.args[0]))
                            continue
                        if up.scenario_id:
                            sc = (await db.execute(
                                select(Scenario).where(
                                    Scenario.id == up.scenario_id, Scenario.is_active.is_(True)
                                )
                            )).scalar_one_or_none()
                            if sc is None:
                                await ws.send_text(down("error", code="scenario_not_found",
                                                        message="模拟面试场景不存在或已下架"))
                                continue
                            scenario_data = {"id": sc.id, "title": sc.title, "questions": list(sc.questions or [])}
                        iv = Interview(
                            user_id=fresh.id,
                            title=up.title or (f"模拟面试 · {scenario_data['title']}" if scenario_data else "面试录音"),
                            status="live",
                            scenario_id=scenario_data.get("id", ""),
                        )
                        db.add(iv)
                        await db.commit()
                        interview_id = iv.id

                    loop = asyncio.get_running_loop()
                    wav = WavWriter(settings.data_dir / "audio" / f"{interview_id}.wav")
                    asr = create_asr(loop=loop, out_queue=asyncio.Queue(), sample_rate=16000)
                    session = InterviewSession(
                        interview_id=interview_id, user=fresh, ws=ws, loop=loop,
                        wav=wav, asr=asr, coach=Coach(None, get_llm()), llm=get_llm(),
                        scenario=scenario_data, started_at_ts=iv.started_at,
                    )
                    session.coach.session = session
                    if scenario_data:
                        session._default_speaker = "me"  # 模拟模式：麦克风里只有候选人的声音
                    asr.out_queue = session.events
                    asr.start()
                    await manager.put(session)
                    consumer = asyncio.create_task(_consume_asr_events(session))
                    await ws.send_text(down("session_started", interview_id=interview_id, asr_ready=False))
                    if scenario_data:
                        asyncio.create_task(_push_question(session))

                elif up.type == "attach":
                    target = manager.get(up.interview_id)
                    if target is None or target.ended:
                        await ws.send_text(down("error", code="session_gone", message="会话已结束或不存在"))
                        continue
                    if target._keepalive_task and not target._keepalive_task.done():
                        target._keepalive_task.cancel()
                    target.ws = ws
                    session = target
                    consumer = asyncio.create_task(_consume_asr_events(session))
                    # 补发 seq > last_utterance_seq 的转写
                    async with SessionFactory() as db:
                        rows = (await db.execute(
                            select(Utterance)
                            .where(Utterance.interview_id == session.interview_id, Utterance.seq > up.last_utterance_seq)
                            .order_by(Utterance.seq)
                        )).scalars().all()
                    for u in rows:
                        await ws.send_text(down(
                            "utterance", utterance_id=u.id, seq=u.seq, text=u.text,
                            start_ms=u.start_ms, end_ms=u.end_ms, speaker=u.speaker, final=True,
                        ))
                    # 模拟面试：断线重连后同步出题进度
                    if session.scenario:
                        questions = session.scenario.get("questions") or []
                        idx = session.scenario_idx
                        if 0 < idx <= len(questions):
                            item = questions[idx - 1]
                            cur = str(item.get("q", "")) if isinstance(item, dict) else str(item)
                            await ws.send_text(down("scenario_question", index=idx, total=len(questions),
                                                    text=cur, utterance_id=""))
                        elif idx > len(questions):
                            await ws.send_text(down("scenario_done", total=len(questions)))
                    await ws.send_text(down("session_started", interview_id=session.interview_id,
                                            asr_ready=session.asr_ready, attached=True))

                elif session is None:
                    await ws.send_text(down("error", code="not_started", message="请先发送 start"))

                elif up.type == "ask_now":
                    if session.scenario:
                        await ws.send_text(down("error", code="not_supported", message="模拟面试模式下没有参考回答，请直接作答"))
                    else:
                        await session.coach.ask_now()
                elif up.type == "scenario_next":
                    if session.scenario:
                        await _push_question(session)
                elif up.type == "mark_speaker":
                    ids = [i for i in up.utterance_ids]
                    for u in session._recent:
                        if u.id in ids:
                            u.speaker = up.speaker
                    async with SessionFactory() as db:
                        await db.execute(
                            update(Utterance)
                            .where(Utterance.interview_id == session.interview_id, Utterance.id.in_(ids))
                            .values(speaker=up.speaker)
                        )
                        await db.commit()
                elif up.type == "pause":
                    session.paused = True
                elif up.type == "resume":
                    session.paused = False
                elif up.type == "stop":
                    await _finalize(session, status="finished", reason="stopped")
                    asyncio.create_task(_schedule_report(session.interview_id, session.user.id))
                    session = None

            elif msg.get("bytes"):
                if session is None or session.ended:
                    continue
                frame: bytes = msg["bytes"]
                if not frame:
                    continue
                if session.paused:
                    continue
                session.wav.write(frame)
                if session.asr_ready:
                    session.asr.send_audio(frame)

    except WebSocketDisconnect:
        pass
    except Exception:  # noqa: BLE001
        logger.exception("ws handler error")

    # 断开：保活等待 attach，超时收尾
    if session is not None and not session.ended:
        session.ws = _DeadWS()
        if consumer:
            consumer.cancel()

        async def keepalive():
            await asyncio.sleep(dbconfig.cfg_num("session_keepalive_sec"))
            await _finalize(session, status="finished")
            asyncio.create_task(_schedule_report(session.interview_id, session.user.id))

        session._keepalive_task = asyncio.create_task(keepalive())
    elif session is not None:
        if consumer:
            consumer.cancel()


class _DeadWS:
    """断线后替换原 ws：send 静默丢弃。"""

    async def send_text(self, text: str) -> None:
        pass
