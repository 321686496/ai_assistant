"use client";

/**
 * 管理后台：平台概览 / 用户管理 / 模拟面试场景 / 系统配置 / AI 配置。
 * 仅 is_admin 用户可进入（前端校验 + 后端 /api/v2/admin/* 双重保护）。
 */
import { useCallback, useEffect, useState } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { asArray, asRecord, del, get, normalizeUser, patch, post, put } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { fmtMoney } from "@/lib/format";
import { Logo } from "../components/Logo";
import { showToast } from "../components/Toast";

interface Overview {
  userCount: number;
  activeUsers: number;
  interviewCount: number;
  finishedInterviews: number;
  reportCount: number;
  orderCount: number;
  revenueCents: number;
  scenarioCount: number;
  checkedAt: string | null;
  services: Record<string, string>;
}

interface AdminUser {
  id: string;
  email: string;
  nickname: string;
  plan: string;
  quotaMinutes: number;
  reportCredits: number;
  active: boolean;
  admin: boolean;
  createdAt: number;
}

interface ScenarioQuestion {
  q: string;
  guide?: string;
}

interface Scenario {
  id: string;
  title: string;
  description: string;
  category: string;
  difficulty: string;
  durationMin: number;
  questions: ScenarioQuestion[];
  active: boolean;
  sort: number;
}

interface Plan {
  code: string;
  name: string;
  description: string;
  priceCents: number;
  durationDays: number;
  quotaMinutes: number;
  reportCredits: number;
  features: string[];
  active: boolean;
  sort: number;
}

interface AiConfig {
  provider: string;
  baseUrl: string;
  model: string;
  answerModel: string;
  judgeModel: string;
  asrModel: string;
  embeddingModel: string;
  apiKey: string;
  apiKeyConfigured: boolean;
}

type SectionKey = "overview" | "users" | "plans" | "scenarios" | "config" | "ai";

const SECTIONS: { key: SectionKey; label: string; desc: string }[] = [
  { key: "overview", label: "平台概览", desc: "注册用户、面试场次、订单与收入总览" },
  { key: "users", label: "用户管理", desc: "会员方案、配额调整与账号状态" },
  { key: "plans", label: "会员方案", desc: "定价、权益与上下架" },
  { key: "scenarios", label: "面试场景", desc: "模拟面试场景与题库运营" },
  { key: "config", label: "系统配置", desc: "运行参数与系统级配置（存数据库）" },
  { key: "ai", label: "AI 配置", desc: "大模型 / 向量 / 语音识别参数与密钥" },
];

function toEpoch(value: unknown): number {
  if (typeof value === "number") return value > 1e12 ? Math.floor(value / 1000) : value;
  if (typeof value === "string") {
    const parsed = Date.parse(value);
    return Number.isNaN(parsed) ? 0 : Math.floor(parsed / 1000);
  }
  return 0;
}

function fmtTime(ts: number): string {
  return new Date(ts * 1000).toLocaleString("zh-CN", { hour12: false });
}

function normalizeOverview(raw: unknown): Overview {
  const body = asRecord(raw);
  return {
    userCount: Number(body.userCount ?? 0) || 0,
    activeUsers: Number(body.activeUsers ?? 0) || 0,
    interviewCount: Number(body.interviewCount ?? 0) || 0,
    finishedInterviews: Number(body.finishedInterviews ?? 0) || 0,
    reportCount: Number(body.reportCount ?? 0) || 0,
    orderCount: Number(body.orderCount ?? 0) || 0,
    revenueCents: Number(body.revenueCents ?? 0) || 0,
    scenarioCount: Number(body.scenarioCount ?? 0) || 0,
    checkedAt: typeof body.checkedAt === "string" ? body.checkedAt : null,
    services: (asRecord(body.services) as Record<string, string>) ?? {},
  };
}

function normalizeAdminUsers(raw: unknown): AdminUser[] {
  const items = Array.isArray(raw) ? raw : asArray(asRecord(raw).items);
  return items.map((item) => ({
    id: String(item.id ?? ""),
    email: String(item.email ?? ""),
    nickname: String(item.nickname ?? ""),
    plan: String(item.plan ?? "free"),
    quotaMinutes: Number(item.quotaMinutes ?? item.quota_minutes ?? 0) || 0,
    reportCredits: Number(item.reportCredits ?? item.report_credits ?? 0) || 0,
    active: Boolean(item.active ?? item.is_active ?? true),
    admin: Boolean(item.admin ?? item.is_admin),
    createdAt: toEpoch(item.createdAt ?? item.created_at),
  }));
}

function normalizePlans(raw: unknown): Plan[] {
  const items = Array.isArray(raw) ? raw : asArray(asRecord(raw).items);
  return items.map((item) => ({
    code: String(item.code ?? ""),
    name: String(item.name ?? ""),
    description: String(item.description ?? ""),
    priceCents: Number(item.priceCents ?? item.price_cents ?? 0) || 0,
    durationDays: Number(item.durationDays ?? item.duration_days ?? 30) || 30,
    quotaMinutes: Number(item.quotaMinutes ?? item.quota_minutes ?? 0) || 0,
    reportCredits: Number(item.reportCredits ?? item.report_credits ?? 0) || 0,
    features: Array.isArray(item.features) ? item.features.map(String) : [],
    active: Boolean(item.active ?? item.is_active ?? true),
    sort: Number(item.sort ?? 0) || 0,
  }));
}

function normalizeScenarios(raw: unknown): Scenario[] {
  const items = Array.isArray(raw) ? raw : asArray(asRecord(raw).items);
  return items.map((item) => ({
    id: String(item.id ?? ""),
    title: String(item.title ?? ""),
    description: String(item.description ?? ""),
    category: String(item.category ?? ""),
    difficulty: String(item.difficulty ?? ""),
    durationMin: Number(item.durationMin ?? item.duration_min ?? 0) || 0,
    questions: Array.isArray(item.questions)
      ? item.questions.map((q: unknown) => {
          if (typeof q === "string") return { q };
          const rec = asRecord(q);
          return {
            q: String(rec.q ?? rec.question ?? ""),
            guide: rec.guide ? String(rec.guide) : undefined,
          };
        })
      : [],
    active: Boolean(item.active ?? item.is_active ?? true),
    sort: Number(item.sort ?? 0) || 0,
  }));
}

export default function AdminPage() {
  const router = useRouter();
  const { user, ready, setUser } = useAuth();
  const [checked, setChecked] = useState(false);
  const [tab, setTab] = useState<SectionKey>("overview");

  useEffect(() => {
    if (!ready) return;
    get<unknown>("/users/me")
      .then((profile) => setUser(normalizeUser(profile)))
      .catch(() => {})
      .finally(() => setChecked(true));
  }, [ready, setUser]);

  useEffect(() => {
    if (!checked) return;
    if (!user) router.replace("/login");
    else if (!user.is_admin) router.replace("/home");
  }, [checked, user, router]);

  if (!ready || !checked || !user) return null;
  if (!user.is_admin) return null;

  const current = SECTIONS.find((item) => item.key === tab)!;

  return (
    <div className="admin-shell">
      <aside className="admin-side">
        <Link href="/home" className="brand">
          <Logo size={24} />
          <span>AI 面试助手</span>
        </Link>
        <div className="admin-tag">管理控制台</div>
        <nav className="admin-nav">
          {SECTIONS.map((item) => (
            <button key={item.key} className={tab === item.key ? "active" : ""} onClick={() => setTab(item.key)}>
              {item.label}
            </button>
          ))}
        </nav>
        <Link href="/home" className="admin-back">← 返回客户端</Link>
      </aside>
      <main className="admin-main">
        <header className="admin-head">
          <h2>{current.label}</h2>
          <p>{current.desc}</p>
        </header>
        {tab === "overview" && <OverviewSection />}
        {tab === "users" && <UsersSection />}
        {tab === "plans" && <PlansSection />}
        {tab === "scenarios" && <ScenariosSection />}
        {tab === "config" && <ConfigSection />}
        {tab === "ai" && <AiSection />}
      </main>
    </div>
  );
}

// ---------- 平台概览 ----------
function OverviewSection() {
  const [data, setData] = useState<Overview | null>(null);
  useEffect(() => {
    get<unknown>("/admin/overview")
      .then((raw) => setData(normalizeOverview(raw)))
      .catch((e) => showToast((e as Error).message, true));
  }, []);
  if (!data) return null;
  return (
    <>
      <div className="stat-row" style={{ marginTop: 0 }}>
        <div className="stat"><div className="v">{data.userCount}</div><div className="k">注册用户</div></div>
        <div className="stat"><div className="v">{data.interviewCount}</div><div className="k">面试场次</div></div>
        <div className="stat"><div className="v">{data.orderCount}</div><div className="k">付费订单</div></div>
        <div className="stat"><div className="v">{fmtMoney(data.revenueCents)}</div><div className="k">累计收入</div></div>
      </div>
      <div className="stat-row">
        <div className="stat"><div className="v">{data.activeUsers}</div><div className="k">活跃用户</div></div>
        <div className="stat"><div className="v">{data.finishedInterviews}</div><div className="k">已完成面试</div></div>
        <div className="stat"><div className="v">{data.reportCount}</div><div className="k">复盘报告</div></div>
        <div className="stat"><div className="v">{data.scenarioCount}</div><div className="k">面试场景</div></div>
      </div>
      <div className="card" style={{ marginTop: 12 }}>
        <div className="hint">
          服务状态：{Object.keys(data.services).length === 0 && "—"}
          {Object.entries(data.services).map(([name, status]) => (
            <span key={name} className={`badge ${status === "UP" ? "green" : "red"}`} style={{ marginLeft: 8 }}>
              {name} {status}
            </span>
          ))}
        </div>
      </div>
    </>
  );
}

// ---------- 用户管理 ----------
function UsersSection() {
  const [rows, setRows] = useState<AdminUser[]>([]);
  const [keyword, setKeyword] = useState("");
  const [editing, setEditing] = useState<AdminUser | null>(null);

  const reload = useCallback((kw = "") => {
    get<unknown>(`/admin/users?keyword=${encodeURIComponent(kw)}&page=0&size=100`)
      .then((raw) => setRows(normalizeAdminUsers(raw)))
      .catch((e) => showToast((e as Error).message, true));
  }, []);

  useEffect(() => reload(), [reload]);

  async function toggleActive(u: AdminUser) {
    try {
      await patch(`/admin/users/${u.id}`, { active: !u.active });
      showToast(u.active ? "已禁用" : "已启用");
      reload(keyword.trim());
    } catch (e) {
      showToast((e as Error).message, true);
    }
  }

  async function saveEdit() {
    if (!editing) return;
    try {
      await patch(`/admin/users/${editing.id}`, {
        plan: editing.plan,
        quotaMinutes: editing.quotaMinutes,
        reportCredits: editing.reportCredits,
        active: editing.active,
      });
      showToast("已保存");
      setEditing(null);
      reload(keyword.trim());
    } catch (e) {
      showToast((e as Error).message, true);
    }
  }

  return (
    <>
      <div className="admin-toolbar">
        <input
          placeholder="按邮箱 / 昵称搜索"
          value={keyword}
          onChange={(e) => setKeyword(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === "Enter") reload(keyword.trim());
          }}
        />
        <button className="ghost btn-sm" onClick={() => reload(keyword.trim())}>查询</button>
      </div>
      <div className="card" style={{ padding: 0, overflowX: "auto" }}>
        <table className="table">
          <thead>
            <tr>
              <th>邮箱</th><th>昵称</th><th>方案</th><th>剩余时长</th><th>剩余复盘</th>
              <th>状态</th><th>注册时间</th><th>操作</th>
            </tr>
          </thead>
          <tbody>
            {rows.length === 0 && <tr><td colSpan={8} className="hint" style={{ textAlign: "center" }}>暂无用户</td></tr>}
            {rows.map((u) => (
              <tr key={u.id}>
                <td>{u.email}{u.admin && <span className="badge" style={{ marginLeft: 6 }}>管理员</span>}</td>
                <td>{u.nickname || "-"}</td>
                <td>{u.plan}</td>
                <td>{u.quotaMinutes} 分</td>
                <td>{u.reportCredits} 次</td>
                <td><span className={`badge ${u.active ? "green" : "red"}`}>{u.active ? "正常" : "已禁用"}</span></td>
                <td className="hint">{u.createdAt ? fmtTime(u.createdAt) : "—"}</td>
                <td>
                  <div className="ops">
                    <button className="ghost btn-sm" onClick={() => setEditing({ ...u })}>调整</button>
                    <button className={`${u.active ? "danger" : "ghost"} btn-sm`} onClick={() => toggleActive(u)}>
                      {u.active ? "禁用" : "启用"}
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
              <label>剩余面试时长（分钟）</label>
              <input type="number" value={editing.quotaMinutes} onChange={(e) => setEditing({ ...editing, quotaMinutes: Number(e.target.value) || 0 })} />
            </div>
            <div>
              <label>剩余复盘次数</label>
              <input type="number" value={editing.reportCredits} onChange={(e) => setEditing({ ...editing, reportCredits: Number(e.target.value) || 0 })} />
            </div>
            <div>
              <label>账号状态</label>
              <select value={editing.active ? "1" : "0"} onChange={(e) => setEditing({ ...editing, active: e.target.value === "1" })}>
                <option value="1">正常</option>
                <option value="0">禁用</option>
              </select>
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

// ---------- 会员方案 ----------
function emptyPlan(): Plan {
  return {
    code: "",
    name: "",
    description: "",
    priceCents: 0,
    durationDays: 30,
    quotaMinutes: 0,
    reportCredits: 0,
    features: [],
    active: true,
    sort: 0,
  };
}

function PlansSection() {
  const [rows, setRows] = useState<Plan[]>([]);
  const [editing, setEditing] = useState<Plan | null>(null);

  const reload = useCallback(() => {
    get<unknown>("/admin/plans")
      .then((raw) => setRows(normalizePlans(raw)))
      .catch((e) => showToast((e as Error).message, true));
  }, []);

  useEffect(reload, [reload]);

  async function save() {
    if (!editing) return;
    if (!editing.code.trim() || !editing.name.trim()) {
      showToast("方案 code 与名称不能为空", true);
      return;
    }
    try {
      await put(`/admin/plans/${encodeURIComponent(editing.code.trim())}`, editing);
      showToast("已保存（方案同时上架）");
      setEditing(null);
      reload();
    } catch (e) {
      showToast((e as Error).message, true);
    }
  }

  async function toggleActive(plan: Plan) {
    try {
      await patch(`/admin/plans/${encodeURIComponent(plan.code)}`, { active: !plan.active });
      showToast(plan.active ? "已下架" : "已上架");
      reload();
    } catch (e) {
      showToast((e as Error).message, true);
    }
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
            {rows.length === 0 && (
              <tr><td colSpan={8} className="hint" style={{ textAlign: "center" }}>暂无方案</td></tr>
            )}
            {rows.map((plan) => (
              <tr key={plan.code}>
                <td>{plan.code}</td>
                <td className="wrap"><b>{plan.name}</b><div className="hint">{plan.description}</div></td>
                <td>{fmtMoney(plan.priceCents)}</td>
                <td>{plan.durationDays} 天</td>
                <td>{plan.quotaMinutes} 分</td>
                <td>{plan.reportCredits} 次</td>
                <td><span className={`badge ${plan.active ? "green" : "amber"}`}>{plan.active ? "上架" : "下架"}</span></td>
                <td>
                  <div className="ops">
                    <button className="ghost btn-sm" onClick={() => setEditing({ ...plan, features: [...plan.features] })}>编辑</button>
                    <button className="ghost btn-sm" onClick={() => toggleActive(plan)}>{plan.active ? "下架" : "上架"}</button>
                  </div>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      {editing && (
        <div className="card" style={{ marginTop: 12 }}>
          <div style={{ fontWeight: 700, marginBottom: 12 }}>{editing.code && rows.some((r) => r.code === editing.code) ? "编辑方案" : "新建方案"}</div>
          <div className="form-grid">
            <div>
              <label>方案 code *（创建后不可改）</label>
              <input
                value={editing.code}
                disabled={rows.some((r) => r.code === editing.code)}
                onChange={(e) => setEditing({ ...editing, code: e.target.value.trim() })}
                placeholder="如 pro"
              />
            </div>
            <div>
              <label>方案名称 *</label>
              <input value={editing.name} onChange={(e) => setEditing({ ...editing, name: e.target.value })} placeholder="如 专业版" />
            </div>
            <div>
              <label>价格（分）*</label>
              <input type="number" value={editing.priceCents} onChange={(e) => setEditing({ ...editing, priceCents: Number(e.target.value) || 0 })} />
            </div>
            <div>
              <label>有效期（天）</label>
              <input type="number" value={editing.durationDays} onChange={(e) => setEditing({ ...editing, durationDays: Number(e.target.value) || 30 })} />
            </div>
            <div>
              <label>面试时长（分钟）</label>
              <input type="number" value={editing.quotaMinutes} onChange={(e) => setEditing({ ...editing, quotaMinutes: Number(e.target.value) || 0 })} />
            </div>
            <div>
              <label>复盘次数</label>
              <input type="number" value={editing.reportCredits} onChange={(e) => setEditing({ ...editing, reportCredits: Number(e.target.value) || 0 })} />
            </div>
            <div>
              <label>排序（小的在前）</label>
              <input type="number" value={editing.sort} onChange={(e) => setEditing({ ...editing, sort: Number(e.target.value) || 0 })} />
            </div>
            <div className="full">
              <label>方案描述</label>
              <input value={editing.description} onChange={(e) => setEditing({ ...editing, description: e.target.value })} />
            </div>
            <div className="full">
              <label>卖点（每行一条）</label>
              <textarea
                rows={4}
                value={editing.features.join("\n")}
                onChange={(e) => setEditing({ ...editing, features: e.target.value.split("\n").map((s) => s.trim()).filter(Boolean) })}
              />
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

// ---------- 模拟面试场景 ----------
function ScenariosSection() {
  const [rows, setRows] = useState<Scenario[]>([]);
  const [editing, setEditing] = useState<Scenario | null>(null);
  const [title, setTitle] = useState("");
  const [description, setDescription] = useState("");
  const [category, setCategory] = useState("通用");
  const [difficulty, setDifficulty] = useState("中等");
  const [durationMin, setDurationMin] = useState(20);
  const [sort, setSort] = useState(0);
  const [qText, setQText] = useState("");

  const reload = useCallback(() => {
    get<unknown>("/admin/scenarios")
      .then((raw) => setRows(normalizeScenarios(raw)))
      .catch((e) => showToast((e as Error).message, true));
  }, []);

  useEffect(reload, [reload]);

  function openNew() {
    setEditing({ id: "", title: "", description: "", category: "通用", difficulty: "中等", durationMin: 20, questions: [], active: true, sort: rows.length + 1 });
    setTitle("");
    setDescription("");
    setCategory("通用");
    setDifficulty("中等");
    setDurationMin(20);
    setSort(rows.length + 1);
    setQText("");
  }

  function openEdit(sc: Scenario) {
    setEditing(sc);
    setTitle(sc.title);
    setDescription(sc.description);
    setCategory(sc.category);
    setDifficulty(sc.difficulty);
    setDurationMin(sc.durationMin);
    setSort(sc.sort);
    setQText(sc.questions.map((q) => (q.guide ? `${q.q} | ${q.guide}` : q.q)).join("\n"));
  }

  function parseQuestions(): ScenarioQuestion[] {
    return qText
      .split("\n")
      .map((line) => line.trim())
      .filter(Boolean)
      .map((line) => {
        const [q, ...rest] = line.split("|");
        return { q: q.trim(), guide: rest.join("|").trim() || undefined };
      })
      .filter((item) => item.q);
  }

  async function save() {
    if (!editing) return;
    if (!title.trim()) {
      showToast("标题不能为空", true);
      return;
    }
    const questions = parseQuestions();
    if (questions.length === 0) {
      showToast("至少需要一道题目（每行：题目 | 参考要点）", true);
      return;
    }
    const body = {
      title: title.trim(),
      description,
      category,
      difficulty,
      durationMin,
      sort,
      questions,
      active: editing.id ? editing.active : true,
    };
    try {
      if (editing.id) {
        await put(`/admin/scenarios/${editing.id}`, body);
      } else {
        await post("/admin/scenarios", body);
      }
      showToast("已保存");
      setEditing(null);
      reload();
    } catch (e) {
      showToast((e as Error).message, true);
    }
  }

  async function toggleActive(sc: Scenario) {
    try {
      await put(`/admin/scenarios/${sc.id}`, {
        title: sc.title,
        description: sc.description,
        category: sc.category,
        difficulty: sc.difficulty,
        durationMin: sc.durationMin,
        questions: sc.questions,
        sort: sc.sort,
        active: !sc.active,
      });
      showToast(sc.active ? "已下架" : "已上架");
      reload();
    } catch (e) {
      showToast((e as Error).message, true);
    }
  }

  async function remove(sc: Scenario) {
    if (!window.confirm(`确定删除场景「${sc.title}」？删除后不可恢复（已有面试记录不受影响）。`)) return;
    try {
      await del(`/admin/scenarios/${sc.id}`);
      showToast("已删除");
      reload();
    } catch (e) {
      showToast((e as Error).message, true);
    }
  }

  return (
    <>
      <div className="section-title" style={{ display: "flex", alignItems: "center", gap: 12 }}>
        模拟面试场景
        <button className="btn-sm" onClick={openNew}>＋ 新建场景</button>
      </div>
      <p className="hint" style={{ margin: "0 0 12px" }}>
        可自由新增岗位场景、编辑题目与评分参考要点（要点仅用于复盘评分，不对用户展示）。下架后用户端立即不可见。
      </p>
      <div className="card" style={{ padding: 0, overflowX: "auto" }}>
        <table className="table">
          <thead>
            <tr>
              <th>场景</th><th>类别</th><th>难度</th><th>题数</th><th>时长</th><th>排序</th><th>状态</th><th>操作</th>
            </tr>
          </thead>
          <tbody>
            {rows.length === 0 && <tr><td colSpan={8} className="hint" style={{ textAlign: "center" }}>暂无场景</td></tr>}
            {rows.map((sc) => (
              <tr key={sc.id}>
                <td className="wrap" style={{ maxWidth: 320 }}>
                  <b>{sc.title}</b>
                  <div className="hint">{sc.description}</div>
                </td>
                <td>{sc.category}</td>
                <td>{sc.difficulty}</td>
                <td>{sc.questions.length}</td>
                <td>{sc.durationMin} 分</td>
                <td>{sc.sort}</td>
                <td><span className={`badge ${sc.active ? "green" : "amber"}`}>{sc.active ? "上架" : "下架"}</span></td>
                <td>
                  <div className="ops">
                    <button className="ghost btn-sm" onClick={() => openEdit(sc)}>编辑</button>
                    <button className="ghost btn-sm" onClick={() => toggleActive(sc)}>{sc.active ? "下架" : "上架"}</button>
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

// ---------- 系统配置 ----------
function isSecret(key: string): boolean {
  return /(key|secret|token|password)/i.test(key);
}

function ConfigSection() {
  const [entries, setEntries] = useState<{ key: string; value: string }[]>([]);
  const [draft, setDraft] = useState<Record<string, string>>({});
  const [saving, setSaving] = useState(false);

  const reload = useCallback(() => {
    get<unknown>("/admin/config")
      .then((raw) => {
        const body = asRecord(raw);
        const list = Object.keys(body)
          .filter((key) => key !== "ai")
          .map((key) => ({
            key,
            value: typeof body[key] === "string" ? (body[key] as string) : String(body[key] ?? ""),
          }));
        setEntries(list);
        setDraft(Object.fromEntries(list.map((item) => [item.key, item.value])));
      })
      .catch((e) => showToast((e as Error).message, true));
  }, []);

  useEffect(reload, [reload]);

  async function save() {
    setSaving(true);
    try {
      const changed = entries.filter((item) => !isSecret(item.key) && (draft[item.key] ?? "") !== item.value);
      if (changed.length === 0) {
        showToast("无变更");
        return;
      }
      for (const item of changed) {
        await put(`/admin/config/${encodeURIComponent(item.key)}`, { value: draft[item.key] ?? "" });
      }
      showToast(`已保存 ${changed.length} 项`);
      reload();
    } catch (e) {
      showToast((e as Error).message, true);
    } finally {
      setSaving(false);
    }
  }

  return (
    <>
      <div className="section-title">系统配置</div>
      <div className="card" style={{ marginTop: 12 }}>
        <div className="hint" style={{ marginBottom: 12 }}>
          保存后立即生效（存储于数据库，覆盖默认配置）。包含密钥的配置项请前往「AI 配置」维护。
        </div>
        {entries.length === 0 && <div className="hint">暂无系统配置项</div>}
        <div className="form-grid">
          {entries.map((item) => (
            <div key={item.key}>
              <label>{item.key}</label>
              <input
                type={isSecret(item.key) ? "password" : "text"}
                value={draft[item.key] ?? ""}
                autoComplete="off"
                onChange={(e) => setDraft({ ...draft, [item.key]: e.target.value })}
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

// ---------- AI 配置 ----------
const EMPTY_AI: AiConfig = {
  provider: "",
  baseUrl: "",
  model: "",
  answerModel: "",
  judgeModel: "",
  asrModel: "",
  embeddingModel: "",
  apiKey: "",
  apiKeyConfigured: false,
};

function AiSection() {
  const [form, setForm] = useState<AiConfig>(EMPTY_AI);
  const [saving, setSaving] = useState(false);

  const reload = useCallback(() => {
    get<unknown>("/admin/ai/config")
      .then((raw) => {
        const body = asRecord(raw);
        setForm({
          provider: String(body.provider ?? ""),
          baseUrl: String(body.baseUrl ?? ""),
          model: String(body.model ?? body.chatModel ?? ""),
          answerModel: String(body.answerModel ?? ""),
          judgeModel: String(body.judgeModel ?? ""),
          asrModel: String(body.asrModel ?? ""),
          embeddingModel: String(body.embeddingModel ?? ""),
          apiKey: "",
          apiKeyConfigured: Boolean(body.apiKeyConfigured),
        });
      })
      .catch((e) => showToast((e as Error).message, true));
  }, []);

  useEffect(reload, [reload]);

  async function save() {
    setSaving(true);
    try {
      await put("/admin/ai/config", {
        provider: form.provider || undefined,
        baseUrl: form.baseUrl || undefined,
        model: form.model || undefined,
        answerModel: form.answerModel || undefined,
        judgeModel: form.judgeModel || undefined,
        asrModel: form.asrModel || undefined,
        embeddingModel: form.embeddingModel || undefined,
        apiKey: form.apiKey || undefined,
      });
      showToast("AI 配置已保存，LLM 立即生效");
      reload();
    } catch (e) {
      showToast((e as Error).message, true);
    } finally {
      setSaving(false);
    }
  }

  const fields: { key: keyof AiConfig; label: string }[] = [
    { key: "provider", label: "模型服务商（provider）" },
    { key: "baseUrl", label: "API Base URL" },
    { key: "model", label: "对话模型（chat model）" },
    { key: "answerModel", label: "实时回答模型" },
    { key: "judgeModel", label: "评分模型" },
    { key: "asrModel", label: "语音识别模型" },
    { key: "embeddingModel", label: "向量模型（embedding）" },
  ];

  return (
    <>
      <div className="section-title">AI 配置</div>
      <div className="card" style={{ marginTop: 12 }}>
        <div className="hint" style={{ marginBottom: 12 }}>
          保存后：LLM 与编排参数立即生效；语音识别在下一场面试生效。密钥已配置时留空表示不修改。
        </div>
        <div className="form-grid">
          {fields.map((field) => (
            <div key={field.key}>
              <label>{field.label}</label>
              <input
                value={String(form[field.key] ?? "")}
                autoComplete="off"
                onChange={(e) => setForm({ ...form, [field.key]: e.target.value })}
              />
            </div>
          ))}
          <div className="full">
            <label>API Key（{form.apiKeyConfigured ? "已配置，留空不修改" : "未配置"}）</label>
            <input
              type="password"
              value={form.apiKey}
              autoComplete="off"
              placeholder={form.apiKeyConfigured ? "输入新值覆盖" : "输入 API Key"}
              onChange={(e) => setForm({ ...form, apiKey: e.target.value })}
            />
          </div>
        </div>
        <div style={{ marginTop: 12 }}>
          <button className="btn-sm" disabled={saving} onClick={save}>{saving ? "保存中…" : "保存配置"}</button>
        </div>
      </div>
    </>
  );
}
