"use client";

/**
 * 题库管理：刷题题库 CRUD、发布/下架与统计。
 * 数据经 admin-service 透传 question-service（形状 = 计划三 Produces 第 4 节管理端）。
 */
import { useCallback, useEffect, useState } from "react";
import { asArray, asRecord, del, get, patch, post } from "@/lib/api";
import { errText } from "@/lib/format";
import {
  DIFFICULTIES, DIFFICULTY_LABEL, QUESTION_TYPES, QUESTION_TYPE_LABEL,
  QuestionType, QuestionView, normalizeQuestion,
} from "@/lib/career";
import { showToast } from "../components/Toast";

interface QuestionStats {
  total: number; draft: number; published: number; disabled: number;
  byType: Record<string, number>; byCategory: Record<string, number>;
}

interface QuestionPage {
  items: QuestionView[]; total: number; page: number; size: number;
}

const PAGE_SIZE = 20;

function emptyForm() {
  return { title: "", content: "", type: "CONCEPT" as QuestionType, category: "", difficulty: "MEDIUM", tags: "", referenceAnswer: "", status: "DRAFT" };
}

function QuestionsSection() {
  const [stats, setStats] = useState<QuestionStats | null>(null);
  const [pageData, setPageData] = useState<QuestionPage | null>(null);
  const [page, setPage] = useState(0);
  const [filter, setFilter] = useState({ status: "", type: "", category: "", keyword: "" });
  const [editing, setEditing] = useState<QuestionView | null>(null);
  const [form, setForm] = useState(emptyForm());
  const [isNew, setIsNew] = useState(false);
  const [busy, setBusy] = useState(false);

  const loadStats = useCallback(() => {
    get<unknown>("/admin/questions/stats")
      .then((raw) => {
        const r = asRecord(raw);
        setStats({
          total: Number(r.total ?? 0) || 0, draft: Number(r.draft ?? 0) || 0,
          published: Number(r.published ?? 0) || 0, disabled: Number(r.disabled ?? 0) || 0,
          byType: (asRecord(r.byType) as Record<string, number>) ?? {},
          byCategory: (asRecord(r.byCategory) as Record<string, number>) ?? {},
        });
      })
      .catch((e) => showToast(errText(e), true));
  }, []);

  const loadList = useCallback(() => {
    const params = new URLSearchParams();
    if (filter.status) params.set("status", filter.status);
    if (filter.type) params.set("type", filter.type);
    if (filter.category) params.set("category", filter.category);
    if (filter.keyword) params.set("keyword", filter.keyword);
    params.set("page", String(page));
    params.set("size", String(PAGE_SIZE));
    get<unknown>(`/admin/questions?${params.toString()}`)
      .then((raw) => {
        const r = asRecord(raw);
        setPageData({
          items: asArray(r.items).map(normalizeQuestion),
          total: Number(r.total ?? 0) || 0,
          page: Number(r.page ?? 0) || 0,
          size: Number(r.size ?? PAGE_SIZE) || PAGE_SIZE,
        });
      })
      .catch((e) => showToast(errText(e), true));
  }, [filter, page]);

  useEffect(() => { loadStats(); }, [loadStats]);
  useEffect(() => { loadList(); }, [loadList]);

  function openCreate() {
    setIsNew(true);
    setForm(emptyForm());
    setEditing({} as QuestionView);
  }

  function openEdit(q: QuestionView) {
    setIsNew(false);
    setForm({
      title: q.title, content: q.content, type: (q.type as QuestionType) ?? "CONCEPT",
      category: q.category, difficulty: (q.difficulty as "EASY" | "MEDIUM" | "HARD") ?? "MEDIUM",
      tags: q.tags.join(","), referenceAnswer: q.referenceAnswer ?? "", status: q.status === "PUBLISHED" ? "PUBLISHED" : "DRAFT",
    });
    setEditing(q);
  }

  async function save() {
    if (!form.title.trim()) { showToast("题目标题必填（≤200 字）", true); return; }
    const tagList = form.tags.split(/[,，]/).map((t) => t.trim()).filter(Boolean);
    const body = {
      title: form.title.trim(),
      content: form.content.trim() || undefined,
      type: form.type,
      category: form.category.trim() || undefined,
      difficulty: form.difficulty,
      tags: tagList.length ? tagList : undefined,
      referenceAnswer: form.referenceAnswer.trim() || undefined,
      status: form.status,
    };
    setBusy(true);
    try {
      if (isNew) {
        await post("/admin/questions", body);
        showToast("题目已创建");
      } else if (editing) {
        await patch(`/admin/questions/${editing.id}`, body);
        showToast("题目已保存");
      }
      setEditing(null);
      loadList();
      loadStats();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setBusy(false);
    }
  }

  async function toggleStatus(q: QuestionView) {
    const target = q.status === "PUBLISHED" ? "disable" : "publish";
    try {
      await post(`/admin/questions/${q.id}/${target}`);
      showToast(target === "publish" ? "已发布" : "已下架");
      loadList();
      loadStats();
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  async function remove(q: QuestionView) {
    if (!window.confirm(`确定删除题目「${q.title}」？`)) return;
    try {
      await del(`/admin/questions/${q.id}`);
      showToast("题目已删除");
      loadList();
      loadStats();
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  const totalPages = pageData ? Math.max(1, Math.ceil(pageData.total / PAGE_SIZE)) : 1;

  return (
    <section>
      <div className="stat-row">
        <div className="stat"><dt className="k">总题数</dt><dd className="v">{stats?.total ?? "—"}</dd></div>
        <div className="stat"><dt className="k">草稿</dt><dd className="v">{stats?.draft ?? "—"}</dd></div>
        <div className="stat"><dt className="k">已发布</dt><dd className="v">{stats?.published ?? "—"}</dd></div>
        <div className="stat"><dt className="k">已下架</dt><dd className="v">{stats?.disabled ?? "—"}</dd></div>
      </div>
      {stats && (
        <p className="hint">
          按类型：{Object.entries(stats.byType).map(([key, count]) => `${QUESTION_TYPE_LABEL[key as QuestionType] ?? key} ${count}`).join(" · ") || "—"}
        </p>
      )}
      {stats && Object.keys(stats.byCategory).length > 0 && (
        <p className="hint">按方向：{Object.entries(stats.byCategory).map(([key, count]) => `${key} ${count}`).join(" · ")}</p>
      )}

      {editing !== null && (
        <div className="card" style={{ padding: 16, marginBottom: 14 }}>
          <div className="section-title" style={{ marginTop: 0 }}>{isNew ? "新建题目" : `编辑题目`}</div>
          <div className="career-form-grid">
            <label style={{ gridColumn: "1 / -1" }}>标题 *（≤200 字）<input value={form.title} onChange={(e) => setForm({ ...form, title: e.target.value })} /></label>
            <label>题型<select value={form.type} onChange={(e) => setForm({ ...form, type: e.target.value as QuestionType })}>
              {QUESTION_TYPES.map((t) => <option key={t} value={t}>{QUESTION_TYPE_LABEL[t]}</option>)}
            </select></label>
            <label>岗位方向 / 分类<input value={form.category} onChange={(e) => setForm({ ...form, category: e.target.value })} placeholder="如 后端开发" /></label>
            <label>难度<select value={form.difficulty} onChange={(e) => setForm({ ...form, difficulty: e.target.value as "EASY" | "MEDIUM" | "HARD" })}>
              {DIFFICULTIES.map((d) => <option key={d} value={d}>{DIFFICULTY_LABEL[d]}</option>)}
            </select></label>
            <label>状态<select value={form.status} onChange={(e) => setForm({ ...form, status: e.target.value })}>
              <option value="DRAFT">草稿</option>
              <option value="PUBLISHED">发布</option>
            </select></label>
            <label style={{ gridColumn: "1 / -1" }}>标签（逗号分隔）<input value={form.tags} onChange={(e) => setForm({ ...form, tags: e.target.value })} placeholder="Java, 集合, Redis" /></label>
            <label style={{ gridColumn: "1 / -1" }}>题目内容（Markdown）<textarea className="pre-wrap" rows={4} value={form.content} onChange={(e) => setForm({ ...form, content: e.target.value })} /></label>
            <label style={{ gridColumn: "1 / -1" }}>参考答案（Markdown）<textarea className="pre-wrap" rows={6} value={form.referenceAnswer} onChange={(e) => setForm({ ...form, referenceAnswer: e.target.value })} /></label>
          </div>
          <div className="toolbar" style={{ margin: 0 }}>
            <button onClick={save} disabled={busy}>{busy ? "保存中…" : "保存"}</button>
            <button className="ghost" onClick={() => setEditing(null)}>取消</button>
          </div>
        </div>
      )}

      <div className="toolbar">
        <select value={filter.status} onChange={(e) => { setFilter({ ...filter, status: e.target.value }); setPage(0); }}>
          <option value="">全部状态</option>
          <option value="DRAFT">草稿</option>
          <option value="PUBLISHED">已发布</option>
          <option value="DISABLED">已下架</option>
        </select>
        <select value={filter.type} onChange={(e) => { setFilter({ ...filter, type: e.target.value }); setPage(0); }}>
          <option value="">全部题型</option>
          {QUESTION_TYPES.map((t) => <option key={t} value={t}>{QUESTION_TYPE_LABEL[t]}</option>)}
        </select>
        <input value={filter.category} onChange={(e) => { setFilter({ ...filter, category: e.target.value }); setPage(0); }} placeholder="分类筛选" style={{ width: 140 }} />
        <input value={filter.keyword} onChange={(e) => { setFilter({ ...filter, keyword: e.target.value }); setPage(0); }} placeholder="标题关键词" style={{ width: 180 }} />
        <span style={{ flex: 1 }} />
        <button className="btn-sm" onClick={openCreate}>+ 新建题目</button>
      </div>

      <table className="table">
        <thead><tr><th>标题</th><th>题型</th><th>分类</th><th>难度</th><th>来源</th><th>状态</th><th>操作</th></tr></thead>
        <tbody>
          {(pageData?.items ?? []).map((q) => (
            <tr key={q.id}>
              <td><strong>{q.title}</strong><small style={{ display: "block", color: "var(--text-dim)" }}>{q.tags.join("、")}</small></td>
              <td>{QUESTION_TYPE_LABEL[q.type as QuestionType] ?? q.type}</td>
              <td>{q.category || "—"}</td>
              <td>{DIFFICULTY_LABEL[q.difficulty as "EASY" | "MEDIUM" | "HARD"] ?? q.difficulty}</td>
              <td>{q.source === "AI_ADOPTED" ? "AI 采纳" : "人工"}</td>
              <td><span className={`badge ${q.status === "PUBLISHED" ? "green" : q.status === "DISABLED" ? "red" : ""}`}>{q.status === "PUBLISHED" ? "已发布" : q.status === "DISABLED" ? "已下架" : "草稿"}</span></td>
              <td>
                <div style={{ display: "flex", gap: 6 }}>
                  <button className="ghost btn-sm" onClick={() => openEdit(q)}>编辑</button>
                  {q.status !== "DISABLED" && (
                    <button className="ghost btn-sm" onClick={() => toggleStatus(q)}>{q.status === "PUBLISHED" ? "下架" : "发布"}</button>
                  )}
                  <button className="ghost btn-sm" onClick={() => remove(q)}>删除</button>
                </div>
              </td>
            </tr>
          ))}
          {pageData !== null && pageData.items.length === 0 && (
            <tr><td colSpan={7} style={{ textAlign: "center", color: "var(--text-faint)", padding: 24 }}>没有匹配的题目</td></tr>
          )}
        </tbody>
      </table>

      {pageData && (
        <div className="toolbar">
          <span className="hint">共 {pageData.total} 题 · 第 {pageData.page + 1}/{totalPages} 页</span>
          <span style={{ flex: 1 }} />
          <button className="ghost btn-sm" disabled={page <= 0} onClick={() => setPage(page - 1)}>上一页</button>
          <button className="ghost btn-sm" disabled={page >= totalPages - 1} onClick={() => setPage(page + 1)}>下一页</button>
        </div>
      )}
    </section>
  );
}

export default QuestionsSection;
