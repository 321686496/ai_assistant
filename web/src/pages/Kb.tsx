import { useCallback, useEffect, useRef, useState } from "react";
import { del, get, post } from "../api/client";
import { showToast } from "../App";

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

export default function Kb() {
  const [docs, setDocs] = useState<Doc[]>([]);
  const [busy, setBusy] = useState(false);
  const [mode, setMode] = useState<string>("");
  const fileRef = useRef<HTMLInputElement>(null);

  const load = useCallback(() => {
    get<Doc[]>("/api/kb/documents").then(setDocs).catch((e) => showToast((e as Error).message, true));
    get<{ mode: string }>("/api/kb/mode").then((r) => setMode(r.mode)).catch(() => {});
  }, []);
  useEffect(load, [load]);

  async function upload() {
    const f = fileRef.current?.files?.[0];
    if (!f) return;
    setBusy(true);
    const form = new FormData();
    form.append("file", f);
    try {
      const r = await post<{ chunk_count: number }>("/api/kb/documents", form);
      showToast(`上传成功，切分 ${r.chunk_count} 个片段`);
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
      await del(`/api/kb/documents/${id}`);
      load();
    } catch (e) {
      showToast((e as Error).message, true);
    }
  }

  async function reindex() {
    setBusy(true);
    try {
      const r = await post<{ ok: number; failed: number; skipped?: string }>("/api/kb/reindex");
      if (r.skipped) {
        showToast(r.skipped);
      } else {
        showToast(`重建完成：成功 ${r.ok} 个${r.failed ? `，失败 ${r.failed} 个` : ""}`);
      }
      load();
    } catch (e) {
      showToast((e as Error).message, true);
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="page">
      <div className="section-title" style={{ marginTop: 0 }}>知识库</div>
      <p className="hint">
        上传你的面试方法论 / 高分回答模板（支持 txt、md、pdf、docx，10MB 以内）。
        AI 的实时参考回答与复盘评分都会优先参考这里的内容。
        {mode && <> 当前检索模式：<b style={{ color: "var(--text)" }}>{mode === "llm" ? "大模型挑选（无需 Embedding 服务）" : "向量检索"}</b>，可在管理后台切换。</>}
      </p>
      <div style={{ display: "flex", gap: 10, alignItems: "center", margin: "14px 0" }}>
        <input type="file" accept=".txt,.md,.pdf,.docx" ref={fileRef} style={{ maxWidth: 320 }} />
        <button onClick={upload} disabled={busy}>{busy ? "处理中…" : "上传"}</button>
        <div style={{ flex: 1 }} />
        <button className="ghost" onClick={reindex} disabled={busy}>重建索引</button>
      </div>
      <div className="card" style={{ padding: 0 }}>
        {docs.length === 0 && <div className="empty">还没有文档，上传第一份面试攻略吧</div>}
        {docs.map((d) => (
          <div className="list-item" key={d.id}>
            <div>
              <div className="t">{d.filename}</div>
              <div className="meta">
                {(d.size_bytes / 1024).toFixed(1)} KB · {d.chunk_count} 个片段 ·{" "}
                {new Date(d.created_at * 1000).toLocaleDateString("zh-CN")}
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
