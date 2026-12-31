"use client";

/** 管理后台公共导航与权限校验。 */
import { Suspense, useCallback, useEffect, useState } from "react";
import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { Dashboard, Statistics } from "./OperationsSections";
import { asArray, asRecord, del, get, patch, post, put } from "@/lib/api";
import { useAdminAccess } from "@/lib/admin-access";
import AccessSection from "./AccessSection";
import { useAuth } from "@/lib/auth";
import { fmtMoney } from "@/lib/format";
import { Logo } from "../components/Logo";
import { ThemeToggle } from "../components/Providers";
import { showToast } from "../components/Toast";
import AgentToolsSection from "./AgentToolsSection";
import AiConfigGroupsSection from "./AiConfigGroupsSection";
import CompaniesSection from "./CompaniesSection";
import GlobalKbSection from "./GlobalKbSection";
import QuestionsSection from "./QuestionsSection";

interface AdminUser {
  id: string;
  email: string;
  nickname: string;
  plan: string;
  quotaMinutes: number;
  reportCredits: number;
  resumeParseCredits: number;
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
  resumeParseCredits: number;
  features: string[];
  active: boolean;
  sort: number;
}

type SectionKey = "overview" | "statistics" | "users" | "plans" | "scenarios" | "config" | "ai" | "tools" | "gkb" | "questions" | "companies" | "rbac";

const READ_PERMISSION: Record<SectionKey, string> = {
  overview: "overview.read", statistics: "overview.read", users: "users.read", plans: "plans.read",
  scenarios: "scenarios.read", config: "config.read", ai: "ai.read", tools: "tools.read",
  gkb: "knowledge.read", questions: "questions.read", companies: "companies.read", rbac: "rbac.manage",
};

const SECTIONS: { key: SectionKey; label: string; desc: string }[] = [
  { key: "overview", label: "仪表盘", desc: "查看今日进展，处理运营待办。" },
  { key: "statistics", label: "数据统计", desc: "查看业务趋势、累计指标与状态分布。" },
  { key: "users", label: "用户管理", desc: "会员方案、配额调整与账号状态" },
  { key: "plans", label: "会员方案", desc: "定价、权益与上下架" },
  { key: "scenarios", label: "面试场景", desc: "模拟面试场景与题库运营" },
  { key: "config", label: "系统配置", desc: "运行参数与系统级配置（存数据库）" },
  { key: "ai", label: "AI 配置", desc: "多组模型配置，启用一组全局生效" },
  { key: "tools", label: "智能体工具", desc: "内置工具启停与自定义 HTTP/Webhook 工具，保存即动态生效" },
  { key: "gkb", label: "全局知识库", desc: "行业专业知识与面试官资料，全员检索" },
  { key: "questions", label: "题库管理", desc: "刷题题库 CRUD、发布下架与统计" },
  { key: "companies", label: "公共公司字典", desc: "预置目标公司，供全员在求职管道中快速选用" },
  { key: "rbac", label: "角色与权限", desc: "配置角色、为账号分配角色并查看授权记录。" },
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

function normalizeAdminUsers(raw: unknown): AdminUser[] {
  const items = Array.isArray(raw) ? raw : asArray(asRecord(raw).items);
  return items.map((item) => ({
    id: String(item.id ?? ""),
    email: String(item.email ?? ""),
    nickname: String(item.nickname ?? ""),
    plan: String(item.plan ?? "free"),
    quotaMinutes: Number(item.quotaMinutes ?? item.quota_minutes ?? 0) || 0,
    reportCredits: Number(item.reportCredits ?? item.report_credits ?? 0) || 0,
    resumeParseCredits: Number(item.resumeParseCredits ?? item.resume_parse_credits ?? 0) || 0,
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
    resumeParseCredits: Number(item.resumeParseCredits ?? item.resume_parse_credits ?? 0) || 0,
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

export default function AdminConsole({ statistics = false }: { statistics?: boolean }) {
  return <Suspense fallback={null}><AdminContent statistics={statistics} /></Suspense>;
}

function sectionHref(key: SectionKey) {
  if (key === "overview") return "/admin";
  if (key === "statistics") return "/admin/statistics";
  return `/admin?section=${key}`;
}

function AdminContent({ statistics }: { statistics: boolean }) {
  const router = useRouter();
  const search = useSearchParams();
  const { user, ready, token } = useAuth();
  const { access, loading, error, reload } = useAdminAccess(token);
  const requested = search.get("section");
  const tab = statistics ? "statistics" : SECTIONS.find((item) => item.key !== "statistics" && item.key === requested)?.key ?? "overview";
  const draftOnly = search.get("status") === "DRAFT";
  const disabledScenes = search.get("status") === "disabled";
  const can = (permission: string) => access?.permissions.includes(permission) ?? false;
  const visible = SECTIONS.filter((item) => can(READ_PERMISSION[item.key]));
  const current = visible.find((item) => item.key === tab) ?? visible[0];

  useEffect(() => {
    if (ready && !token) router.replace("/login");
  }, [ready, token, router]);

  if (!ready || !token) return null;
  if (loading || error || !current) return <main className="page">
    <h1>管理后台</h1>
    {loading ? <p role="status">正在读取后台权限…</p> : error
      ? <div role="alert"><p>{error}</p><button className="ghost" onClick={reload}>重试</button></div>
      : <p>当前账号没有后台访问权限。请联系超级管理员分配角色。</p>}
    <Link href="/home">返回客户端</Link>
  </main>;
  const selected = current.key;

  return (
    <div className="admin-shell">
      <aside className="admin-side">
        <Link href="/home" className="brand">
          <Logo size={24} />
          <span>AI 面试助手</span>
        </Link>
        <div className="admin-tag">管理控制台</div>
        <nav className="admin-nav" aria-label="管理后台导航">
          {visible.map((item) => (
            <Link key={item.key} href={sectionHref(item.key)} className={selected === item.key ? "active" : ""} aria-current={selected === item.key ? "page" : undefined}>
              {item.label}
            </Link>
          ))}
        </nav>
        <Link href="/home" className="admin-back">← 返回客户端</Link>
      </aside>
      <main className="admin-main">
        <header className="admin-head">
          <div>
            <h1>{current.label}</h1>
            <p>{current.desc}</p>
          </div>
          <ThemeToggle />
        </header>
        {selected !== tab && (requested || statistics) && <p className="hint" role="status">当前账号无权访问所选页面，已显示可用模块。</p>}
        {selected === "overview" && <Dashboard nickname={user?.nickname ?? ""} canReadQuestions={can("questions.read")} canReadScenarios={can("scenarios.read")} />}
        {selected === "statistics" && <Statistics canReadQuestions={can("questions.read")} />}
        {selected === "users" && <UsersSection canWrite={can("users.write")} superAdmin={access?.superAdmin ?? false} />}
        {selected === "plans" && <PlansSection canWrite={can("plans.write")} />}
        {selected === "scenarios" && <ScenariosSection key={String(disabledScenes)} disabledOnly={disabledScenes} canWrite={can("scenarios.write")} />}
        {selected === "config" && <ConfigSection canWrite={can("config.write")} />}
        {selected === "ai" && <AiConfigGroupsSection />}
        {selected === "tools" && <AgentToolsSection />}
        {selected === "gkb" && <GlobalKbSection canWrite={can("knowledge.write")} />}
        {selected === "questions" && <QuestionsSection key={String(draftOnly)} initialStatus={draftOnly ? "DRAFT" : ""} canWrite={can("questions.write")} />}
        {selected === "companies" && <CompaniesSection canWrite={can("companies.write")} />}
        {selected === "rbac" && <AccessSection />}
      </main>
    </div>
  );
}

// ---------- 用户管理 ----------
function UsersSection({ canWrite, superAdmin }: { canWrite: boolean; superAdmin: boolean }) {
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
        resumeParseCredits: editing.resumeParseCredits,
        ...(rows.find((u) => u.id === editing.id)?.active !== editing.active ? { active: editing.active } : {}),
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
              <th>邮箱</th><th>昵称</th><th>方案</th><th>剩余时长</th><th>剩余复盘</th><th>剩余解析</th>
              <th>状态</th><th>注册时间</th><th>操作</th>
            </tr>
          </thead>
          <tbody>
            {rows.length === 0 && <tr><td colSpan={9} className="hint" style={{ textAlign: "center" }}>暂无用户</td></tr>}
            {rows.map((u) => (
              <tr key={u.id}>
                <td>{u.email}{u.admin && <span className="badge" style={{ marginLeft: 6 }}>管理员</span>}</td>
                <td>{u.nickname || "-"}</td>
                <td>{u.plan}</td>
                <td>{u.quotaMinutes} 分</td>
                <td>{u.reportCredits} 次</td>
                <td>{u.resumeParseCredits} 次</td>
                <td><span className={`badge ${u.active ? "green" : "red"}`}>{u.active ? "正常" : "已禁用"}</span></td>
                <td className="hint">{u.createdAt ? fmtTime(u.createdAt) : "—"}</td>
                <td>
                  {canWrite ? <div className="ops">
                    <button className="ghost btn-sm" onClick={() => setEditing({ ...u })}>调整</button>
                    {(!u.admin || (superAdmin && !u.active)) && <button className={`${u.active ? "danger" : "ghost"} btn-sm`} onClick={() => toggleActive(u)}>
                      {u.active ? "禁用" : "启用"}
                    </button>}
                  </div> : <span className="hint">只读</span>}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {canWrite && editing && (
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
              <label>剩余简历解析次数</label>
              <input type="number" value={editing.resumeParseCredits} onChange={(e) => setEditing({ ...editing, resumeParseCredits: Number(e.target.value) || 0 })} />
            </div>
            <div>
              <label>账号状态</label>
              <select disabled={editing.admin && (!superAdmin || rows.find((u) => u.id === editing.id)?.active)} value={editing.active ? "1" : "0"} onChange={(e) => setEditing({ ...editing, active: e.target.value === "1" })}>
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
    resumeParseCredits: 0,
    features: [],
    active: true,
    sort: 0,
  };
}

function PlansSection({ canWrite }: { canWrite: boolean }) {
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
        {canWrite && <button className="btn-sm" onClick={() => setEditing(emptyPlan())}>＋ 新建方案</button>}
      </div>
      <div className="card" style={{ padding: 0, overflowX: "auto" }}>
        <table className="table">
          <thead>
            <tr>
              <th>code</th><th>名称</th><th>价格</th><th>有效期</th><th>时长</th><th>复盘</th><th>解析</th><th>状态</th><th>操作</th>
            </tr>
          </thead>
          <tbody>
            {rows.length === 0 && (
              <tr><td colSpan={9} className="hint" style={{ textAlign: "center" }}>暂无方案</td></tr>
            )}
            {rows.map((plan) => (
              <tr key={plan.code}>
                <td>{plan.code}</td>
                <td className="wrap"><b>{plan.name}</b><div className="hint">{plan.description}</div></td>
                <td>{fmtMoney(plan.priceCents)}</td>
                <td>{plan.durationDays} 天</td>
                <td>{plan.quotaMinutes} 分</td>
                <td>{plan.reportCredits} 次</td>
                <td>{plan.resumeParseCredits} 次</td>
                <td><span className={`badge ${plan.active ? "green" : "amber"}`}>{plan.active ? "上架" : "下架"}</span></td>
                <td>
                  {canWrite ? <div className="ops">
                    <button className="ghost btn-sm" onClick={() => setEditing({ ...plan, features: [...plan.features] })}>编辑</button>
                    <button className="ghost btn-sm" onClick={() => toggleActive(plan)}>{plan.active ? "下架" : "上架"}</button>
                  </div> : <span className="hint">只读</span>}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      {canWrite && editing && (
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
              <label>简历解析次数</label>
              <input type="number" value={editing.resumeParseCredits} onChange={(e) => setEditing({ ...editing, resumeParseCredits: Number(e.target.value) || 0 })} />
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
function ScenariosSection({ disabledOnly, canWrite }: { disabledOnly: boolean; canWrite: boolean }) {
  const [rows, setRows] = useState<Scenario[]>([]);
  const visibleRows = disabledOnly ? rows.filter((scene) => !scene.active) : rows;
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
        {disabledOnly ? "未启用场景" : "模拟面试场景"}
        {disabledOnly && <Link href="/admin?section=scenarios">查看全部</Link>}
        {canWrite && <button className="btn-sm" onClick={openNew}>＋ 新建场景</button>}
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
            {visibleRows.length === 0 && <tr><td colSpan={8} className="hint" style={{ textAlign: "center" }}>{disabledOnly ? "暂无未启用场景" : "暂无场景"}</td></tr>}
            {visibleRows.map((sc) => (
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
                  {canWrite ? <div className="ops">
                    <button className="ghost btn-sm" onClick={() => openEdit(sc)}>编辑</button>
                    <button className="ghost btn-sm" onClick={() => toggleActive(sc)}>{sc.active ? "下架" : "上架"}</button>
                    <button className="danger btn-sm" onClick={() => remove(sc)}>删除</button>
                  </div> : <span className="hint">只读</span>}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      {canWrite && editing && (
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

function ConfigSection({ canWrite }: { canWrite: boolean }) {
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
                readOnly={!canWrite || isSecret(item.key)}
                onChange={(e) => setDraft({ ...draft, [item.key]: e.target.value })}
              />
            </div>
          ))}
        </div>
        {canWrite && <div style={{ marginTop: 12 }}>
          <button className="btn-sm" disabled={saving} onClick={save}>{saving ? "保存中…" : "保存配置"}</button>
        </div>}
      </div>
    </>
  );
}
