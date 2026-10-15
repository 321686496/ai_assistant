"""配额与用量：面试分钟扣减、复盘次数扣减、会员权益发放。"""
import logging
import math
import time

from sqlalchemy import select, update
from sqlalchemy.ext.asyncio import AsyncSession

from ..models import Interview, UsageLog, User

logger = logging.getLogger("quota")


class QuotaError(Exception):
    def __init__(self, code: str, message: str):
        self.code = code
        super().__init__(message)


async def load_user(db: AsyncSession, user_id: str) -> User:
    user = (await db.execute(select(User).where(User.id == user_id))).scalar_one_or_none()
    if user is None:
        raise QuotaError("user_not_found", "用户不存在")
    if not user.is_active:
        raise QuotaError("user_disabled", "账号已被禁用")
    return user


async def check_can_start_interview(db: AsyncSession, user: User) -> None:
    if user.quota_minutes <= 0:
        raise QuotaError("quota_exhausted", "面试时长额度已用完，请升级会员或购买时长")


async def settle_interview(db: AsyncSession, user_id: str, interview: Interview) -> int:
    """面试结束：按分钟向上取整扣减，返回实际扣减数。"""
    minutes = max(1, math.ceil(interview.duration_sec / 60))
    await db.execute(
        update(User)
        .where(User.id == user_id)
        .values(quota_minutes=User.quota_minutes - minutes, updated_at=time.time())
    )
    await db.execute(
        update(Interview).where(Interview.id == interview.id).values(minutes_billed=minutes)
    )
    db.add(UsageLog(
        user_id=user_id, kind="interview_minutes", amount=-minutes,
        ref_id=interview.id, note=f"interview {interview.id} {interview.duration_sec:.0f}s",
    ))
    await db.commit()
    return minutes


async def consume_report_credit(db: AsyncSession, user: User, interview_id: str) -> None:
    """生成复盘报告前扣 1 次额度。不足抛 QuotaError('insufficient_credits')。"""
    result = await db.execute(
        update(User)
        .where(User.id == user.id, User.report_credits > 0)
        .values(report_credits=User.report_credits - 1, updated_at=time.time())
    )
    if result.rowcount == 0:
        await db.rollback()
        raise QuotaError("insufficient_credits", "复盘分析次数不足，请升级会员或购买次数")
    db.add(UsageLog(
        user_id=user.id, kind="report", amount=-1,
        ref_id=interview_id, note="generate report",
    ))
    await db.commit()


async def refund_report_credit(db: AsyncSession, user_id: str, interview_id: str, note: str) -> None:
    """报告生成失败时返还。"""
    await db.execute(
        update(User)
        .where(User.id == user_id)
        .values(report_credits=User.report_credits + 1, updated_at=time.time())
    )
    db.add(UsageLog(user_id=user_id, kind="report", amount=1, ref_id=interview_id, note=note))
    await db.commit()
