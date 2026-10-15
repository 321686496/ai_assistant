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


# ---------- 安全 ----------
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
