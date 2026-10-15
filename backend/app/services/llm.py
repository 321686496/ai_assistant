"""OpenAI 兼容 LLM 封装：普通对话 / 流式 / JSON 模式 + 容错解析。"""
import json
import logging
from collections.abc import AsyncIterator

from openai import AsyncOpenAI

from ..config import get_settings

logger = logging.getLogger("llm")


class LLMService:
    def __init__(self) -> None:
        s = get_settings()
        # 构造期容错：无 key 时用占位，调用接口时才会真正失败（便于测试替换实现）
        key = s.llm_api_key or "missing-key"
        self._client = AsyncOpenAI(base_url=s.llm_base_url, api_key=key, timeout=60, max_retries=1)
        self._emb_base = s.embedding_base_url_eff
        self._emb_key = s.embedding_api_key_eff or key
        self._client_emb = AsyncOpenAI(base_url=self._emb_base, api_key=self._emb_key, timeout=30, max_retries=1) \
            if self._emb_base != s.llm_base_url else self._client

    async def chat(
        self,
        messages: list[dict],
        model: str | None = None,
        temperature: float = 0.7,
        max_tokens: int = 1024,
        json_mode: bool = False,
    ) -> str:
        s = get_settings()
        kwargs: dict = {}
        if json_mode:
            kwargs["response_format"] = {"type": "json_object"}
        resp = await self._client.chat.completions.create(
            model=model or s.llm_model,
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
        s = get_settings()
        stream = await self._client.chat.completions.create(
            model=model or s.llm_model,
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
                model=get_settings().embedding_model, input=batch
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
