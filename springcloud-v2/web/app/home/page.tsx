"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import { asArray, get, post, toEpochSeconds } from "@/lib/api";
import { useAuth } from "@/lib/auth";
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
  const { user } = useAuth();
  const [rows, setRows] = useState<InterviewRow[] | null>(null);
  const [scenarios, setScenarios] = useState<ScenarioInfo[] | null>(null);
  const [rowsFailed, setRowsFailed] = useState(false);
  const [scenariosFailed, setScenariosFailed] = useState(false);
  const [prepareCount, setPrepareCount] = useState<number | null>(null);
  const liveStatus = useLive((s) => s.status);

  useEffect(() => {
    get<unknown>("/interviews")
      .then((data) => setRows(normalizeRows(data).sort((a, b) => b.started_at - a.started_at)))
      .catch(() => setRowsFailed(true));
    get<unknown>("/scenarios")
      .then((data) => setScenarios(normalizeScenarios(data)))
      .catch(() => setScenariosFailed(true));
    get<unknown[]>("/ai/prepare/sessions")
      .then((sessions) => setPrepareCount(sessions.length))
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

  const finished = rows?.filter((row) => row.status === "finished");
  const seconds = finished?.reduce((total, row) => total + row.duration_sec, 0);
  const today = new Date();
  const activity = rows && Array.from({ length: 7 }, (_, index) => {
    const start = new Date(today.getFullYear(), today.getMonth(), today.getDate() + index - 6);
    const end = new Date(start.getFullYear(), start.getMonth(), start.getDate() + 1);
    const count = rows.filter((row) => row.started_at * 1000 >= +start && row.started_at * 1000 < +end).length;
    return { label: `${start.getMonth() + 1}/${start.getDate()}`, count };
  });
  const maxActivity = Math.max(1, ...(activity?.map((day) => day.count) ?? []));

  return (
    <div className="page home-page">
      <header className="page-heading home-heading">
        <div>
          <h1>{user?.nickname.trim() ? `你好，${user.nickname.trim()}` : "你好，欢迎回来"}</h1>
          <p className="hint">查看练习记录，或开始下一场面试。</p>
        </div>
        <div className="home-heading-actions">
          <a href="#practice" className="home-practice-link">选择模拟场景</a>
          {liveStatus === "recording" ? (
            <Link href="/live" className="action-link home-start"><span className="rec-dot" />返回进行中的面试</Link>
          ) : (
            <button className="home-start" onClick={startInterview}>开始实时面试 <span aria-hidden="true">↗</span></button>
          )}
        </div>
      </header>

      <dl className="home-metrics">
        <div className="stat"><dt className="k">已结束面试</dt><dd className="v">{finished?.length ?? "—"}</dd></div>
        <div className="stat"><dt className="k">已有复盘</dt><dd className="v">{rows?.filter((r) => r.has_report).length ?? "—"}</dd></div>
        <div className="stat"><dt className="k">累计面试时长</dt><dd className="v">{seconds === undefined ? "—" : `${Math.floor(seconds / 3600)}:${fmt(seconds % 3600).padStart(5, "0")}`}</dd></div>
        <div className="stat"><dt className="k">可用模拟场景</dt><dd className="v">{scenarios?.length ?? "—"}</dd></div>
      </dl>

      <div className="home-layout">
        <section className="card home-activity" aria-labelledby="home-history-title">
          <h2 id="home-history-title">面试记录</h2>
          {rows?.length ? (
            <div className="home-table-scroll" tabIndex={0} role="region" aria-label="面试记录表格">
              <table className="table home-table" aria-labelledby="home-history-title">
                <thead><tr><th scope="col">面试</th><th scope="col">状态</th><th scope="col">时长</th><th scope="col">复盘</th></tr></thead>
                <tbody>
                  {rows.map((row) => (
                    <tr key={row.id}>
                      <td><strong>{row.title || "未命名面试"}</strong><small>{row.started_at ? new Date(row.started_at * 1000).toLocaleString("zh-CN") : "时间未知"} · {row.utterance_count} 段对话</small></td>
                      <td><span className={`badge ${row.status === "finished" ? "green" : "amber"}`}>{row.status === "finished" ? "已结束" : "进行中"}</span></td>
                      <td>{fmt(row.duration_sec)}</td>
                      <td>{row.has_report || row.status === "finished" ? <Link href={`/report/${row.id}`}>{row.has_report ? "查看复盘" : "生成复盘"}</Link> : "—"}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          ) : (
            <p className="empty" role="status">{rowsFailed ? "面试记录加载失败" : rows ? "还没有面试记录" : "正在加载面试记录…"}</p>
          )}
        </section>

        <aside className="home-actions" aria-label="练习概览">
          <section className="card">
            <h2>近七天面试</h2>
            {activity ? (
              <ul className="home-chart" aria-label="每日面试场次">
                {activity.map((day) => <li key={day.label}><strong>{day.count}<span className="home-chart-unit"> 场</span></strong><i aria-hidden="true" style={{ height: Math.max(3, day.count / maxActivity * 42) }} /><small>{day.label}</small></li>)}
              </ul>
            ) : (
              <p className="hint" role="status">{rowsFailed ? "面试记录加载失败" : "正在加载面试记录…"}</p>
            )}
          </section>
          <section className="card">
            <h2>面试备考</h2>
            <p className="hint">{prepareCount === null ? "按目标岗位梳理复习重点、练习面试题或制定备考计划。" : `已有 ${prepareCount} 个备考会话`}</p>
            <Link href="/prepare" className="prepare-home-link">进入备考 <span aria-hidden="true">↗</span></Link>
          </section>
        </aside>
      </div>

      <section id="practice">
        <div className="section-head">
          <h2 className="section-title">模拟面试</h2>
          <p className="hint">AI 面试官逐题提问。你用语音作答，结束后查看复盘。</p>
        </div>
        {!scenarios?.length && (
          <p className="hint" role="status">{scenariosFailed ? "模拟场景加载失败" : scenarios ? "暂无可用的模拟面试场景" : "正在加载模拟场景…"}</p>
        )}
        <div className="sc-grid">
          {scenarios?.map((sc) => (
            <article className="card sc-card" key={sc.id}>
              {sc.category && <div><span className="badge">{sc.category}</span></div>}
              <h3 className="t">{sc.title}</h3>
              <p className="desc">{sc.description}</p>
              <div className="meta">{sc.difficulty} · {sc.question_count} 题 · 约 {sc.duration_min} 分钟</div>
              <button className="ghost" onClick={() => startMock(sc)}>开始模拟</button>
            </article>
          ))}
        </div>
      </section>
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
