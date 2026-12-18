"use client";

import { useRouter } from "next/navigation";
import { useCallback, useEffect, useState } from "react";
import { get, post } from "@/lib/api";
import { errText } from "@/lib/format";
import {
  DIFFICULTY_LABEL, Difficulty, PRACTICE_SOURCE_LABEL, PracticeRecordView,
  PracticeSource, QUESTION_TYPE_LABEL, QuestionType, ReviewView, SELF_RATING_LABEL,
  SelfRating, VERDICT_LABEL, normalizePracticeSession, normalizeReview,
} from "@/lib/career";
import { showToast } from "../components/Toast";
import { Shell } from "../components/Shell";

const SOURCE_FILTERS: { value: PracticeSource | ""; label: string }[] = [
  { value: "", label: "全部来源" },
  { value: "BANK_RECOMMEND", label: PRACTICE_SOURCE_LABEL.BANK_RECOMMEND },
  { value: "AI_GENERATED", label: PRACTICE_SOURCE_LABEL.AI_GENERATED },
  { value: "MANUAL", label: PRACTICE_SOURCE_LABEL.MANUAL },
];

function ReviewContent() {
  const router = useRouter();
  const [source, setSource] = useState<PracticeSource | "">("");
  const [review, setReview] = useState<ReviewView | null>(null);
  const [failed, setFailed] = useState(false);
  const [replayingId, setReplayingId] = useState("");

  const load = useCallback(() => {
    const query = source ? `?source=${source}&limit=50` : "?limit=50";
    get<unknown>(`/questions/practice/review${query}`)
      .then((raw) => {
        setReview(normalizeReview(raw));
        setFailed(false);
      })
      .catch((e) => {
        setFailed(true);
        showToast(errText(e), true);
      });
  }, [source]);
  useEffect(load, [load]);

  async function replay(r: PracticeRecordView) {
    if (!r.questionId) return;
    setReplayingId(r.id);
    try {
      const raw = await post<unknown>("/questions/practice-sessions", {
        source: "MANUAL",
        questionIds: [r.questionId],
      });
      const s = normalizePracticeSession(raw);
      router.push(`/practice?session=${encodeURIComponent(s.id)}`);
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setReplayingId("");
    }
  }

  return (
    <div className="page">
      <header className="page-heading">
        <h1>错题复盘</h1>
        <p className="hint">FUZZY / FAILED 自评的错题聚合重练；category 正确率、来源（JD/简历/推荐）分布与薄弱标签帮你定位短板。</p>
      </header>

      <div className="toolbar">
        {SOURCE_FILTERS.map((item) => (
          <button key={item.value} className={source === item.value ? "btn-sm" : "ghost btn-sm"} onClick={() => setSource(item.value)}>
            {item.label}
          </button>
        ))}
        <span className="hint">统计口径：正确率仅统计题库题且已自评的作答。</span>
      </div>

      {failed && <p className="empty" role="status">统计加载失败，请确认 question-service 可用后重试</p>}
      {!failed && review === null && <p className="hint" role="status">正在加载统计…</p>}

      {review && (
        <>
          <div className="stat-row">
            <div className="stat"><dt className="k">错题数</dt><dd className="v">{review.wrongRecords.length}</dd></div>
            <div className="stat"><dt className="k">薄弱标签</dt><dd className="v">{review.weakTags.length}</dd></div>
          </div>

          <div className="grid-2">
            <section className="card" style={{ padding: 16 }}>
              <div className="section-title" style={{ marginTop: 0 }}>分类正确率</div>
              {review.categoryAccuracy.length === 0 && <p className="hint">暂无数据（先去刷题并自评）</p>}
              <ul className="ai-plain">
                {review.categoryAccuracy.map((item) => (
                  <li key={item.category}>
                    <div className="match-row">
                      <span style={{ minWidth: 90 }}>{item.category}</span>
                      <span className="match-bar"><i style={{ width: `${Math.round(item.accuracy * 100)}%` }} /></span>
                      <span className="hint">{Math.round(item.accuracy * 100)}%（{item.mastered}/{item.total}）</span>
                    </div>
                  </li>
                ))}
              </ul>
            </section>
            <section className="card" style={{ padding: 16 }}>
              <div className="section-title" style={{ marginTop: 0 }}>来源分布</div>
              {review.sourceBreakdown.length === 0 && <p className="hint">暂无数据</p>}
              <table className="table">
                <thead><tr><th>来源</th><th>总数</th><th>已掌握</th><th>模糊</th><th>未掌握</th></tr></thead>
                <tbody>
                  {review.sourceBreakdown.map((item) => (
                    <tr key={item.source}>
                      <td>{PRACTICE_SOURCE_LABEL[item.source as PracticeSource] ?? item.source}</td>
                      <td>{item.total}</td><td>{item.mastered}</td><td>{item.fuzzy}</td><td>{item.failed}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
              {review.weakTags.length > 0 && (
                <>
                  <div className="section-title">薄弱标签（错题频次 Top5）</div>
                  <div className="ai-chips">
                    {review.weakTags.map((item) => <span className="badge red" key={item.tag}>{item.tag} × {item.count}</span>)}
                  </div>
                </>
              )}
            </section>
          </div>

          <div className="section-head">
            <h2 className="section-title">错题本（{review.wrongRecords.length}）</h2>
            <p className="hint">按作答时间倒序，最多 50 条；题库题可一键重练。</p>
          </div>
          {review.wrongRecords.length === 0 && <p className="empty" role="status">太棒了，当前筛选下没有错题</p>}
          {review.wrongRecords.map((r) => (
            <article className="card" key={r.id} style={{ padding: 16, marginTop: 12 }}>
              <div style={{ display: "flex", justifyContent: "space-between", gap: 10, flexWrap: "wrap", alignItems: "center" }}>
                <div style={{ minWidth: 0 }}>
                  <div className="ai-chips">
                    <span className="badge">{QUESTION_TYPE_LABEL[r.type as QuestionType] ?? r.type}</span>
                    <span className={`badge ${r.difficulty === "HARD" ? "red" : r.difficulty === "MEDIUM" ? "amber" : "green"}`}>
                      {DIFFICULTY_LABEL[r.difficulty as Difficulty] ?? r.difficulty}
                    </span>
                    <span className={`badge ${r.selfRating === "FAILED" ? "red" : "amber"}`}>
                      {r.selfRating ? SELF_RATING_LABEL[r.selfRating] : "未自评"}
                    </span>
                    {r.questionId === null && <span className="badge amber">AI 生成题</span>}
                    {r.aiFeedback && (
                      <span className={`badge ${r.aiFeedback.verdict === "GOOD" ? "green" : r.aiFeedback.verdict === "POOR" ? "red" : "amber"}`}>
                        批改 {r.aiFeedback.score} · {VERDICT_LABEL[r.aiFeedback.verdict] ?? r.aiFeedback.verdict}
                      </span>
                    )}
                  </div>
                  <h3 style={{ margin: "8px 0 4px" }}>{r.title}</h3>
                  <p className="hint" style={{ margin: 0 }}>作答于 {r.answeredAt ? new Date(r.answeredAt * 1000).toLocaleString("zh-CN") : "—"}</p>
                </div>
                {r.questionId && (
                  <button className="btn-sm" onClick={() => replay(r)} disabled={replayingId === r.id}>
                    {replayingId === r.id ? "创建中…" : "重练此题"}
                  </button>
                )}
              </div>
              <details style={{ marginTop: 8 }}>
                <summary className="hint" style={{ cursor: "pointer" }}>展开我的作答与批改</summary>
                <p className="pre-wrap" style={{ marginTop: 8 }}><b>我的作答：</b>{r.userAnswer}</p>
                {r.aiFeedback && (
                  <div className="ai-card">
                    {r.aiFeedback.gaps.length > 0 && (
                      <>
                        <h4>遗漏 / 错误点</h4>
                        <ul className="ai-list">{r.aiFeedback.gaps.map((item, i) => <li key={i}>{item}</li>)}</ul>
                      </>
                    )}
                    {r.aiFeedback.suggestions.length > 0 && (
                      <>
                        <h4>改进建议</h4>
                        <ul className="ai-list">{r.aiFeedback.suggestions.map((item, i) => <li key={i}>{item}</li>)}</ul>
                      </>
                    )}
                  </div>
                )}
                {r.referenceAnswer && (
                  <>
                    <p className="hint" style={{ marginTop: 8 }}><b>参考答案：</b></p>
                    <p className="pre-wrap">{r.referenceAnswer}</p>
                  </>
                )}
              </details>
            </article>
          ))}
        </>
      )}
    </div>
  );
}

export default function ReviewPage() {
  return (
    <Shell>
      <ReviewContent />
    </Shell>
  );
}
