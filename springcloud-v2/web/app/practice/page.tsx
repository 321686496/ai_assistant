"use client";

import { useCallback, useEffect, useState } from "react";
import { asRecord, get, post } from "@/lib/api";
import { errText } from "@/lib/format";
import {
  AiFeedback, DIFFICULTY_LABEL, GradingMode, PositionView, PRACTICE_SOURCE_LABEL,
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
  const [gradingMode, setGradingMode] = useState<GradingMode>("IMMEDIATE");
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [retrying, setRetrying] = useState(false);
  const [history, setHistory] = useState<PracticeSessionView[]>([]);
  const [historyPage, setHistoryPage] = useState(0);
  const [historyError, setHistoryError] = useState(false);
  const [historyLoaded, setHistoryLoaded] = useState(false);
  const [historyLoading, setHistoryLoading] = useState(false);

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

  const loadHistory = useCallback(async (page: number) => {
    setHistoryError(false);
    setHistoryLoading(true);
    try {
      const raw = await get<unknown>(`/questions/practice-sessions?status=FINISHED&page=${page}&size=10`);
      const items = normalizePracticeSessions(raw);
      setHistory((prev) => page === 0 ? items : [...prev, ...items.filter((item) => !prev.some((old) => old.id === item.id))]);
      setHistoryPage(items.length === 10 ? page + 1 : -1);
      setHistoryLoaded(true);
    } catch {
      setHistoryError(true);
    } finally {
      setHistoryLoading(false);
    }
  }, []);
  useEffect(() => { void loadHistory(0); }, [loadHistory]);

  const sessionId = session?.id;
  const pending = session?.records?.some((record) => record.gradingStatus === "QUEUED" || record.gradingStatus === "GRADING") ?? false;
  useEffect(() => {
    if (!sessionId || !pending || submitting || finishing || retrying) return;
    let cancelled = false;
    let timer: ReturnType<typeof setTimeout>;
    const refresh = async () => {
      try {
        const next = normalizePracticeSession(await get<unknown>(`/questions/practice-sessions/${sessionId}`));
        if (!cancelled) setSession((prev) => prev?.id === sessionId ? {
          ...prev,
          records: prev.records?.map((record) => {
            const updated = next.records?.find((item) => item.id === record.id);
            if (!updated || !["QUEUED", "GRADING"].includes(record.gradingStatus)) return record;
            return { ...record, gradingStatus: updated.gradingStatus, aiFeedback: updated.aiFeedback };
          }) ?? null,
        } : prev);
      } catch { /* transient refresh failure; keep the saved result and try again */ }
      if (!cancelled) timer = setTimeout(refresh, 2000);
    };
    timer = setTimeout(refresh, 1000);
    return () => { cancelled = true; clearTimeout(timer); };
  }, [sessionId, pending, submitting, finishing, retrying]);

  async function openSession(sessionId: string) {
    try {
      const raw = await get<unknown>(`/questions/practice-sessions/${sessionId}`);
      const s = normalizePracticeSession(raw);
      setSession(s);
      setSelectedId(null);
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
        gradingMode,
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
        gradingMode,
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
  const isOngoing = session?.status === "ONGOING";
  const current = records.find((r) => r.id === selectedId)
    ?? (isOngoing && currentIndex >= 0 ? records[currentIndex] : records[0]);
  const answeredCount = records.filter((r) => r.answered).length;
  const graded = records.flatMap((r) => r.aiFeedback ? [r.aiFeedback.score] : []);
  const deferred = session?.gradingMode === "AFTER_FINISH";

  function updateRecord(updated: PracticeRecordView) {
    setSession((prev) => prev?.id === updated.sessionId
      ? { ...prev, records: (prev.records ?? []).map((r) => r.id === updated.id ? updated : r) }
      : prev);
  }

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
      updateRecord(updated);
      const next = records.find((r) => r.id !== current.id && !r.answered);
      setSelectedId(deferred ? next?.id ?? current.id : current.id);
      setAnswer("");
      showToast(deferred ? "作答已保存" : "作答已保存，阅卷不影响继续答题");
      if (deferred && !next) await finish(true);
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setSubmitting(false);
    }
  }

  async function retryGrading() {
    if (!session || !current || retrying) return;
    setRetrying(true);
    try {
      const raw = await post<unknown>(`/questions/practice-sessions/${session.id}/records/${current.id}/retry-grading`);
      updateRecord(normalizePracticeRecord(raw));
      showToast("已重新安排阅卷");
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setRetrying(false);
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

  async function finish(allSaved = false) {
    if (!session || finishing) return;
    const unanswered = (session.records ?? []).filter((r) => !r.answered).length;
    if (!allSaved && unanswered > 0 && !window.confirm(`还有 ${unanswered} 题未作答，确定交卷？`)) return;
    setFinishing(true);
    try {
      const raw = await post<unknown>(`/questions/practice-sessions/${session.id}/finish`);
      setSession(normalizePracticeSession(raw));
      setSelectedId(null);
      showToast("已交卷，可在下方逐题查看成绩");
      loadHome();
      void loadHistory(0);
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setFinishing(false);
    }
  }

  function backHome() {
    setSession(null);
    setSelectedId(null);
    setAnswer("");
    window.history.replaceState(null, "", "/practice");
    loadHome();
  }

  // ---------- 会话视图 ----------
  if (session) {
    return (
      <div className="page">
        <button className="ghost" onClick={backHome} disabled={submitting || finishing || retrying}>返回刷题首页</button>
        <header className="page-heading" style={{ marginTop: 12 }}>
          <h1>刷题 · {PRACTICE_SOURCE_LABEL[session.source]}</h1>
          <p className="hint">
            {session.status === "FINISHED" ? "会话已结束" : "进行中"} · 已答 {answeredCount}/{records.length} 题
            {session.source === "AI_GENERATED" && session.context && " · 题组因你的职位/简历而生，可在错题页溯源"}
            {" "}· 创建于 {isoTime(session.createdAt)}
          </p>
          <p className="hint">{deferred ? "交卷后统一阅卷" : "提交后立即阅卷"}</p>
          {!isOngoing && <p role="status">已阅 {graded.length}/{answeredCount} 题{graded.length > 0 && ` · 已阅平均分 ${Math.round(graded.reduce((sum, score) => sum + score, 0) / graded.length)}`}{pending && " · 阅卷中，结果将自动更新"}</p>}
        </header>

        <nav aria-label="题号导航" className="toolbar" style={{ flexWrap: "wrap", marginBottom: 12 }}>
          {records.map((r, i) => (
            <button type="button" key={r.id} aria-current={current?.id === r.id ? "step" : undefined}
              title={r.title} disabled={submitting || finishing}
              className={current?.id === r.id ? "btn-sm" : "ghost btn-sm"}
              onClick={() => { setAnswer(""); setSelectedId(r.id); }}>
              {i + 1} · {r.aiFeedback ? `${r.aiFeedback.score} 分` : r.answered ? "已答" : "未答"}
            </button>
          ))}
        </nav>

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
                  onChange={(e) => setAnswer(e.target.value)} aria-label="我的作答" placeholder="写下你的回答" disabled={submitting || finishing} />
                <div className="toolbar" style={{ marginTop: 10 }}>
                  <button onClick={submitAnswer} disabled={submitting || finishing || !answer.trim()}>
                    {submitting ? "提交中…" : "提交作答"}
                  </button>
                  <span className="hint">第 {records.indexOf(current) + 1} / {records.length} 题</span>
                </div>
              </>
            )}

            {!current.answered && !isOngoing && <p className="hint">本题未作答，不计入平均分。</p>}
            {!current.answered && current.referenceAnswer && <details><summary>查看参考答案</summary><p className="pre-wrap">{current.referenceAnswer}</p></details>}
            {current.answered && (
              <>
                <div className="ai-card" style={{ marginTop: 12 }}>
                  <h4>我的作答</h4>
                  <p className="pre-wrap">{current.userAnswer}</p>
                  <p className="hint">作答于 {isoTime(current.answeredAt)}</p>
                  {!current.aiFeedback && (
                    <div className="toolbar" style={{ margin: 0 }}>
                      <span className="hint" role="status">{current.gradingStatus === "DEFERRED" ? "交卷后统一阅卷" :
                        current.gradingStatus === "QUEUED" ? "等待阅卷" : current.gradingStatus === "GRADING" ? "正在阅卷，可以先继续答题" :
                        current.gradingStatus === "FAILED" ? "阅卷失败，答案已保存" : "这道题还没有阅卷结果"}</span>
                      {["FAILED", "NOT_GRADED"].includes(current.gradingStatus) && !(isOngoing && deferred) &&
                        <button className="btn-sm" onClick={retryGrading} disabled={retrying || finishing}>{retrying ? "提交中…" : "重新阅卷"}</button>}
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
                {(!isOngoing || !deferred) && (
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

        {isOngoing && <div className="toolbar" style={{ marginTop: 14 }}>
          {current?.answered && currentIndex >= 0 && <button onClick={() => { setAnswer(""); setSelectedId(records[currentIndex].id); }} disabled={finishing}>继续答题</button>}
          <button className={currentIndex >= 0 ? "ghost" : undefined} onClick={() => void finish()} disabled={finishing || submitting}>
            {finishing ? "交卷中…" : "交卷并查看结果"}
          </button>
        </div>}
      </div>
    );
  }

  // ---------- 首页视图 ----------
  return (
    <div className="page">
      <header className="page-heading">
        <h1>刷题</h1>
        <p className="hint">从题库推荐或 AI 生成的题组开始练习，选择何时阅卷。</p>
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
          <label>阅卷方式<select value={gradingMode} onChange={(e) => setGradingMode(e.target.value as GradingMode)} disabled={starting || generating}>
            <option value="IMMEDIATE">提交后立即阅卷</option>
            <option value="AFTER_FINISH">答完后统一阅卷</option>
          </select></label>
        </div>
        <p className="hint">{gradingMode === "IMMEDIATE" ? "每题提交后开始阅卷，不用等结果就能继续答题。" : "逐题保存并继续，最后一题提交后统一阅卷。"}</p>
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
      <section aria-labelledby="practice-history">
        <div className="section-head">
          <h2 id="practice-history" className="section-title">刷题历史</h2>
          <p className="hint">打开已交卷的练习，按题号查看答案和阅卷结果。</p>
        </div>
        {historyLoading && <p className="hint" role="status">正在加载历史记录…</p>}
        {historyLoaded && !historyError && history.length === 0 && <p className="empty">还没有已交卷的练习</p>}
        {history.map((s) => (
          <div className="list-item card" key={s.id} style={{ padding: 14, marginTop: 10 }}>
            <div>
              <div className="t">{PRACTICE_SOURCE_LABEL[s.source]} · {isoTime(s.finishedAt ?? s.createdAt)}</div>
              <div className="meta">{s.gradingMode === "AFTER_FINISH" ? "交卷后统一阅卷" : "提交后立即阅卷"}</div>
            </div>
            <button className="ghost btn-sm" onClick={() => void openSession(s.id)}>查看详情</button>
          </div>
        ))}
        {historyError && <p role="alert">历史记录加载失败。</p>}
        {historyPage >= 0 && !historyLoading && (historyLoaded || historyError) && (
          <button className="ghost btn-sm" style={{ marginTop: 10 }} onClick={() => void loadHistory(historyPage)}>{historyError ? "重新加载" : "加载更多"}</button>
        )}
      </section>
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
