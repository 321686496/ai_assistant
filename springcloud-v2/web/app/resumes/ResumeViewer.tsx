"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { authFetch, get } from "@/lib/api";
import { errText } from "@/lib/format";
import { ResumeView, isoTime, normalizeResume, strOf } from "@/lib/career";
import { showToast } from "../components/Toast";
import { ResumeProfileCard } from "./ResumeProfileCard";
import styles from "./upload.module.css";

const POLL_INTERVAL = 2000;

type TabKey = "text" | "file" | "profile";
type StepState = "done" | "active" | "failed" | "pending";
type FilePreview =
  | { kind: "pdf"; url: string }
  | { kind: "text"; text: string }
  | { kind: "unsupported" };

function initialTab(resume: ResumeView): TabKey {
  const type = strOf(resume.fileType).toLowerCase();
  if (resume.status === "PROCESSING") return "text";
  return type === "pdf" || type === "txt" || type === "md" || type === "markdown" ? "file" : "text";
}

interface ResumeViewerProps {
  resumeId: string;
  initial: ResumeView;
  onClose: () => void;
  /** 解析结束时通知列表刷新 */
  onSettled?: () => void;
}

/**
 * 简历实时查看弹窗：解析中每 2 秒轮询详情，原文、阶段与 AI 档案随解析进展实时出现；
 * 支持查看原始文件（PDF 内联 / TXT、MD 文本）与下载。
 */
export function ResumeViewer({ resumeId, initial, onClose, onSettled }: ResumeViewerProps) {
  const [detail, setDetail] = useState<ResumeView>(initial);
  const [loadingDetail, setLoadingDetail] = useState(true);
  const [detailError, setDetailError] = useState("");
  const [pollError, setPollError] = useState("");
  const [missing, setMissing] = useState(false);
  const [tab, setTab] = useState<TabKey>(() => initialTab(initial));
  const [file, setFile] = useState<FilePreview | null>(null);
  const [fileLoading, setFileLoading] = useState(false);
  const [fileError, setFileError] = useState("");
  const [fileReload, setFileReload] = useState(0);

  const closeRef = useRef<HTMLButtonElement>(null);
  const onCloseRef = useRef(onClose);
  onCloseRef.current = onClose;
  const onSettledRef = useRef(onSettled);
  onSettledRef.current = onSettled;
  const settledRef = useRef(false);

  const fetchDetail = useCallback(async (silent: boolean) => {
    try {
      const raw = await get<unknown>(`/career/resumes/${resumeId}`);
      const next = normalizeResume(raw);
      setDetail(next);
      setDetailError("");
      setPollError("");
      setMissing(false);
      if (next.status !== "PROCESSING" && !settledRef.current) {
        settledRef.current = true;
        onSettledRef.current?.();
      }
    } catch (e) {
      const status = (e as { status?: number } | null)?.status;
      const message = errText(e);
      if (status === 404) {
        setMissing(true);
        setDetailError(message);
        setPollError("");
      } else if (silent) {
        setPollError("实时刷新暂时中断，正在重试");
      } else {
        setDetailError(message);
      }
    } finally {
      setLoadingDetail(false);
    }
  }, [resumeId]);

  // 打开即拉取一次详情（列表响应不含抽取原文），随后按解析状态决定是否继续轮询
  useEffect(() => {
    void fetchDetail(false);
  }, [fetchDetail]);

  useEffect(() => {
    if (detail.status !== "PROCESSING" || missing) return;
    const timer = window.setInterval(() => {
      void fetchDetail(true);
    }, POLL_INTERVAL);
    return () => window.clearInterval(timer);
  }, [detail.status, missing, fetchDetail]);

  // 弹窗基础交互：ESC 关闭、锁定背景滚动、初始聚焦关闭按钮
  useEffect(() => {
    const previousOverflow = document.body.style.overflow;
    document.body.style.overflow = "hidden";
    function handleKeyDown(event: KeyboardEvent) {
      if (event.key === "Escape") {
        event.stopPropagation();
        onCloseRef.current();
      }
    }
    window.addEventListener("keydown", handleKeyDown);
    closeRef.current?.focus({ preventScroll: true });
    return () => {
      document.body.style.overflow = previousOverflow;
      window.removeEventListener("keydown", handleKeyDown);
    };
  }, []);

  const fileType = strOf(detail.fileType).toLowerCase();

  // 原始文件预览：通过带认证的请求取回字节，再按类型内联渲染（避免未授权直链）
  useEffect(() => {
    if (tab !== "file" || missing) return;
    let cancelled = false;
    let objectUrl = "";
    setFile(null);
    setFileError("");
    setFileLoading(true);
    (async () => {
      try {
        const res = await authFetch(`/career/resumes/${resumeId}/file`);
        const blob = await res.blob();
        if (cancelled) return;
        if (fileType === "pdf") {
          const pdfBlob = blob.type === "application/pdf" ? blob : new Blob([blob], { type: "application/pdf" });
          const url = URL.createObjectURL(pdfBlob);
          if (cancelled) {
            URL.revokeObjectURL(url);
            return;
          }
          objectUrl = url;
          setFile({ kind: "pdf", url });
        } else if (fileType === "txt" || fileType === "md" || fileType === "markdown") {
          const text = await blob.text();
          if (!cancelled) setFile({ kind: "text", text });
        } else {
          setFile({ kind: "unsupported" });
        }
      } catch (e) {
        if (!cancelled) setFileError(errText(e));
      } finally {
        if (!cancelled) setFileLoading(false);
      }
    })();
    return () => {
      cancelled = true;
      if (objectUrl) URL.revokeObjectURL(objectUrl);
    };
  }, [tab, resumeId, fileType, fileReload, missing]);

  async function download() {
    try {
      const res = await authFetch(`/career/resumes/${resumeId}/file`);
      const blob = await res.blob();
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = detail.filename || `resume-v${detail.version}`;
      document.body.appendChild(a);
      a.click();
      a.remove();
      window.setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  function retryDetail() {
    setLoadingDetail(true);
    setDetailError("");
    void fetchDetail(false);
  }

  const hasRaw = detail.rawText.trim().length > 0;
  const hasProfile = detail.profile !== null;
  const isProcessing = detail.status === "PROCESSING" && !missing;
  const statusText = missing
    ? "已删除"
    : detail.status === "READY"
      ? (hasProfile ? "已就绪" : "原文已就绪")
      : detail.status === "FAILED"
        ? "解析失败"
        : detail.stage === "ANALYZING"
          ? "解析中 · 生成 AI 档案"
          : "解析中 · 提取文本";
  const statusTone = missing || detail.status === "FAILED"
    ? "red"
    : detail.status === "READY" && hasProfile ? "green" : "amber";

  const steps: { key: string; label: string; state: StepState }[] = [
    { key: "upload", label: "上传文件", state: "done" },
    {
      key: "extract",
      label: "提取文本",
      state: hasRaw ? "done" : detail.status === "PROCESSING" ? "active" : "failed",
    },
    {
      key: "profile",
      label: "生成 AI 档案",
      state: hasProfile
        ? "done"
        : detail.status === "FAILED"
          ? "failed"
          : detail.status === "READY"
            ? (detail.error ? "failed" : "pending")
            : hasRaw ? "active" : "pending",
    },
  ];

  const tabs: { key: TabKey; label: string }[] = [
    { key: "text", label: "简历原文" },
    { key: "file", label: "原始文件" },
    { key: "profile", label: "AI 档案" },
  ];

  return (
    <div
      className={styles.viewerBackdrop}
      onMouseDown={(event) => {
        if (event.target === event.currentTarget) onClose();
      }}
    >
      <div
        className={styles.viewer}
        role="dialog"
        aria-modal="true"
        aria-labelledby="resume-viewer-title"
      >
        <header className={styles.viewerHeader}>
          <div className={styles.viewerHeading}>
            <h2 id="resume-viewer-title" className={styles.viewerTitle}>{detail.filename}</h2>
            <div className={styles.viewerMeta}>
              <span className="badge">v{detail.version}</span>
              <span className={`badge ${statusTone}`}>{statusText}</span>
              <span className="hint">
                {strOf(detail.fileType).toUpperCase()} · 上传于 {isoTime(detail.createdAt)}
                {detail.updatedAt ? ` · 更新于 ${isoTime(detail.updatedAt)}` : ""}
              </span>
            </div>
          </div>
          <div className={styles.viewerActions}>
            <button type="button" className="ghost btn-sm" onClick={download}>下载</button>
            <button
              type="button"
              className="ghost btn-sm"
              ref={closeRef}
              onClick={onClose}
              aria-label="关闭实时查看"
            >
              关闭
            </button>
          </div>
        </header>

        <div className={styles.viewerBody}>
          <ol className={styles.steps} aria-label="解析进度">
            {steps.map((step, index) => (
              <li key={step.key} className={styles.step} data-state={step.state}>
                <span className={styles.stepDot} aria-hidden="true">
                  {step.state === "done" ? "✓" : index + 1}
                </span>
                <span>{step.label}</span>
              </li>
            ))}
          </ol>

          {isProcessing && (
            <p className={styles.liveBar} role="status">
              <span className={styles.liveDot} aria-hidden="true" />
              正在解析，状态与简历原文每 2 秒自动刷新
              {pollError && <span className={styles.pollWarn}> · {pollError}</span>}
            </p>
          )}
          {detail.status === "READY" && !hasProfile && detail.error && !missing && (
            <p className={styles.noticeWarn} role="status">
              AI 档案未生成：{detail.error}。关闭后可点击「重新解析」重试（失败不扣费或已退款）。
            </p>
          )}
          {detail.status === "FAILED" && !missing && (
            <p className={styles.noticeError} role="status">
              解析失败：{detail.error || "简历文本提取失败"}。可关闭后重新上传或删除该版本。
            </p>
          )}
          {detailError && !isProcessing && !missing && (
            <p className={styles.noticeError} role="alert">
              实时详情获取失败：{detailError}{" "}
              <button type="button" className="ghost btn-sm" onClick={retryDetail}>重试</button>
            </p>
          )}

          {missing ? (
            <div className={styles.placeholder} role="alert">
              <strong>简历不存在或已被删除</strong>
              <span className="hint">请关闭弹窗后刷新简历列表。</span>
            </div>
          ) : (
            <>
              <div className={styles.tabs} role="tablist" aria-label="简历查看方式">
                {tabs.map((item) => (
                  <button
                    key={item.key}
                    type="button"
                    role="tab"
                    id={`resume-tab-${item.key}`}
                    aria-selected={tab === item.key}
                    aria-controls={`resume-panel-${item.key}`}
                    className={styles.tab}
                    onClick={() => setTab(item.key)}
                  >
                    {item.label}
                  </button>
                ))}
              </div>

              {tab === "text" && (
                <div
                  role="tabpanel"
                  id="resume-panel-text"
                  aria-labelledby="resume-tab-text"
                  className={styles.panel}
                >
                  {hasRaw ? (
                    <>
                      <pre className={styles.rawText} data-testid="resume-raw-text">{detail.rawText}</pre>
                      <p className="hint">
                        共 {detail.rawText.length.toLocaleString("zh-CN")} 字
                        {detail.rawTextTruncated ? "（原文较长，仅展示前 10 万字，完整内容请下载原文件）" : ""}
                      </p>
                    </>
                  ) : loadingDetail ? (
                    <div className={styles.placeholder} role="status">
                      <span className={styles.spinner} aria-hidden="true" />
                      正在加载简历原文…
                    </div>
                  ) : isProcessing ? (
                    <div className={styles.placeholder} role="status">
                      <span className={styles.spinner} aria-hidden="true" />
                      正在提取简历文本，完成后会自动显示在这里…
                    </div>
                  ) : detail.status === "FAILED" ? (
                    <div className={styles.placeholder} role="status">
                      文本提取失败：{detail.error || "请重新上传该简历"}
                    </div>
                  ) : (
                    <div className={styles.placeholder} role="status">暂无抽取文本</div>
                  )}
                </div>
              )}

              {tab === "file" && (
                <div
                  role="tabpanel"
                  id="resume-panel-file"
                  aria-labelledby="resume-tab-file"
                  className={styles.panel}
                >
                  {fileLoading || (!file && !fileError) ? (
                    <div className={styles.placeholder} role="status">
                      <span className={styles.spinner} aria-hidden="true" />
                      正在加载原始文件…
                    </div>
                  ) : fileError ? (
                    <div className={styles.placeholder} role="alert">
                      <span className={styles.errorText}>原始文件加载失败：{fileError}</span>
                      <button
                        type="button"
                        className="ghost btn-sm"
                        onClick={() => setFileReload((value) => value + 1)}
                      >
                        重试
                      </button>
                    </div>
                  ) : file?.kind === "pdf" ? (
                    <>
                      <iframe
                        className={styles.pdfFrame}
                        src={file.url}
                        title={`${detail.filename} 原始文件预览`}
                      />
                      <p className="hint">
                        PDF 由浏览器内置阅读器渲染，
                        <a href={file.url} target="_blank" rel="noreferrer">在新窗口打开</a>
                      </p>
                    </>
                  ) : file?.kind === "text" ? (
                    <pre className={styles.rawText}>{file.text}</pre>
                  ) : (
                    <div className={styles.placeholder} role="status">
                      <strong>浏览器无法直接预览 {strOf(detail.fileType).toUpperCase()} 原始排版</strong>
                      <span className="hint">可切换到「简历原文」查看提取出的文字内容，或点击右上角「下载」查看原文件。</span>
                    </div>
                  )}
                </div>
              )}

              {tab === "profile" && (
                <div
                  role="tabpanel"
                  id="resume-panel-profile"
                  aria-labelledby="resume-tab-profile"
                  className={styles.panel}
                >
                  {detail.profile ? (
                    <ResumeProfileCard profile={detail.profile} />
                  ) : loadingDetail ? (
                    <div className={styles.placeholder} role="status">
                      <span className={styles.spinner} aria-hidden="true" />
                      正在加载 AI 档案…
                    </div>
                  ) : isProcessing ? (
                    <div className={styles.placeholder} role="status">
                      <span className={styles.spinner} aria-hidden="true" />
                      {hasRaw ? "AI 正在生成结构化档案，完成后会自动显示在这里…" : "等待文本提取完成后生成 AI 档案…"}
                    </div>
                  ) : detail.status === "FAILED" ? (
                    <div className={styles.placeholder} role="status">简历解析失败，暂无 AI 档案。</div>
                  ) : (
                    <div className={styles.placeholder} role="status">
                      <span>{detail.error ? `AI 档案未生成：${detail.error}` : "暂无 AI 档案"}</span>
                      <span className="hint">关闭后可点击「重新解析」重试（失败不扣费或已退款）。</span>
                    </div>
                  )}
                </div>
              )}
            </>
          )}
        </div>
      </div>
    </div>
  );
}
