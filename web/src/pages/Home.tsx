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
      <div className="stat-row">
        <button onClick={startInterview} style={{ fontSize: "1.05rem", padding: "14px 34px" }}>
          ● 开始一场面试
        </button>
      </div>

      <div className="section-title">模拟面试</div>
      <div className="plans-grid">
        {scenarios.length === 0 && <div className="hint">暂无可用的模拟面试场景</div>}
        {scenarios.map((sc) => (
          <div className="card plan-card" key={sc.id}>
            <span className="badge">{sc.category}</span>
            <div style={{ fontWeight: 700, margin: "10px 0 4px" }}>{sc.title}</div>
            <div className="hint" style={{ minHeight: 38 }}>{sc.description}</div>
            <div className="hint" style={{ margin: "6px 0 12px" }}>
              {sc.difficulty} · {sc.question_count} 题 · 约 {sc.duration_min} 分钟
            </div>
            <button onClick={() => startMock(sc)}>开始模拟</button>
          </div>
        ))}
      </div>
      <p className="hint" style={{ marginTop: 10 }}>
        模拟面试由 AI 面试官按场景题目逐题提问，你语音作答；结束后基于参考要点生成复盘报告。模拟模式不展示实时参考回答。
      </p>

      <div className="section-title">面试记录</div>
      <div className="card" style={{ padding: 0 }}>
        {rows.length === 0 && <div className="empty">还没有面试记录，点击上方按钮开始第一场</div>}
        {rows.map((r) => (
          <div className="list-item" key={r.id}>
            <div>
              <div className="t">
                {r.title || "未命名面试"}{" "}
                <span className={`badge ${r.status === "finished" ? "green" : "amber"}`}>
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
        <div className="hint" style={{ marginTop: 14 }}>
          注意：当前有一场进行中的面试，重新开始前请先在实时页结束它。
        </div>
      )}
    </div>
  );
}
