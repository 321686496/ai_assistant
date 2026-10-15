import { useCallback, useEffect, useRef, useState } from "react";
import { useNavigate, useParams } from "react-router-dom";
import { get, post } from "../api/client";
import { showToast } from "../App";

interface ReportData {
  status: string;
  total_score?: number;
  report?: {
    dimensions?: { name: string; score: number; max: number; comment: string }[];
    strengths?: string[];
    improvements?: string[];
    errors?: { quote: string; problem: string; correction: string }[];
    ideal_answers?: { question: string; ideal_answer: string; kb_refs?: string[] }[];
  };
  error?: string;
}

interface Detail {
  interview: { id: string; title: string; duration_sec: number; status: string };
  utterances: { id: string; speaker: string; text: string; start_ms: number }[];
}

export default function Report() {
  const { id } = useParams();
  const nav = useNavigate();
  const [rep, setRep] = useState<ReportData | null>(null);
  const [detail, setDetail] = useState<Detail | null>(null);
  const [busy, setBusy] = useState(false);
  const audioRef = useRef<HTMLAudioElement>(null);

  const load = useCallback(async () => {
    if (!id) return;
    try {
      const [r, d] = await Promise.all([
        get<ReportData>(`/api/interviews/${id}/report`),
        get<Detail>(`/api/interviews/${id}`),
      ]);
      setRep(r);
      setDetail(d);
    } catch (e) {
      showToast((e as Error).message, true);
    }
  }, [id]);

  useEffect(() => {
    load();
    const t = window.setInterval(() => {
      // 未就绪时轮询（自动生成可能进行中）
      if (rep?.status === "none" || rep?.status === "pending") load();
    }, 4000);
    return () => window.clearInterval(t);
  }, [load, rep?.status]);

  async function regen() {
    setBusy(true);
    try {
      await post(`/api/interviews/${id}/report`);
      showToast("复盘报告已生成");
      await load();
    } catch (e) {
      const err = e as Error & { status?: number };
      if (err.status === 402) showToast(err.message, true);
      else showToast(err.message, true);
    } finally {
      setBusy(false);
    }
  }

  function seek(ms: number) {
    if (audioRef.current) {
      audioRef.current.currentTime = ms / 1000;
      audioRef.current.play();
    }
  }

  const r = rep?.report;

  return (
    <div className="page">
      <button className="ghost" onClick={() => nav("/home")}>← 返回</button>
      {detail && (
        <>
          <h2 style={{ margin: "14px 0 4px" }}>{detail.interview.title || "面试复盘"}</h2>
          <div className="hint">
            时长 {Math.floor(detail.interview.duration_sec / 60)} 分钟 ·{" "}
            <a href={`/api/interviews/${id}/audio`} target="_blank" rel="noreferrer">下载录音</a>
          </div>
          <audio controls ref={audioRef} src={`/api/interviews/${id}/audio`} style={{ width: "100%", marginTop: 10 }} />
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
                  <div className="track"><div className="fill" style={{ width: `${(d.score / d.max) * 100}%` }} /></div>
                  <span className="hint">{d.score}/{d.max}</span>
                </div>
              ))}
            </div>
            <button className="ghost" onClick={regen} disabled={busy}>重新生成</button>
          </div>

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
