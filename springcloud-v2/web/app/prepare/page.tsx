"use client";

import { FormEvent, useCallback, useEffect, useRef, useState } from "react";
import { get, post, toEpochSeconds } from "@/lib/api";
import {
  APP_STATUS_LABEL,
  ApplicationView,
  CompanyView,
  PositionView,
  normalizeApplications,
  normalizeCompanies,
  normalizePositions,
} from "@/lib/career";
import { errText, fmtDate } from "@/lib/format";
import { Shell } from "../components/Shell";

const SESSIONS_PATH = "/ai/prepare/sessions";

interface PrepareSession {
  id: string;
  title?: string | null;
  updatedAt?: string | number | null;
}

interface Source {
  sourceId?: string | number | null;
  title?: string | null;
  content?: string | null;
}

interface PlanStage {
  title?: string | null;
  day?: number | null;
  tasks?: string[] | null;
  questions?: string[] | null;
}

interface Artifacts {
  sources?: Source[] | null;
  tools?: string[] | null;
  plan?: {
    role?: string | null;
    days?: number | null;
    stages?: PlanStage[] | null;
  } | null;
}

interface Message {
  id: string;
  role: "user" | "assistant";
  content?: string | null;
  artifacts?: Artifacts | null;
}

interface SendRequest {
  requestId: string;
  content: string;
}

interface Thread {
  messages?: Message[];
  historyError?: string;
  draft?: string;
  pending?: { request: SendRequest; error?: string };
}

function messagesPath(id: string) {
  return `${SESSIONS_PATH}/${encodeURIComponent(id)}/messages`;
}

function createRequestId() {
  if (crypto.randomUUID) return crypto.randomUUID();
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6] & 0x0f) | 0x40;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  const hex = Array.from(bytes, (byte) => byte.toString(16).padStart(2, "0")).join("");
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}

function MessageArtifacts({ artifacts }: { artifacts?: Artifacts | null }) {
  const sources = artifacts?.sources?.filter((source) => source?.title?.trim() || source?.content?.trim()) ?? [];
  const tools = artifacts?.tools?.filter((tool) => tool?.trim()) ?? [];
  const plan = artifacts?.plan;
  const stages = (plan?.stages ?? []).flatMap((stage) => {
    if (!stage) return [];
    const tasks = stage.tasks?.filter((task) => task?.trim()) ?? [];
    const questions = stage.questions?.filter((question) => question?.trim()) ?? [];
    return stage.title?.trim() || stage.day != null || tasks.length || questions.length
      ? [{ ...stage, tasks, questions }]
      : [];
  });

  return (
    <>
      {sources.length > 0 && (
        <section className="prepare-artifact">
          <h4>参考资料</h4>
          {sources.map((source, index) => (
            <details key={`${source.sourceId ?? "source"}-${index}`}>
              <summary>{source.title?.trim() || "资料摘录"}</summary>
              {source.content?.trim() && <p className="prepare-copy">{source.content}</p>}
            </details>
          ))}
        </section>
      )}
      {tools.length > 0 && (
        <section className="prepare-artifact">
          <h4>使用的工具</h4>
          <ul className="prepare-tools">
            {tools.map((tool, index) => <li className="badge" key={`${tool}-${index}`}>{tool}</li>)}
          </ul>
        </section>
      )}
      {(plan?.role?.trim() || plan?.days != null || stages.length > 0) && (
        <section className="prepare-artifact">
          <h4>备考计划</h4>
          {(plan?.role?.trim() || plan?.days != null) && (
            <p className="hint">{[plan?.role?.trim(), plan?.days != null ? `${plan.days} 天` : null].filter(Boolean).join(" · ")}</p>
          )}
          {stages.length > 0 && (
            <ol className="prepare-stages">
              {stages.map((stage, index) => (
                <li key={index}>
                  {(stage.day != null || stage.title?.trim()) && (
                    <h5>{[stage.day != null ? `第 ${stage.day} 天` : null, stage.title?.trim()].filter(Boolean).join(" · ")}</h5>
                  )}
                  {stage.tasks.length > 0 && (
                    <>
                      <p className="hint">复习任务</p>
                      <ul>{stage.tasks.map((task, index) => <li key={index}>{task}</li>)}</ul>
                    </>
                  )}
                  {stage.questions.length > 0 && (
                    <>
                      <p className="hint">练习问题</p>
                      <ul>{stage.questions.map((question, index) => <li key={index}>{question}</li>)}</ul>
                    </>
                  )}
                </li>
              ))}
            </ol>
          )}
        </section>
      )}
    </>
  );
}

function PrepareContent() {
  const [sessions, setSessions] = useState<PrepareSession[]>([]);
  const [activeId, setActiveId] = useState<string | null>(null);
  const [threads, setThreads] = useState<Record<string, Thread>>({});
  const [loadingList, setLoadingList] = useState(true);
  const [listError, setListError] = useState("");
  const [creating, setCreating] = useState(false);
  const [createError, setCreateError] = useState("");
  const listVersion = useRef(0);
  const creatingSession = useRef(false);
  const loadingHistory = useRef(new Set<string>());
  const sending = useRef(new Set<string>());
  const log = useRef<HTMLDivElement>(null);
  const activeSession = sessions.find((session) => session.id === activeId);
  const thread = activeId ? threads[activeId] : undefined;
  const messages = thread?.messages;
  const pending = thread?.pending;
  const draft = thread?.draft ?? "";

  const updateThread = useCallback((id: string, update: Partial<Thread>) => {
    setThreads((current) => ({ ...current, [id]: { ...current[id], ...update } }));
  }, []);

  const loadSessions = useCallback(async (initial: boolean) => {
    const version = ++listVersion.current;
    if (initial) {
      setLoadingList(true);
      setListError("");
    }
    try {
      const data = (await get<PrepareSession[] | null>(SESSIONS_PATH)) ?? [];
      if (listVersion.current !== version) return;
      setSessions(data);
      if (initial) setActiveId((current) => current ?? data[0]?.id ?? null);
    } catch (error) {
      if (initial && listVersion.current === version) setListError(errText(error));
    } finally {
      if (initial && listVersion.current === version) setLoadingList(false);
    }
  }, []);

  useEffect(() => {
    void loadSessions(true);
  }, [loadSessions]);

  const loadHistory = useCallback(async (id: string) => {
    if (loadingHistory.current.has(id)) return;
    loadingHistory.current.add(id);
    updateThread(id, { historyError: undefined });
    try {
      const history = await get<Message[] | null>(messagesPath(id));
      updateThread(id, { messages: history ?? [] });
    } catch (error) {
      updateThread(id, { historyError: errText(error) });
    } finally {
      loadingHistory.current.delete(id);
    }
  }, [updateThread]);

  const needsHistory = messages === undefined && !thread?.historyError;
  useEffect(() => {
    if (activeId && needsHistory) void loadHistory(activeId);
  }, [activeId, needsHistory, loadHistory]);

  useEffect(() => {
    if (log.current) log.current.scrollTop = log.current.scrollHeight;
  }, [activeId, messages, pending]);

  async function createSession() {
    if (creatingSession.current) return;
    creatingSession.current = true;
    setCreating(true);
    setCreateError("");
    try {
      const session = await post<PrepareSession>(SESSIONS_PATH, {});
      ++listVersion.current;
      setSessions((current) => [session, ...current.filter((item) => item.id !== session.id)]);
      updateThread(session.id, { messages: [] });
      setActiveId(session.id);
    } catch (error) {
      setCreateError(errText(error));
    } finally {
      creatingSession.current = false;
      setCreating(false);
    }
  }

  async function send(id: string, request: SendRequest) {
    if (sending.current.has(id)) return;
    sending.current.add(id);
    updateThread(id, { draft: "", pending: { request } });
    try {
      const result = await post<Message[] | null>(messagesPath(id), request);
      updateThread(id, { messages: result ?? [], pending: undefined });
      void loadSessions(false);
    } catch (error) {
      updateThread(id, { pending: { request, error: errText(error) } });
    } finally {
      sending.current.delete(id);
    }
  }

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const content = draft.trim();
    if (!activeId || !messages || pending || !content) return;
    void send(activeId, { requestId: createRequestId(), content });
  }

  // ---- 求职申请绑定（计划五）：仅前端上下文，不改备考会话请求合同 ----
  const [careerApps, setCareerApps] = useState<ApplicationView[]>([]);
  const [careerCompanies, setCareerCompanies] = useState<CompanyView[]>([]);
  const [careerPositions, setCareerPositions] = useState<PositionView[]>([]);
  const [boundAppId, setBoundAppId] = useState("");

  useEffect(() => {
    try { setBoundAppId(window.localStorage.getItem("prepare-bound-application") ?? ""); } catch { /* ignore */ }
    get<unknown>("/career/applications").then((raw) => setCareerApps(normalizeApplications(raw))).catch(() => {});
    get<unknown>("/career/companies").then((raw) => setCareerCompanies(normalizeCompanies(raw))).catch(() => {});
    get<unknown>("/career/positions").then((raw) => setCareerPositions(normalizePositions(raw))).catch(() => {});
  }, []);

  const careerCompanyNames = new Map(careerCompanies.map((c) => [c.id, c.name]));
  const careerPositionTitles = new Map(careerPositions.map((p) => [p.id, p.title]));
  const boundApp = careerApps.find((a) => a.id === boundAppId) ?? null;

  function bindApplication(id: string) {
    setBoundAppId(id);
    try {
      if (id) window.localStorage.setItem("prepare-bound-application", id);
      else window.localStorage.removeItem("prepare-bound-application");
    } catch { /* ignore */ }
  }

  return (
    <main className="page prepare-page">
      <header className="prepare-intro page-heading">
        <h1>面试备考</h1>
        <p className="hint">围绕目标岗位追问考点、练习题目，或制定复习计划。</p>
      </header>
      <section className="card" style={{ padding: 14, marginBottom: 16 }} aria-label="绑定求职申请">
        <div className="toolbar" style={{ margin: 0 }}>
          <label className="hint" style={{ display: "grid", gap: 4, minWidth: 300 }}>
            绑定求职申请（备考上下文）
            <select value={boundAppId} onChange={(e) => bindApplication(e.target.value)}>
              <option value="">不绑定</option>
              {careerApps.map((a) => (
                <option key={a.id} value={a.id}>
                  {careerCompanyNames.get(a.companyId) || "未知公司"} · {careerPositionTitles.get(a.positionId) || "未知职位"}（{APP_STATUS_LABEL[a.status]}）
                </option>
              ))}
            </select>
          </label>
          {boundApp && (
            <span className="badge green">已绑定：{careerPositionTitles.get(boundApp.positionId) || "未知职位"}</span>
          )}
          <span style={{ flex: 1 }} />
          {boundApp && (
            <a className="ghost btn-sm" href={`/interview-prep?application=${encodeURIComponent(boundApp.id)}`}>去准备该申请的轮次 ↗</a>
          )}
        </div>
      </section>
      <div className="prepare-layout">
        <aside className="card prepare-sidebar" aria-label="备考对话">
          <div className="prepare-sidebar-heading">
            <h2>对话记录</h2>
            <button type="button" className="btn-sm" onClick={createSession} disabled={creating || loadingList || Boolean(listError)}>
              {creating ? "新建中…" : "新建对话"}
            </button>
          </div>
          {createError && <p className="prepare-error" role="alert">{createError}</p>}
          {loadingList && <p className="hint" role="status">正在加载对话…</p>}
          {listError && (
            <div className="prepare-feedback">
              <p className="prepare-error" role="alert">{listError}</p>
              <button className="ghost btn-sm" onClick={() => void loadSessions(true)}>重新加载对话</button>
            </div>
          )}
          {!loadingList && !listError && sessions.length === 0 && <p className="hint">暂无对话记录</p>}
          {sessions.length > 0 && (
            <ul className="prepare-session-list">
              {sessions.map((session) => {
                const updatedAt = toEpochSeconds(session.updatedAt);
                return (
                  <li key={session.id}>
                    <button type="button" aria-current={session.id === activeId ? "true" : undefined} onClick={() => setActiveId(session.id)}>
                      <span>{session.title?.trim() || "备考对话"}</span>
                      {updatedAt && <small>{fmtDate(updatedAt)}</small>}
                    </button>
                  </li>
                );
              })}
            </ul>
          )}
        </aside>
        <section className="card prepare-chat" aria-labelledby="prepare-chat-title">
          <header className="prepare-chat-heading">
            <h2 id="prepare-chat-title">{activeSession?.title?.trim() || "备考对话"}</h2>
          </header>
          <div ref={log} className="prepare-log" role="region" aria-label="对话消息" tabIndex={0}>
            {!activeId && <p className="empty">{loadingList ? "正在加载…" : "新建或选择一个对话，开始备考。"}</p>}
            {activeId && needsHistory && <p className="empty" role="status">正在加载历史消息…</p>}
            {activeId && thread?.historyError && (
              <div className="prepare-feedback">
                <p className="prepare-error" role="alert">{thread.historyError}</p>
                <button className="ghost btn-sm" onClick={() => void loadHistory(activeId)}>重新加载历史消息</button>
              </div>
            )}
            {messages?.length === 0 && !pending && <p className="empty">告诉助手你的目标岗位和准备时间，或直接问一道面试题。</p>}
            {messages?.map((message) => (
              <article className={`prepare-message ${message.role}`} key={message.id}>
                <h3>{message.role === "assistant" ? "备考助手" : "你"}</h3>
                {message.content && <p className="prepare-copy">{message.content}</p>}
                <MessageArtifacts artifacts={message.artifacts} />
              </article>
            ))}
            {activeId && pending && (
              <>
                <article className="prepare-message user">
                  <h3>你</h3>
                  <p className="prepare-copy">{pending.request.content}</p>
                </article>
                {pending.error ? (
                  <div className="prepare-feedback">
                    <p className="prepare-error" role="alert">发送失败：{pending.error}</p>
                    <button type="button" className="ghost btn-sm" onClick={() => void send(activeId, pending.request)}>重试发送</button>
                  </div>
                ) : <p className="hint prepare-wait" role="status">备考助手正在准备回复…</p>}
              </>
            )}
          </div>
          {activeId && (
            <form className="prepare-composer" onSubmit={submit}>
              <textarea
                aria-label="备考问题"
                placeholder="输入问题，例如：帮我安排 7 天的 Java 后端面试复习"
                value={draft}
                onChange={(event) => updateThread(activeId, { draft: event.target.value })}
                disabled={!messages || Boolean(pending)}
                rows={2}
              />
              <button type="submit" disabled={!messages || Boolean(pending) || !draft.trim()}>发送</button>
            </form>
          )}
        </section>
      </div>
    </main>
  );
}

export default function PreparePage() {
  return (
    <Shell>
      <PrepareContent />
    </Shell>
  );
}
