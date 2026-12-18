"use client";

import { useCallback, useEffect, useState } from "react";
import { asRecord, get, post } from "@/lib/api";
import { errText } from "@/lib/format";
import {
  AiFeedback, DIFFICULTY_LABEL, PositionView, PRACTICE_SOURCE_LABEL,
  PracticeRecordView, PracticeSessionView, QUESTION_TYPES, QUESTION_TYPE_LABEL,
  QuestionType, ResumeView, SELF_RATING_LABEL, SelfRating, VERDICT_LABEL,
  normalizePracticeRecord, normalizePracticeSession, normalizePracticeSessions,
  normalizePositions, normalizeResumes, newRequestId, isoTime, strOf,
} from "@/lib/career";
import { showToast } from "../components/Toast";
import { Shell } from "../components/Shell";

type HomeTab = "bank" | "ai";

function feedbackTextList(title: string, items: string[]): React.ReactNode {
  if (items.length === 0) return null;
  return (
    <>
      <h4>{title}</h4>
      <ul className="ai-list">{items.map((item, i) => <li key={i}>{item}</li>)}</ul>
    </>
  );
}

function FeedbackCard({ feedback }: { feedback: AiFeedback }) {
  return (
    <div className="ai-card">
      <div className="ai-card-head">
        <h4>AI 批改</h4>
        <div className="match-row">
          <span>得分</span>
          <span className="match-bar"><i style={{ width: `${Math.min(100, Math.max(0, feedback.score))}%` }} /></span>
          <b>{feedback.score}</b>
          <span className={`badge ${feedback.verdict === "GOOD" ? "green" : feedback.verdict === "POOR" ? "red" : "amber"}`}>
            {VERDICT_LABEL[feedback.verdict] ?? feedback.verdict}
          </span>
        </div>
      </div>
      {feedbackTextList("答得好的点", feedback.strengths)}
      {feedbackTextList("遗漏 / 错误点", feedback.gaps)}
      {feedback.referenceComparison && (
        <>
          <h4>与参考答案对照</h4>
          <p className="pre-wrap">{feedback.referenceComparison}</p>
        </>
      )}
      {feedbackTextList("改进建议", feedback.suggestions)}
      {feedbackTextList("参考要点", feedback.keyPoints)}
    </div>
  );
}

function PracticeContent() {
  const [positions, setPositions] = useState<PositionView[]>([]);
  const [resumes, setResumes] = useState<ResumeView[]>([]);
  const [positionId, setPositionId] = useState("");
  const [resumeId, setResumeId] = useState("");
  const [tab, setTab] = useState<HomeTab>("bank");
  const [size, setSize] = useState(10);
  const [count, setCount] = useState(5);
  const [types, setTypes] = useState<QuestionType[]>([]);
  const [generating, setGenerating] = useState(false);
  const [starting, setStarting] = useState(false);
  const [ongoing, setOngoing] = useState<PracticeSessionView[] | null>(null);
  const [session, setSession] = useState<PracticeSessionView | null>(null);
  const [answer, setAnswer] = useState("");
  const [submitting, setSubmitting] = useState(false);
  const [finishing, setFinishing] = useState(false);

  // 支持 ?session= 直接进入会话（错题重练 / 智能体跳转）
  useEffect(() => {
    const sid = new URLSearchParams(window.location.search).get("session") || "";
    if (sid) openSession(sid);
  }, []);

  const loadHome = useCallback(() => {
    get<unknown>("/career/positions").then((raw) => setPositions(normalizePositions(raw))).catch(() => {});
    get<unknown>("/career/resumes").then((raw) => setResumes(normalizeResumes(raw))).catch(() => {});
    get<unknown>("/questions/practice-sessions?status=ONGOING&page=0&size=20")
      .then((raw) => setOngoing(normalizePracticeSessions(raw)))
      .catch(() => setOngoing([]));
  }, []);
  useEffect(loadHome, [loadHome]);

  async function openSession(sessionId: string) {
    try {
      const raw = await get<unknown>(`/questions/practice-sessions/${sessionId}`);
      const s = normalizePracticeSession(raw);
      setSession(s);
      setAnswer("");
      window.history.replaceState(null, "", `/practice?session=${encodeURIComponent(s.id)}`);
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  async function startBank() {
    setStarting(true);
    try {
      const raw = await post<unknown>("/questions/practice-sessions", {
        source: "BANK_RECOMMEND",
        positionId: positionId || undefined,
        resumeId: resumeId || undefined,
        size,
      });
      const s = normalizePracticeSession(raw);
      setSession(s);
      setAnswer("");
      loadHome();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setStarting(false);
    }
  }

  async function generate() {
    setGenerating(true);
    try {
      const raw = await post<unknown>("/questions/ai-generate", {
        positionId: positionId || undefined,
        resumeId: resumeId || undefined,
        count,
        types: types.length ? types : undefined,
        requestId: newRequestId(),
      });
      const body = asRecord(raw);
      if (body.generated === true && typeof body.sessionId === "string" && body.sessionId) {
        showToast("AI 题组已生成，开始刷题");
        await openSession(body.sessionId);
        loadHome();
      } else {
        showToast(strOf(body.error, "AI 生题失败，可稍后重试"), true);
      }
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setGenerating(false);
    }
  }

  const records = session?.records ?? [];
  const currentIndex = records.findIndex((r) => !r.answered);
  const current: PracticeRecordView | null = currentIndex >= 0
    ? records[currentIndex]
    : records.length > 0 ? records[records.length - 1] : null;
  const answeredCount = records.filter((r) => r.answered).length;
  const isOngoing = session?.status === "ONGOING";
  const canAnswer = isOngoing && current !== null && !current.answered;

  async function submitAnswer() {
    if (!session || !current || !answer.trim()) return;
    setSubmitting(true);
    try {
      const raw = await post<unknown>(`/questions/practice-sessions/${session.id}/answers`, {
        recordId: current.id,
        userAnswer: answer.trim(),
        requestId: newRequestId(),
      });
      const body = asRecord(raw);
      const updated = normalizePracticeRecord(body.record);
      setSession((prev) => prev
        ? { ...prev, records: (prev.records ?? []).map((r) => (r.id === updated.id ? updated : r)) }
        : prev);
      const error = typeof body.error === "string" && body.error ? body.error : null;
      if (error) showToast(`批改失败可重试：${error}`, true);
      else showToast("已提交，AI 批改完成");
      setAnswer("");
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setSubmitting(false);
    }
  }

  // 批改失败重试：重发同请求；后端 record 已作答会返回 409，此时引导自评
  async function retryGrading() {
    if (!session || !current) return;
    setSubmitting(true);
    try {
      const raw = await post<unknown>(`/questions/practice-sessions/${session.id}/answers`, {
        recordId: current.id,
        userAnswer: current.userAnswer,
        requestId: newRequestId(),
      });
      const body = asRecord(raw);
      const updated = normalizePracticeRecord(body.record);
      setSession((prev) => prev
        ? { ...prev, records: (prev.records ?? []).map((r) => (r.id === updated.id ? updated : r)) }
        : prev);
      showToast("批改已生成");
    } catch (e) {
      showToast("作答已保存；AI 批改暂不可用，可直接自评后继续", true);
    } finally {
      setSubmitting(false);
    }
  }

  async function rate(rating: SelfRating) {
    if (!session || !current) return;
    try {
      const raw = await post<unknown>(`/questions/practice-sessions/${session.id}/records/${current.id}/self-rating`, {
        selfRating: rating,
      });
      const updated = normalizePracticeRecord(raw);
      setSession((prev) => prev
        ? { ...prev, records: (prev.records ?? []).map((r) => (r.id === updated.id ? updated : r)) }
        : prev);
      showToast(`已自评为「${SELF_RATING_LABEL[rating]}」`);
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  async function adopt(r: PracticeRecordView) {
    try {
      await post(`/questions/practice-records/${r.id}/adopt`);
      showToast("已采纳入题库（source=AI_ADOPTED）");
      await openSession(session?.id ?? "");
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  async function finish() {
    if (!session) return;
    const unanswered = (session.records ?? []).filter((r) => !r.answered).length;
    if (unanswered > 0 && !window.confirm(`还有 ${unanswered} 题未作答，确定结束会话？`)) return;
    setFinishing(true);
    try {
      const raw = await post<unknown>(`/questions/practice-sessions/${session.id}/finish`);
      setSession(normalizePracticeSession(raw));
      showToast("会话已结束，可到「错题复盘」查看统计");
      loadHome();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setFinishing(false);
    }
  }

  function backHome() {
    setSession(null);
    window.history.replaceState(null, "", "/practice");
    loadHome();
  }

  // ---------- 会话视图 ----------
  if (session) {
    return (
      <div className="page">
        <button className="ghost" onClick={backHome}>← 返回刷题首页</button>
        <header className="page-heading" style={{ marginTop: 12 }}>
          <h1>刷题 · {PRACTICE_SOURCE_LABEL[session.source]}</h1>
          <p className="hint">
            {session.status === "FINISHED" ? "会话已结束" : "进行中"} · 已答 {answeredCount}/{records.length} 题
            {session.source === "AI_GENERATED" && session.context && " · 题组因你的职位/简历而生，可在错题页溯源"}
            {" "}· 创建于 {isoTime(session.createdAt)}
          </p>
        </header>

        {records.length === 0 && <p className="empty">该会话没有题目</p>}

        {current && (
          <article className="card" style={{ padding: 18 }}>
            <div className="ai-chips">
              <span className="badge">{QUESTION_TYPE_LABEL[current.type as QuestionType] ?? current.type}</span>
              <span className={`badge ${current.difficulty === "HARD" ? "red" : current.difficulty === "MEDIUM" ? "amber" : "green"}`}>
                {DIFFICULTY_LABEL[current.difficulty as keyof typeof DIFFICULTY_LABEL] ?? current.difficulty}
              </span>
              {session.source === "AI_GENERATED" && <span className="badge amber">AI 生成</span>}
              {current.questionId === null && !current.adopted && isOngoing && current.answered && (
                <button className="ghost btn-sm" onClick={() => adopt(current)}>采纳入题库</button>
              )}
              {current.adopted && <span className="badge green">已入库</span>}
            </div>
            {current.tags.length > 0 && (
              <div className="ai-chips" style={{ marginTop: 6 }}>{current.tags.map((tag) => <span className="badge" key={tag}>{tag}</span>)}</div>
            )}
            <h2 style={{ margin: "10px 0 6px" }}>{current.title}</h2>
            <p className="pre-wrap">{current.content || "（无题目描述）"}</p>

            {!current.answered && isOngoing && (
              <>
                <textarea className="pre-wrap" rows={8} style={{ width: "100%", marginTop: 10 }} value={answer}
                  onChange={(e) => setAnswer(e.target.value)} placeholder="写下你的回答（提交后 AI 批改）" />
                <div className="toolbar" style={{ marginTop: 10 }}>
                  <button onClick={submitAnswer} disabled={submitting || !answer.trim()}>
                    {submitting ? "提交中…" : "提交作答"}
                  </button>
                  <span className="hint">第 {currentIndex + 1} / {records.length} 题</span>
                </div>
              </>
            )}

            {current.answered && (
              <>
                <div className="ai-card" style={{ marginTop: 12 }}>
                  <h4>我的作答</h4>
                  <p className="pre-wrap">{current.userAnswer}</p>
                  <p className="hint">作答于 {isoTime(current.answeredAt)}</p>
                  {current.aiFeedback === null && (
                    <div className="toolbar" style={{ margin: 0 }}>
                      <span className="hint" style={{ color: "var(--amber)" }}>批改失败可重试（作答已保存）</span>
                      {isOngoing && <button className="btn-sm" onClick={retryGrading} disabled={submitting}>{submitting ? "重试中…" : "重试批改"}</button>}
                    </div>
                  )}
                </div>
                {current.aiFeedback && <FeedbackCard feedback={current.aiFeedback} />}
                {current.referenceAnswer && (
                  <details style={{ marginTop: 10 }}>
                    <summary className="hint" style={{ cursor: "pointer" }}>查看参考答案</summary>
                    <p className="pre-wrap">{current.referenceAnswer}</p>
                  </details>
                )}
                {current.generatedQuestion && (
                  <details style={{ marginTop: 10 }}>
                    <summary className="hint" style={{ cursor: "pointer" }}>题目溯源（AI 原始题）</summary>
                    <p className="hint">{current.generatedQuestion.content}</p>
                  </details>
                )}
                {isOngoing && (
                  <div className="toolbar" style={{ marginTop: 10 }}>
                    <span className="hint">自评：</span>
                    {(["MASTERED", "FUZZY", "FAILED"] as SelfRating[]).map((rating) => (
                      <button
                        key={rating}
                        className={current.selfRating === rating ? "btn-sm" : "ghost btn-sm"}
                        onClick={() => rate(rating)}
                      >
                        {SELF_RATING_LABEL[rating]}
                      </button>
                    ))}
                    {current.selfRating && <span className="badge green">{SELF_RATING_LABEL[current.selfRating]}</span>}
                  </div>
                )}
              </>
            )}
          </article>
        )}

        <div className="toolbar" style={{ marginTop: 14 }}>
          {records.map((r, i) => (
            <span key={r.id} className={`badge ${!r.answered ? "" : r.selfRating === "MASTERED" ? "green" : r.selfRating === "FAILED" ? "red" : r.selfRating === "FUZZY" ? "amber" : "amber"}`} title={r.title}>
              {i + 1}
            </span>
          ))}
          {isOngoing && <span style={{ flex: 1 }} />}
          {isOngoing && <button className="ghost" onClick={finish} disabled={finishing}>{finishing ? "结束中…" : "结束会话"}</button>}
        </div>
      </div>
    );
  }

  // ---------- 首页视图 ----------
  return (
    <div className="page">
      <header className="page-heading">
        <h1>刷题</h1>
        <p className="hint">按当前申请职位与简历标签推荐题库题，或让 AI 针对目标 JD 生成题组；逐题作答后 AI 批改并自评，错题进入复盘。</p>
      </header>

      <section className="card" style={{ padding: 16 }}>
        <div className="section-title" style={{ marginTop: 0 }}>开始新会话</div>
        <div className="career-form-grid">
          <label>关联职位（可选）<select value={positionId} onChange={(e) => setPositionId(e.target.value)}>
            <option value="">不关联</option>
            {positions.map((p) => <option key={p.id} value={p.id}>{p.title}</option>)}
          </select></label>
          <label>关联简历（可选）<select value={resumeId} onChange={(e) => setResumeId(e.target.value)}>
            <option value="">不关联</option>
            {resumes.map((r) => <option key={r.id} value={r.id}>{r.filename}（v{r.version}）</option>)}
          </select></label>
        </div>
        <div className="toolbar" style={{ margin: "0 0 10px" }}>
          <button className={tab === "bank" ? "btn-sm" : "ghost btn-sm"} onClick={() => setTab("bank")}>题库推荐</button>
          <button className={tab === "ai" ? "btn-sm" : "ghost btn-sm"} onClick={() => setTab("ai")}>AI 生题（消耗 1 次配额）</button>
        </div>
        {tab === "bank" && (
          <div className="toolbar" style={{ margin: 0 }}>
            <label className="hint" style={{ display: "grid", gap: 4 }}>推荐题数（1~20）
              <input type="number" min={1} max={20} value={size} onChange={(e) => setSize(Math.min(20, Math.max(1, Number(e.target.value) || 10)))} style={{ width: 120 }} />
            </label>
            <button onClick={startBank} disabled={starting}>{starting ? "创建中…" : "开始推荐刷题"}</button>
            <span className="hint">无关联时按全局热门兜底。</span>
          </div>
        )}
        {tab === "ai" && (
          <>
            <div className="career-form-grid">
              <label>题数（1~10）<input type="number" min={1} max={10} value={count} onChange={(e) => setCount(Math.min(10, Math.max(1, Number(e.target.value) || 5)))} /></label>
            </div>
            <div className="toolbar" style={{ margin: 0 }}>
              <span className="hint">题型（不选则混合）：</span>
              {QUESTION_TYPES.map((t) => (
                <button key={t} className={types.includes(t) ? "btn-sm" : "ghost btn-sm"}
                  onClick={() => setTypes((prev) => (prev.includes(t) ? prev.filter((item) => item !== t) : [...prev, t]))}>
                  {QUESTION_TYPE_LABEL[t]}
                </button>
              ))}
            </div>
            <div className="toolbar" style={{ marginTop: 10 }}>
              <button onClick={generate} disabled={generating}>{generating ? "生成中…" : "AI 生成题组并开始"}</button>
              <span className="hint">失败自动退款，可重试。</span>
            </div>
          </>
        )}
      </section>

      <div className="section-head">
        <h2 className="section-title">进行中的会话</h2>
        <p className="hint">继续未完成的刷题。</p>
      </div>
      {ongoing === null && <p className="hint" role="status">正在加载…</p>}
      {ongoing !== null && ongoing.length === 0 && <p className="empty" role="status">没有进行中的会话</p>}
      {(ongoing ?? []).map((s) => (
        <div className="list-item card" key={s.id} style={{ padding: 14, marginTop: 10, cursor: "pointer" }} onClick={() => openSession(s.id)}>
          <div>
            <div className="t">{PRACTICE_SOURCE_LABEL[s.source]} · {isoTime(s.createdAt)}</div>
            <div className="meta">{JSON.stringify(s.context ?? {})}</div>
          </div>
          <span className="badge amber">继续</span>
        </div>
      ))}
    </div>
  );
}

export default function PracticePage() {
  return (
    <Shell>
      <PracticeContent />
    </Shell>
  );
}
