"""Pydantic 请求/响应模型 与 WebSocket 消息模型。"""
from typing import Any, Literal

from pydantic import BaseModel, EmailStr, Field


# ---------- REST ----------
class RegisterIn(BaseModel):
    email: EmailStr
    password: str = Field(min_length=8, max_length=72)
    nickname: str = Field(default="", max_length=64)


class LoginIn(BaseModel):
    email: EmailStr
    password: str


class TokenOut(BaseModel):
    token: str
    user: "UserOut"


class UserOut(BaseModel):
    id: str
    email: str
    nickname: str
    plan: str
    plan_expires_at: float | None = None
    quota_minutes: int
    report_credits: int
    is_admin: bool = False

    model_config = {"from_attributes": True}


class InterviewOut(BaseModel):
    id: str
    title: str
    status: str
    started_at: float
    ended_at: float | None = None
    duration_sec: float
    minutes_billed: int
    utterance_count: int = 0
    has_report: bool = False

    model_config = {"from_attributes": True}


class UtteranceOut(BaseModel):
    id: str
    seq: int
    speaker: str
    text: str
    start_ms: int
    end_ms: int

    model_config = {"from_attributes": True}


class AnswerOut(BaseModel):
    id: str
    question_text: str
    answer_text: str
    rag_refs: list
    latency_ms: int
    created_at: float

    model_config = {"from_attributes": True}


class InterviewDetailOut(BaseModel):
    interview: InterviewOut
    utterances: list[UtteranceOut]
    answers: list[AnswerOut]


class MarkSpeakerIn(BaseModel):
    utterance_ids: list[str]
    speaker: Literal["interviewer", "me", "unknown"]


class UpdateTitleIn(BaseModel):
    title: str = Field(max_length=255)


class PlanOut(BaseModel):
    code: str
    name: str
    description: str
    price_cents: int
    duration_days: int
    quota_minutes: int
    report_credits: int
    features: list

    model_config = {"from_attributes": True}


class AdminPlanOut(PlanOut):
    """管理端方案视图：附带上下架状态。"""

    is_active: bool = True


class AdminConfigPut(BaseModel):
    """管理端保存系统配置：仅提交要变更的键；密钥留空=不修改；空串=清除覆盖。"""

    values: dict[str, str]


class AdminPlanActive(BaseModel):
    is_active: bool


class ScenarioIn(BaseModel):
    """模拟面试场景（管理端创建/更新）。questions 每项 {"q": 题目, "guide": 评分要点}。"""

    title: str = Field(min_length=1, max_length=128)
    description: str = Field(default="", max_length=500)
    category: str = Field(default="通用", max_length=32)
    difficulty: str = Field(default="中等", max_length=16)
    duration_min: int = Field(default=20, ge=1, le=240)
    questions: list = Field(default_factory=list)
    is_active: bool = True
    sort: int = 0


class ScenarioOut(ScenarioIn):
    id: str

    model_config = {"from_attributes": True}


class CreateOrderIn(BaseModel):
    plan_code: str


class OrderOut(BaseModel):
    id: str
    plan_code: str
    amount_cents: int
    status: str
    provider: str
    pay_url: str
    created_at: float
    paid_at: float | None = None

    model_config = {"from_attributes": True}


class AdminUserPatch(BaseModel):
    is_active: bool | None = None
    quota_minutes_delta: int | None = None
    report_credits_delta: int | None = None
    plan: str | None = None


# ---------- WebSocket ----------
WSUpType = Literal[
    "start", "attach", "ask_now", "mark_speaker", "pause", "resume", "stop",
    "scenario_next", "ping",
]
WSDownType = Literal[
    "session_started", "asr_partial", "utterance", "answer_start", "answer_delta",
    "answer_done", "no_answer", "judge_failed", "report_done", "stopped", "error",
    "scenario_question", "scenario_done", "pong",
]


class WSUp(BaseModel):
    """上行控制消息（二进制帧为裸 PCM，不走此模型）。"""

    type: WSUpType
    title: str = ""
    interview_id: str = ""
    scenario_id: str = ""
    last_utterance_seq: int = 0
    utterance_ids: list[str] = Field(default_factory=list)
    speaker: Literal["interviewer", "me", "unknown"] = "unknown"
    config: dict[str, Any] = Field(default_factory=dict)


def down(type: WSDownType, **payload: Any) -> str:
    """构造下行 JSON 消息文本。"""
    import json

    return json.dumps({"type": type, **payload}, ensure_ascii=False)
