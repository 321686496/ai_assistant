"use client";

import { useCallback, useEffect, useState } from "react";
import { asRecord, del, get, patch, post } from "@/lib/api";
import { errText } from "@/lib/format";
import {
  CompanyView, PositionAnalysis, PositionView,
  normalizeCompanies, normalizePositions, ensurePersonalCompany,
  newRequestId, strOf, isoTime,
} from "@/lib/career";
import { showToast } from "../components/Toast";
import { Shell } from "../components/Shell";

const emptyPositionForm = { companyId: "", title: "", sourceUrl: "", jdText: "" };
const emptyCompanyForm = { name: "", industry: "", size: "", website: "", notes: "" };

/** JD 解析结果（计划二 §2.2），字段缺失即隐藏 */
function PositionAnalysisCard({ analysis }: { analysis: PositionAnalysis }) {
  const salaryText = [analysis.salaryClues?.range, analysis.salaryClues?.months, analysis.salaryClues?.note]
    .filter(Boolean).join(" · ");
  return (
    <div className="ai-card">
      <div className="ai-card-head">
        <h4>JD 解析{analysis.positionTitle ? ` · ${analysis.positionTitle}` : ""}</h4>
        {analysis.matchScore !== null && (
          <div className="match-row">
            <span>简历匹配度</span>
            <span className="match-bar"><i style={{ width: `${Math.min(100, Math.max(0, analysis.matchScore))}%` }} /></span>
            <b>{analysis.matchScore}</b>
          </div>
        )}
      </div>
      {analysis.summary && <p className="hint">{analysis.summary}</p>}
      {salaryText && <p className="hint">薪资线索：{salaryText}</p>}
      {analysis.responsibilities.length > 0 && (
        <>
          <h4>岗位职责</h4>
          <ul className="ai-list">{analysis.responsibilities.map((item, i) => <li key={i}>{item}</li>)}</ul>
        </>
      )}
      {analysis.requirements.length > 0 && (
        <>
          <h4>任职要求</h4>
          <ul className="ai-list">
            {analysis.requirements.map((item, i) => (
              <li key={i}>{item.text} <span className={`badge ${item.priority === "必须" ? "red" : ""}`}>{item.priority}</span></li>
            ))}
          </ul>
        </>
      )}
      {analysis.techStack.length > 0 && (
        <>
          <h4>技术栈</h4>
          <div className="ai-chips">
            {analysis.techStack.map((item, i) => (
              <span className={`badge ${item.mustHave ? "green" : ""}`} key={i}>{item.name}{item.mustHave ? "（必须）" : ""}</span>
            ))}
          </div>
        </>
      )}
      {analysis.focusPoints.length > 0 && (
        <>
          <h4>面试考察点</h4>
          <ul className="ai-list">{analysis.focusPoints.map((item, i) => <li key={i}>{item}</li>)}</ul>
        </>
      )}
      {analysis.gaps.length > 0 && (
        <>
          <h4>差距清单</h4>
          <ul className="ai-list">
            {analysis.gaps.map((item, i) => (
              <li key={i}>
                {item.requirement}
                <span className={`badge ${item.status === "满足" ? "green" : item.status === "部分满足" ? "amber" : "red"}`} style={{ marginLeft: 6 }}>{item.status}</span>
                {item.suggestion && <div className="hint">建议：{item.suggestion}</div>}
              </li>
            ))}
          </ul>
        </>
      )}
    </div>
  );
}

function PositionsContent() {
  const [companies, setCompanies] = useState<CompanyView[] | null>(null);
  const [positions, setPositions] = useState<PositionView[] | null>(null);
  const [expandedId, setExpandedId] = useState("");
  const [analyzingId, setAnalyzingId] = useState("");
  const [form, setForm] = useState(emptyPositionForm);
  const [creating, setCreating] = useState(false);
  const [companyForm, setCompanyForm] = useState(emptyCompanyForm);
  const [addingCompany, setAddingCompany] = useState(false);

  const load = useCallback(() => {
    get<unknown>("/career/companies")
      .then((raw) => setCompanies(normalizeCompanies(raw)))
      .catch((e) => showToast(errText(e), true));
    get<unknown>("/career/positions")
      .then((raw) => setPositions(normalizePositions(raw)))
      .catch((e) => showToast(errText(e), true));
  }, []);

  useEffect(load, [load]);

  async function addCompany() {
    if (!companyForm.name.trim()) { showToast("公司名称必填", true); return; }
    setAddingCompany(true);
    try {
      await post("/career/companies", {
        name: companyForm.name.trim(),
        industry: companyForm.industry.trim() || undefined,
        size: companyForm.size.trim() || undefined,
        website: companyForm.website.trim() || undefined,
        notes: companyForm.notes.trim() || undefined,
      });
      showToast("公司已添加");
      setCompanyForm(emptyCompanyForm);
      load();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setAddingCompany(false);
    }
  }

  async function removeCompany(company: CompanyView) {
    if (!window.confirm(`确定删除公司「${company.name}」？有关联申请时会被拒绝`)) return;
    try {
      await del(`/career/companies/${company.id}`);
      showToast("公司已删除");
      load();
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  async function createPosition() {
    if (!form.title.trim()) { showToast("职位名称必填", true); return; }
    setCreating(true);
    try {
      const selected = companies?.find((company) => company.id === form.companyId);
      if (form.companyId && !selected) throw new Error("所选公司已不可用，请重新选择");
      const company = selected ? await ensurePersonalCompany(selected.name, selected) : undefined;
      if (selected?.global && company) {
        setCompanies((current) => [company, ...(current ?? []).filter((c) => c.id !== selected.id && c.id !== company.id)]);
        setForm((current) => current.companyId === selected.id ? { ...current, companyId: company.id } : current);
      }
      await post("/career/positions", {
        companyId: company?.id,
        title: form.title.trim(),
        sourceUrl: form.sourceUrl.trim() || undefined,
        jdText: form.jdText.trim() || undefined,
      });
      showToast("职位已创建，可点击「AI 解析」生成 JD 分析");
      setForm(emptyPositionForm);
      load();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setCreating(false);
    }
  }

  async function analyze(p: PositionView) {
    setAnalyzingId(p.id);
    try {
      const raw = await post<unknown>(`/career/positions/${p.id}/analyze?requestId=${newRequestId()}`);
      const body = asRecord(raw);
      if (body.generated === true) {
        showToast("JD 解析完成");
      } else {
        showToast(strOf(body.error, "AI 服务暂不可用，可稍后重试"), true);
      }
      load();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setAnalyzingId("");
    }
  }

  async function toggleStatus(p: PositionView) {
    const next = p.status === "OPEN" ? "CLOSED" : "OPEN";
    try {
      await patch(`/career/positions/${p.id}`, { status: next });
      showToast(next === "OPEN" ? "职位已开启" : "职位已关闭");
      load();
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  async function removePosition(p: PositionView) {
    if (!window.confirm(`确定删除职位「${p.title}」？有关联申请时会被拒绝`)) return;
    try {
      await del(`/career/positions/${p.id}`);
      showToast("职位已删除");
      load();
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  return (
    <div className="page">
      <header className="page-heading">
        <h1>职位</h1>
        <p className="hint">维护公司字典与目标职位，粘贴 JD 交给 AI 解析职责、技术栈、考察点与匹配度。</p>
      </header>

      <section className="card" style={{ padding: 16 }}>
        <div className="section-title" style={{ marginTop: 0 }}>公司字典</div>
        {(companies ?? []).map((company) => (
          <div className="list-item" key={company.id}>
            <div>
              <div className="t">{company.name}{company.global && <span className="badge" style={{ marginLeft: 6 }}>公共公司</span>}</div>
              <div className="meta">{[company.industry, company.size, company.website].filter(Boolean).join(" · ") || "—"}</div>
            </div>
            {!company.global && <button className="ghost btn-sm" onClick={() => removeCompany(company)}>删除</button>}
          </div>
        ))}
        {companies !== null && companies.length === 0 && <p className="hint">还没有公司，可在下方添加，或使用管理员预置的公共公司</p>}
        {companies === null && <p className="hint">正在加载公司…</p>}
        <div className="career-form-grid">
          <label>公司名称 *<input value={companyForm.name} onChange={(e) => setCompanyForm({ ...companyForm, name: e.target.value })} placeholder="如：字节跳动" /></label>
          <label>行业<input value={companyForm.industry} onChange={(e) => setCompanyForm({ ...companyForm, industry: e.target.value })} placeholder="如：互联网" /></label>
          <label>规模<input value={companyForm.size} onChange={(e) => setCompanyForm({ ...companyForm, size: e.target.value })} placeholder="如：1000-5000 人" /></label>
          <label>官网<input value={companyForm.website} onChange={(e) => setCompanyForm({ ...companyForm, website: e.target.value })} placeholder="https://" /></label>
          <label style={{ gridColumn: "1 / -1" }}>备注<input value={companyForm.notes} onChange={(e) => setCompanyForm({ ...companyForm, notes: e.target.value })} placeholder="业务方向、内推渠道等" /></label>
        </div>
        <button onClick={addCompany} disabled={addingCompany}>{addingCompany ? "添加中…" : "添加公司"}</button>
      </section>

      <section className="card" style={{ padding: 16, marginTop: 14 }}>
        <div className="section-title" style={{ marginTop: 0 }}>新建职位</div>
        <div className="career-form-grid">
          <label>所属公司<select value={form.companyId} onChange={(e) => setForm({ ...form, companyId: e.target.value })}>
            <option value="">不关联公司</option>
            {(companies ?? []).map((company) => <option key={company.id} value={company.id}>{company.name}</option>)}
          </select></label>
          <label>职位名称 *<input value={form.title} onChange={(e) => setForm({ ...form, title: e.target.value })} placeholder="如：Java 后端工程师" /></label>
          <label>来源链接<input value={form.sourceUrl} onChange={(e) => setForm({ ...form, sourceUrl: e.target.value })} placeholder="招聘页 URL（可选）" /></label>
        </div>
        <label className="hint" style={{ display: "grid", gap: 4 }}>
          JD 原文（粘贴完整 JD 可获得匹配度与差距清单）
          <textarea className="pre-wrap" rows={6} value={form.jdText} onChange={(e) => setForm({ ...form, jdText: e.target.value })} placeholder="岗位职责、任职要求、薪资范围…" />
        </label>
        <div style={{ marginTop: 10 }}>
          <button onClick={createPosition} disabled={creating}>{creating ? "创建中…" : "创建职位"}</button>
        </div>
      </section>

      <div className="section-head">
        <h2 className="section-title">职位列表</h2>
        <p className="hint">点击卡片展开 JD 与解析结果。</p>
      </div>
      {positions === null && <p className="hint" role="status">正在加载职位…</p>}
      {positions !== null && positions.length === 0 && <p className="empty" role="status">还没有职位，先创建一个</p>}
      {(positions ?? []).map((p) => {
        const company = (companies ?? []).find((c) => c.id === p.companyId);
        const expanded = expandedId === p.id;
        return (
          <article className="card" key={p.id} style={{ padding: 16, marginTop: 12 }}>
            <div style={{ display: "flex", justifyContent: "space-between", gap: 10, flexWrap: "wrap", alignItems: "center" }}>
              <div style={{ cursor: "pointer", flex: 1, minWidth: 0 }} onClick={() => setExpandedId(expanded ? "" : p.id)}>
                <strong>{p.title}</strong>
                <div className="meta">{company?.name || "未关联公司"} · {p.status === "OPEN" ? "跟进中" : "已关闭"} · 创建于 {isoTime(p.createdAt)}</div>
              </div>
              <div style={{ display: "flex", gap: 6, flexWrap: "wrap" }}>
                <button className="btn-sm" onClick={() => analyze(p)} disabled={analyzingId === p.id}>
                  {analyzingId === p.id ? "解析中…" : p.analysis ? "重新解析" : "AI 解析"}
                </button>
                <button className="ghost btn-sm" onClick={() => toggleStatus(p)}>{p.status === "OPEN" ? "关闭职位" : "重新开启"}</button>
                <button className="ghost btn-sm" onClick={() => removePosition(p)}>删除</button>
              </div>
            </div>
            {expanded && (
              <>
                {p.sourceUrl && <p className="hint" style={{ marginTop: 8 }}>来源：<a href={p.sourceUrl} target="_blank" rel="noreferrer">{p.sourceUrl}</a></p>}
                {p.jdText ? <p className="pre-wrap" style={{ marginTop: 8 }}>{p.jdText}</p> : <p className="hint" style={{ marginTop: 8 }}>未填写 JD，粘贴后可重新解析</p>}
                {p.analysis
                  ? <PositionAnalysisCard analysis={p.analysis} />
                  : <p className="hint" style={{ marginTop: 8 }}>尚未解析或解析失败，点击「AI 解析」重试（失败不扣费）</p>}
              </>
            )}
          </article>
        );
      })}
    </div>
  );
}

export default function PositionsPage() {
  return (
    <Shell>
      <PositionsContent />
    </Shell>
  );
}
