"""RAG：文档解析 → 切分 → embedding → SQLite 存取 → numpy 余弦检索。"""
import base64
import io
import logging
import re
from dataclasses import dataclass

import numpy as np

from ..config import get_settings
from .llm import LLMService

logger = logging.getLogger("rag")

CHUNK_SIZE = 500
CHUNK_OVERLAP = 80

PARSERS = {".txt", ".md", ".pdf", ".docx"}
MAX_FILE_BYTES = 10 * 1024 * 1024


@dataclass
class Chunk:
    content: str
    heading_path: str


# ---------- 解析 ----------
def parse_document(filename: str, data: bytes) -> list[Chunk]:
    """返回带标题路径的文本块列表。抛 ValueError 表示不支持的格式/内容。"""
    name = filename.lower()
    if name.endswith(".pdf"):
        text_pages = _parse_pdf(data)
    elif name.endswith(".docx"):
        text_pages = [_parse_docx(data)]
    elif name.endswith((".txt", ".md")):
        text_pages = [data.decode("utf-8", errors="replace")]
    else:
        raise ValueError(f"不支持的文件格式，仅支持 {'/'.join(sorted(PARSERS))}")

    chunks: list[Chunk] = []
    for page_text in text_pages:
        chunks.extend(_split_by_heading(page_text))
    if not chunks:
        raise ValueError("文档解析后没有可用文本")
    return chunks


def _parse_pdf(data: bytes) -> list[str]:
    from pypdf import PdfReader

    reader = PdfReader(io.BytesIO(data))
    pages = []
    for page in reader.pages:
        t = page.extract_text() or ""
        if t.strip():
            pages.append(t)
    if not pages:
        raise ValueError("PDF 中没有可提取的文本（可能是扫描件）")
    return pages


def _parse_docx(data: bytes) -> str:
    import docx

    doc = docx.Document(io.BytesIO(data))
    lines = []
    for para in doc.paragraphs:
        style = (para.style.name if para.style else "").lower()
        text = para.text.strip()
        if not text:
            continue
        if style.startswith("heading"):
            try:
                level = int(style.replace("heading", "").strip() or "1")
            except ValueError:
                level = 1
            lines.append("#" * level + " " + text)
        else:
            lines.append(text)
    return "\n".join(lines)


# ---------- 切分 ----------
_HEADING_RE = re.compile(r"^(#{1,6})\s+(.+)$")


def _split_by_heading(text: str) -> list[Chunk]:
    """按 Markdown 标题分段落组，段落内滑窗切分为 chunk。"""
    chunks: list[Chunk] = []
    heading_stack: list[tuple[int, str]] = []
    buffer: list[str] = []

    def heading_path() -> str:
        return " > ".join(t for _, t in heading_stack)

    def flush() -> None:
        if not buffer:
            return
        body = "\n".join(buffer).strip()
        buffer.clear()
        if not body:
            return
        for piece in _sliding_window(body):
            chunks.append(Chunk(content=piece, heading_path=heading_path()))

    for line in text.splitlines():
        m = _HEADING_RE.match(line.strip())
        if m:
            flush()
            level = len(m.group(1))
            title = m.group(2).strip()
            while heading_stack and heading_stack[-1][0] >= level:
                heading_stack.pop()
            heading_stack.append((level, title))
        else:
            buffer.append(line)
            # 空行结尾且缓冲超过 chunk 尺寸时提前落块，避免超大段落
            if sum(len(x) for x in buffer) >= CHUNK_SIZE * 2:
                flush()
    flush()
    return chunks


def _sliding_window(text: str) -> list[str]:
    """段落内滑窗：约 500 字/块，80 字重叠，尽量在句子边界切。"""
    if len(text) <= CHUNK_SIZE:
        return [text]
    pieces = []
    start = 0
    while start < len(text):
        end = min(start + CHUNK_SIZE, len(text))
        if end < len(text):
            # 回退到最近的句末标点
            for punct in ("。", "！", "？", ".", "!", "?", "\n"):
                idx = text.rfind(punct, start + int(CHUNK_SIZE * 0.6), end)
                if idx != -1:
                    end = idx + 1
                    break
        piece = text[start:end].strip()
        if piece:
            pieces.append(piece)
        if end >= len(text):
            break
        start = max(end - CHUNK_OVERLAP, start + 1)
    return pieces


# ---------- embedding / 检索 ----------
def encode_vector(vec: list[float]) -> bytes:
    arr = np.asarray(vec, dtype=np.float32)
    norm = float(np.linalg.norm(arr))
    if norm > 0:
        arr = arr / norm
    return arr.tobytes()


def decode_vector(blob: bytes) -> np.ndarray:
    return np.frombuffer(blob, dtype=np.float32)


async def embed_texts(llm: LLMService, texts: list[str]) -> list[bytes]:
    vecs = await llm.embed(texts)
    return [encode_vector(v) for v in vecs]


class Retriever:
    """内存矩阵余弦检索。数据变更后调用 invalidate()。"""

    _cache: dict[str, tuple[np.ndarray, list[int]]] = {}  # embed_model -> (matrix, chunk_ids)
    _model_key: str = ""

    @classmethod
    def model_key(cls) -> str:
        return get_settings().embedding_model

    @classmethod
    def invalidate(cls) -> None:
        cls._cache.pop(cls.model_key(), None)

    @classmethod
    async def load(cls, rows: list) -> tuple[np.ndarray, list[int]]:
        """rows: KbChunk ORM 对象列表（已按 embed_model 过滤）。"""
        key = cls.model_key()
        cached = cls._cache.get(key)
        if cached is not None:
            return cached
        if not rows:
            empty = np.zeros((0, 1), dtype=np.float32)
            cls._cache[key] = (empty, [])
            return empty, []
        ids = [r.id for r in rows]
        mat = np.stack([decode_vector(r.embedding) for r in rows]).astype(np.float32)
        norms = np.linalg.norm(mat, axis=1, keepdims=True)
        norms[norms == 0] = 1.0
        mat = mat / norms
        cls._cache[key] = (mat, ids)
        return mat, ids

    @classmethod
    async def search(cls, llm: LLMService, rows: list, query: str, top_k: int, min_score: float) -> list[dict]:
        if not rows:
            return []
        mat, ids = await cls.load(rows)
        if mat.size == 0:
            return []
        qv = np.asarray((await llm.embed([query]))[0], dtype=np.float32)
        qn = float(np.linalg.norm(qv))
        if qn == 0:
            return []
        scores = mat @ (qv / qn)
        order = np.argsort(-scores)[: top_k * 2]
        results = []
        row_by_id = {r.id: r for r in rows}
        for i in order:
            score = float(scores[i])
            if score < min_score or len(results) >= top_k:
                break
            row = row_by_id[ids[i]]
            results.append({
                "chunk_id": row.id,
                "document_id": row.document_id,
                "content": row.content,
                "heading_path": row.heading_path,
                "score": round(score, 4),
            })
        return results


__all__ = [
    "Chunk", "PARSERS", "MAX_FILE_BYTES", "parse_document", "encode_vector",
    "decode_vector", "embed_texts", "Retriever", "CHUNK_SIZE",
]
