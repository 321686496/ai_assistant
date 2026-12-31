"use client";

import Link from "next/link";
import { useCallback, useEffect, useState } from "react";
import { del, get, patch, post } from "@/lib/api";
import { errText } from "@/lib/format";
import {
  APP_STATUS_LABEL, APP_STATUS_TONE, APP_STATUSES, ApplicationStatus,
  ApplicationView, CompanyView, OfferView, PositionView, ResumeView, RoundView,
  normalizeApplications, normalizeCompanies, normalizeOffers, normalizePositions,
  normalizeResumes, normalizeRounds, normalizeCompanyName, ensurePersonalCompany, nextStatuses, isoTime,
} from "@/lib/career";
import { showToast } from "../components/Toast";
import { Shell } from "../components/Shell";

const emptyForm = { companyName: "", positionId: "", positionTitle: "", resumeId: "", expectedSalary: "", notes: "" };

function PipelineContent() {
  const [apps, setApps] = useState<ApplicationView[] | null>(null);
  const [companies, setCompanies] = useState<CompanyView[]>([]);
  const [companyLoad, setCompanyLoad] = useState<"loading" | "ready" | "error">("loading");
  const [positions, setPositions] = useState<PositionView[]>([]);
  const [resumes, setResumes] = useState<ResumeView[]>([]);
  const [detailId, setDetailId] = useState("");
  const [detailRounds, setDetailRounds] = useState<RoundView[]>([]);
  const [detailOffers, setDetailOffers] = useState<OfferView[]>([]);
  const [notesDraft, setNotesDraft] = useState("");
  const [movingId, setMovingId] = useState("");
  const [form, setForm] = useState(emptyForm);
  const [creating, setCreating] = useState(false);

  const load = useCallback(() => {
    get<unknown>("/career/applications")
      .then((raw) => setApps(normalizeApplications(raw)))
      .catch((e) => showToast(errText(e), true));
    setCompanyLoad("loading");
    get<unknown>("/career/companies")
      .then((raw) => { setCompanies(normalizeCompanies(raw)); setCompanyLoad("ready"); })
      .catch(() => setCompanyLoad("error"));
    get<unknown>("/career/positions").then((raw) => setPositions(normalizePositions(raw))).catch(() => {});
    get<unknown>("/career/resumes").then((raw) => setResumes(normalizeResumes(raw))).catch(() => {});
  }, []);
  useEffect(load, [load]);

  // 详情面板：轮次 + Offer + 笔记草稿
  useEffect(() => {
    if (!detailId) { setDetailRounds([]); setDetailOffers([]); return; }
    get<unknown>(`/career/applications/${detailId}/rounds`)
      .then((raw) => setDetailRounds(normalizeRounds(raw)))
      .catch(() => setDetailRounds([]));
    get<unknown>(`/career/applications/${detailId}/offers`)
      .then((raw) => setDetailOffers(normalizeOffers(raw)))
      .catch(() => setDetailOffers([]));
    const current = (apps ?? []).find((a) => a.id === detailId);
    setNotesDraft(current?.notes ?? "");
  }, [detailId, apps]);

  const companyNames = new Map(companies.map((c) => [c.id, c.name]));
  const positionTitles = new Map(positions.map((p) => [p.id, p.title]));
  const companyKey = normalizeCompanyName(form.companyName);
  // 个人公司优先于公共公司；未匹配时按新公司处理
  const matchedCompany = companies.find((c) => !c.global && normalizeCompanyName(c.name) === companyKey)
    ?? companies.find((c) => normalizeCompanyName(c.name) === companyKey);
  const availablePositions = positions.filter((p) => !p.companyId || p.companyId === matchedCompany?.id);
  const selectedPosition = availablePositions.find((p) => p.id === form.positionId);

  async function create() {
    if (creating) return;
    const name = form.companyName.trim();
    const title = form.positionTitle.trim();
    if (!name || (!selectedPosition && !title)) { showToast("请填写公司和职位名称", true); return; }
    setCreating(true);
    try {
      const company = await ensurePersonalCompany(name, matchedCompany);
      setCompanies((current) => current.some((c) => c.id === company.id) ? current : [company, ...current.filter(
        (c) => !c.global || normalizeCompanyName(c.name) !== normalizeCompanyName(company.name),
      )]);
      let positionId = selectedPosition?.id ?? positions.find(
        (p) => p.companyId === company.id && p.title.trim() === title && p.status === "OPEN",
      )?.id;
      if (!positionId) {
        const raw = await post<unknown>("/career/positions", { companyId: company.id, title });
        const [position] = normalizePositions([raw]);
        if (!position?.id) throw new Error("职位未保存，请重试");
        setPositions((current) => current.some((p) => p.id === position.id) ? current : [position, ...current]);
        positionId = position.id;
      }
      await post("/career/applications", {
        companyId: company.id,
        positionId,
        resumeId: form.resumeId || undefined,
        expectedSalary: form.expectedSalary.trim() || undefined,
        notes: form.notes.trim() || undefined,
      });
      showToast("申请已创建（意向）");
      setForm(emptyForm);
      load();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setCreating(false);
    }
  }

  async function transition(a: ApplicationView, target: ApplicationStatus) {
    setMovingId(a.id);
    try {
      await patch(`/career/applications/${a.id}`, { status: target });
      showToast(`已流转为「${APP_STATUS_LABEL[target]}」`);
      load();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setMovingId("");
    }
  }

  async function saveNotes(a: ApplicationView) {
    try {
      await patch(`/career/applications/${a.id}`, { notes: notesDraft });
      showToast("备注已保存");
      load();
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  async function removeApp(a: ApplicationView) {
    if (!window.confirm(`确定删除申请「${positionTitles.get(a.positionId) || "未知职位"}」？其轮次与 Offer 将一并删除，已关联的面试记录保留但解除关联`)) return;
    try {
      await del(`/career/applications/${a.id}`);
      showToast("申请已删除");
      setDetailId("");
      load();
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  const detail = (apps ?? []).find((a) => a.id === detailId) ?? null;

  return (
    <div className="page" style={{ maxWidth: 1400 }}>
      <header className="page-heading">
        <h1>求职管道</h1>
        <p className="hint">从意向到入职的全生命周期看板。点击卡片查看轮次与 Offer 详情；按钮流转与后端状态机一致（允许向前跳级，可标记未通过/关闭）。</p>
      </header>

      <section className="card" style={{ padding: 16 }}>
        <div className="section-title" style={{ marginTop: 0 }}>新建申请</div>
        <form onSubmit={(e) => { e.preventDefault(); void create(); }}>
        <fieldset disabled={creating} style={{ border: 0, margin: 0, padding: 0, minWidth: 0 }}>
        <div className="career-form-grid" style={{ alignItems: "start" }}>
          <label>公司名称 *<input value={form.companyName} required maxLength={255} autoComplete="off" aria-describedby="pipeline-company-hint"
            onChange={(e) => setForm({ ...form, companyName: e.target.value, positionId: "" })}
            placeholder="如：字节跳动" /></label>
          {companies.length > 0 && <label>从公司字典选择（可选）
            <select value={matchedCompany?.id ?? ""} onChange={(e) => {
              const company = companies.find((c) => c.id === e.target.value);
              setForm({ ...form, companyName: company?.name ?? "", positionId: "" });
            }}>
              <option value="">选择个人或公共公司</option>
              {companies.map((c) => <option key={c.id} value={c.id}>{c.name}（{c.global ? "公共" : "个人"}）</option>)}
            </select></label>}
          <div style={{ display: "grid", gap: 6, minWidth: 0 }}>
            {!selectedPosition && <label>职位名称 *<input value={form.positionTitle} required maxLength={255}
              onChange={(e) => setForm({ ...form, positionTitle: e.target.value })} placeholder="如：Java 后端工程师" /></label>}
            {availablePositions.length > 0 && <label>从现有职位选择
              <select value={selectedPosition?.id ?? ""} onChange={(e) => setForm({ ...form, positionId: e.target.value })}>
                <option value="">手动输入职位</option>
                {availablePositions.map((p) => <option key={p.id} value={p.id}>{p.title}{!p.companyId ? "（未关联公司）" : ""}</option>)}
              </select></label>}
          </div>
          <label>简历<select value={form.resumeId} onChange={(e) => setForm({ ...form, resumeId: e.target.value })}>
            <option value="">暂不关联</option>
            {resumes.map((r) => <option key={r.id} value={r.id}>{r.filename}（v{r.version}）</option>)}
          </select></label>
          <label>期望薪资<input value={form.expectedSalary} onChange={(e) => setForm({ ...form, expectedSalary: e.target.value })} placeholder="如 25k-35k" /></label>
        </div>
        <p id="pipeline-company-hint" className="hint" role="status" style={{ marginTop: 6 }}>
          {companyLoad === "loading" ? "正在加载公司字典，你可以先手动填写。"
            : companyLoad === "error" ? "公司字典加载失败，仍可手动填写。"
            : companies.length === 0 ? "公司字典暂无条目，直接填写公司名称即可。"
            : "可使用个人或管理员维护的公共公司，也可直接输入新公司。"}
        </p>
        {companyLoad === "error" && <button type="button" className="ghost btn-sm" onClick={load}>重试加载公司字典</button>}
        <label className="hint" style={{ display: "grid", gap: 4 }}>备注<input value={form.notes} onChange={(e) => setForm({ ...form, notes: e.target.value })} placeholder="内推人、投递渠道等" /></label>
        <div style={{ marginTop: 10 }}>
          <button type="submit">{creating ? "创建中…" : "创建申请"}</button>
        </div>
        </fieldset>
        </form>
      </section>

      <div className="kanban" role="list" aria-label="申请看板">
        {APP_STATUSES.map((status) => {
          const cards = (apps ?? []).filter((a) => a.status === status);
          return (
            <section className="kanban-col" key={status} role="listitem">
              <header className="kanban-col-head">
                <span>{APP_STATUS_LABEL[status]}</span>
                <b>{apps === null ? "…" : cards.length}</b>
              </header>
              {cards.map((a) => {
                const targets = nextStatuses(a.status);
                return (
                  <article className="card kanban-card" key={a.id}>
                    <div style={{ cursor: "pointer" }} onClick={() => setDetailId(detailId === a.id ? "" : a.id)}>
                      <strong>{positionTitles.get(a.positionId) || "未知职位"}</strong>
                      <small className="kanban-card-company">{companyNames.get(a.companyId) || "未知公司"}</small>
                      <div className="meta">{isoTime(a.updatedAt)}{a.expectedSalary && ` · ${a.expectedSalary}`}</div>
                      {detailId === a.id && <span className="badge green">详情见下方</span>}
                    </div>
                    {targets.length > 0 && (
                      <div className="kanban-actions" onClick={(e) => e.stopPropagation()}>
                        {targets.map((target) => (
                          <button
                            key={target}
                            className={target === "REJECTED" || target === "CLOSED" ? "ghost btn-sm" : "btn-sm"}
                            disabled={movingId === a.id}
                            onClick={() => transition(a, target)}
                          >
                            {target === "REJECTED" ? "未通过" : target === "CLOSED" ? "关闭" : `→ ${APP_STATUS_LABEL[target]}`}
                          </button>
                        ))}
                      </div>
                    )}
                  </article>
                );
              })}
              {apps !== null && cards.length === 0 && <p className="hint" style={{ textAlign: "center", margin: 0 }}>空</p>}
            </section>
          );
        })}
      </div>
      {apps === null && <p className="hint" role="status">正在加载申请…</p>}
      {apps !== null && apps.length === 0 && <p className="empty" role="status">还没有申请，从上方表单创建第一个</p>}

      {detail && (
        <section className="card" style={{ padding: 16, marginTop: 16 }} aria-label="申请详情">
          <div className="section-title" style={{ marginTop: 0 }}>
            {positionTitles.get(detail.positionId) || "未知职位"}
            <span className={`badge ${APP_STATUS_TONE[detail.status]}`} style={{ marginLeft: 8 }}>{APP_STATUS_LABEL[detail.status]}</span>
          </div>
          <p className="hint">
            {companyNames.get(detail.companyId) || "未知公司"} · 投递时间 {isoTime(detail.appliedAt)}
            {detail.expectedSalary && ` · 期望 ${detail.expectedSalary}`}
          </p>
          <div className="toolbar">
            <Link className="ghost btn-sm" href={`/interview-prep?application=${encodeURIComponent(detail.id)}`}>面试准备 ↗</Link>
            <Link className="ghost btn-sm" href={`/offers?application=${encodeURIComponent(detail.id)}`}>Offer 对比 ↗</Link>
            {detail.status === "ACCEPTED" && (
              <Link className="ghost btn-sm" href={`/onboarding?application=${encodeURIComponent(detail.id)}`}>入职计划 ↗</Link>
            )}
            <span style={{ flex: 1 }} />
            <button className="ghost btn-sm" onClick={() => removeApp(detail)}>删除申请</button>
          </div>

          <label className="hint" style={{ display: "grid", gap: 4, marginTop: 8 }}>备注
            <textarea rows={2} value={notesDraft} onChange={(e) => setNotesDraft(e.target.value)} />
          </label>
          <div style={{ marginTop: 8 }}>
            <button className="btn-sm" onClick={() => saveNotes(detail)}>保存备注</button>
          </div>

          <div className="grid-2" style={{ marginTop: 16 }}>
            <div>
              <div className="section-title" style={{ marginTop: 0 }}>轮次（{detailRounds.length}）</div>
              {detailRounds.length === 0 && <p className="hint">暂无轮次，去「面试准备」添加</p>}
              <ul className="ai-plain">
                {detailRounds.map((r) => (
                  <li key={r.id}>
                    <span className={`badge ${r.status === "PLANNED" ? "amber" : r.status === "COMPLETED" ? "green" : ""}`}>{r.status === "PLANNED" ? "待进行" : r.status === "COMPLETED" ? "已完成" : "已取消"}</span>
                    {" "}{r.roundType} · {isoTime(r.scheduledAt)}
                  </li>
                ))}
              </ul>
            </div>
            <div>
              <div className="section-title" style={{ marginTop: 0 }}>Offer（{detailOffers.length}）</div>
              {detailOffers.length === 0 && <p className="hint">暂无 Offer，去「Offer 对比」录入</p>}
              <ul className="ai-plain">
                {detailOffers.map((o) => (
                  <li key={o.id}>
                    <span className={`badge ${o.status === "RECEIVED" ? "amber" : o.status === "ACCEPTED" ? "green" : "red"}`}>{o.status}</span>
                    {" "}{[o.baseSalary, o.location].filter(Boolean).join(" · ") || "—"} · {isoTime(o.receivedAt)}
                  </li>
                ))}
              </ul>
            </div>
          </div>
        </section>
      )}
    </div>
  );
}

export default function PipelinePage() {
  return (
    <Shell>
      <PipelineContent />
    </Shell>
  );
}
