"""模拟面试场景：登录用户获取上架场景列表。"""
from fastapi import APIRouter, Depends
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from ..db import get_db
from ..deps import get_current_user
from ..models import Scenario

router = APIRouter(prefix="/api/scenarios", tags=["scenarios"], dependencies=[Depends(get_current_user)])


@router.get("")
async def list_scenarios(db: AsyncSession = Depends(get_db)):
    """上架场景列表（题目只下发题干，评分要点仅用于报告，不外泄）。"""
    rows = (
        await db.execute(
            select(Scenario).where(Scenario.is_active.is_(True)).order_by(Scenario.sort, Scenario.created_at)
        )
    ).scalars().all()
    return [
        {
            "id": s.id, "title": s.title, "description": s.description,
            "category": s.category, "difficulty": s.difficulty,
            "duration_min": s.duration_min, "question_count": len(s.questions or []),
            "questions": [str(q.get("q", "")) if isinstance(q, dict) else str(q) for q in (s.questions or [])],
        }
        for s in rows
    ]
