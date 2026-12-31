"use client";

/**
 * 题库管理：刷题题库 CRUD、发布/下架与统计。
 * 数据经 admin-service 透传 question-service（形状 = 计划三 Produces 第 4 节管理端）。
 */
import { useCallback, useEffect, useId, useRef, useState, type ReactNode } from "react";
import styles from "./questions.module.css";

type Category = { id: string; parentId: string | null; name: string };
type CategoryOption = Category & { path: string; depth: number };
type AdminQuestion = QuestionView & { categoryId?: string };
const BASE = "/admin/questions";

function flattenCategories(nodes: Category[], parent: string | null = null, prefix = "", depth = 0): CategoryOption[] {
  return nodes.filter((node) => node.parentId === parent).flatMap((node) => {
    const path = prefix ? `${prefix} / ${node.name}` : node.name;
    return [{ ...node, path, depth }, ...flattenCategories(nodes, node.id, path, depth + 1)];
  });
}

function Dialog({ title, busy, close, children }: { title: string; busy: boolean; close: () => void; children: ReactNode }) {
  const dialog = useRef<HTMLDialogElement>(null);
  const id = useId();
  useEffect(() => {
    const element = dialog.current;
    element?.showModal();
    return () => element?.close();
  }, []);
  return <dialog ref={dialog} className={styles.dialog} aria-labelledby={id} onCancel={(event) => {
    event.preventDefault();
    if (!busy) close();
  }}>
    <header className={styles.modalHeader}><h3 id={id}>{title}</h3><button className="ghost btn-sm" disabled={busy} onClick={close}>关闭</button></header>
    <div className={styles.modalBody}>{children}</div>
  </dialog>;
}

function CategorySelect({ options, value, onChange, required = false, empty = "未分类" }: {
  options: CategoryOption[]; value: string; onChange: (value: string) => void; required?: boolean; empty?: string;
}) {
  return <select value={value} onChange={(e) => onChange(e.target.value)} required={required}>
    <option value="">{required ? "请选择分类" : empty}</option>
    {options.map((node) => <option key={node.id} value={node.id}>{node.path}</option>)}
  </select>;
}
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
  items: AdminQuestion[]; total: number; page: number; size: number;
}

const PAGE_SIZE = 20;

function emptyForm() {
  return { title: "", content: "", type: "CONCEPT" as QuestionType, category: "", difficulty: "MEDIUM", tags: "", referenceAnswer: "", status: "DRAFT" };
}

function QuestionsSection({ initialStatus = "", canWrite = true }: { initialStatus?: "" | "DRAFT"; canWrite?: boolean }) {
  const [stats, setStats] = useState<QuestionStats | null>(null);
  const [pageData, setPageData] = useState<QuestionPage | null>(null);
  const [page, setPage] = useState(0);
  const [filter, setFilter] = useState({ status: String(initialStatus), type: "", categoryId: "", keyword: "", difficulty: "", source: "" });
  const [keyword, setKeyword] = useState("");
  const [categories, setCategories] = useState<Category[]>([]);
  const [categoriesReady, setCategoriesReady] = useState(false);
  const [categoryError, setCategoryError] = useState("");
  const [categoryModal, setCategoryModal] = useState<{ node?: Category; parentId: string; name: string } | null>(null);
  const [aiOpen, setAiOpen] = useState(false);
  const [editing, setEditing] = useState<AdminQuestion | null>(null);
  const [listLoading, setListLoading] = useState(true);
  const [listError, setListError] = useState("");
  const listRequest = useRef(0);
  const [form, setForm] = useState(emptyForm());
  const [isNew, setIsNew] = useState(false);
  const [busy, setBusy] = useState(false);
  const [modalError, setModalError] = useState("");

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

  const loadCategories = useCallback(() => {
    get<Category[]>(`${BASE}/categories`).then((nodes) => {
      setCategories(nodes);
      setCategoriesReady(true);
      setCategoryError("");
    }).catch((e) => { setCategoriesReady(false); setCategoryError(errText(e)); });
  }, []);
  useEffect(() => { loadCategories(); }, [loadCategories]);

  const loadList = useCallback(() => {
    const request = ++listRequest.current;
    setListLoading(true);
    setListError("");
    const params = new URLSearchParams();
    Object.entries(filter).forEach(([key, value]) => { if (value) params.set(key, value); });
    params.set("page", String(page));
    params.set("size", String(PAGE_SIZE));
    get<unknown>(`/admin/questions?${params.toString()}`)
      .then((raw) => {
        if (request !== listRequest.current) return;
        const r = asRecord(raw);
        const total = Number(r.total ?? 0);
        if (page > Math.max(0, Math.ceil(total / PAGE_SIZE) - 1)) {
          setPage(Math.max(0, Math.ceil(total / PAGE_SIZE) - 1));
          return;
        }
        setPageData({
          items: asArray(r.items).map((item) => ({ ...normalizeQuestion(item), categoryId: String(asRecord(item).categoryId ?? "") })),
          total, page: Number(r.page ?? 0), size: Number(r.size ?? PAGE_SIZE),
        });
        setListLoading(false);
      })
      .catch((e) => {
        if (request !== listRequest.current) return;
        setListError(errText(e));
        setListLoading(false);
      });
  }, [filter, page]);

  useEffect(() => { loadStats(); }, [loadStats]);
  useEffect(() => { loadList(); }, [loadList]);

  function openCreate() {
    setModalError("");
    setIsNew(true);
    setForm({ ...emptyForm(), category: filter.categoryId === "unclassified" ? "" : filter.categoryId });
    setEditing({} as AdminQuestion);
  }

  function openEdit(q: AdminQuestion) {
    setModalError("");
    setIsNew(false);
    setForm({
      title: q.title, content: q.content, type: (q.type as QuestionType) ?? "CONCEPT",
      category: q.categoryId ?? "", difficulty: (q.difficulty as "EASY" | "MEDIUM" | "HARD") ?? "MEDIUM",
      tags: q.tags.join(","), referenceAnswer: q.referenceAnswer ?? "", status: q.status === "PUBLISHED" ? "PUBLISHED" : "DRAFT",
    });
    setEditing(q);
  }

  async function save() {
    setModalError("");
    if (!form.title.trim()) { setModalError("请输入题目标题"); return; }
    const tagList = form.tags.split(/[,，]/).map((t) => t.trim()).filter(Boolean);
    const body = {
      title: form.title.trim(),
      content: form.content.trim(),
      type: form.type,
      categoryId: form.category,
      difficulty: form.difficulty,
      tags: tagList,
      referenceAnswer: form.referenceAnswer.trim(),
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
      setModalError(errText(e));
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

  const options = flattenCategories(categories);
  const active = options.find((node) => node.id === filter.categoryId);
  function chooseCategory(categoryId: string) {
    setFilter((current) => ({ ...current, categoryId }));
    setPage(0);
  }
  async function saveCategory() {
    if (!categoryModal?.name.trim()) return;
    setBusy(true);
    try {
      const { node, parentId, name } = categoryModal;
      const result = node ? await patch<Category>(`${BASE}/categories/${node.id}`, { name: name.trim() })
        : await post<Category>(`${BASE}/categories`, { parentId: parentId || null, name: name.trim() });
      setCategories((current) => [...current.filter((item) => item.id !== result.id), result].sort((a, b) => a.name.localeCompare(b.name, "zh-CN")));
      chooseCategory(result.id);
      setCategoryModal(null);
      loadStats();
      if (node) loadList();
      showToast("分类已保存");
    } catch (e) { setModalError(errText(e)); }
    finally { setBusy(false); }
  }
  async function deleteCategory(node: Category) {
    if (!window.confirm(`删除「${node.name}」？此分类须无题目和子分类。`)) return;
    setBusy(true);
    try {
      await del(`${BASE}/categories/${node.id}`);
      setCategories((current) => current.filter((item) => item.id !== node.id));
      chooseCategory(node.parentId ?? "");
      showToast("分类已删除");
    } catch (e) { showToast(errText(e), true); }
    finally { setBusy(false); }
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

      {canWrite && editing !== null && (
        <Dialog title={isNew ? "新建题目" : "编辑题目"} busy={busy} close={() => setEditing(null)}>
          <form onSubmit={(event) => { event.preventDefault(); void save(); }}>
          <fieldset disabled={busy} className="career-form-grid">
            <label style={{ gridColumn: "1 / -1" }}>标题（必填）<input required maxLength={200} value={form.title} onChange={(e) => setForm({ ...form, title: e.target.value })} /></label>
            <label>题型<select value={form.type} onChange={(e) => setForm({ ...form, type: e.target.value as QuestionType })}>
              {QUESTION_TYPES.map((t) => <option key={t} value={t}>{QUESTION_TYPE_LABEL[t]}</option>)}
            </select></label>
            <label>分类<CategorySelect options={options} value={form.category} onChange={(category) => setForm({ ...form, category })} /></label>
            <label>难度<select value={form.difficulty} onChange={(e) => setForm({ ...form, difficulty: e.target.value as "EASY" | "MEDIUM" | "HARD" })}>
              {DIFFICULTIES.map((d) => <option key={d} value={d}>{DIFFICULTY_LABEL[d]}</option>)}
            </select></label>
            {isNew && <label>保存状态<select value={form.status} onChange={(e) => setForm({ ...form, status: e.target.value })}>
              <option value="DRAFT">草稿</option>
              <option value="PUBLISHED">发布</option>
            </select></label>}
            <label style={{ gridColumn: "1 / -1" }}>标签（逗号分隔）<input value={form.tags} onChange={(e) => setForm({ ...form, tags: e.target.value })} placeholder="Java, 集合, Redis" /></label>
            <label style={{ gridColumn: "1 / -1" }}>题目内容（Markdown）<textarea className="pre-wrap" rows={4} value={form.content} onChange={(e) => setForm({ ...form, content: e.target.value })} /></label>
            <label style={{ gridColumn: "1 / -1" }}>参考答案（Markdown）<textarea className="pre-wrap" rows={6} value={form.referenceAnswer} onChange={(e) => setForm({ ...form, referenceAnswer: e.target.value })} /></label>
          </fieldset>
          {modalError && <p role="alert">{modalError}</p>}
          <div className={styles.actions}>
            <button type="button" className="ghost" disabled={busy} onClick={() => setEditing(null)}>取消</button>
            <button type="submit" disabled={busy}>{busy ? "保存中…" : "保存题目"}</button>
          </div>
          </form>
        </Dialog>
      )}
      {canWrite && categoryModal && <Dialog title={categoryModal.node ? "重命名分类" : "新建分类"} busy={busy} close={() => setCategoryModal(null)}>
        <form onSubmit={(event) => { event.preventDefault(); void saveCategory(); }}>
          <fieldset disabled={busy} className="career-form-grid">
            {!categoryModal.node && <label>上级分类<CategorySelect options={options} value={categoryModal.parentId} empty="无（一级分类）" onChange={(parentId) => setCategoryModal({ ...categoryModal, parentId })} /></label>}
            <label>分类名称<input required maxLength={64} value={categoryModal.name} onChange={(e) => setCategoryModal({ ...categoryModal, name: e.target.value })} /></label>
          </fieldset>
          {modalError && <p role="alert">{modalError}</p>}
          <div className={styles.actions}><button type="submit" disabled={busy}>{busy ? "保存中…" : "保存分类"}</button></div>
        </form>
      </Dialog>}
      {canWrite && aiOpen && <AiBatch options={options} initialCategory={active?.id ?? ""} close={() => setAiOpen(false)} saved={(categoryId) => {
        setAiOpen(false);
        setKeyword("");
        setFilter({ status: "DRAFT", type: "", categoryId, keyword: "", difficulty: "", source: "AI_ADOPTED" });
        setPage(0);
        loadStats();
      }} />}

      <div className={styles.workspace}>
      <aside className={styles.sidebar} aria-label="分类目录">
        <header><h3>分类目录</h3>{canWrite && <button className="ghost btn-sm" disabled={!categoriesReady || busy} onClick={() => { setModalError(""); setCategoryModal({ parentId: "", name: "" }); }}>新建分类</button>}</header>
        <nav aria-label="按分类筛选">
          {[{ id: "", name: "全部题目", depth: 0, path: "全部题目" }, { id: "unclassified", name: "未分类", depth: 0, path: "未分类" }, ...options].map((node) => <button
            className="ghost" key={node.id} title={node.path} aria-pressed={filter.categoryId === node.id} style={{ paddingInlineStart: 10 + 12 * Math.min(node.depth, 8) }} onClick={() => chooseCategory(node.id)}>{node.name}</button>)}
        </nav>
        {categoryError && <p role="alert">{categoryError} <button className="ghost btn-sm" onClick={loadCategories}>重试</button></p>}
        {categoriesReady && !options.length && <p className="hint">先新建一级分类，再添加岗位和技术方向。</p>}
        {active && canWrite && <div className={styles.categoryActions}>
          <button className="ghost btn-sm" disabled={busy} onClick={() => { setModalError(""); setCategoryModal({ parentId: active.id, name: "" }); }}>添加子分类</button>
          <button className="ghost btn-sm" disabled={busy} onClick={() => { setModalError(""); setCategoryModal({ node: active, parentId: "", name: active.name }); }}>重命名</button>
          <button className="ghost btn-sm" disabled={busy} onClick={() => void deleteCategory(active)}>删除分类</button>
        </div>}
      </aside>
      <div className={styles.results}>
        <header className={styles.resultsHeader}><h3>{active?.path ?? (filter.categoryId ? "未分类" : "全部题目")}</h3>{active && <span className="hint">含子分类</span>}</header>

      {canWrite && <div className={styles.topActions}>
        <button className="ghost" disabled={!categoriesReady || !options.length || busy} onClick={() => setAiOpen(true)}>AI 批量出题</button>
        <button disabled={!categoriesReady || busy} onClick={openCreate}>新建题目</button>
      </div>}
      <form className={styles.filters} onSubmit={(e) => {
        e.preventDefault(); setFilter({ ...filter, keyword: keyword.trim() }); setPage(0);
      }}>
        <label>搜索题目<input value={keyword} maxLength={200} onChange={(e) => setKeyword(e.target.value)} placeholder="标题、题干或标签" /></label>
        <label>状态<select value={filter.status} onChange={(e) => { setFilter({ ...filter, status: e.target.value }); setPage(0); }}>
          <option value="">全部状态</option>
          <option value="DRAFT">草稿</option>
          <option value="PUBLISHED">已发布</option>
          <option value="DISABLED">已下架</option>
        </select></label>
        <label>题型<select value={filter.type} onChange={(e) => { setFilter({ ...filter, type: e.target.value }); setPage(0); }}>
          <option value="">全部题型</option>
          {QUESTION_TYPES.map((t) => <option key={t} value={t}>{QUESTION_TYPE_LABEL[t]}</option>)}
        </select></label>
        <label>难度<select value={filter.difficulty} onChange={(e) => { setFilter({ ...filter, difficulty: e.target.value }); setPage(0); }}>
          <option value="">全部难度</option>{DIFFICULTIES.map((d) => <option key={d} value={d}>{DIFFICULTY_LABEL[d]}</option>)}
        </select></label>
        <label>来源<select value={filter.source} onChange={(e) => { setFilter({ ...filter, source: e.target.value }); setPage(0); }}>
          <option value="">全部来源</option><option value="MANUAL">人工</option><option value="AI_ADOPTED">AI 采纳</option>
        </select></label>
        <div className={styles.filterActions}><button type="submit" className="btn-sm">搜索</button>
          <button type="button" className="ghost btn-sm" onClick={() => {
            setKeyword(""); setFilter({ status: "", type: "", categoryId: "", keyword: "", difficulty: "", source: "" }); setPage(0);
          }}>重置</button></div>
      </form>

      <div className={styles.tableScroll} aria-busy={listLoading}>
      <table className="table">
        <thead><tr><th>标题</th><th>题型</th><th>分类</th><th>难度</th><th>来源</th><th>状态</th><th>操作</th></tr></thead>
        <tbody>
          {!listLoading && !listError && (pageData?.items ?? []).map((q) => (
            <tr key={q.id}>
              <td><strong>{q.title}</strong><small style={{ display: "block", color: "var(--text-dim)" }}>{q.tags.join("、")}</small></td>
              <td>{QUESTION_TYPE_LABEL[q.type as QuestionType] ?? q.type}</td>
              <td>{options.find((node) => node.id === q.categoryId)?.path || q.category || "未分类"}</td>
              <td>{DIFFICULTY_LABEL[q.difficulty as "EASY" | "MEDIUM" | "HARD"] ?? q.difficulty}</td>
              <td>{q.source === "AI_ADOPTED" ? "AI 采纳" : "人工"}</td>
              <td><span className={`badge ${q.status === "PUBLISHED" ? "green" : q.status === "DISABLED" ? "red" : ""}`}>{q.status === "PUBLISHED" ? "已发布" : q.status === "DISABLED" ? "已下架" : "草稿"}</span></td>
              <td>{canWrite ? (
                <div style={{ display: "flex", gap: 6 }}>
                  <button className="ghost btn-sm" disabled={!categoriesReady || busy} onClick={() => openEdit(q)}>编辑</button>
                  <button className="ghost btn-sm" disabled={busy} onClick={() => toggleStatus(q)}>{q.status === "PUBLISHED" ? "下架" : "发布"}</button>
                  <button className="ghost btn-sm" disabled={busy} onClick={() => remove(q)}>删除</button>
                </div>
              ) : "—"}</td>
            </tr>
          ))}
          {(listLoading || listError || !pageData?.items.length) && <tr><td colSpan={7} className={styles.empty}>
            {listLoading ? <span role="status">加载题目中…</span> : listError ? <span role="alert">{listError} <button className="ghost btn-sm" onClick={loadList}>重试</button></span> : "没有匹配的题目"}
          </td></tr>}
        </tbody>
      </table>
      </div>

      {pageData && !listLoading && !listError && (
        <div className="toolbar">
          <span className="hint">共 {pageData.total} 题 · 第 {pageData.page + 1}/{totalPages} 页</span>
          <span style={{ flex: 1 }} />
          <button className="ghost btn-sm" disabled={page <= 0} onClick={() => setPage(page - 1)}>上一页</button>
          <button className="ghost btn-sm" disabled={page >= totalPages - 1} onClick={() => setPage(page + 1)}>下一页</button>
        </div>
      )}
      </div>
      </div>
    </section>
  );
}

function AiBatch({ options, initialCategory, close, saved }: {
  options: CategoryOption[]; initialCategory: string; close: () => void; saved: (id: string) => void;
}) {
  const [categoryId, setCategoryId] = useState(initialCategory);
  const [topic, setTopic] = useState("");
  const [type, setType] = useState("");
  const [difficulty, setDifficulty] = useState("");
  const [count, setCount] = useState(5);
  const [items, setItems] = useState<(ReturnType<typeof emptyForm> & { selected: boolean })[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const reviewing = items.length > 0;
  const selected = items.filter((item) => item.selected);

  async function submit() {
    setError("");
    if (!categoryId || (!reviewing && !topic.trim())) { setError("请选择分类并输入出题主题"); return; }
    if (reviewing && selected.some((item) => !item.title.trim())) { setError("请补全所选题目的标题"); return; }
    setBusy(true);
    try {
      if (reviewing) {
        const result = await post<{ added: number; skipped: number }>(`${BASE}/ai-import`, {
          categoryId,
          items: selected.map(({ title, type, difficulty, content, referenceAnswer, tags }) => ({
            title: title.trim(), type, difficulty, content, referenceAnswer,
            tags: tags.split(/[,，]/).map((tag) => tag.trim()).filter(Boolean),
          })),
        });
        showToast(`已保存 ${result.added} 道草稿${result.skipped ? `，跳过 ${result.skipped} 道同名题` : ""}`);
        saved(categoryId);
      } else {
        const result = await post<unknown[]>(`${BASE}/ai-preview`, { categoryId, topic: topic.trim(), count, type: type || null, difficulty: difficulty || null });
        setItems(result.map((raw) => {
          const item = normalizeQuestion(raw);
          return { ...emptyForm(), title: item.title, type: item.type as QuestionType, difficulty: item.difficulty,
            content: item.content, referenceAnswer: item.referenceAnswer ?? "", tags: item.tags.join(", "), selected: true };
        }));
      }
    } catch (e) { setError(errText(e)); }
    finally { setBusy(false); }
  }

  function update(index: number, fields: Partial<(typeof items)[number]>) {
    setItems((current) => current.map((item, i) => i === index ? { ...item, ...fields } : item));
  }

  return <Dialog title={reviewing ? "审核 AI 生成的题目" : "AI 批量出题"} busy={busy} close={close}>
    <form onSubmit={(e) => { e.preventDefault(); void submit(); }}>
      <fieldset disabled={busy} className="career-form-grid">
        <label className={styles.wide}>分类<CategorySelect options={options} value={categoryId} onChange={setCategoryId} required /></label>
        {reviewing ? <div className={styles.wide}>
          <p className="hint" role="status">生成 {items.length}/{count} 道，已选 {selected.length} 道。展开题目可编辑。</p>
          {items.map((item, index) => <div key={index} className={styles.preview}>
            <label className={styles.check}><input type="checkbox" checked={item.selected} onChange={(e) => update(index, { selected: e.target.checked })} />选入草稿</label>
            <details>
              <summary>{item.title || `第 ${index + 1} 题`}</summary>
              <fieldset disabled={!item.selected} className="career-form-grid">
                <label className={styles.wide}>标题<input maxLength={200} value={item.title} onChange={(e) => update(index, { title: e.target.value })} /></label>
                <label>题型<select value={item.type} onChange={(e) => update(index, { type: e.target.value as QuestionType })}>{QUESTION_TYPES.map((t) => <option key={t} value={t}>{QUESTION_TYPE_LABEL[t]}</option>)}</select></label>
                <label>难度<select value={item.difficulty} onChange={(e) => update(index, { difficulty: e.target.value })}>{DIFFICULTIES.map((d) => <option key={d} value={d}>{DIFFICULTY_LABEL[d]}</option>)}</select></label>
                <label className={styles.wide}>标签<input value={item.tags} onChange={(e) => update(index, { tags: e.target.value })} /></label>
                <label className={styles.wide}>题干<textarea rows={4} maxLength={20000} value={item.content} onChange={(e) => update(index, { content: e.target.value })} /></label>
                <label className={styles.wide}>参考答案<textarea rows={5} maxLength={20000} value={item.referenceAnswer} onChange={(e) => update(index, { referenceAnswer: e.target.value })} /></label>
              </fieldset>
            </details>
          </div>)}
        </div> : <>
          <label className={styles.wide}>出题主题<input required maxLength={120} value={topic} onChange={(e) => setTopic(e.target.value)} placeholder="例如 Java 并发与线程池" /></label>
          <label>题型<select value={type} onChange={(e) => setType(e.target.value)}><option value="">由 AI 搭配</option>{QUESTION_TYPES.map((t) => <option key={t} value={t}>{QUESTION_TYPE_LABEL[t]}</option>)}</select></label>
          <label>难度<select value={difficulty} onChange={(e) => setDifficulty(e.target.value)}><option value="">由 AI 搭配</option>{DIFFICULTIES.map((d) => <option key={d} value={d}>{DIFFICULTY_LABEL[d]}</option>)}</select></label>
          <label>数量（1–10 道）<input type="number" required min={1} max={10} value={Number.isNaN(count) ? "" : count} onChange={(e) => setCount(e.target.valueAsNumber)} /></label>
        </>}
      </fieldset>
      {error && <p role="alert">{error}</p>}
      {busy && <p role="status">{reviewing ? "正在保存草稿…" : "正在生成题目，可能需要一两分钟。"}</p>}
      <div className={styles.actions}>
        {reviewing && <button type="button" className="ghost" disabled={busy} onClick={() => { setItems([]); setError(""); }}>返回出题设置</button>}
        <button type="submit" disabled={busy || (reviewing && !selected.length)}>{reviewing ? `保存 ${selected.length} 道草稿` : "生成题目"}</button>
      </div>
    </form>
  </Dialog>;
}

export default QuestionsSection;
