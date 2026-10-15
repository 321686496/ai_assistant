"""实时问答编排：句尾防抖 → 判定 →（RAG）→ 流式回答；说话人启发式标注。

Coach 挂在每个 InterviewSession 上，由 ws_interview 驱动：
- on_utterance(utt): 句尾落定后调用，启动/重置防抖定时器
- ask_now(): 手动强制出答（跳过判定）
- 出答后 3s 冷却防回声双触发
"""
import asyncio
import logging
import time

from ..models import Answer, Interview, Utterance
from ..prompts.live_answer import LIVE_ANSWER_SYSTEM
from ..prompts.question_judge import JUDGE_SYSTEM, JUDGE_USER_TMPL
from . import dbconfig
from .llm import LLMService, parse_json_loose

logger = logging.getLogger("coach")

CONTEXT_WINDOW = 8          # 参与判定的最近句数
CONTEXT_MAX_CHARS = 2000    # 上下文截断
RAG_CHARS = 1200            # 注入实时回答的参考资料上限


class Coach:
    def __init__(self, session, llm: LLMService):
        self.session = session
        self.llm = llm
        self._debounce_task: asyncio.Task | None = None
        self._answer_seq = 0
        self._last_answer_at = 0.0
        self._answered_boundary_seq = 0  # 上次出答覆盖到的 utterance seq

    # ---------- 入口 ----------
    def on_utterance(self, utt: Utterance) -> None:
        if self._debounce_task and not self._debounce_task.done():
            self._debounce_task.cancel()
        self._debounce_task = asyncio.create_task(
            self._debounce_fire(dbconfig.cfg_num("answer_trigger_silence_ms") / 1000)
        )

    def cancel(self) -> None:
        if self._debounce_task and not self._debounce_task.done():
            self._debounce_task.cancel()

    async def ask_now(self) -> None:
        await self._maybe_answer(force=True)

    # ---------- 防抖 ----------
    async def _debounce_fire(self, delay: float) -> None:
        try:
            await asyncio.sleep(delay)
        except asyncio.CancelledError:
            return
        await self._maybe_answer(force=False)

    # ---------- 判定 + 出答 ----------
    async def _maybe_answer(self, *, force: bool) -> None:
        now = time.monotonic()
        if not force and (now - self._last_answer_at) * 1000 < dbconfig.cfg_num("answer_cooldown_ms"):
            return
        if self.session.paused or self.session.ended:
            return

        recent = self.session.recent_utterances(limit=CONTEXT_WINDOW)
        if not recent:
            return
        window = [u for u in recent if u.seq > self._answered_boundary_seq]
        if not window:
            return

        t0 = time.monotonic()

        # 1) 判定（force 跳过，直接把窗口当问题）
        question_text = "\n".join(u.text for u in window)
        is_question = force
        if not force:
            try:
                raw = await self.llm.chat(
                    [
                        {"role": "system", "content": JUDGE_SYSTEM},
                        {"role": "user", "content": JUDGE_USER_TMPL.format(
                            transcript=self._clip([u.text for u in window]))},
                    ],
                    model=dbconfig.judge_model(),
                    temperature=0,
                    max_tokens=120,
                    json_mode=True,
                )
                verdict = parse_json_loose(raw)
                is_question = bool(verdict.get("is_question"))
                question_text = str(verdict.get("question") or question_text)
            except Exception:  # noqa: BLE001
                logger.exception("judge failed")
                await self.session.send("judge_failed")
                return

        if not is_question:
            # 非提问：窗口内的句子保持 unknown/当前标记即可
            return

        # 2) 说话人启发式：判定为提问 → 窗口句子标 interviewer，此后新句默认 me
        await self.session.mark_speaker_auto(interviewer_ids=[u.id for u in window])

        # 3) RAG 检索
        rag_ctx, rag_refs = await self.session.retrieve_for_question(question_text, max_chars=RAG_CHARS)

        # 4) 流式生成
        self._answer_seq += 1
        answer_id = f"a{self._answer_seq}"
        await self.session.send("answer_start", answer_id=answer_id, question_text=question_text,
                                question_refs=[u.id for u in window])

        answer_text_parts: list[str] = []
        try:
            async for delta in self.llm.stream(
                [
                    {"role": "system", "content": LIVE_ANSWER_SYSTEM.format(rag_context=rag_ctx or "（无）")},
                    {"role": "user", "content": f"面试官刚刚的问题：{question_text}"},
                ],
                temperature=0.7,
                max_tokens=600,
            ):
                answer_text_parts.append(delta)
                await self.session.send("answer_delta", answer_id=answer_id, delta=delta)
        except Exception:  # noqa: BLE001
            logger.exception("llm stream failed")
            await self.session.send("error", code="llm_failed", message="参考回答生成失败，可点击「手动出答」重试")
            return

        answer_text = "".join(answer_text_parts)
        latency_ms = int((time.monotonic() - t0) * 1000)
        self._last_answer_at = time.monotonic()
        self._answered_boundary_seq = window[-1].seq

        await self.session.save_answer(
            Answer(
                interview_id=self.session.interview_id,
                question_refs=[u.id for u in window],
                question_text=question_text,
                answer_text=answer_text,
                rag_refs=rag_refs,
                latency_ms=latency_ms,
            )
        )
        await self.session.send("answer_done", answer_id=answer_id, answer_text=answer_text, rag_refs=rag_refs)

    @staticmethod
    def _clip(lines: list[str]) -> str:
        out: list[str] = []
        total = 0
        for line in reversed(lines):
            if total + len(line) > CONTEXT_MAX_CHARS:
                break
            out.insert(0, line)
            total += len(line)
        return "\n".join(out)
