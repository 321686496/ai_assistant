"""密码哈希（bcrypt 直用）与 JWT 签发校验。"""
from datetime import datetime, timedelta, timezone

import bcrypt
import jwt

from .config import get_settings

settings = get_settings()


def hash_password(plain: str) -> str:
    return bcrypt.hashpw(plain.encode("utf-8"), bcrypt.gensalt()).decode("ascii")


def verify_password(plain: str, hashed: str) -> bool:
    try:
        return bcrypt.checkpw(plain.encode("utf-8"), hashed.encode("ascii"))
    except ValueError:
        return False


def create_access_token(user_id: str, is_admin: bool = False) -> str:
    payload = {
        "sub": user_id,
        "adm": is_admin,
        "exp": datetime.now(timezone.utc) + timedelta(hours=settings.jwt_expire_hours),
        "iat": datetime.now(timezone.utc),
    }
    return jwt.encode(payload, settings.jwt_secret, algorithm="HS256")


def decode_token(token: str) -> dict:
    """无效/过期抛 jwt.InvalidTokenError / jwt.ExpiredSignatureError。"""
    return jwt.decode(token, settings.jwt_secret, algorithms=["HS256"])
