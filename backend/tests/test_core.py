"""基础单测：WAV 写入 / RAG 切分与检索 / 安全 / JSON 容错。"""
import struct
import wave

import numpy as np
import pytest


# ---------- WAV ----------
def test_wav_writer_roundtrip(tmp_path):
    from app.services.audio_store import WavWriter

    p = tmp_path / "a.wav"
    frames = [struct.pack("<32h", *([i % 300 - 150] * 32)) for i in range(10)]
    w = WavWriter(p, sample_rate=16000)
    for f in frames:
        w.write(f)
    w.finish()
    assert w.data_bytes == 10 * 64

    with wave.open(str(p), "rb") as r:
        assert r.getnchannels() == 1
        assert r.getframerate() == 16000
        assert r.getnframes() == 320  # 640 字节 / 2 字节每采样


def test_wav_writer_abort_safe(tmp_path):
    from app.services.audio_store import WavWriter

    p = tmp_path / "b.wav"
    w = WavWriter(p)
    w.write(b"\x00" * 100)
    w.abort()
    with wave.open(str(p), "rb") as r:
        assert r.getnframes() == 50


# ---------- RAG 切分 ----------
def test_split_by_heading_and_window():
    from app.services.rag import _split_by_heading

    text = "\n".join(
        ["# 自我介绍", "", "短段落A。", "", "## 三段式结构", "", "开头要点。" * 200]
    )
    chunks = _split_by_heading(text)
    assert len(chunks) >= 2
    assert chunks[0].heading_path == "自我介绍"
    assert chunks[1].heading_path == "自我介绍 > 三段式结构"
    for c in chunks[1:]:
        assert len(c.content) <= 620  # 500 + 容差


def test_sliding_window_overlap():
    from app.services.rag import _sliding_window

    text = "。".join(["内容" * 100] * 10)  # 约 4000 字
    pieces = _sliding_window(text)
    assert len(pieces) >= 2
    # 相邻块有重叠
    assert pieces[0][-20:] in text
    joined_ok = all(len(p) <= 620 for p in pieces)
    assert joined_ok


def test_parse_document_unsupported():
    from app.services.rag import parse_document

    with pytest.raises(ValueError):
        parse_document("a.doc", b"x")


# ---------- 向量 / 检索 ----------
class _FakeRow:
    def __init__(self, rid, vec, doc="d1", heading="h", content="c"):
        self.id = rid
        self.embedding = vec
        self.document_id = doc
        self.heading_path = heading
        self.content = content
        self.embed_model = "m"


@pytest.mark.asyncio
async def test_retriever_topk_and_threshold():
    from app.services.rag import Retriever, encode_vector

    Retriever.invalidate()
    rows = [
        _FakeRow(1, encode_vector([1.0, 0.0, 0.0])),
        _FakeRow(2, encode_vector([0.0, 1.0, 0.0])),
        _FakeRow(3, encode_vector([0.9, 0.1, 0.0])),
    ]

    class _L:
        async def embed(self, texts):
            return [[1.0, 0.0, 0.0] for _ in texts]

    hits = await Retriever.search(_L(), rows, "query", top_k=2, min_score=0.3)
    assert [h["chunk_id"] for h in hits] == [1, 3]
    assert hits[0]["score"] > 0.99

    hits_none = await Retriever.search(_L(), [], "q", top_k=2, min_score=0.3)
    assert hits_none == []
    Retriever.invalidate()


def test_encode_decode_vector():
    from app.services.rag import decode_vector, encode_vector

    blob = encode_vector([3.0, 4.0])
    arr = decode_vector(blob)
    assert arr.dtype == np.float32
    assert abs(float(np.linalg.norm(arr)) - 1.0) < 1e-5


@pytest.mark.asyncio
async def test_llm_pick_parses_and_orders():
    from app.services.rag import llm_pick

    rows = [
        _FakeRow(101, b"", heading="指针", content="指针是存放内存地址的变量"),
        _FakeRow(102, b"", heading="闭包", content="闭包是函数与其词法环境的组合"),
        _FakeRow(103, b"", heading="HTTP", content="HTTP 是超文本传输协议"),
    ]

    class _L:
        async def chat(self, messages, model=None, temperature=0.7, max_tokens=1024, json_mode=False):
            assert "闭包" in messages[0]["content"]
            return "相关片段：2, 3"

    hits = await llm_pick(_L(), rows, "什么是闭包", top_k=2)
    assert [h["chunk_id"] for h in hits] == [102, 103]
    assert hits[0]["score"] > hits[1]["score"]


@pytest.mark.asyncio
async def test_smart_search_mode_switch(monkeypatch):
    from app.services import dbconfig
    from app.services.rag import Retriever, encode_vector, smart_search

    Retriever.invalidate()
    rows = [
        _FakeRow(1, encode_vector([1.0, 0.0]), content="a"),
        _FakeRow(2, encode_vector([0.0, 1.0]), content="b"),
    ]

    class _L:
        async def chat(self, messages, **kw):
            return "1"
        async def embed(self, texts):
            return [[1.0, 0.0] for _ in texts]

    monkeypatch.setattr(dbconfig, "_cache", {"kb_retrieval_mode": "llm"})
    hits = await smart_search(_L(), rows, "q", top_k=1, min_score=0.3)
    assert [h["chunk_id"] for h in hits] == [1]  # LLM 挑选路径

    monkeypatch.setattr(dbconfig, "_cache", {"kb_retrieval_mode": "embedding"})
    hits = await smart_search(_L(), rows, "q", top_k=1, min_score=0.3)
    assert hits[0]["chunk_id"] == 1  # 向量检索路径（query 与第 1 块同向）
    Retriever.invalidate()


# ---------- 安全 ----------
def test_asr_ws_endpoint_override(monkeypatch):
    from dashscope.common import env as ds_env

    from app.services import asr as asr_mod
    from app.services import dbconfig

    class _DS:
        base_websocket_api_url = "wss://dashscope.aliyuncs.com/api-ws/v1/inference"

    ds = _DS()

    monkeypatch.setattr(dbconfig, "_cache", {"dashscope_base_url": "wss://gw.example.com/api-ws/v1/inference"})
    asr_mod._apply_ws_endpoint(ds)
    assert ds.base_websocket_api_url == "wss://gw.example.com/api-ws/v1/inference"

    monkeypatch.setattr(dbconfig, "_cache", {})
    asr_mod._apply_ws_endpoint(ds)
    assert ds.base_websocket_api_url == ds_env.base_websocket_api_url  # 留空回落 SDK 默认

    monkeypatch.setattr(dbconfig, "_cache", {"dashscope_base_url": "  "})
    asr_mod._apply_ws_endpoint(ds)
    assert ds.base_websocket_api_url == ds_env.base_websocket_api_url  # 空白等同留空


# ---------- 语音识别（REST 模式） ----------
def test_rms_and_segmenter():
    import struct

    from app.services.asr import _Segmenter, _rms

    assert _rms(b"\x00\x00" * 10) == 0.0
    loud = struct.pack("<800h", *([8000] * 800))  # 50ms 大音量帧（RMS=8000）
    quiet = b"\x00\x00" * 800

    seg = _Segmenter()
    outs = []
    for _ in range(6):  # 0.3s 语音
        outs += seg.feed(loud)
    assert outs == []  # 未满最短段长
    for _ in range(18):  # +0.9s 静音 → 触发切段
        outs += seg.feed(quiet)
    assert len(outs) == 1
    chunk, begin_ms, end_ms = outs[0]
    assert end_ms == 1100 and begin_ms == 0  # 静音累计至 0.8s 的那帧触发切段

    seg2 = _Segmenter()
    seg2.feed(quiet)  # 0.05s 噪声
    assert seg2.flush() == []  # 不足最短段长，丢弃

    seg3 = _Segmenter()
    outs3 = []
    for _ in range(10):  # 0.5s
        outs3 += seg3.feed(quiet)
    for _ in range(8):  # +0.4s 静音 → 静音累计 0.9s 触发切段
        outs3 += seg3.feed(quiet)
    assert outs3 == []  # 纯静音段丢弃：不发转写请求，避免"嗯"刷屏


def test_is_filler():
    from app.services.asr import _is_filler

    assert _is_filler("嗯。")
    assert _is_filler("呃，嗯……啊")
    assert not _is_filler("嗯，我最熟悉的是 Python")
    assert not _is_filler("内存管理与指针")
    assert not _is_filler("")


def test_asr_provider_factory(monkeypatch):
    from app.services import asr as asr_mod
    from app.services import dbconfig

    monkeypatch.setattr(dbconfig, "_cache", {"asr_provider": "rest"})
    assert isinstance(asr_mod.create_asr(loop=None, out_queue=None), asr_mod.RestTranscriber)
    monkeypatch.setattr(dbconfig, "_cache", {})
    assert isinstance(asr_mod.create_asr(loop=None, out_queue=None), asr_mod.ASRWorker)


def _rt_with_loop(monkeypatch, transcribe):
    """构造带独立事件循环的 RestTranscriber，stub 掉真实转写调用。"""
    import asyncio
    import threading

    from app.services.asr import RestTranscriber

    loop = asyncio.new_event_loop()
    threading.Thread(target=loop.run_forever, daemon=True).start()
    rt = RestTranscriber(loop=loop, out_queue=asyncio.Queue())
    monkeypatch.setattr(rt, "_transcribe_one", transcribe)
    return rt, loop


def _drain(loop, q):
    import asyncio

    async def _collect():
        evs = []
        while not q.empty():
            evs.append(await q.get())
        return evs

    return asyncio.run_coroutine_threadsafe(_collect(), loop).result(timeout=5)


def test_handle_partial(monkeypatch):
    from app.services.asr import EV_ERROR, EV_PARTIAL, RestTranscriber

    rt, loop = _rt_with_loop(monkeypatch, lambda wav: "我熟悉的是分布式存储")
    assert rt._handle_partial([b"\x00\x00" * 100]) is True
    evs = _drain(loop, rt.out_queue)
    assert any(e.type == EV_PARTIAL and "分布式存储" in e.text for e in evs)

    rt2, loop2 = _rt_with_loop(monkeypatch, lambda wav: "嗯。")
    assert rt2._handle_partial([b"\x00\x00" * 100]) is True
    assert all(e.type != EV_PARTIAL for e in _drain(loop2, rt2.out_queue))  # 填充词预览不上屏

    def _fatal(wav):
        rt3._fatal = True
        raise RuntimeError("转写鉴权失败（401）")

    rt3, loop3 = _rt_with_loop(monkeypatch, _fatal)
    assert rt3._handle_partial([b"\x00\x00" * 100]) is False
    assert any(e.type == EV_ERROR for e in _drain(loop3, rt3.out_queue))
    for lp in (loop, loop2, loop3):
        lp.call_soon_threadsafe(lp.stop)


def test_password_and_jwt():
    from app.security import create_access_token, decode_token, hash_password, verify_password

    h = hash_password("secret123")
    assert verify_password("secret123", h)
    assert not verify_password("wrong", h)

    token = create_access_token("uid1", True)
    payload = decode_token(token)
    assert payload["sub"] == "uid1"
    assert payload["adm"] is True


# ---------- LLM JSON 容错 ----------
def test_parse_json_loose():
    from app.services.llm import parse_json_loose

    assert parse_json_loose('{"a": 1}') == {"a": 1}
    assert parse_json_loose('```json\n{"a": 2}\n```') == {"a": 2}
    assert parse_json_loose('前置说明 {"a": {"b": 3}} 后缀') == {"a": {"b": 3}}
    with pytest.raises(ValueError):
        parse_json_loose("完全不是JSON")
