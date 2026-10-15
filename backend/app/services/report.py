"""复盘评分报告生成：扣配额 → RAG → LLM(严格 JSON) → 落库；失败返还额度。"""
import logging

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from ..models import Answer, Interview, Report, Utterance
from ..prompts.evaluation import EVALUATION_SYSTEM, EVALUATION_USER_TMPL, SOURCE_TMPL
from .llm import LLMService, parse_json_loose
from .quota import consume_report_credit, refund_report_credit

logger = logging.getLogger("report")

RAG_MAX_CHARS = 6000


async def generate_report(db: AsyncSession, llm: LLMService, user_id: str, interview_id: str) -> Report:
    """生成或重新生成报告。调用方需先处理配额（本函数统一扣+失败返还）。

    抛 QuotaError('insufficient_credits') 表示次数不足。
    """
    from .quota import QuotaError  # 局部导入避免环

    from ..models import User

    user_orm = (await db.execute(select(User).where(User.id == user_id))).scalar_one()
    await consume_report_credit(db, user_orm, interview_id)

    interview = (await db.execute(select(Interview).where(Interview.id == interview_id))).scalar_one()
    utts = (
        await db.execute(
            select(Utterance).where(Utterance.interview_id == interview_id).order_by(Utterance.start_ms)
        )
    ).scalars().all()
    if not utts:
        await refund_report_credit(db, user_id, interview_id, "report failed: empty transcript")
        raise QuotaError("empty_transcript", "本场面试没有转写内容，无法生成报告")

    transcript = format_transcript(utts)

    # 1) 抽取关键问题（用已保存的 answers + 判定为提问的 utterances）
    answers = (
        await db.execute(select(Answer).where(Answer.interview_id == interview_id))
    ).scalars().all()
    questions = [a.question_text for a in answers if a.question_text]
    for u in utts:
        if u.speaker == "interviewer" and u.text and u.text not in questions:
            questions.append(u.text)
    questions = questions[:8]

    # 2) 逐问题检索知识库
    rag_context, _ = await retrieve_for_report(llm, questions)

    position = interview.title or "通用技术面试"

    # 模拟面试：注入场景题目与评分参考要点，提升评分与理想回答的针对性
    scenario_block = ""
    if interview.scenario_id:
        from ..models import Scenario

        sc = (await db.execute(select(Scenario).where(Scenario.id == interview.scenario_id))).scalar_one_or_none()
        if sc:
            position = f"{sc.title}（模拟面试）"
            guides = "\n".join(
                f"- 题{i}：{q.get('q', '')}\n  评分参考要点：{q.get('guide') or '（无）'}"
                for i, q in enumerate(sc.questions or [], 1) if isinstance(q, dict)
            )
            scenario_block = f"【本场为模拟面试，固定题目与评分参考要点】\n{guides}\n\n"

    messages = [
        {"role": "system", "content": EVALUATION_SYSTEM},
        {"role": "user", "content": EVALUATION_USER_TMPL.format(
            position=position, transcript=transcript,
            rag_context=scenario_block + (rag_context or "（无）"))},
    ]

    model = (await _get_report_model())
    try:
        raw = await llm.chat(messages, model=model, temperature=0.2, max_tokens=4096, json_mode=True)
        data = parse_json_loose(raw)
    except Exception as e:  # noqa: BLE001
        logger.exception("report generation failed")
        await refund_report_credit(db, user_id, interview_id, f"report failed: {e}")
        raise QuotaError("report_failed", f"报告生成失败：{e}") from e

    # 3) 落库（幂等：重生成覆盖）
    report = (await db.execute(select(Report).where(Report.interview_id == interview_id))).scalar_one_or_none()
    if report is None:
        report = Report(interview_id=interview_id)
        db.add(report)
    report.total_score = int(data.get("total_score", 0))
    report.report_json = data
    report.model = model
    report.status = "ready"
    report.error = ""
    await db.commit()
    await db.refresh(report)
    return report


async def _get_report_model() -> str:
    from . import dbconfig

    return dbconfig.report_model()


def format_transcript(utts: list[Utterance]) -> str:
    lines = []
    for u in utts:
        mm, ss = divmod(u.start_ms // 1000, 60)
        speaker = {"interviewer": "面试官", "me": "我", "unknown": "?"}.get(u.speaker, u.speaker)
        lines.append(f"[{mm:02d}:{ss:02d}][{speaker}] {u.text}")
    return "\n".join(lines)


async def retrieve_for_report(llm: LLMService, questions: list[str]) -> tuple[str, list[dict]]:
    """对报告内关键问题做检索，返回（上下文文本, 引用列表）。"""
    from ..db import SessionFactory
    from ..models import KbChunk
    from . import dbconfig
    from .rag import Retriever, smart_search

    if not questions:
        return "", []
    context_parts: list[str] = []
    refs: list[dict] = []
    seen_ids: set[int] = set()

    async with SessionFactory() as db:
        q = select(KbChunk)
        if dbconfig.cfg("kb_retrieval_mode") != "llm":  # LLM 模式不依赖向量，取全部片段
            q = q.where(KbChunk.embed_model == Retriever.model_key())
        rows = (await db.execute(q)).scalars().all()
        # 文档名映射
        from ..models import KbDocument

        doc_names = {
            d.id: d.filename
            for d in (await db.execute(select(KbDocument))).scalars().all()
        }

    n = 0
    for q in questions:
        try:
            hits = await smart_search(llm, list(rows), q, top_k=dbconfig.cfg_num("rag_top_k"), min_score=dbconfig.cfg_num("rag_min_score"))
        except Exception:  # noqa: BLE001
            logger.exception("report rag search failed")
            hits = []
        for h in hits:
            if h["chunk_id"] in seen_ids:
                continue
            seen_ids.add(h["chunk_id"])
            n += 1
            doc_name = doc_names.get(h["document_id"], "未知文档")
            context_parts.append(SOURCE_TMPL.format(
                n=n, doc_name=doc_name, heading=h["heading_path"], content=h["content"]))
            refs.append({"source": n, "document": doc_name, "heading": h["heading_path"], "score": h["score"]})
            if sum(len(p) for p in context_parts) > RAG_MAX_CHARS:
                break
        if sum(len(p) for p in context_parts) > RAG_MAX_CHARS:
            break
    return "\n\n".join(context_parts), refs
