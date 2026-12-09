"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { asArray, asRecord, del, get, post } from "@/lib/api";
import { showToast } from "../components/Toast";
import { Shell } from "../components/Shell";

interface Doc {
  id: string;
  filename: string;
  file_type: string;
  size_bytes: number;
  chunk_count: number;
  status: string;
  error: string;
  created_at: number;
}

interface SearchHit {
  id: string;
  title: string;
  snippet: string;
  score: number;
}

function normalizeDocs(raw: unknown): Doc[] {
  const source = Array.isArray(raw) ? raw : asArray(asRecord(raw).items ?? asRecord(raw).documents ?? []);
  return source.map((item) => ({
    id: String(item.id ?? item.documentId ?? ""),
    filename: String(item.filename ?? item.name ?? item.title ?? "未命名文档"),
    file_type: String(item.fileType ?? item.file_type ?? ""),
    size_bytes: Number(item.sizeBytes ?? item.size_bytes ?? item.size ?? 0) || 0,
    chunk_count: Number(item.chunkCount ?? item.chunk_count ?? 0) || 0,
    status: String(item.status ?? "ready").toLowerCase(),
    error: String(item.error ?? ""),
    created_at: normalizeCreatedAt(item.createdAt ?? item.created_at),
  }));
}

function normalizeCreatedAt(value: unknown): number {
  if (typeof value === "number") return value > 1e12 ? Math.floor(value / 1000) : value;
  if (typeof value === "string") {
    const parsed = Date.parse(value);
    return Number.isNaN(parsed) ? 0 : Math.floor(parsed / 1000);
  }
  return 0;
}

function normalizeHits(raw: unknown): SearchHit[] {
  const record = asRecord(raw);
  const source = Array.isArray(raw) ? raw : asArray(record.hits ?? record.results ?? record.items ?? []);
  return source.map((item, index) => ({
    id: String(item.id ?? item.documentId ?? item.document_id ?? index) + `#${index}`,
    title: String(
      item.documentName ?? item.document_name ?? item.heading ?? item.title ?? item.filename ?? "知识库片段",
    ),
    snippet: String(item.snippet ?? item.content ?? item.text ?? ""),
    score: Number(item.score ?? item.similarity ?? 0) || 0,
  }));
}

function KbContent() {
  const [docs, setDocs] = useState<Doc[]>([]);
  const [busy, setBusy] = useState(false);
  const [mode, setMode] = useState("");
  const [query, setQuery] = useState("");
  const [hits, setHits] = useState<SearchHit[] | null>(null);
  const [searching, setSearching] = useState(false);
  const fileRef = useRef<HTMLInputElement>(null);

  const load = useCallback(() => {
    get<unknown>("/knowledge/documents")
      .then((raw) => setDocs(normalizeDocs(raw)))
      .catch((e) => showToast((e as Error).message, true));
    get<unknown>("/knowledge/mode")
      .then((raw) => setMode(String(asRecord(raw).mode ?? "")))
      .catch(() => {});
  }, []);

  useEffect(load, [load]);

  async function upload() {
    const file = fileRef.current?.files?.[0];
    if (!file) return;
    setBusy(true);
    const form = new FormData();
    form.append("file", file);
    try {
      const raw = await post<unknown>("/knowledge/documents", form);
      const chunkCount = Number(asRecord(raw).chunk_count ?? asRecord(raw).chunkCount ?? 0);
      showToast(chunkCount ? `上传成功，切分 ${chunkCount} 个片段` : "上传成功");
      if (fileRef.current) fileRef.current.value = "";
      load();
    } catch (e) {
      showToast((e as Error).message, true);
    } finally {
      setBusy(false);
    }
  }

  async function removeDoc(id: string) {
    try {
      await del(`/knowledge/documents/${id}`);
      load();
    } catch (e) {
      showToast((e as Error).message, true);
    }
  }

  async function reindex() {
    setBusy(true);
    try {
      const raw = await post<unknown>("/knowledge/reindex");
      const count = Number(asRecord(raw).reindexed ?? 0);
      showToast(count ? `已触发重建索引（${count} 个文档）` : "暂无可重建的文档");
      load();
    } catch (e) {
      showToast((e as Error).message, true);
    } finally {
      setBusy(false);
    }
  }

  async function search() {
    const text = query.trim();
    if (!text) return;
    setSearching(true);
    try {
      const raw = await post<unknown>("/knowledge/search", { query: text, topK: 5 });
      setHits(normalizeHits(raw));
    } catch (e) {
      showToast((e as Error).message, true);
    } finally {
      setSearching(false);
    }
  }

  return (
    <div className="page">
      <div className="section-title" style={{ marginTop: 0 }}>知识库</div>
      <p className="hint">
        上传你的面试方法论 / 高分回答模板（支持 txt、md、pdf、docx，10MB 以内）。
        AI 的实时参考回答与复盘评分都会优先参考这里的内容。
        {mode && (
          <>
            {" "}当前检索模式：
            <b style={{ color: "var(--text)" }}>
              {mode === "keyword" ? "关键词检索" : mode === "vector" ? "向量检索" : "自动（向量优先）"}
            </b>
            ，可在管理后台切换。
          </>
        )}
      </p>
      <div style={{ display: "flex", gap: 10, alignItems: "center", margin: "14px 0" }}>
        <input type="file" accept=".txt,.md,.pdf,.docx" ref={fileRef} style={{ maxWidth: 320 }} />
        <button onClick={upload} disabled={busy}>{busy ? "处理中…" : "上传"}</button>
        <div style={{ flex: 1 }} />
        <button className="ghost" onClick={reindex} disabled={busy}>重建索引</button>
      </div>

      <div style={{ display: "flex", gap: 10, alignItems: "center", margin: "0 0 14px" }}>
        <input
          placeholder="检索知识库，例如：如何回答项目难点"
          value={query}
          onChange={(e) => setQuery(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === "Enter") search();
          }}
          style={{ maxWidth: 360 }}
        />
        <button className="ghost" onClick={search} disabled={searching}>{searching ? "检索中…" : "检索"}</button>
      </div>

      {hits !== null && (
        <div className="card" style={{ marginBottom: 14 }}>
          <div className="section-title" style={{ marginTop: 0 }}>检索结果</div>
          {hits.length === 0 && <div className="hint">没有命中相关片段</div>}
          {hits.map((hit) => (
            <div className="list-item" key={hit.id}>
              <div>
                <div className="t">{hit.title}</div>
                <div className="meta">{hit.snippet}</div>
              </div>
              {hit.score > 0 && <span className="badge">{hit.score.toFixed(2)}</span>}
            </div>
          ))}
        </div>
      )}

      <div className="card" style={{ padding: 0 }}>
        {docs.length === 0 && <div className="empty">还没有文档，上传第一份面试攻略吧</div>}
        {docs.map((d) => (
          <div className="list-item" key={d.id}>
            <div>
              <div className="t">{d.filename}</div>
              <div className="meta">
                {(d.size_bytes / 1024).toFixed(1)} KB · {d.chunk_count} 个片段 ·{" "}
                {d.created_at ? new Date(d.created_at * 1000).toLocaleDateString("zh-CN") : "—"}
                {d.error && <span style={{ color: "var(--red)" }}> · {d.error}</span>}
              </div>
            </div>
            <div style={{ display: "flex", gap: 8, alignItems: "center" }}>
              <span className={`badge ${d.status === "ready" ? "green" : d.status === "failed" ? "red" : "amber"}`}>
                {d.status === "ready" ? "已生效" : d.status === "failed" ? "失败" : "处理中"}
              </span>
              <button className="ghost" onClick={() => removeDoc(d.id)}>删除</button>
            </div>
          </div>
        ))}
      </div>
    </div>
  );
}

export default function KbPage() {
  return (
    <Shell>
      <KbContent />
    </Shell>
  );
}
