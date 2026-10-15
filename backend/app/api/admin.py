"""管理端：用户管理、方案管理。"""
import time

from fastapi import APIRouter, Depends, HTTPException
from sqlalchemy import func, select, update
from sqlalchemy.ext.asyncio import AsyncSession

from ..db import get_db
from ..deps import get_admin_user
from ..models import Plan, Scenario, UsageLog, User
from ..schemas import (
    AdminConfigPut,
    AdminPlanActive,
    AdminPlanOut,
    AdminUserPatch,
    PlanOut,
    ScenarioIn,
    ScenarioOut,
)
from ..services import dbconfig
from .ws_interview import reset_llm

router = APIRouter(prefix="/api/admin", tags=["admin"], dependencies=[Depends(get_admin_user)])


# ---------- 系统配置（DB 持久化，覆盖 .env 默认值） ----------
@router.get("/configs")
async def get_configs():
    out = []
    for c in dbconfig.CONFIG_KEYS:
        v = dbconfig.cfg(c["key"])
        # 数字型配置在 Settings 中是 int/float，回显一律转字符串，避免前端拿到 number
        out.append({
            "key": c["key"],
            "label": c["label"],
            "secret": c["secret"],
            "is_set": bool(v),
            "value": dbconfig.mask(v) if c["secret"] else ("" if v is None else str(v)),
        })
    return out


@router.put("/configs")
async def put_configs(body: AdminConfigPut):
    # 防御：掩码值误传回时直接忽略（含 • 的值不可能来自用户输入的有效密钥）
    values = {k: v for k, v in body.values.items() if "•" not in v}
    changed = await dbconfig.set_many(values)
    reset_llm()  # LLM 单例按新配置重建；ASR 在下一场面试生效
    return {"ok": True, "changed": changed}


@router.get("/users")
async def list_users(db: AsyncSession = Depends(get_db)):
    rows = (await db.execute(select(User).order_by(User.created_at.desc()))).scalars().all()
    return [
        {
            "id": u.id, "email": u.email, "nickname": u.nickname, "plan": u.plan,
            "plan_expires_at": u.plan_expires_at, "quota_minutes": u.quota_minutes,
            "report_credits": u.report_credits, "is_active": u.is_active,
            "is_admin": u.is_admin, "created_at": u.created_at,
        }
        for u in rows
    ]


@router.patch("/users/{user_id}")
async def patch_user(user_id: str, body: AdminUserPatch, db: AsyncSession = Depends(get_db)):
    user = (await db.execute(select(User).where(User.id == user_id))).scalar_one_or_none()
    if user is None:
        raise HTTPException(status_code=404, detail="用户不存在")

    if body.is_active is not None:
        user.is_active = body.is_active
    if body.plan is not None:
        user.plan = body.plan
    if body.quota_minutes_delta:
        user.quota_minutes = max(0, user.quota_minutes + body.quota_minutes_delta)
        db.add(UsageLog(user_id=user.id, kind="interview_minutes",
                        amount=body.quota_minutes_delta, note="admin adjust"))
    if body.report_credits_delta:
        user.report_credits = max(0, user.report_credits + body.report_credits_delta)
        db.add(UsageLog(user_id=user.id, kind="report",
                        amount=body.report_credits_delta, note="admin adjust"))
    user.updated_at = time.time()
    await db.commit()
    return {"ok": True}


@router.get("/usage-logs")
async def list_usage_logs(user_id: str = "", limit: int = 100, db: AsyncSession = Depends(get_db)):
    q = select(UsageLog).order_by(UsageLog.created_at.desc()).limit(min(limit, 500))
    if user_id:
        q = q.where(UsageLog.user_id == user_id)
    rows = (await db.execute(q)).scalars().all()
    return [
        {
            "id": r.id, "user_id": r.user_id, "kind": r.kind, "amount": r.amount,
            "ref_id": r.ref_id, "note": r.note, "created_at": r.created_at,
        }
        for r in rows
    ]


@router.get("/plans", response_model=list[AdminPlanOut])
async def admin_list_plans(db: AsyncSession = Depends(get_db)):
    rows = (await db.execute(select(Plan).order_by(Plan.sort))).scalars().all()
    return [AdminPlanOut.model_validate(p) for p in rows]


@router.put("/plans/{code}")
async def upsert_plan(code: str, body: PlanOut, db: AsyncSession = Depends(get_db)):
    if code != body.code:
        raise HTTPException(status_code=400, detail="code 不一致")
    plan = (await db.execute(select(Plan).where(Plan.code == code))).scalar_one_or_none()
    if plan is None:
        plan = Plan(code=code)
        db.add(plan)
    plan.name = body.name
    plan.description = body.description
    plan.price_cents = body.price_cents
    plan.duration_days = body.duration_days
    plan.quota_minutes = body.quota_minutes
    plan.report_credits = body.report_credits
    plan.features = body.features
    plan.is_active = True
    await db.commit()
    return {"ok": True}


@router.patch("/plans/{code}")
async def toggle_plan(code: str, body: AdminPlanActive, db: AsyncSession = Depends(get_db)):
    """上架/下架方案（下架后前台 /api/plans 不再展示）。"""
    plan = (await db.execute(select(Plan).where(Plan.code == code))).scalar_one_or_none()
    if plan is None:
        raise HTTPException(status_code=404, detail="方案不存在")
    plan.is_active = body.is_active
    await db.commit()
    return {"ok": True}


@router.get("/stats")
async def stats(db: AsyncSession = Depends(get_db)):
    from ..models import Interview, Order

    user_count = (await db.execute(select(func.count(User.id)))).scalar() or 0
    interview_count = (await db.execute(select(func.count(Interview.id)))).scalar() or 0
    paid_order_count = (
        await db.execute(select(func.count(Order.id)).where(Order.status == "paid"))
    ).scalar() or 0
    revenue_cents = (
        await db.execute(select(func.coalesce(func.sum(Order.amount_cents), 0)).where(Order.status == "paid"))
    ).scalar() or 0
    return {
        "users": user_count,
        "interviews": interview_count,
        "paid_orders": paid_order_count,
        "revenue_cents": revenue_cents,
    }


# ---------- 模拟面试场景管理 ----------

@router.get("/scenarios", response_model=list[ScenarioOut])
async def admin_list_scenarios(db: AsyncSession = Depends(get_db)):
    rows = (await db.execute(select(Scenario).order_by(Scenario.sort, Scenario.created_at))).scalars().all()
    return [ScenarioOut.model_validate(s) for s in rows]


@router.post("/scenarios", response_model=ScenarioOut)
async def create_scenario(body: ScenarioIn, db: AsyncSession = Depends(get_db)):
    sc = Scenario(**body.model_dump())
    db.add(sc)
    await db.commit()
    await db.refresh(sc)
    return ScenarioOut.model_validate(sc)


@router.patch("/scenarios/{scenario_id}", response_model=ScenarioOut)
async def patch_scenario(scenario_id: str, body: ScenarioIn, db: AsyncSession = Depends(get_db)):
    """全量更新场景（含上下架：is_active）。"""
    sc = (await db.execute(select(Scenario).where(Scenario.id == scenario_id))).scalar_one_or_none()
    if sc is None:
        raise HTTPException(status_code=404, detail="场景不存在")
    for k, v in body.model_dump().items():
        setattr(sc, k, v)
    await db.commit()
    await db.refresh(sc)
    return ScenarioOut.model_validate(sc)


@router.delete("/scenarios/{scenario_id}")
async def delete_scenario(scenario_id: str, db: AsyncSession = Depends(get_db)):
    sc = (await db.execute(select(Scenario).where(Scenario.id == scenario_id))).scalar_one_or_none()
    if sc is None:
        raise HTTPException(status_code=404, detail="场景不存在")
    await db.delete(sc)
    await db.commit()
    return {"ok": True}
