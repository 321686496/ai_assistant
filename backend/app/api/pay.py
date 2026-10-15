"""支付预留 API：方案列表 / 下单 / 订单查询 / 支付回调。"""
import logging
import time

from fastapi import APIRouter, Depends, HTTPException, Request
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from ..config import get_settings
from ..db import get_db
from ..deps import get_current_user
from ..models import Order, Plan, User
from ..schemas import CreateOrderIn, OrderOut, PlanOut
from ..services.payment.base import get_payment_provider

logger = logging.getLogger("pay")
router = APIRouter(prefix="/api/pay", tags=["pay"])

ORDER_TTL_SEC = 2 * 3600


@router.get("/plans", response_model=list[PlanOut])
async def list_plans(db: AsyncSession = Depends(get_db)):
    rows = (
        await db.execute(select(Plan).where(Plan.is_active.is_(True)).order_by(Plan.sort))
    ).scalars().all()
    return [PlanOut.model_validate(p) for p in rows]


@router.post("/orders", response_model=OrderOut)
async def create_order(body: CreateOrderIn, user: User = Depends(get_current_user), db: AsyncSession = Depends(get_db)):
    plan = (await db.execute(select(Plan).where(Plan.code == body.plan_code, Plan.is_active.is_(True)))).scalar_one_or_none()
    if plan is None:
        raise HTTPException(status_code=404, detail="会员方案不存在")

    provider = get_payment_provider()
    order = Order(
        user_id=user.id,
        plan_code=plan.code,
        amount_cents=plan.price_cents,
        provider=provider.name,
        expires_at=time.time() + ORDER_TTL_SEC,
    )
    try:
        result = await provider.create_payment(order)
    except NotImplementedError as e:
        raise HTTPException(status_code=501, detail=str(e)) from e
    order.pay_url = result.pay_url
    order.provider_order_id = result.provider_order_id
    db.add(order)
    await db.commit()
    await db.refresh(order)
    return OrderOut.model_validate(order)


@router.get("/orders/{order_id}", response_model=OrderOut)
async def get_order(order_id: str, user: User = Depends(get_current_user), db: AsyncSession = Depends(get_db)):
    order = (await db.execute(
        select(Order).where(Order.id == order_id, Order.user_id == user.id)
    )).scalar_one_or_none()
    if order is None:
        raise HTTPException(status_code=404, detail="订单不存在")
    return OrderOut.model_validate(order)


@router.post("/callback/{provider}")
async def payment_callback(provider: str, request: Request, db: AsyncSession = Depends(get_db)):
    """支付异步通知。验签由 provider.verify_callback 完成；幂等；成功发放权益。"""
    from ..models import UsageLog

    try:
        payload = await request.json()
    except Exception:
        raise HTTPException(status_code=400, detail="invalid json")

    p = get_payment_provider()
    if p.name != provider:
        raise HTTPException(status_code=400, detail="provider mismatch")
    try:
        order_id, paid, amount = await p.verify_callback(payload)
    except ValueError as e:
        raise HTTPException(status_code=400, detail=f"验签失败: {e}") from e
    except NotImplementedError as e:
        raise HTTPException(status_code=501, detail=str(e)) from e

    order = (await db.execute(select(Order).where(Order.id == order_id))).scalar_one_or_none()
    if order is None:
        raise HTTPException(status_code=404, detail="订单不存在")

    if order.status == "paid":
        return {"ok": True, "duplicate": True}

    plan = (await db.execute(select(Plan).where(Plan.code == order.plan_code))).scalar_one_or_none()
    if plan is None:
        raise HTTPException(status_code=500, detail="plan missing")

    if amount and amount != order.amount_cents:
        logger.warning("amount mismatch order=%s got=%s expect=%s", order.id, amount, order.amount_cents)
        raise HTTPException(status_code=400, detail="金额不一致")

    user = (await db.execute(select(User).where(User.id == order.user_id))).scalar_one_or_none()
    if user is None:
        raise HTTPException(status_code=500, detail="user missing")

    now = time.time()
    # 发放权益：会员期叠加、配额累加
    base_expire = max(now, user.plan_expires_at or 0) if user.plan == plan.code else now
    user.plan = plan.code
    user.plan_expires_at = base_expire + plan.duration_days * 86400
    user.quota_minutes += plan.quota_minutes
    user.report_credits += plan.report_credits

    order.status = "paid"
    order.paid_at = now
    db.add(UsageLog(
        user_id=user.id, kind="grant",
        amount=plan.quota_minutes, ref_id=order.id,
        note=f"grant plan={plan.code} minutes={plan.quota_minutes} credits={plan.report_credits}",
    ))
    await db.commit()
    logger.info("order paid & granted: order=%s user=%s plan=%s", order.id, user.id, plan.code)
    return {"ok": True}
