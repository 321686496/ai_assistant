/**
 * 管理后台：平台统计 / 用户管理 / 会员方案 / 模拟面试场景运营 / 用量流水。
 * 仅 is_admin 用户可进入（前端校验 + 后端 /api/admin/* 双重保护）。
 */
import { useCallback, useEffect, useState } from "react";
import { Link, Navigate } from "react-router-dom";
import { del, get, patch, post, put } from "../api/client";
import { Logo, showToast } from "../App";
import { useAuth, User } from "../stores";

interface Stats { users: number; interviews: number; paid_orders: number; revenue_cents: number; }
interface AdminUser {
  id: string; email: string; nickname: string; plan: string;
  quota_minutes: number; report_credits: number;
  is_active: boolean; is_admin: boolean; created_at: number;
}
interface Plan {
  code: string; name: string; description: string; price_cents: number;
  duration_days: number; quota_minutes: number; report_credits: number;
  features: string[]; is_active: boolean;
}
interface Scenario {
  id: string; title: string; description: string; category: string;
  difficulty: string; duration_min: number;
  questions: { q: string; guide?: string }[];
  is_active: boolean; sort: number;
}
interface UsageLog {
  id: string; user_id: string; kind: string; amount: number;
  note: string; created_at: number;
}
interface ConfigRow {
  key: string; label: string; secret: boolean; is_set: boolean; value: string;
}

const KIND_LABEL: Record<string, string> = {
  interview_minutes: "面试时长", report: "复盘", grant: "方案发放",
};

function fmtTime(ts: number) {
  return new Date(ts * 1000).toLocaleString("zh-CN", { hour12: false });
}

function yuan(cents: number) {
  return `¥${(cents / 100).toFixed(2)}`;
}

type SectionKey = "stats" | "users" | "scenarios" | "plans" | "config" | "logs";

const SECTIONS: { key: SectionKey; label: string; desc: string }[] = [
  { key: "stats", label: "平台概览", desc: "注册用户、面试场次与收入总览" },
  { key: "users", label: "用户管理", desc: "会员方案、配额调整与账号状态" },
  { key: "scenarios", label: "面试场景", desc: "模拟面试场景与题库运营" },
  { key: "plans", label: "会员方案", desc: "定价、权益与上下架" },
  { key: "config", label: "系统配置", desc: "AI 服务参数与密钥（存数据库，覆盖 .env）" },
  { key: "logs", label: "用量流水", desc: "配额与额度变动明细" },
];

export default function Admin() {
  const user = useAuth((s) => s.user);
  const setUser = useAuth((s) => s.setUser);
  const [checked, setChecked] = useState(false);
  const [tab, setTab] = useState<SectionKey>("stats");

  useEffect(() => {
    // 进入后台时从服务端刷新身份，避免 localStorage 旧数据误判
    get("/api/auth/me")
      .then((u) => setUser(u as User))
      .catch(() => {})
      .finally(() => setChecked(true));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  if (!user || !checked) return null;
  if (!user.is_admin) return <Navigate to="/home" replace />;

  const cur = SECTIONS.find((s) => s.key === tab)!;

  return (
    <div className="admin-shell">
      <aside className="admin-side">
        <Link to="/home" className="brand">
          <Logo size={24} />
          <span>AI 面试助手</span>
        </Link>
        <div className="admin-tag">管理控制台</div>
        <nav className="admin-nav">
          {SECTIONS.map((s) => (
            <button key={s.key} className={tab === s.key ? "active" : ""} onClick={() => setTab(s.key)}>
              {s.label}
            </button>
          ))}
        </nav>
        <Link to="/home" className="admin-back">← 返回客户端</Link>
      </aside>
      <main className="admin-main">
        <header className="admin-head">
          <h2>{cur.label}</h2>
          <p>{cur.desc}</p>
        </header>
        {tab === "stats" && <StatsSection />}
        {tab === "users" && <UsersSection />}
        {tab === "scenarios" && <ScenariosSection />}
        {tab === "plans" && <PlansSection />}
        {tab === "config" && <ConfigSection />}
        {tab === "logs" && <LogsSection />}
      </main>
    </div>
  );
}

// ---------- 平台统计 ----------
function StatsSection() {
  const [stats, setStats] = useState<Stats | null>(null);
  useEffect(() => {
    get<Stats>("/api/admin/stats").then(setStats).catch((e) => showToast((e as Error).message, true));
  }, []);
  if (!stats) return null;
  return (
    <>
      <div className="stat-row" style={{ marginTop: 0 }}>
        <div className="stat"><div className="v">{stats.users}</div><div className="k">注册用户</div></div>
        <div className="stat"><div className="v">{stats.interviews}</div><div className="k">面试场次</div></div>
        <div className="stat"><div className="v">{stats.paid_orders}</div><div className="k">付费订单</div></div>
        <div className="stat"><div className="v">{yuan(stats.revenue_cents)}</div><div className="k">累计收入</div></div>
      </div>
    </>
  );
}

// ---------- 用户管理 ----------
function UsersSection() {
  const [rows, setRows] = useState<AdminUser[]>([]);
  const [editing, setEditing] = useState<AdminUser | null>(null);
  const [quotaDelta, setQuotaDelta] = useState(0);
  const [creditsDelta, setCreditsDelta] = useState(0);

  const reload = useCallback(() => {
    get<AdminUser[]>("/api/admin/users").then(setRows).catch((e) => showToast((e as Error).message, true));
  }, []);
  useEffect(reload, [reload]);

  async function toggleActive(u: AdminUser) {
    try {
      await patch(`/api/admin/users/${u.id}`, { is_active: !u.is_active });
      showToast(u.is_active ? "已禁用" : "已启用");
      reload();
    } catch (e) { showToast((e as Error).message, true); }
  }

  async function saveEdit() {
    if (!editing) return;
    try {
      await patch(`/api/admin/users/${editing.id}`, {
        plan: editing.plan,
        quota_minutes_delta: quotaDelta || undefined,
        report_credits_delta: creditsDelta || undefined,
      });
      showToast("已保存");
      setEditing(null); setQuotaDelta(0); setCreditsDelta(0);
      reload();
    } catch (e) { showToast((e as Error).message, true); }
  }

  return (
    <>
      <div className="card" style={{ padding: 0, overflowX: "auto" }}>
        <table className="table">
          <thead>
            <tr>
              <th>邮箱</th><th>昵称</th><th>方案</th><th>剩余时长</th><th>剩余复盘</th>
              <th>状态</th><th>注册时间</th><th>操作</th>
            </tr>
          </thead>
          <tbody>
            {rows.map((u) => (
              <tr key={u.id}>
                <td>{u.email}{u.is_admin && <span className="badge" style={{ marginLeft: 6 }}>管理员</span>}</td>
                <td>{u.nickname || "-"}</td>
                <td>{u.plan}</td>
                <td>{u.quota_minutes} 分</td>
                <td>{u.report_credits} 次</td>
                <td><span className={`badge ${u.is_active ? "green" : "red"}`}>{u.is_active ? "正常" : "已禁用"}</span></td>
                <td className="hint">{fmtTime(u.created_at)}</td>
                <td>
                  <div className="ops">
                    <button className="ghost btn-sm" onClick={() => { setEditing(u); setQuotaDelta(0); setCreditsDelta(0); }}>调整</button>
                    <button className={`${u.is_active ? "danger" : "ghost"} btn-sm`} onClick={() => toggleActive(u)}>
                      {u.is_active ? "禁用" : "启用"}
                    </button>
                  </div>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {editing && (
        <div className="card" style={{ marginTop: 12 }}>
          <div style={{ fontWeight: 700, marginBottom: 12 }}>调整用户：{editing.email}</div>
          <div className="form-grid">
            <div>
              <label>会员方案（plan code）</label>
              <input value={editing.plan} onChange={(e) => setEditing({ ...editing, plan: e.target.value })} />
            </div>
            <div>
              <label>面试时长增减（分钟，负数=扣减）</label>
              <input type="number" value={quotaDelta} onChange={(e) => setQuotaDelta(Number(e.target.value) || 0)} />
            </div>
            <div>
              <label>复盘次数增减（负数=扣减）</label>
              <input type="number" value={creditsDelta} onChange={(e) => setCreditsDelta(Number(e.target.value) || 0)} />
            </div>
          </div>
          <div style={{ display: "flex", gap: 10, marginTop: 14 }}>
            <button onClick={saveEdit}>保存</button>
            <button className="ghost" onClick={() => setEditing(null)}>取消</button>
          </div>
        </div>
      )}
    </>
  );
}

// ---------- 模拟面试场景运营 ----------
const EMPTY_SC: Omit<Scenario, "id"> = {
  title: "", description: "", category: "通用", difficulty: "中等",
  duration_min: 20, questions: [], is_active: true, sort: 0,
};

function ScenariosSection() {
  const [rows, setRows] = useState<Scenario[]>([]);
  const [editing, setEditing] = useState<Scenario | null>(null); // id 为空 = 新建
  const [title, setTitle] = useState("");
  const [description, setDescription] = useState("");
  const [category, setCategory] = useState("通用");
  const [difficulty, setDifficulty] = useState("中等");
  const [durationMin, setDurationMin] = useState(20);
  const [sort, setSort] = useState(0);
  const [qText, setQText] = useState(""); // 每行一题：题目 | 评分参考要点（可空）

  const reload = useCallback(() => {
    get<Scenario[]>("/api/admin/scenarios").then(setRows).catch((e) => showToast((e as Error).message, true));
  }, []);
  useEffect(reload, [reload]);

  function openNew() {
    setEditing({ ...EMPTY_SC, id: "" });
    setTitle(""); setDescription(""); setCategory("通用"); setDifficulty("中等");
    setDurationMin(20); setSort(rows.length + 1); setQText("");
  }

  function openEdit(sc: Scenario) {
    setEditing(sc);
    setTitle(sc.title); setDescription(sc.description); setCategory(sc.category);
    setDifficulty(sc.difficulty); setDurationMin(sc.duration_min); setSort(sc.sort);
    setQText(sc.questions.map((q) => (q.guide ? `${q.q} | ${q.guide}` : q.q)).join("\n"));
  }

  function parseQuestions(): { q: string; guide: string }[] {
    return qText
      .split("\n")
      .map((line) => line.trim())
      .filter(Boolean)
      .map((line) => {
        const [q, ...rest] = line.split("|");
        return { q: q.trim(), guide: rest.join("|").trim() };
      })
      .filter((x) => x.q);
  }

  async function save() {
    if (!editing) return;
    if (!title.trim()) { showToast("标题不能为空", true); return; }
    const questions = parseQuestions();
    if (questions.length === 0) { showToast("至少需要一道题目（每行：题目 | 参考要点）", true); return; }
    const body = { title: title.trim(), description, category, difficulty, duration_min: durationMin, sort, questions };
    try {
      if (editing.id) {
        await patch(`/api/admin/scenarios/${editing.id}`, body);
      } else {
        await post("/api/admin/scenarios", body);
      }
      showToast("已保存");
      setEditing(null);
      reload();
    } catch (e) { showToast((e as Error).message, true); }
  }

  async function toggleActive(sc: Scenario) {
    try {
      await patch(`/api/admin/scenarios/${sc.id}`, { ...sc, is_active: !sc.is_active });
      showToast(sc.is_active ? "已下架" : "已上架");
      reload();
    } catch (e) { showToast((e as Error).message, true); }
  }

  async function remove(sc: Scenario) {
    if (!window.confirm(`确定删除场景「${sc.title}」？删除后不可恢复（已有面试记录不受影响）。`)) return;
    try {
      await del(`/api/admin/scenarios/${sc.id}`);
      showToast("已删除");
      reload();
    } catch (e) { showToast((e as Error).message, true); }
  }

  return (
    <>
      <div className="section-title" style={{ display: "flex", alignItems: "center", gap: 12 }}>
        模拟面试场景
        <button className="btn-sm" onClick={openNew}>＋ 新建场景</button>
      </div>
      <p className="hint" style={{ margin: "0 0 12px" }}>
        内置场景首启自动生成；可自由新增岗位场景、编辑题目与评分参考要点（要点仅用于复盘评分，不对用户展示）。下架后用户端立即不可见。
      </p>
      <div className="card" style={{ padding: 0, overflowX: "auto" }}>
        <table className="table">
          <thead>
            <tr>
              <th>场景</th><th>类别</th><th>难度</th><th>题数</th><th>时长</th><th>排序</th><th>状态</th><th>操作</th>
            </tr>
          </thead>
          <tbody>
            {rows.map((sc) => (
              <tr key={sc.id}>
                <td className="wrap" style={{ maxWidth: 320 }}>
                  <b>{sc.title}</b>
                  <div className="hint">{sc.description}</div>
                </td>
                <td>{sc.category}</td>
                <td>{sc.difficulty}</td>
                <td>{sc.questions.length}</td>
                <td>{sc.duration_min} 分</td>
                <td>{sc.sort}</td>
                <td><span className={`badge ${sc.is_active ? "green" : "amber"}`}>{sc.is_active ? "上架" : "下架"}</span></td>
                <td>
                  <div className="ops">
                    <button className="ghost btn-sm" onClick={() => openEdit(sc)}>编辑</button>
                    <button className="ghost btn-sm" onClick={() => toggleActive(sc)}>{sc.is_active ? "下架" : "上架"}</button>
                    <button className="danger btn-sm" onClick={() => remove(sc)}>删除</button>
                  </div>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      {editing && (
        <div className="card" style={{ marginTop: 12 }}>
          <div style={{ fontWeight: 700, marginBottom: 12 }}>{editing.id ? "编辑场景" : "新建场景"}</div>
          <div className="form-grid">
            <div>
              <label>场景标题 *</label>
              <input value={title} onChange={(e) => setTitle(e.target.value)} placeholder="如：Java 后端 · 二面" />
            </div>
            <div>
              <label>岗位类别</label>
              <input value={category} onChange={(e) => setCategory(e.target.value)} placeholder="如：后端开发 / 产品 / 通用" />
            </div>
            <div>
              <label>难度</label>
              <select value={difficulty} onChange={(e) => setDifficulty(e.target.value)}>
                <option>简单</option><option>中等</option><option>困难</option>
              </select>
            </div>
            <div>
              <label>建议时长（分钟）</label>
              <input type="number" value={durationMin} onChange={(e) => setDurationMin(Number(e.target.value) || 20)} />
            </div>
            <div>
              <label>排序（小的在前）</label>
              <input type="number" value={sort} onChange={(e) => setSort(Number(e.target.value) || 0)} />
            </div>
            <div className="full">
              <label>场景描述</label>
              <input value={description} onChange={(e) => setDescription(e.target.value)} placeholder="展示给用户的一句话介绍" />
            </div>
            <div className="full">
              <label>题目列表 *（每行一题，格式：题目 | 评分参考要点，要点可省略）</label>
              <textarea
                value={qText}
                onChange={(e) => setQText(e.target.value)}
                rows={10}
                placeholder={"讲讲 MySQL 索引的底层结构，为什么用 B+ 树 | 矮胖少 IO、叶子链表利于范围查询\n线上接口变慢如何排查 | 监控→日志→慢查询→GC→下游依赖"}
              />
            </div>
          </div>
          <div style={{ display: "flex", gap: 10, marginTop: 14 }}>
            <button onClick={save}>保存{editing.id ? "" : "并上架"}</button>
            <button className="ghost" onClick={() => setEditing(null)}>取消</button>
          </div>
        </div>
      )}
    </>
  );
}

// ---------- 会员方案 ----------
function emptyPlan(): Plan {
  return { code: "", name: "", description: "", price_cents: 0, duration_days: 30, quota_minutes: 0, report_credits: 0, features: [], is_active: true };
}

function PlansSection() {
  const [rows, setRows] = useState<Plan[]>([]);
  const [editing, setEditing] = useState<Plan | null>(null);

  const reload = useCallback(() => {
    get<Plan[]>("/api/admin/plans").then(setRows).catch((e) => showToast((e as Error).message, true));
  }, []);
  useEffect(reload, [reload]);

  async function save() {
    if (!editing) return;
    try {
      await put(`/api/admin/plans/${editing.code}`, editing);
      showToast("已保存（方案同时上架）");
      setEditing(null);
      reload();
    } catch (e) { showToast((e as Error).message, true); }
  }

  async function toggleActive(p: Plan) {
    try {
      await patch(`/api/admin/plans/${p.code}`, { is_active: !p.is_active });
      showToast(p.is_active ? "已下架" : "已上架");
      reload();
    } catch (e) { showToast((e as Error).message, true); }
  }

  return (
    <>
      <div className="section-title" style={{ display: "flex", alignItems: "center", gap: 12 }}>
        会员方案
        <button className="btn-sm" onClick={() => setEditing(emptyPlan())}>＋ 新建方案</button>
      </div>
      <div className="card" style={{ padding: 0, overflowX: "auto" }}>
        <table className="table">
          <thead>
            <tr>
              <th>code</th><th>名称</th><th>价格</th><th>有效期</th><th>时长</th><th>复盘</th><th>状态</th><th>操作</th>
            </tr>
          </thead>
          <tbody>
            {rows.map((p) => (
              <tr key={p.code}>
                <td>{p.code}</td>
                <td className="wrap"><b>{p.name}</b><div className="hint">{p.description}</div></td>
                <td>{yuan(p.price_cents)}</td>
                <td>{p.duration_days} 天</td>
                <td>{p.quota_minutes} 分</td>
                <td>{p.report_credits} 次</td>
                <td><span className={`badge ${p.is_active ? "green" : "amber"}`}>{p.is_active ? "上架" : "下架"}</span></td>
                <td>
                  <div className="ops">
                    <button className="ghost btn-sm" onClick={() => setEditing({ ...p, features: [...p.features] })}>编辑</button>
                    <button className="ghost btn-sm" onClick={() => toggleActive(p)}>{p.is_active ? "下架" : "上架"}</button>
                  </div>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      {editing && (
        <div className="card" style={{ marginTop: 12 }}>
          <div style={{ fontWeight: 700, marginBottom: 12 }}>{editing.code ? "编辑方案" : "新建方案"}</div>
          <div className="form-grid">
            <div>
              <label>方案 code *（创建后不可改）</label>
              <input value={editing.code} disabled={Boolean(rows.find((r) => r.code === editing.code))}
                onChange={(e) => setEditing({ ...editing, code: e.target.value.trim() })} placeholder="如 pro" />
            </div>
            <div>
              <label>方案名称 *</label>
              <input value={editing.name} onChange={(e) => setEditing({ ...editing, name: e.target.value })} placeholder="如 专业版" />
            </div>
            <div>
              <label>价格（分）*</label>
              <input type="number" value={editing.price_cents} onChange={(e) => setEditing({ ...editing, price_cents: Number(e.target.value) || 0 })} />
            </div>
            <div>
              <label>有效期（天）</label>
              <input type="number" value={editing.duration_days} onChange={(e) => setEditing({ ...editing, duration_days: Number(e.target.value) || 30 })} />
            </div>
            <div>
              <label>面试时长（分钟）</label>
              <input type="number" value={editing.quota_minutes} onChange={(e) => setEditing({ ...editing, quota_minutes: Number(e.target.value) || 0 })} />
            </div>
            <div>
              <label>复盘次数</label>
              <input type="number" value={editing.report_credits} onChange={(e) => setEditing({ ...editing, report_credits: Number(e.target.value) || 0 })} />
            </div>
            <div className="full">
              <label>方案描述</label>
              <input value={editing.description} onChange={(e) => setEditing({ ...editing, description: e.target.value })} />
            </div>
            <div className="full">
              <label>卖点（每行一条）</label>
              <textarea rows={4} value={editing.features.join("\n")}
                onChange={(e) => setEditing({ ...editing, features: e.target.value.split("\n").map((s) => s.trim()).filter(Boolean) })} />
            </div>
          </div>
          <div style={{ display: "flex", gap: 10, marginTop: 14 }}>
            <button onClick={save}>保存</button>
            <button className="ghost" onClick={() => setEditing(null)}>取消</button>
          </div>
          <p className="hint" style={{ marginTop: 10 }}>下架方案不再对外展示；「保存」会把方案重新上架。</p>
        </div>
      )}
    </>
  );
}

// ---------- 用量流水 ----------
function LogsSection() {
  const [rows, setRows] = useState<UsageLog[]>([]);
  const [filter, setFilter] = useState("");

  const reload = useCallback((uid: string) => {
    get<UsageLog[]>(`/api/admin/usage-logs?limit=100${uid ? `&user_id=${encodeURIComponent(uid)}` : ""}`)
      .then(setRows)
      .catch((e) => showToast((e as Error).message, true));
  }, []);
  useEffect(() => { reload(""); }, [reload]);

  return (
    <>
      <div className="section-title">用量流水（最近 100 条）</div>
      <div className="admin-toolbar">
        <input placeholder="按 user_id 过滤" value={filter} onChange={(e) => setFilter(e.target.value)} />
        <button className="ghost btn-sm" onClick={() => reload(filter.trim())}>查询</button>
      </div>
      <div className="card" style={{ padding: 0, overflowX: "auto" }}>
        <table className="table">
          <thead>
            <tr><th>时间</th><th>用户</th><th>类型</th><th>变动</th><th>备注</th></tr>
          </thead>
          <tbody>
            {rows.length === 0 && <tr><td colSpan={5} className="hint" style={{ textAlign: "center" }}>暂无流水</td></tr>}
            {rows.map((r) => (
              <tr key={r.id}>
                <td className="hint">{fmtTime(r.created_at)}</td>
                <td style={{ fontSize: "0.75rem" }}>{r.user_id.slice(0, 10)}…</td>
                <td>{KIND_LABEL[r.kind] ?? r.kind}</td>
                <td style={{ color: r.amount >= 0 ? "var(--green)" : "var(--red)" }}>{r.amount >= 0 ? `+${r.amount}` : r.amount}</td>
                <td className="hint wrap" style={{ maxWidth: 360 }}>{r.note}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </>
  );
}

function ConfigSection() {
  const [rows, setRows] = useState<ConfigRow[]>([]);
  const [draft, setDraft] = useState<Record<string, string>>({});
  const [saving, setSaving] = useState(false);

  const reload = useCallback(() => {
    get<ConfigRow[]>("/api/admin/configs")
      .then((list) => {
        setRows(list);
        setDraft(Object.fromEntries(list.map((r) => [r.key, r.secret ? "" : r.value])));
      })
      .catch((e) => showToast((e as Error).message, true));
  }, []);
  useEffect(reload, [reload]);

  async function save() {
    setSaving(true);
    try {
      // 密钥类仅提交非空输入（留空=不修改）；普通类全部提交（清空=恢复 .env 默认）
      const values: Record<string, string> = {};
      for (const r of rows) {
        const v = String(draft[r.key] ?? "").trim();
        if (r.secret) {
          if (v) values[r.key] = v;
        } else {
          values[r.key] = v;
        }
      }
      const res = await put<{ ok: boolean; changed: string[] }>("/api/admin/configs", { values });
      showToast(res.changed.length ? `已保存 ${res.changed.length} 项，LLM 立即生效` : "无变更");
      reload();
    } catch (e) { showToast((e as Error).message, true); }
    finally { setSaving(false); }
  }

  return (
    <>
      <div className="section-title">系统配置（全部 AI 服务 · 存数据库）</div>
      <div className="card" style={{ marginTop: 12 }}>
        <div className="hint" style={{ marginBottom: 12 }}>
          全部 AI 配置（LLM / Embedding / 语音识别 / 实时问答编排）都在此管理，无需修改 .env。
          保存后：LLM 与编排参数立即生效；语音识别在下一场面试生效。密钥已配置时留空表示不修改；普通项清空表示恢复内置默认值。
        </div>
        <div className="form-grid">
          {rows.map((r) => (
            <div key={r.key}>
              <label>{r.label}</label>
              <input
                type={r.secret ? "password" : "text"}
                value={draft[r.key] ?? ""}
                autoComplete="off"
                placeholder={r.secret
                  ? (r.is_set ? `已配置（${r.value}）· 输入新值覆盖` : "未配置")
                  : "清空则恢复 .env 默认"}
                onChange={(e) => setDraft({ ...draft, [r.key]: e.target.value })}
              />
            </div>
          ))}
        </div>
        <div style={{ marginTop: 12 }}>
          <button className="btn-sm" disabled={saving} onClick={save}>{saving ? "保存中…" : "保存配置"}</button>
        </div>
      </div>
    </>
  );
}
