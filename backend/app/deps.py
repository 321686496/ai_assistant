"""FastAPI 依赖：认证、管理员守卫、限流。"""
import time
from collections import defaultdict, deque

from fastapi import Depends, HTTPException, Request, WebSocket, status
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from .db import get_db
from .models import User
from .security import decode_token


async def get_current_user_ws_token(token: str) -> User:
    """WS 连接用：凭 query 参数 token 鉴权。"""
    from jwt import InvalidTokenError

    try:
        payload = decode_token(token)
    except InvalidTokenError as e:
        raise HTTPException(status_code=401, detail="token 无效或已过期") from e
    return await _load_active_user(payload["sub"], None)


async def get_current_user(
    request: Request, db: AsyncSession = Depends(get_db)
) -> User:
    auth = request.headers.get("Authorization", "")
    if not auth.startswith("Bearer "):
        raise HTTPException(status_code=401, detail="未登录")
    from jwt import InvalidTokenError

    try:
        payload = decode_token(auth[7:])
    except InvalidTokenError as e:
        raise HTTPException(status_code=401, detail="token 无效或已过期") from e
    return await _load_active_user(payload["sub"], db)


async def _load_active_user(user_id: str, db: AsyncSession | None) -> User:
    if db is None:
        from .db import SessionFactory

        async with SessionFactory() as session:
            user = (await session.execute(select(User).where(User.id == user_id))).scalar_one_or_none()
    else:
        user = (await db.execute(select(User).where(User.id == user_id))).scalar_one_or_none()
    if user is None or not user.is_active:
        raise HTTPException(status_code=401, detail="账号不存在或已被禁用")
    return user


async def get_admin_user(user: User = Depends(get_current_user)) -> User:
    if not user.is_admin:
        raise HTTPException(status_code=403, detail="需要管理员权限")
    return user


class RateLimiter:
    """进程内滑动窗口限流（单实例部署够用）。"""

    def __init__(self, per_minute: int):
        self.per_minute = per_minute
        self._hits: dict[str, deque[float]] = defaultdict(deque)

    def check(self, key: str) -> None:
        now = time.monotonic()
        q = self._hits[key]
        while q and now - q[0] > 60:
            q.popleft()
        if len(q) >= self.per_minute:
            raise HTTPException(status_code=status.HTTP_429_TOO_MANY_REQUESTS, detail="请求过于频繁，请稍后再试")
        q.append(now)

    def client_key(self, request: Request) -> str:
        fwd = request.headers.get("x-forwarded-for")
        return (fwd.split(",")[0].strip() if fwd else request.client.host or "unknown") if request.client else "unknown"
