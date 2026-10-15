"""面试历史 / 详情 / 音频 / 报告。"""
import math
import os

from fastapi import APIRouter, Depends, HTTPException
from fastapi.responses import FileResponse
from sqlalchemy import delete, select, update
from sqlalchemy.ext.asyncio import AsyncSession

from ..config import get_settings
from ..db import get_db
from ..deps import get_current_user
from ..models import Answer, Interview, Report, Utterance, User
from ..schemas import InterviewDetailOut, InterviewOut, MarkSpeakerIn, UpdateTitleIn, UtteranceOut
from ..services.llm import LLMService
from ..services.quota import QuotaError
from ..services.report import generate_report

router = APIRouter(prefix="/api/interviews", tags=["interviews"])


async def _get_own_interview(db: AsyncSession, user: User, interview_id: str) -> Interview:
    iv = (await db.execute(
        select(Interview).where(Interview.id == interview_id, Interview.user_id == user.id)
    )).scalar_one_or_none()
    if iv is None:
        raise HTTPException(status_code=404, detail="面试不存在")
    return iv


@router.post("/precheck")
async def precheck(user: User = Depends(get_current_user), db: AsyncSession = Depends(get_db)):
    """开始面试前检查配额。"""
    from ..services.quota import check_can_start_interview

    try:
        await check_can_start_interview(db, user)
    except QuotaError as e:
        if e.code == "quota_exhausted":
            raise HTTPException(status_code=402, detail=e.args[0]) from e
        raise HTTPException(status_code=400, detail=e.args[0]) from e
    return {"ok": True}


@router.get("")
async def list_interviews(user: User = Depends(get_current_user), db: AsyncSession = Depends(get_db)):
    from sqlalchemy import func

    rows = (await db.execute(
        select(Interview).where(Interview.user_id == user.id).order_by(Interview.started_at.desc())
    )).scalars().all()
    ids = [r.id for r in rows]
    utt_counts: dict[str, int] = {}
    report_ids: set[str] = set()
    if ids:
        cnt_rows = await db.execute(
            select(Utterance.interview_id, func.count(Utterance.id))
            .where(Utterance.interview_id.in_(ids))
            .group_by(Utterance.interview_id)
        )
        utt_counts = {iid: cnt for iid, cnt in cnt_rows}
        report_ids = set((await db.execute(
            select(Report.interview_id).where(Report.interview_id.in_(ids))
        )).scalars())

    out = []
    for r in rows:
        item = InterviewOut.model_validate(r).model_dump()
        item["utterance_count"] = utt_counts.get(r.id, 0)
        item["has_report"] = r.id in report_ids
        out.append(item)
    return out


@router.get("/{interview_id}", response_model=InterviewDetailOut)
async def interview_detail(interview_id: str, user: User = Depends(get_current_user), db: AsyncSession = Depends(get_db)):
    iv = await _get_own_interview(db, user, interview_id)
    utts = (await db.execute(
        select(Utterance).where(Utterance.interview_id == iv.id).order_by(Utterance.start_ms)
    )).scalars().all()
    answers = (await db.execute(
        select(Answer).where(Answer.interview_id == iv.id).order_by(Answer.created_at)
    )).scalars().all()
    return InterviewDetailOut(
        interview=InterviewOut.model_validate(iv),
        utterances=[UtteranceOut.model_validate(u) for u in utts],
        answers=answers,  # type: ignore[arg-type]
    )


@router.patch("/{interview_id}")
async def rename(interview_id: str, body: UpdateTitleIn, user: User = Depends(get_current_user), db: AsyncSession = Depends(get_db)):
    iv = await _get_own_interview(db, user, interview_id)
    await db.execute(update(Interview).where(Interview.id == iv.id).values(title=body.title))
    await db.commit()
    return {"ok": True}


@router.delete("/{interview_id}")
async def remove(interview_id: str, user: User = Depends(get_current_user), db: AsyncSession = Depends(get_db)):
    iv = await _get_own_interview(db, user, interview_id)
    await db.execute(delete(Utterance).where(Utterance.interview_id == iv.id))
    await db.execute(delete(Answer).where(Answer.interview_id == iv.id))
    await db.execute(delete(Report).where(Report.interview_id == iv.id))
    await db.execute(delete(Interview).where(Interview.id == iv.id))
    await db.commit()
    if iv.audio_path and os.path.exists(iv.audio_path):
        try:
            os.remove(iv.audio_path)
        except OSError:
            pass
    return {"ok": True}


@router.get("/{interview_id}/audio")
async def audio(interview_id: str, user: User = Depends(get_current_user), db: AsyncSession = Depends(get_db)):
    iv = await _get_own_interview(db, user, interview_id)
    if not iv.audio_path or not os.path.exists(iv.audio_path):
        raise HTTPException(status_code=404, detail="音频不存在")
    return FileResponse(iv.audio_path, media_type="audio/wav", filename=f"interview_{iv.id}.wav")


@router.get("/{interview_id}/report")
async def get_report(interview_id: str, user: User = Depends(get_current_user), db: AsyncSession = Depends(get_db)):
    iv = await _get_own_interview(db, user, interview_id)
    report = (await db.execute(select(Report).where(Report.interview_id == iv.id))).scalar_one_or_none()
    if report is None:
        return {"status": "none"}
    return {
        "status": report.status,
        "total_score": report.total_score,
        "report": report.report_json,
        "error": report.error,
        "created_at": report.created_at.isoformat() if report.created_at else None,
    }


@router.post("/{interview_id}/report")
async def regen_report(interview_id: str, user: User = Depends(get_current_user), db: AsyncSession = Depends(get_db)):
    """重新生成复盘报告（扣 1 次复盘额度）。"""
    iv = await _get_own_interview(db, user, interview_id)
    if iv.status != "finished":
        raise HTTPException(status_code=400, detail="面试尚未结束")

    try:
        report = await generate_report(db, LLMService(), user.id, iv.id)
    except QuotaError as e:
        if e.code == "insufficient_credits":
            raise HTTPException(status_code=402, detail=e.args[0]) from e
        raise HTTPException(status_code=400, detail=e.args[0]) from e
    return {"status": "ready", "total_score": report.total_score, "report": report.report_json}


@router.post("/{interview_id}/mark-speaker")
async def mark_speaker(interview_id: str, body: MarkSpeakerIn, user: User = Depends(get_current_user), db: AsyncSession = Depends(get_db)):
    iv = await _get_own_interview(db, user, interview_id)
    if body.utterance_ids:
        await db.execute(
            update(Utterance)
            .where(Utterance.interview_id == iv.id, Utterance.id.in_(body.utterance_ids))
            .values(speaker=body.speaker)
        )
        await db.commit()
    return {"ok": True}


def estimate_minutes(duration_sec: float) -> int:
    return max(1, math.ceil(duration_sec / 60))
