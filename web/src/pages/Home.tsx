import { useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";
import { get, post } from "../api/client";
import { showToast } from "../App";
import { useLive } from "../stores";

interface InterviewRow {
  id: string;
  title: string;
  status: string;
  started_at: number;
  duration_sec: number;
  utterance_count: number;
  has_report: boolean;
  minutes_billed: number;
}

interface ScenarioInfo {
  id: string;
  title: string;
  description: string;
  category: string;
  difficulty: string;
  duration_min: number;
  question_count: number;
}

function fmt(sec: number) {
  const m = Math.floor(sec / 60);
  const s = Math.floor(sec % 60);
  return `${m}:${s.toString().padStart(2, "0")}`;
}

export default function Home() {
  const nav = useNavigate();
  const [rows, setRows] = useState<InterviewRow[]>([]);
  const [scenarios, setScenarios] = useState<ScenarioInfo[]>([]);
  const liveStatus = useLive((s) => s.status);

  useEffect(() => {
    get<InterviewRow[]>("/api/interviews").then(setRows).catch(() => {});
    get<ScenarioInfo[]>("/api/scenarios").then(setScenarios).catch(() => {});
  }, []);

  async function startInterview() {
    try {
      await post("/api/interviews/precheck");
      useLive.getState().reset();
      nav("/live");
    } catch (e) {
      showToast((e as Error).message, true);
    }
  }

  async function startMock(sc: ScenarioInfo) {
    try {
      await post("/api/interviews/precheck");
      useLive.getState().reset();
      useLive.getState().patch({ scenarioId: sc.id, scenarioTitle: sc.title });
      nav(`/live?scenario=${sc.id}`);
    } catch (e) {
      showToast((e as Error).message, true);
    }
  }

  return (
    <div className="page">
      {/* 主行动区 */}
      <section className="home-cta">
        <div>
          <h1>面试进行中，答案就在手边</h1>
          <p className="hint">
            实时转写双方对话，面试官提问后自动给出参考回答；对话全程保存，结束后可生成复盘报告。
          </p>
        </div>
        <button className="cta-primary" onClick={startInterview} disabled={liveStatus === "recording"}>
          {liveStatus === "recording" ? <span className="rec-dot" /> : <span className="rec-dot" style={{ animation: "none" }} />}
          开始实时面试
        </button>
      </section>

      {/* 模拟面试 */}
      <div className="section-head">
        <h3 className="section-title">模拟面试</h3>
        <p className="hint">
          AI 面试官按场景题目逐题提问，你语音作答；结束后基于参考要点生成复盘报告。模拟模式不展示实时参考回答。
        </p>
      </div>
      <div className="sc-grid">
        {scenarios.length === 0 && <div className="hint">暂无可用的模拟面试场景</div>}
        {scenarios.map((sc) => (
          <div className="card sc-card" key={sc.id}>
            <div><span className="badge">{sc.category}</span></div>
            <div className="t">{sc.title}</div>
            <div className="desc">{sc.description}</div>
            <div className="meta">
              {sc.difficulty} · {sc.question_count} 题 · 约 {sc.duration_min} 分钟
            </div>
            <button onClick={() => startMock(sc)}>开始模拟</button>
          </div>
        ))}
      </div>

      {/* 面试记录 */}
      <div className="section-head">
        <h3 className="section-title">面试记录</h3>
      </div>
      <div className="card" style={{ padding: 0 }}>
        {rows.length === 0 && <div className="empty">还没有面试记录，点击上方按钮开始第一场</div>}
        {rows.map((r) => (
          <div className="list-item" key={r.id}>
            <div>
              <div className="t">
                {r.title || "未命名面试"}{" "}
                <span className={`badge ${r.status === "finished" ? "green" : "amber"}`} style={{ marginLeft: 6 }}>
                  {r.status === "finished" ? "已结束" : "进行中"}
                </span>
              </div>
              <div className="meta">
                {new Date(r.started_at * 1000).toLocaleString("zh-CN")} · 时长 {fmt(r.duration_sec)} · {r.utterance_count} 段对话
              </div>
            </div>
            <div style={{ display: "flex", gap: 8 }}>
              {r.has_report && (
                <button className="ghost" onClick={() => nav(`/report/${r.id}`)}>查看复盘</button>
              )}
              {!r.has_report && r.status === "finished" && (
                <button className="ghost" onClick={() => nav(`/report/${r.id}`)}>生成复盘</button>
              )}
            </div>
          </div>
        ))}
      </div>
      {liveStatus === "recording" && (
        <p className="hint" style={{ marginTop: 14 }}>
          注意：当前有一场进行中的面试，重新开始前请先在实时页结束它。
        </p>
      )}
    </div>
  );
}
