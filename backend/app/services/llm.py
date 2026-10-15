"""OpenAI 兼容 LLM 封装：普通对话 / 流式 / JSON 模式 + 容错解析。"""
import json
import logging
from collections.abc import AsyncIterator

from openai import AsyncOpenAI

from . import dbconfig

logger = logging.getLogger("llm")


class LLMService:
    def __init__(self) -> None:
        # 配置解析走 dbconfig：DB 覆盖值优先，回落 .env（管理后台保存后由 reset_llm 重建单例生效）
        key = dbconfig.cfg("llm_api_key") or "missing-key"
        base = dbconfig.cfg("llm_base_url")
        self._client = AsyncOpenAI(base_url=base, api_key=key, timeout=60, max_retries=1)
        emb_base = dbconfig.cfg("embedding_base_url") or base
        emb_key = dbconfig.cfg("embedding_api_key") or key
        self._emb_base = emb_base
        self._emb_key = emb_key
        self._client_emb = AsyncOpenAI(base_url=emb_base, api_key=emb_key, timeout=30, max_retries=1) \
            if emb_base != base else self._client

    async def chat(
        self,
        messages: list[dict],
        model: str | None = None,
        temperature: float = 0.7,
        max_tokens: int = 1024,
        json_mode: bool = False,
    ) -> str:
        kwargs: dict = {}
        if json_mode:
            kwargs["response_format"] = {"type": "json_object"}
        resp = await self._client.chat.completions.create(
            model=model or dbconfig.cfg("llm_model"),
            messages=messages,  # type: ignore[arg-type]
            temperature=temperature,
            max_tokens=max_tokens,
            **kwargs,
        )
        return resp.choices[0].message.content or ""

    async def stream(
        self,
        messages: list[dict],
        model: str | None = None,
        temperature: float = 0.7,
        max_tokens: int = 1024,
    ) -> AsyncIterator[str]:
        stream = await self._client.chat.completions.create(
            model=model or dbconfig.cfg("llm_model"),
            messages=messages,  # type: ignore[arg-type]
            temperature=temperature,
            max_tokens=max_tokens,
            stream=True,
        )
        async for chunk in stream:
            delta = chunk.choices[0].delta.content if chunk.choices else None
            if delta:
                yield delta

    async def embed(self, texts: list[str]) -> list[list[float]]:
        """批量 embedding，batch=32。"""
        out: list[list[float]] = []
        for i in range(0, len(texts), 32):
            batch = texts[i : i + 32]
            resp = await self._client_emb.embeddings.create(
                model=dbconfig.cfg("embedding_model"), input=batch
            )
            out.extend([d.embedding for d in resp.data])
        return out


def parse_json_loose(raw: str) -> dict:
    """LLM JSON 容错解析：直接 parse → 剥 ```json 围栏 → 截取首个平衡大括号块。"""
    raw = raw.strip()
    try:
        return json.loads(raw)
    except json.JSONDecodeError:
        pass
    if raw.startswith("```"):
        raw = raw.strip("`\n")
        if raw.lower().startswith("json"):
            raw = raw[4:]
    try:
        return json.loads(raw)
    except json.JSONDecodeError:
        pass
    start = raw.find("{")
    if start == -1:
        raise ValueError("no json object found")
    depth = 0
    for i in range(start, len(raw)):
        if raw[i] == "{":
            depth += 1
        elif raw[i] == "}":
            depth -= 1
            if depth == 0:
                return json.loads(raw[start : i + 1])
    raise ValueError("unbalanced json")
