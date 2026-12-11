"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import { asArray, asRecord, get, post, toEpochSeconds } from "@/lib/api";
import { showToast } from "../components/Toast";
import { Shell } from "../components/Shell";
import { clearLiveSession } from "@/lib/interview-ws";
import { liveStore, useLive } from "@/lib/store";

interface InterviewRow {
  id: string;
  title: string;
  status: string;
  started_at: number;
  duration_sec: number;
  utterance_count: number;
  has_report: boolean;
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

function normalizeRows(raw: unknown): InterviewRow[] {
  return asArray(raw).map((item) => ({
    id: String(item.id ?? ""),
    title: String(item.title ?? ""),
    status: String(item.status ?? "").toLowerCase(),
    started_at: toEpochSeconds(item.startedAt ?? item.started_at) ?? 0,
    duration_sec: Number(item.durationSec ?? item.duration_sec ?? 0) || 0,
    utterance_count: Number(item.utteranceCount ?? item.utterance_count ?? 0) || 0,
    has_report: Boolean(item.hasReport ?? item.has_report),
  }));
}

function normalizeScenarios(raw: unknown): ScenarioInfo[] {
  return asArray(raw).map((item) => {
    const questions = Array.isArray(item.questions) ? item.questions : [];
    return {
      id: String(item.id ?? ""),
      title: String(item.title ?? ""),
      description: String(item.description ?? ""),
      category: String(item.category ?? ""),
      difficulty: String(item.difficulty ?? ""),
      duration_min: Number(item.durationMin ?? item.duration_min ?? 0) || 0,
      question_count:
        Number(item.questionCount ?? item.question_count ?? 0) || questions.length,
    };
  });
}

function fmt(sec: number) {
  const m = Math.floor(sec / 60);
  const s = Math.floor(sec % 60);
  return `${m}:${s.toString().padStart(2, "0")}`;
}

function HomeContent() {
  const router = useRouter();
  const [rows, setRows] = useState<InterviewRow[]>([]);
  const [scenarios, setScenarios] = useState<ScenarioInfo[]>([]);
  const liveStatus = useLive((s) => s.status);

  useEffect(() => {
    get<unknown>("/interviews")
      .then((data) => setRows(normalizeRows(data)))
      .catch(() => {});
    get<unknown>("/scenarios")
      .then((data) => setScenarios(normalizeScenarios(data)))
      .catch(() => {});
  }, []);

  async function startInterview() {
    try {
      await post("/interviews/precheck");
      clearLiveSession();
      liveStore.reset();
      router.push("/live");
    } catch (e) {
      showToast((e as Error).message, true);
    }
  }

  async function startMock(sc: ScenarioInfo) {
    try {
      await post("/interviews/precheck");
      clearLiveSession();
      liveStore.reset();
      liveStore.patch({ scenarioId: sc.id, scenarioTitle: sc.title });
      router.push(`/live?scenario=${encodeURIComponent(sc.id)}`);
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

      <section className="card prepare-home-entry">
        <div>
          <h2>面试备考</h2>
          <p className="hint">按目标岗位梳理复习重点、练习面试题，或制定备考计划。</p>
        </div>
        <Link href="/prepare" className="prepare-home-link">进入备考</Link>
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
                <button className="ghost" onClick={() => router.push(`/report/${r.id}`)}>查看复盘</button>
              )}
              {!r.has_report && r.status === "finished" && (
                <button className="ghost" onClick={() => router.push(`/report/${r.id}`)}>生成复盘</button>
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

export default function HomePage() {
  return (
    <Shell>
      <HomeContent />
    </Shell>
  );
}
