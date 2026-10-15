"""知识库：上传/列表/删除/重建索引。"""
import logging

from fastapi import APIRouter, Depends, HTTPException, UploadFile
from sqlalchemy import delete, select
from sqlalchemy.ext.asyncio import AsyncSession

from ..db import get_db
from ..deps import get_current_user
from ..models import KbChunk, KbDocument, User
from ..services import dbconfig
from ..services.llm import LLMService
from ..services.rag import MAX_FILE_BYTES, PARSERS, Retriever, parse_document
from ..services.rag import embed_texts

logger = logging.getLogger("kb")
router = APIRouter(prefix="/api/kb", tags=["kb"])


@router.get("/documents")
async def list_documents(user: User = Depends(get_current_user), db: AsyncSession = Depends(get_db)):
    rows = (await db.execute(
        select(KbDocument).where(KbDocument.user_id == user.id).order_by(KbDocument.created_at.desc())
    )).scalars().all()
    return [
        {
            "id": d.id, "filename": d.filename, "file_type": d.file_type,
            "size_bytes": d.size_bytes, "chunk_count": d.chunk_count,
            "status": d.status, "error": d.error, "created_at": d.created_at,
        }
        for d in rows
    ]


@router.get("/mode")
async def retrieval_mode(_user: User = Depends(get_current_user)):
    """当前知识库检索模式（前端展示用）。"""
    return {"mode": dbconfig.cfg("kb_retrieval_mode")}


@router.post("/documents")
async def upload(file: UploadFile, user: User = Depends(get_current_user), db: AsyncSession = Depends(get_db)):
    filename = file.filename or "unnamed"
    ext = ("." + filename.rsplit(".", 1)[-1].lower()) if "." in filename else ""
    if ext not in PARSERS:
        raise HTTPException(status_code=400, detail=f"仅支持 {'、'.join(sorted(PARSERS))} 格式")

    data = await file.read()
    if len(data) > MAX_FILE_BYTES:
        raise HTTPException(status_code=413, detail="文件超过 10MB 限制")
    if not data:
        raise HTTPException(status_code=400, detail="文件为空")

    doc = KbDocument(user_id=user.id, filename=filename, file_type=ext.lstrip("."), size_bytes=len(data))
    db.add(doc)
    await db.commit()

    try:
        chunks = parse_document(filename, data)
        if dbconfig.cfg("kb_retrieval_mode") == "llm":
            # LLM 检索模式：不依赖 Embedding，仅存文本片段
            for i, c in enumerate(chunks):
                db.add(KbChunk(
                    document_id=doc.id, chunk_index=i, content=c.content,
                    heading_path=c.heading_path, embedding=b"", dim=0, embed_model="llm-mode",
                ))
        else:
            texts = [f"{c.heading_path}\n{c.content}" if c.heading_path else c.content for c in chunks]
            vectors = await embed_texts(LLMService(), texts)
            for i, (c, vec) in enumerate(zip(chunks, vectors)):
                db.add(KbChunk(
                    document_id=doc.id, chunk_index=i, content=c.content,
                    heading_path=c.heading_path, embedding=vec,
                    dim=len(vec), embed_model=dbconfig.cfg("embedding_model"),
                ))
        doc.chunk_count = len(chunks)
        doc.status = "ready"
        await db.commit()
        Retriever.invalidate()
        logger.info("kb doc ingested: %s chunks=%d", filename, len(chunks))
        return {"id": doc.id, "chunk_count": len(chunks), "status": "ready"}
    except Exception as e:  # noqa: BLE001
        doc.status = "failed"
        doc.error = str(e)[:500]
        await db.commit()
        raise HTTPException(status_code=400, detail=f"文档处理失败：{e}") from e


@router.delete("/documents/{doc_id}")
async def remove(doc_id: str, user: User = Depends(get_current_user), db: AsyncSession = Depends(get_db)):
    doc = (await db.execute(
        select(KbDocument).where(KbDocument.id == doc_id, KbDocument.user_id == user.id)
    )).scalar_one_or_none()
    if doc is None:
        raise HTTPException(status_code=404, detail="文档不存在")
    await db.execute(delete(KbChunk).where(KbChunk.document_id == doc.id))
    await db.execute(delete(KbDocument).where(KbDocument.id == doc.id))
    await db.commit()
    Retriever.invalidate()
    return {"ok": True}


@router.post("/reindex")
async def reindex(user: User = Depends(get_current_user), db: AsyncSession = Depends(get_db)):
    """用当前 EMBEDDING_MODEL 重建所有文档向量。"""
    if dbconfig.cfg("kb_retrieval_mode") == "llm":
        # LLM 检索模式不使用向量，重建无意义
        return {"ok": 0, "failed": 0, "skipped": "当前为 LLM 检索模式，无需重建向量"}
    docs = (await db.execute(select(KbDocument).where(KbDocument.user_id == user.id))).scalars().all()
    llm = LLMService()
    ok, failed = 0, 0
    for doc in docs:
        try:
            chunks = (await db.execute(
                select(KbChunk).where(KbChunk.document_id == doc.id).order_by(KbChunk.chunk_index)
            )).scalars().all()
            if not chunks:
                continue
            texts = [f"{c.heading_path}\n{c.content}" if c.heading_path else c.content for c in chunks]
            vectors = await embed_texts(llm, texts)
            await db.execute(delete(KbChunk).where(KbChunk.document_id == doc.id))
            for i, (c, vec) in enumerate(zip(chunks, vectors)):
                db.add(KbChunk(
                    document_id=doc.id, chunk_index=i, content=c.content,
                    heading_path=c.heading_path, embedding=vec,
                    dim=len(vec), embed_model=dbconfig.cfg("embedding_model"),
                ))
            doc.chunk_count = len(chunks)
            doc.status = "ready"
            doc.error = ""
            ok += 1
        except Exception as e:  # noqa: BLE001
            logger.exception("reindex doc failed: %s", doc.filename)
            doc.status = "failed"
            doc.error = str(e)[:500]
            failed += 1
    await db.commit()
    Retriever.invalidate()
    return {"ok": ok, "failed": failed}
