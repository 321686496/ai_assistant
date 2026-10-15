"""数据库持久化配置：AI 服务类配置存 DB、后台可视化编辑，覆盖 .env 默认值。

引导项（数据库连接 / JWT / 初始管理员）仍留在 .env——它们是打开数据库的前提，
存 DB 会产生"先有鸡还是先有蛋"问题。
"""
import logging
import time

from sqlalchemy import select

from ..config import get_settings
from ..db import SessionFactory
from ..models import ConfigItem

logger = logging.getLogger("dbconfig")

# 允许 DB 覆盖并在后台展示的配置键（顺序即后台展示顺序）
CONFIG_KEYS: list[dict] = [
    {"key": "llm_base_url", "label": "LLM Base URL（OpenAI 兼容）", "secret": False},
    {"key": "llm_api_key", "label": "LLM API Key", "secret": True},
    {"key": "llm_model", "label": "LLM 模型名", "secret": False},
    {"key": "llm_judge_model", "label": "判定/参考回答模型（留空用 LLM 模型）", "secret": False},
    {"key": "llm_report_model", "label": "复盘报告模型（留空用 LLM 模型）", "secret": False},
    {"key": "embedding_base_url", "label": "Embedding Base URL（留空用 LLM Base URL）", "secret": False},
    {"key": "embedding_api_key", "label": "Embedding API Key（留空用 LLM Key）", "secret": True},
    {"key": "embedding_model", "label": "Embedding 模型名", "secret": False},
    {"key": "asr_provider", "label": "语音识别模式（dashscope=百炼实时流式 / rest=REST整段转写）", "secret": False},
    {"key": "dashscope_api_key", "label": "阿里云百炼 APIKey（实时语音识别）", "secret": True},
    {"key": "dashscope_base_url", "label": "语音识别服务地址（DashScope 协议兼容，留空=百炼官方）", "secret": False},
    {"key": "asr_model", "label": "语音识别模型名", "secret": False},
    {"key": "asr_language_hints", "label": "识别语言（逗号分隔，如 zh,en）", "secret": False},
    {"key": "answer_trigger_silence_ms", "label": "出答触发静音（毫秒，面试官停顿多久后出参考答案）", "secret": False},
    {"key": "answer_cooldown_ms", "label": "出答冷却（毫秒，两次自动出答最小间隔）", "secret": False},
    {"key": "rag_top_k", "label": "知识库引用条数 Top-K", "secret": False},
    {"key": "rag_min_score", "label": "知识库最低相似度（0~1）", "secret": False},
    {"key": "session_keepalive_sec", "label": "断线保活等待（秒，超时自动收尾并出报告）", "secret": False},
    {"key": "kb_retrieval_mode", "label": "知识库检索模式（embedding=向量检索，llm=大模型挑选）", "secret": False},
]

_VALID_KEYS = {c["key"] for c in CONFIG_KEYS}

_cache: dict[str, str] = {}


async def load_overrides() -> None:
    """启动时把 DB 覆盖值加载进内存缓存。"""
    async with SessionFactory() as db:
        rows = (await db.execute(select(ConfigItem))).scalars().all()
    _cache.clear()
    _cache.update({r.key: r.value for r in rows if r.key in _VALID_KEYS and r.value})


def cfg(key: str, fallback: str = "") -> str:
    """同步读取：DB 覆盖值 → 内置默认（Settings）→ fallback。AI 配置不在 .env 承载。"""
    return _cache.get(key) or getattr(get_settings(), key, "") or fallback


def cfg_num(key: str) -> float | int:
    """数值型配置：DB 覆盖值 → 内置默认。DB 值非法时回落默认。"""
    raw = _cache.get(key)
    if raw is not None:
        try:
            f = float(raw)
        except (TypeError, ValueError):
            f = None
        if f is not None:
            return int(f) if f.is_integer() else f
    return getattr(get_settings(), key)


def cfg_list(key: str) -> list[str]:
    """逗号分隔的列表型配置。"""
    return [h.strip() for h in cfg(key).split(",") if h.strip()]


def judge_model() -> str:
    return cfg("llm_judge_model") or cfg("llm_model")


def report_model() -> str:
    return cfg("llm_report_model") or cfg("llm_model")


def mask(value: str) -> str:
    """密钥脱敏展示。"""
    if not value:
        return ""
    if len(value) <= 8:
        return "••••••"
    return f"{value[:3]}••••••{value[-4:]}"


async def set_many(values: dict[str, str]) -> list[str]:
    """Upsert 覆盖项；value 为空串表示清除覆盖（回落内置默认）。返回实际变更的键。"""
    changed: list[str] = []
    async with SessionFactory() as db:
        rows = (await db.execute(select(ConfigItem).where(ConfigItem.key.in_(_VALID_KEYS)))).scalars().all()
        by_key = {r.key: r for r in rows}
        now = time.time()
        for k, v in values.items():
            if k not in _VALID_KEYS:
                continue
            row = by_key.get(k)
            if v == "":
                if row is not None:
                    await db.delete(row)
                    _cache.pop(k, None)
                    changed.append(k)
            elif row is None:
                db.add(ConfigItem(key=k, value=v, updated_at=now))
                _cache[k] = v
                changed.append(k)
            elif row.value != v:
                row.value = v
                row.updated_at = now
                _cache[k] = v
                changed.append(k)
        await db.commit()
    if changed:
        logger.info("config updated: %s", changed)
    return changed
