"use client";

import { useCallback, useEffect, useRef, useState, type DragEvent } from "react";
import { asRecord, authFetch, del, get, post } from "@/lib/api";
import { errText } from "@/lib/format";
import {
  ResumeView, normalizeResume, normalizeResumes,
  newRequestId, isoTime, strOf,
} from "@/lib/career";
import { showToast } from "../components/Toast";
import { Shell } from "../components/Shell";
import { ResumeProfileCard } from "./ResumeProfileCard";
import { ResumeViewer } from "./ResumeViewer";
import styles from "./upload.module.css";

const resumeFormats = ["txt", "md", "pdf", "docx"];
const maxResumeBytes = 10 * 1024 * 1024;

function resumeFileSize(bytes: number) {
  const unit = bytes >= 1024 * 1024 ? "MB" : bytes >= 1024 ? "KB" : "B";
  const value = bytes / (unit === "MB" ? 1024 * 1024 : unit === "KB" ? 1024 : 1);
  return `${value.toLocaleString("zh-CN", { maximumFractionDigits: 1 })} ${unit}`;
}

function ResumesContent() {
  const [resumes, setResumes] = useState<ResumeView[] | null>(null);
  const [uploading, setUploading] = useState(false);
  const [analyzingId, setAnalyzingId] = useState("");
  const [expandedId, setExpandedId] = useState("");
  const [viewerResume, setViewerResume] = useState<ResumeView | null>(null);
  const [selectedFile, setSelectedFile] = useState<File | null>(null);
  const [uploadError, setUploadError] = useState("");
  const [dragging, setDragging] = useState(false);
  const fileRef = useRef<HTMLInputElement>(null);
  const dragDepth = useRef(0);
  const uploadInFlight = useRef(false);
  const uploadRequestId = useRef("");

  // 在拖拽区外松手时也不要让浏览器直接打开本地文件。
  useEffect(() => {
    function preventFileNavigation(event: globalThis.DragEvent) {
      if (event.dataTransfer?.types.includes("Files")) event.preventDefault();
      if (event.type === "drop") {
        dragDepth.current = 0;
        setDragging(false);
      }
    }
    window.addEventListener("dragover", preventFileNavigation);
    window.addEventListener("drop", preventFileNavigation);
    return () => {
      window.removeEventListener("dragover", preventFileNavigation);
      window.removeEventListener("drop", preventFileNavigation);
    };
  }, []);

  function selectFile(files: FileList) {
    if (uploadInFlight.current) return;
    const file = files[0];
    const extension = file?.name.split(".").pop()?.toLowerCase();
    const error = files.length > 1 ? "每次只能上传一份简历，请只选择一个文件。"
      : !file || !extension || !file.name.includes(".") || !resumeFormats.includes(extension)
        ? "不支持此文件格式，请选择 PDF、DOCX、TXT 或 MD 文件。"
        : file.size === 0 ? "文件为空，请选择包含简历内容的文件。"
          : file.size > maxResumeBytes ? "文件超过 10 MB，请压缩后重新选择。" : "";
    setUploadError(error);
    setSelectedFile(error ? null : file);
    uploadRequestId.current = error ? "" : newRequestId();
  }

  function handleDragEnter(event: DragEvent<HTMLElement>) {
    if (!event.dataTransfer.types.includes("Files")) return;
    event.preventDefault();
    if (uploadInFlight.current) return;
    dragDepth.current += 1;
    setDragging(true);
  }

  function handleDragLeave() {
    dragDepth.current = Math.max(0, dragDepth.current - 1);
    if (dragDepth.current === 0) setDragging(false);
  }

  function handleDrop(event: DragEvent<HTMLElement>) {
    if (!event.dataTransfer.types.includes("Files")) return;
    event.preventDefault();
    dragDepth.current = 0;
    setDragging(false);
    if (!uploadInFlight.current) selectFile(event.dataTransfer.files);
  }

  const load = useCallback(() => {
    get<unknown>("/career/resumes")
      .then((raw) => setResumes(normalizeResumes(raw)))
      .catch((e) => showToast(errText(e), true));
  }, []);
  useEffect(load, [load]);

  // 解析异步进行：存在 PROCESSING 版本时每 3 秒轮询刷新（卸载/状态变化即清理定时器）
  useEffect(() => {
    if (!(resumes ?? []).some((r) => r.status === "PROCESSING")) return;
    const timer = window.setInterval(load, 3000);
    return () => window.clearInterval(timer);
  }, [resumes, load]);

  const closeViewer = useCallback(() => {
    setViewerResume(null);
    load();
  }, [load]);

  async function upload() {
    if (!selectedFile || uploadInFlight.current) return;
    uploadInFlight.current = true;
    setUploading(true);
    setUploadError("");
    const form = new FormData();
    form.append("file", selectedFile);
    form.append("requestId", uploadRequestId.current);
    try {
      // post 内部对 FormData 跳过 Content-Type，由浏览器带 multipart 边界
      const raw = await post<unknown>("/career/resumes", form);
      const created = normalizeResume(raw);
      showToast(created.status === "PROCESSING" ? "已上传，AI 解析中…" : "上传完成");
      setSelectedFile(null);
      uploadRequestId.current = "";
      load();
      // 上传后立即打开实时查看：原文出现、阶段推进与 AI 档案生成都会自动刷新
      if (created.id) setViewerResume(created);
    } catch (e) {
      setUploadError(`上传失败：${errText(e)}。文件已保留，可重新上传。`);
    } finally {
      uploadInFlight.current = false;
      setUploading(false);
    }
  }

  async function reanalyze(r: ResumeView) {
    setAnalyzingId(r.id);
    try {
      const raw = await post<unknown>(`/career/resumes/${r.id}/analyze?requestId=${newRequestId()}`);
      const body = asRecord(raw);
      if (body.generated === true) {
        showToast("AI 档案已更新");
      } else {
        showToast(strOf(body.error, "AI 服务暂不可用，可稍后重试"), true);
      }
      load();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setAnalyzingId("");
    }
  }

  async function download(r: ResumeView) {
    try {
      const res = await authFetch(`/career/resumes/${r.id}/file`);
      const blob = await res.blob();
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = r.filename || `resume-v${r.version}`;
      document.body.appendChild(a);
      a.click();
      a.remove();
      // 延迟释放，避免部分浏览器中断尚未开始的下载
      window.setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  async function removeResume(r: ResumeView) {
    if (!window.confirm(`确定删除「${r.filename}」（v${r.version}）？有关联申请时会被拒绝`)) return;
    try {
      await del(`/career/resumes/${r.id}`);
      showToast("简历已删除");
      load();
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  return (
    <div className="page">
      <header className="page-heading">
        <h1>简历</h1>
        <p className="hint">上传简历后，AI 会生成结构化档案。点击「查看」可实时查看解析进度、抽取原文与原始文件。</p>
      </header>

      <section className={styles.upload} aria-label="上传简历">
        <div
          className={styles.dropzone}
          data-dragging={dragging && !uploading}
          onDragEnter={handleDragEnter}
          onDragLeave={handleDragLeave}
          onDragOver={(event) => {
            if (!event.dataTransfer.types.includes("Files")) return;
            event.preventDefault();
            event.dataTransfer.dropEffect = uploadInFlight.current ? "none" : "copy";
          }}
          onDrop={handleDrop}
        >
          <span className={styles.uploadIcon} aria-hidden="true">
            <svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round">
              <path d="M12 15V3m-4 4 4-4 4 4M4 14v5a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-5" />
            </svg>
          </span>
          <h2>{dragging ? "松开鼠标，添加简历" : "拖拽简历到这里"}</h2>
          <p id="resume-upload-formats" className="hint">PDF、DOCX、TXT、MD · 单个文件不超过 10 MB</p>
          <input
            hidden
            ref={fileRef}
            type="file"
            accept={resumeFormats.map((format) => `.${format}`).join(",")}
            disabled={uploading}
            onChange={(event) => {
              const files = event.currentTarget.files;
              if (files?.length) selectFile(files);
              event.currentTarget.value = "";
            }}
          />
          <button
            type="button"
            className={selectedFile ? "ghost" : undefined}
            aria-describedby="resume-upload-formats"
            onClick={() => fileRef.current?.click()}
            disabled={uploading}
          >
            {selectedFile ? "更换文件" : "选择文件"}
          </button>
        </div>
        {selectedFile && (
          <div className={styles.selection}>
            <div className={styles.fileDetails} role="status">
              <strong>{selectedFile.name}</strong>
              <span className="hint">{resumeFileSize(selectedFile.size)} · {uploading ? "正在上传" : "待上传"}</span>
            </div>
            <div className={styles.actions}>
              <button type="button" className="ghost" disabled={uploading} onClick={() => {
                setSelectedFile(null);
                setUploadError("");
                uploadRequestId.current = "";
              }}>移除</button>
              <button type="button" disabled={uploading} onClick={upload}>{uploading ? "上传中…" : "上传并解析"}</button>
            </div>
          </div>
        )}
        {uploadError && <p className={styles.error} role="alert">{uploadError}</p>}
      </section>

      <h2 className={styles.listHeading}>简历版本</h2>
      {resumes === null && <p className="hint" role="status">正在加载简历…</p>}
      {resumes !== null && resumes.length === 0 && <p className="empty" role="status">还没有简历。上传后的版本和解析状态会显示在这里。</p>}
      {(resumes ?? []).map((r) => {
        const expanded = expandedId === r.id;
        const badge = r.status === "READY" ? (r.profile ? "green" : "amber") : r.status === "FAILED" ? "red" : "amber";
        const statusText = r.status === "READY"
          ? (r.profile ? "已就绪" : "原文已就绪")
          : r.status === "FAILED"
            ? "解析失败"
            : r.stage === "ANALYZING" ? "解析中 · 生成档案" : "解析中 · 提取文本";
        return (
          <article className="card" key={r.id} style={{ padding: 16, marginTop: 12 }}>
            <div style={{ display: "flex", justifyContent: "space-between", gap: 10, flexWrap: "wrap", alignItems: "center" }}>
              <div style={{ cursor: "pointer", flex: 1, minWidth: 0 }} onClick={() => setExpandedId(expanded ? "" : r.id)}>
                <strong>{r.filename}</strong>
                <span className="badge" style={{ marginLeft: 8 }}>v{r.version}</span>
                <div className="meta">
                  {r.fileType.toUpperCase()} · 上传于 {isoTime(r.createdAt)}
                  {r.error && <span style={{ color: "var(--red)" }}> · {r.error}</span>}
                </div>
              </div>
              <div style={{ display: "flex", gap: 6, alignItems: "center", flexWrap: "wrap" }}>
                <span className={`badge ${badge}`}>{statusText}</span>
                <button className="ghost btn-sm" onClick={() => setViewerResume(r)}>
                  {r.status === "PROCESSING" ? "实时查看" : "查看"}
                </button>
                <button className="ghost btn-sm" onClick={() => download(r)}>下载</button>
                <button className="btn-sm" onClick={() => reanalyze(r)} disabled={analyzingId === r.id || r.status === "PROCESSING"}>
                  {analyzingId === r.id ? "解析中…" : r.profile ? "重新解析" : "解析档案"}
                </button>
                <button className="ghost btn-sm" onClick={() => removeResume(r)}>删除</button>
              </div>
            </div>
            {expanded && (
              r.profile
                ? <ResumeProfileCard profile={r.profile} />
                : <p className="hint" style={{ marginTop: 8 }}>
                    {r.status === "PROCESSING"
                      ? "解析中：提取文本 → 生成 AI 档案，可点击「实时查看」查看进度与原文"
                      : "暂无 AI 档案，可点击「解析档案」重试（失败不扣费或已退款）"}
                  </p>
            )}
          </article>
        );
      })}

      {viewerResume && (
        <ResumeViewer
          key={viewerResume.id}
          resumeId={viewerResume.id}
          initial={viewerResume}
          onClose={closeViewer}
          onSettled={load}
        />
      )}
    </div>
  );
}

export default function ResumesPage() {
  return (
    <Shell>
      <ResumesContent />
    </Shell>
  );
}
