"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { useRouter } from "next/navigation";
import { asArray, asRecord, authFetch, get, post } from "@/lib/api";
import { showToast } from "../../components/Toast";
import { Shell } from "../../components/Shell";

const SOURCE_TYPE_LABEL: Record<string, string> = {
  BANK: "题库",
  JD_DRIVEN: "JD 驱动",
  RESUME_DRIVEN: "简历驱动",
};

interface Dimension {
  name: string;
  score: number;
  max: number;
  comment: string;
}

interface ReportSource {
  type: string;
  count: number;
  detail: string;
}

interface JdHit {
  requirement: string;
  hit: boolean;
  comment: string;
}

interface ReportBody {
  dimensions?: Dimension[];
  strengths?: string[];
  improvements?: string[];
  errors?: { quote: string; problem: string; correction: string }[];
  ideal_answers?: { question: string; ideal_answer: string; kb_refs?: string[] }[];
  sources?: string[];
  jdHits?: JdHit[];
}

interface ReportData {
  status: string;
  total_score?: number;
  report?: ReportBody;
  error?: string;
}

interface Detail {
  title: string;
  duration_sec: number;
  status: string;
  applicationId: string;
  roundId: string;
  sources: ReportSource[];
}

function normalizeStatus(value: unknown): string {
  const status = String(value ?? "").toLowerCase();
  if (status === "generating") return "pending";
  if (status === "done") return "ready";
  return status || "none";
}

function normalizeReport(raw: unknown): ReportData {
  const body = asRecord(raw);
  let report: ReportBody | undefined;
  const nested = body.report;
  if (typeof nested === "string") {
    try {
      report = JSON.parse(nested) as ReportBody;
    } catch {
      report = undefined;
    }
  } else if (nested && typeof nested === "object") {
    report = nested as ReportBody;
  }
  return {
    status: normalizeStatus(body.status),
    total_score: typeof body.total_score === "number" ? body.total_score : Number(body.total_score) || 0,
    report,
    error: typeof body.error === "string" ? body.error : undefined,
  };
}

function normalizeDetail(raw: unknown): Detail {
  const body = asRecord(raw);
  const interview = asRecord(body.interview ?? body);
  const sources = asArray(body.sources)
    .map((item) => ({
      type: String(item.type ?? ""),
      count: Number(item.count) || 0,
      detail: String(item.detail ?? ""),
    }))
    .filter((item) => item.type || item.detail);
  return {
    title: String(interview.title ?? "面试复盘"),
    duration_sec: Number(interview.durationSec ?? interview.duration_sec ?? 0) || 0,
    status: String(interview.status ?? ""),
    applicationId: String(interview.applicationId ?? ""),
    roundId: String(interview.roundId ?? ""),
    sources,
  };
}

function ReportContent({ id }: { id: string }) {
  const router = useRouter();
  const [rep, setRep] = useState<ReportData | null>(null);
  const [detail, setDetail] = useState<Detail | null>(null);
  const [busy, setBusy] = useState(false);
  const [audioUrl, setAudioUrl] = useState("");
  const audioRef = useRef<HTMLAudioElement>(null);

  const load = useCallback(async () => {
    if (!id) return;
    try {
      const [r, d] = await Promise.all([
        get<unknown>(`/interviews/${id}/report`),
        get<unknown>(`/interviews/${id}`),
      ]);
      setRep(normalizeReport(r));
      setDetail(normalizeDetail(d));
    } catch (e) {
      showToast((e as Error).message, true);
    }
  }, [id]);

  useEffect(() => {
    load();
  }, [load]);

  useEffect(() => {
    if (rep?.status !== "none" && rep?.status !== "pending") return;
    const timer = window.setInterval(() => load(), 4000);
    return () => window.clearInterval(timer);
  }, [load, rep?.status]);

  useEffect(() => {
    if (!id) return;
    let objectUrl = "";
    let cancelled = false;
    authFetch(`/interviews/${id}/audio`)
      .then((res) => res.blob())
      .then((blob) => {
        if (cancelled) return;
        objectUrl = URL.createObjectURL(blob);
        setAudioUrl(objectUrl);
      })
      .catch(() => {
        /* 录音可能尚未落盘，保持不可播放 */
      });
    return () => {
      cancelled = true;
      if (objectUrl) URL.revokeObjectURL(objectUrl);
    };
  }, [id]);

  async function regen() {
    setBusy(true);
    try {
      await post(`/interviews/${id}/report`);
      showToast("复盘报告已生成");
      await load();
    } catch (e) {
      showToast((e as Error).message, true);
    } finally {
      setBusy(false);
    }
  }

  const r = rep?.report;

  return (
    <div className="page">
      <button className="ghost" onClick={() => router.push("/home")}>← 返回</button>
      {detail && (
        <>
          <header className="page-heading report-title"><h1>{detail.title || "面试复盘"}</h1></header>
          <div className="hint">
            时长 {Math.floor(detail.duration_sec / 60)} 分钟 ·{" "}
            {audioUrl ? (
              <a href={audioUrl} download={`interview-${id}.wav`}>下载录音</a>
            ) : (
              <span>录音加载中…</span>
            )}
          </div>
          <audio
            controls
            ref={audioRef}
            src={audioUrl || undefined}
            style={{ width: "100%", marginTop: 10 }}
            onError={() => setAudioUrl("")}
          />
        </>
      )}

      {rep?.status === "none" && (
        <div className="card" style={{ marginTop: 18, textAlign: "center" }}>
          <p>本场面试还没有复盘报告</p>
          <button onClick={regen} disabled={busy}>{busy ? "生成中…" : "生成复盘报告（消耗 1 次复盘额度）"}</button>
        </div>
      )}
      {rep?.status === "pending" && <div className="empty">报告生成中，请稍候…</div>}
      {rep?.status === "failed" && (
        <div className="card" style={{ marginTop: 18, textAlign: "center" }}>
          <p>生成失败：{rep.error}</p>
          <button onClick={regen} disabled={busy}>重试</button>
        </div>
      )}

      {rep?.status === "ready" && r && (
        <>
          <div className="card report-head" style={{ marginTop: 18 }}>
            <div>
              <div className="score-big">{rep.total_score}</div>
              <div className="hint">综合评分 / 100</div>
            </div>
            <div style={{ flex: 1, minWidth: 280 }}>
              {r.dimensions?.map((d) => (
                <div className="dim-bar" key={d.name} title={d.comment}>
                  <span className="name">{d.name}</span>
                  <div className="track"><div className="fill" style={{ width: `${d.max ? (d.score / d.max) * 100 : 0}%` }} /></div>
                  <span className="hint">{d.score}/{d.max}</span>
                </div>
              ))}
            </div>
            <button className="ghost" onClick={regen} disabled={busy}>重新生成</button>
          </div>

          {detail?.applicationId && (
            <p className="hint" style={{ marginTop: 10 }}>
              已关联求职申请：本场出题注入了职位 JD 考察点与简历风险点（可在求职管道回溯该申请）。
            </p>
          )}
          {detail?.sources && detail.sources.length > 0 ? (
            <div className="ai-chips" style={{ marginTop: 10 }}>
              {detail.sources.map((item, i) => (
                <span className="badge" key={i}>
                  {SOURCE_TYPE_LABEL[item.type] ?? (item.type || "来源")}
                  {item.count > 0 ? ` × ${item.count}` : ""}
                  {item.detail ? ` · ${item.detail}` : ""}
                </span>
              ))}
              <span className="hint">本次题目来源</span>
            </div>
          ) : r.sources && r.sources.length > 0 ? (
            <div className="ai-chips" style={{ marginTop: 10 }}>
              {r.sources.map((item, i) => <span className="badge" key={i}>{item}</span>)}
              <span className="hint">本次题目来源</span>
            </div>
          ) : null}
          {r.jdHits && r.jdHits.length > 0 && (
            <div className="card" style={{ marginTop: 12, padding: 16 }}>
              <div className="section-title" style={{ marginTop: 0 }}>对 JD 要求点的命中情况</div>
              <ul className="ai-list">
                {r.jdHits.map((item, i) => (
                  <li key={i}>
                    <span className={`badge ${item.hit ? "green" : "red"}`}>{item.hit ? "命中" : "未命中"}</span>
                    {" "}{item.requirement}
                    {item.comment && <div className="hint">{item.comment}</div>}
                  </li>
                ))}
              </ul>
            </div>
          )}

          <div className="grid-2" style={{ marginTop: 16 }}>
            <div className="card">
              <div className="section-title mark good" style={{ marginTop: 0 }}>做得好的</div>
              {r.strengths?.length ? (
                <ul>{r.strengths.map((s, i) => <li key={i} style={{ lineHeight: 1.8 }}>{s}</li>)}</ul>
              ) : <div className="hint">暂无</div>}
              <div className="section-title mark fix">改进建议</div>
              {r.improvements?.length ? (
                <ul>{r.improvements.map((s, i) => <li key={i} style={{ lineHeight: 1.8 }}>{s}</li>)}</ul>
              ) : <div className="hint">暂无</div>}
            </div>
            <div className="card">
              <div className="section-title mark bad" style={{ marginTop: 0 }}>回答错误点</div>
              {r.errors?.length ? r.errors.map((e, i) => (
                <div className="err-card" key={i}>
                  <div className="quote">「{e.quote}」</div>
                  <div>问题：{e.problem}</div>
                  <div style={{ color: "var(--green)" }}>应答：{e.correction}</div>
                </div>
              )) : <div className="hint">未发现明显错误点</div>}
            </div>
          </div>

          <div className="section-title mark ideal">理想回答对照</div>
          {r.ideal_answers?.length ? r.ideal_answers.map((a, i) => (
            <div className="ideal-card" key={i}>
              <div><b>问：</b>{a.question}</div>
              <div style={{ marginTop: 6, lineHeight: 1.7 }}>{a.ideal_answer}</div>
              {a.kb_refs && a.kb_refs.length > 0 && (
                <div className="hint" style={{ marginTop: 6 }}>来源：{a.kb_refs.join("、")}</div>
              )}
            </div>
          )) : <div className="hint">暂无</div>}
        </>
      )}
    </div>
  );
}

export default function ReportPage({ params }: { params: { id: string } }) {
  return (
    <Shell>
      <ReportContent id={params.id} />
    </Shell>
  );
}
