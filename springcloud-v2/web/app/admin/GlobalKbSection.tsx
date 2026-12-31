"use client";

/**
 * 全局知识库管理：上传行业专业知识/面试官资料，全员面试检索可见。
 */
import { useCallback, useEffect, useRef, useState } from "react";
import { asArray, asRecord, del, get, post } from "@/lib/api";
import { showToast } from "../components/Toast";

interface GlobalDoc {
  id: string;
  filename: string;
  fileType: string;
  sizeBytes: number;
  chunkCount: number;
  status: string;
  error: string;
  createdAt: number;
}

function fmtSize(bytes: number): string {
  if (bytes >= 1024 * 1024) return `${(bytes / 1024 / 1024).toFixed(1)} MB`;
  return `${Math.max(1, Math.round(bytes / 1024))} KB`;
}

const STATUS_TEXT: Record<string, string> = {
  PROCESSING: "解析中", INDEXING: "索引中", READY: "就绪", FAILED: "失败",
};

export default function GlobalKbSection({ canWrite }: { canWrite: boolean }) {
  const [docs, setDocs] = useState<GlobalDoc[]>([]);
  const [uploading, setUploading] = useState(false);
  const fileRef = useRef<HTMLInputElement>(null);

  const reload = useCallback(() => {
    get<unknown>("/knowledge/admin/documents")
      .then((raw) => {
        const items = asArray(asRecord(raw).items ?? raw);
        setDocs(items.map((item) => ({
          id: String(item.id ?? ""),
          filename: String(item.filename ?? ""),
          fileType: String(item.fileType ?? item.file_type ?? ""),
          sizeBytes: Number(item.sizeBytes ?? item.size_bytes ?? 0) || 0,
          chunkCount: Number(item.chunkCount ?? item.chunk_count ?? 0) || 0,
          status: String(item.status ?? ""),
          error: String(item.error ?? ""),
          createdAt: Number(item.createdAt ?? item.created_at ?? 0) || 0,
        })));
      })
      .catch((e) => showToast((e as Error).message, true));
  }, []);

  useEffect(() => {
    reload();
    // 解析/索引异步进行，10s 轮询刷新状态
    const timer = setInterval(reload, 10_000);
    return () => clearInterval(timer);
  }, [reload]);

  async function upload(file: File) {
    setUploading(true);
    try {
      const form = new FormData();
      form.append("file", file);
      // lib/api 的 post 原生支持 FormData（不加 JSON Content-Type，自动带 Bearer 鉴权头）
      await post("/knowledge/admin/documents", form);
      showToast("已上传，解析索引中…");
      reload();
    } catch (e) {
      showToast((e as Error).message, true);
    } finally {
      setUploading(false);
      if (fileRef.current) fileRef.current.value = "";
    }
  }

  async function remove(doc: GlobalDoc) {
    if (!window.confirm(`确定删除全局文档「${doc.filename}」？删除后所有用户检索不再命中`)) return;
    try {
      await del(`/knowledge/admin/documents/${doc.id}`);
      showToast("已删除");
      reload();
    } catch (e) {
      showToast((e as Error).message, true);
    }
  }

  return (
    <>
      <div className="section-title">全局知识库</div>
      {canWrite && <div className="card" style={{ marginTop: 12 }}>
        <div className="hint" style={{ marginBottom: 12 }}>
          上传行业专业知识、面试官专业度资料（txt/md/pdf/docx，≤20MB）。内容将向量入库，
          所有用户的面试助手检索与复盘都会参考；仅管理员可管理。
        </div>
        <input
          ref={fileRef}
          type="file"
          accept=".txt,.md,.markdown,.pdf,.docx"
          style={{ display: "none" }}
          onChange={(e) => e.target.files?.[0] && upload(e.target.files[0])}
        />
        <button className="btn-sm" disabled={uploading} onClick={() => fileRef.current?.click()}>
          {uploading ? "上传中…" : "上传文件"}
        </button>
      </div>}
      {docs.map((doc) => (
        <div key={doc.id} className="card" style={{ marginTop: 12 }}>
          <div style={{ display: "flex", justifyContent: "space-between" }}>
            <strong>{doc.filename}</strong>
            <span className={`badge ${doc.status === "READY" ? "green" : doc.status === "FAILED" ? "red" : ""}`}>
              {STATUS_TEXT[doc.status] ?? doc.status}
            </span>
          </div>
          <div className="hint" style={{ marginTop: 6 }}>
            {fmtSize(doc.sizeBytes)} · {doc.chunkCount} 个分块 · {doc.error && <span style={{ color: "var(--red)" }}>{doc.error}</span>}
          </div>
          {canWrite && <div style={{ marginTop: 10 }}>
            <button className="btn-sm" onClick={() => remove(doc)}>删除</button>
          </div>}
        </div>
      ))}
      {docs.length === 0 && <div className="hint" style={{ marginTop: 12 }}>暂无全局文档</div>}
    </>
  );
}
