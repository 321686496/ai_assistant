"""ORM 模型。UUID 主键统一 32 位 hex 字符串，兼容 SQLite/PostgreSQL。"""
import time
import uuid
from datetime import datetime, timezone

from sqlalchemy import (
    BigInteger,
    Boolean,
    DateTime,
    Float,
    Integer,
    LargeBinary,
    String,
    Text,
)
from sqlalchemy import JSON
from sqlalchemy.orm import DeclarativeBase, Mapped, mapped_column


def uuid4hex() -> str:
    return uuid.uuid4().hex


def now_ts() -> float:
    return time.time()


def now_dt() -> datetime:
    return datetime.now(timezone.utc)


class Base(DeclarativeBase):
    pass


class User(Base):
    __tablename__ = "users"

    id: Mapped[str] = mapped_column(String(32), primary_key=True, default=uuid4hex)
    email: Mapped[str] = mapped_column(String(255), unique=True, index=True)
    password_hash: Mapped[str] = mapped_column(String(255))
    nickname: Mapped[str] = mapped_column(String(64), default="")
    plan: Mapped[str] = mapped_column(String(32), default="free", index=True)
    plan_expires_at: Mapped[float | None] = mapped_column(Float, default=None)
    quota_minutes: Mapped[int] = mapped_column(Integer, default=0)
    report_credits: Mapped[int] = mapped_column(Integer, default=0)
    is_active: Mapped[bool] = mapped_column(Boolean, default=True)
    is_admin: Mapped[bool] = mapped_column(Boolean, default=False)
    created_at: Mapped[float] = mapped_column(Float, default=now_ts)
    updated_at: Mapped[float] = mapped_column(Float, default=now_ts, onupdate=now_ts)


class Plan(Base):
    """会员/充值方案。首启由代码种子写入，运营可在后台调整。"""

    __tablename__ = "plans"

    code: Mapped[str] = mapped_column(String(32), primary_key=True)
    name: Mapped[str] = mapped_column(String(64))
    description: Mapped[str] = mapped_column(String(255), default="")
    price_cents: Mapped[int] = mapped_column(Integer)  # 单位：分
    duration_days: Mapped[int] = mapped_column(Integer)  # 会员有效期
    quota_minutes: Mapped[int] = mapped_column(Integer)  # 新增面试分钟数
    report_credits: Mapped[int] = mapped_column(Integer)  # 新增复盘次数
    features: Mapped[list] = mapped_column(JSON, default=list)
    is_active: Mapped[bool] = mapped_column(Boolean, default=True)
    sort: Mapped[int] = mapped_column(Integer, default=0)


class Order(Base):
    __tablename__ = "orders"

    id: Mapped[str] = mapped_column(String(32), primary_key=True, default=uuid4hex)  # 商户单号
    user_id: Mapped[str] = mapped_column(String(32), index=True)
    plan_code: Mapped[str] = mapped_column(String(32))
    amount_cents: Mapped[int] = mapped_column(Integer)
    status: Mapped[str] = mapped_column(String(16), default="pending", index=True)  # pending/paid/closed/refunded
    provider: Mapped[str] = mapped_column(String(16), default="dummy")  # dummy/wechat/alipay
    provider_order_id: Mapped[str] = mapped_column(String(128), default="")
    pay_url: Mapped[str] = mapped_column(Text, default="")
    extra: Mapped[dict] = mapped_column(JSON, default=dict)
    created_at: Mapped[float] = mapped_column(Float, default=now_ts, index=True)
    paid_at: Mapped[float | None] = mapped_column(Float, default=None)
    expires_at: Mapped[float | None] = mapped_column(Float, default=None)


class UsageLog(Base):
    """用量流水：扣费/发放均可追溯。"""

    __tablename__ = "usage_logs"

    id: Mapped[str] = mapped_column(String(32), primary_key=True, default=uuid4hex)
    user_id: Mapped[str] = mapped_column(String(32), index=True)
    kind: Mapped[str] = mapped_column(String(32))  # interview_minutes / report / grant
    amount: Mapped[int] = mapped_column(Integer)  # 正=发放 负=消耗
    balance_after: Mapped[int | None] = mapped_column(Integer, default=None)
    ref_id: Mapped[str] = mapped_column(String(64), default="")
    note: Mapped[str] = mapped_column(String(255), default="")
    created_at: Mapped[float] = mapped_column(Float, default=now_ts)


class Scenario(Base):
    """模拟面试场景：内置种子 + 后台运营可增删改，题目为 JSON 数组。"""

    __tablename__ = "scenarios"

    id: Mapped[str] = mapped_column(String(32), primary_key=True, default=uuid4hex)
    title: Mapped[str] = mapped_column(String(128))
    description: Mapped[str] = mapped_column(String(500), default="")
    category: Mapped[str] = mapped_column(String(32), default="通用", index=True)  # 岗位类别
    difficulty: Mapped[str] = mapped_column(String(16), default="中等")
    duration_min: Mapped[int] = mapped_column(Integer, default=20)  # 建议时长（分钟）
    questions: Mapped[list] = mapped_column(JSON, default=list)  # [{"q": 题目, "guide": 评分参考要点}]
    is_active: Mapped[bool] = mapped_column(Boolean, default=True)
    sort: Mapped[int] = mapped_column(Integer, default=0)
    created_at: Mapped[float] = mapped_column(Float, default=now_ts)


class ConfigItem(Base):
    """运行时配置项：AI 服务类配置持久化到 DB、后台可视化编辑，覆盖 .env 默认值。"""

    __tablename__ = "config_items"

    key: Mapped[str] = mapped_column(String(64), primary_key=True)
    value: Mapped[str] = mapped_column(String(2048), default="")
    updated_at: Mapped[float] = mapped_column(Float, default=now_ts, onupdate=now_ts)


class Interview(Base):
    __tablename__ = "interviews"

    id: Mapped[str] = mapped_column(String(32), primary_key=True, default=uuid4hex)
    user_id: Mapped[str] = mapped_column(String(32), index=True)
    title: Mapped[str] = mapped_column(String(255), default="")
    status: Mapped[str] = mapped_column(String(16), default="live", index=True)  # live/finished/failed
    scenario_id: Mapped[str] = mapped_column(String(32), default="")  # 非空=模拟面试
    started_at: Mapped[float] = mapped_column(Float, default=now_ts)
    ended_at: Mapped[float | None] = mapped_column(Float, default=None)
    duration_sec: Mapped[float] = mapped_column(Float, default=0)
    audio_path: Mapped[str] = mapped_column(String(512), default="")
    audio_bytes: Mapped[int] = mapped_column(BigInteger, default=0)
    minutes_billed: Mapped[int] = mapped_column(Integer, default=0)
    created_at: Mapped[float] = mapped_column(Float, default=now_ts)


class Utterance(Base):
    __tablename__ = "utterances"

    id: Mapped[str] = mapped_column(String(32), primary_key=True, default=uuid4hex)
    interview_id: Mapped[str] = mapped_column(String(32), index=True)
    seq: Mapped[int] = mapped_column(Integer, default=0)
    speaker: Mapped[str] = mapped_column(String(16), default="unknown")  # unknown/interviewer/me
    text: Mapped[str] = mapped_column(Text)
    start_ms: Mapped[int] = mapped_column(Integer, default=0)
    end_ms: Mapped[int] = mapped_column(Integer, default=0)


class Answer(Base):
    __tablename__ = "answers"

    id: Mapped[str] = mapped_column(String(32), primary_key=True, default=uuid4hex)
    interview_id: Mapped[str] = mapped_column(String(32), index=True)
    question_refs: Mapped[list] = mapped_column(JSON, default=list)  # [utterance_id]
    question_text: Mapped[str] = mapped_column(Text, default="")
    answer_text: Mapped[str] = mapped_column(Text, default="")
    rag_refs: Mapped[list] = mapped_column(JSON, default=list)
    latency_ms: Mapped[int] = mapped_column(Integer, default=0)
    created_at: Mapped[float] = mapped_column(Float, default=now_ts)


class Report(Base):
    __tablename__ = "reports"

    id: Mapped[str] = mapped_column(String(32), primary_key=True, default=uuid4hex)
    interview_id: Mapped[str] = mapped_column(String(32), unique=True, index=True)
    total_score: Mapped[int] = mapped_column(Integer, default=0)
    status: Mapped[str] = mapped_column(String(16), default="pending")  # pending/ready/failed
    error: Mapped[str] = mapped_column(Text, default="")
    report_json: Mapped[dict] = mapped_column(JSON, default=dict)
    model: Mapped[str] = mapped_column(String(64), default="")
    created_at: Mapped[datetime] = mapped_column(DateTime, default=now_dt)


class KbDocument(Base):
    __tablename__ = "kb_documents"

    id: Mapped[str] = mapped_column(String(32), primary_key=True, default=uuid4hex)
    user_id: Mapped[str] = mapped_column(String(32), index=True)
    filename: Mapped[str] = mapped_column(String(255))
    file_type: Mapped[str] = mapped_column(String(16), default="")
    size_bytes: Mapped[int] = mapped_column(Integer, default=0)
    chunk_count: Mapped[int] = mapped_column(Integer, default=0)
    status: Mapped[str] = mapped_column(String(16), default="processing")  # processing/ready/failed
    error: Mapped[str] = mapped_column(Text, default="")
    created_at: Mapped[float] = mapped_column(Float, default=now_ts)


class KbChunk(Base):
    __tablename__ = "kb_chunks"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    document_id: Mapped[str] = mapped_column(String(32), index=True)
    chunk_index: Mapped[int] = mapped_column(Integer, default=0)
    content: Mapped[str] = mapped_column(Text)
    heading_path: Mapped[str] = mapped_column(String(512), default="")
    embedding: Mapped[bytes] = mapped_column(LargeBinary)  # float32 归一化数组 tobytes()
    dim: Mapped[int] = mapped_column(Integer, default=0)
    embed_model: Mapped[str] = mapped_column(String(64), index=True, default="")
