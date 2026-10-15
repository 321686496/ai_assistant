"""注册 / 登录 / 当前用户。"""
import logging

from fastapi import APIRouter, Depends, HTTPException, Request
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from ..config import get_settings
from ..db import get_db
from ..deps import RateLimiter, get_current_user
from ..models import User
from ..schemas import LoginIn, RegisterIn, TokenOut, UserOut
from ..security import create_access_token, hash_password, verify_password

logger = logging.getLogger("auth")
router = APIRouter(prefix="/api/auth", tags=["auth"])
_limiter = RateLimiter(get_settings().auth_ratelimit_per_min)


@router.post("/register", response_model=TokenOut)
async def register(body: RegisterIn, request: Request, db: AsyncSession = Depends(get_db)):
    s = get_settings()
    if not s.registration_enabled:
        raise HTTPException(status_code=403, detail="当前未开放注册，请联系管理员开通")
    _limiter.check(_limiter.client_key(request) + ":reg")

    email = body.email.lower().strip()
    exists = (await db.execute(select(User).where(User.email == email))).scalar_one_or_none()
    if exists:
        raise HTTPException(status_code=409, detail="该邮箱已注册")

    user = User(
        email=email,
        password_hash=hash_password(body.password),
        nickname=body.nickname or email.split("@")[0],
        plan="free",
        quota_minutes=s.free_quota_minutes,
        report_credits=s.free_report_credits,
    )
    db.add(user)
    await db.commit()
    await db.refresh(user)
    logger.info("user registered: %s", email)
    return TokenOut(token=create_access_token(user.id, user.is_admin), user=UserOut.model_validate(user))


@router.post("/login", response_model=TokenOut)
async def login(body: LoginIn, request: Request, db: AsyncSession = Depends(get_db)):
    _limiter.check(_limiter.client_key(request) + ":login")
    email = body.email.lower().strip()
    user = (await db.execute(select(User).where(User.email == email))).scalar_one_or_none()
    if user is None or not verify_password(body.password, user.password_hash):
        raise HTTPException(status_code=401, detail="邮箱或密码错误")
    if not user.is_active:
        raise HTTPException(status_code=403, detail="账号已被禁用")
    return TokenOut(token=create_access_token(user.id, user.is_admin), user=UserOut.model_validate(user))


@router.get("/me", response_model=UserOut)
async def me(user: User = Depends(get_current_user)):
    return UserOut.model_validate(user)
