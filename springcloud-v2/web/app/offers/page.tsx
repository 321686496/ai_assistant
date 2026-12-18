"use client";

import Link from "next/link";
import { useCallback, useEffect, useState } from "react";
import { asRecord, get, patch, post } from "@/lib/api";
import { errText } from "@/lib/format";
import {
  ApplicationView, CompanyView, OfferCompareAnalysis, OfferView, PositionView,
  normalizeApplications, normalizeCompanies, normalizeOffers, normalizePositions,
  parseOfferCompareAnalysis, localInputToIso, newRequestId, isoTime, strOf,
} from "@/lib/career";
import { showToast } from "../components/Toast";
import { Shell } from "../components/Shell";

const emptyOfferForm = {
  baseSalary: "", bonus: "", equity: "", benefits: "", location: "",
  receivedAt: "", deadlineAt: "",
};

const COMPARE_DIMENSIONS: { key: "compensation" | "growth" | "stability" | "workLifeBalance" | "risk"; label: string }[] = [
  { key: "compensation", label: "薪酬" },
  { key: "growth", label: "成长" },
  { key: "stability", label: "稳定" },
  { key: "workLifeBalance", label: "平衡" },
  { key: "risk", label: "风险" },
];

/** Offer 对比结果（计划二 §2.4），analysis=null 显示失败可重试 */
function CompareResultCard({ analysis }: { analysis: OfferCompareAnalysis }) {
  return (
    <div className="ai-card">
      <div className="ai-card-head"><h4>AI 对比结论</h4></div>
      {analysis.verdict && <p className="hint"><b>建议倾向：</b>{analysis.verdict}</p>}
      {analysis.offers.length > 0 && (
        <>
          <h4>综合评分</h4>
          {analysis.offers.map((o) => (
            <div key={o.offerId} className="ai-plain" style={{ borderBottom: "1px dashed var(--border)", paddingBottom: 6 }}>
              <div><span className="badge green">{o.label}</span> <b>{o.total}</b>/100</div>
              <div className="ai-chips" style={{ marginTop: 4 }}>
                {COMPARE_DIMENSIONS.map((dim) => (
                  <span className="badge" key={dim.key}>{dim.label} {o[dim.key]}</span>
                ))}
              </div>
            </div>
          ))}
        </>
      )}
      {analysis.comparison.length > 0 && (
        <>
          <h4>逐维对比</h4>
          <div style={{ overflowX: "auto" }}>
            <table className="table">
              <thead><tr><th>维度</th>{analysis.offers.map((o) => <th key={o.offerId}>{o.label}</th>)}</tr></thead>
              <tbody>
                {analysis.comparison.map((row, i) => (
                  <tr key={i}>
                    <td>{row.dimension}</td>
                    {analysis.offers.map((o) => {
                      const cell = row.values.find((v) => v.offerId === o.offerId);
                      const best = row.best === o.offerId;
                      return <td key={o.offerId}>{cell?.value || "—"}{best && <span className="badge green" style={{ marginLeft: 4 }}>最优</span>}</td>;
                    })}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </>
      )}
      {analysis.risks.length > 0 && (
        <>
          <h4>风险提示</h4>
          <ul className="ai-list">
            {analysis.risks.map((item, i) => (
              <li key={i}>
                <span className={`badge ${item.severity === "高" ? "red" : item.severity === "中" ? "amber" : ""}`}>{item.severity}</span>
                {" "}{item.risk}
              </li>
            ))}
          </ul>
        </>
      )}
      {analysis.advice.length > 0 && (
        <>
          <h4>行动建议</h4>
          <ul className="ai-list">{analysis.advice.map((item, i) => <li key={i}>{item}</li>)}</ul>
        </>
      )}
    </div>
  );
}

function OffersContent() {
  const [apps, setApps] = useState<ApplicationView[]>([]);
  const [companies, setCompanies] = useState<CompanyView[]>([]);
  const [positions, setPositions] = useState<PositionView[]>([]);
  const [appId, setAppId] = useState("");
  const [offers, setOffers] = useState<OfferView[] | null>(null);
  const [selected, setSelected] = useState<string[]>([]);
  const [offerForm, setOfferForm] = useState(emptyOfferForm);
  const [creating, setCreating] = useState(false);
  const [preference, setPreference] = useState("");
  const [comparing, setComparing] = useState(false);
  const [compareResult, setCompareResult] = useState<OfferCompareAnalysis | null>(null);
  const [compareFailed, setCompareFailed] = useState(false);
  const [acceptingId, setAcceptingId] = useState("");
  const [planReady, setPlanReady] = useState(false);

  // 支持从看板带 ?application= 跳入
  useEffect(() => {
    const id = new URLSearchParams(window.location.search).get("application") || "";
    if (id) setAppId(id);
  }, []);

  const loadApps = useCallback(() => {
    get<unknown>("/career/applications").then((raw) => setApps(normalizeApplications(raw))).catch((e) => showToast(errText(e), true));
    get<unknown>("/career/companies").then((raw) => setCompanies(normalizeCompanies(raw))).catch(() => {});
    get<unknown>("/career/positions").then((raw) => setPositions(normalizePositions(raw))).catch(() => {});
  }, []);
  useEffect(loadApps, [loadApps]);

  // 预选的申请不存在（已删除/他人资源）时清空
  useEffect(() => {
    if (apps.length && appId && !apps.some((a) => a.id === appId)) setAppId("");
  }, [apps, appId]);

  const loadOffers = useCallback(() => {
    if (!appId) { setOffers(null); return; }
    get<unknown>(`/career/applications/${appId}/offers`)
      .then((raw) => setOffers(normalizeOffers(raw)))
      .catch((e) => showToast(errText(e), true));
  }, [appId]);
  useEffect(loadOffers, [loadOffers]);

  const companyNames = new Map(companies.map((c) => [c.id, c.name]));
  const positionTitles = new Map(positions.map((p) => [p.id, p.title]));

  function toggleSelect(id: string) {
    setSelected((prev) => (prev.includes(id) ? prev.filter((item) => item !== id) : [...prev, id]));
  }

  async function createOffer() {
    if (!appId) { showToast("请先选择申请", true); return; }
    setCreating(true);
    try {
      await post(`/career/applications/${appId}/offers`, {
        baseSalary: offerForm.baseSalary.trim() || undefined,
        bonus: offerForm.bonus.trim() || undefined,
        equity: offerForm.equity.trim() || undefined,
        benefits: offerForm.benefits.trim() || undefined,
        location: offerForm.location.trim() || undefined,
        receivedAt: localInputToIso(offerForm.receivedAt),
        deadlineAt: localInputToIso(offerForm.deadlineAt),
      });
      showToast("Offer 已录入");
      setOfferForm(emptyOfferForm);
      loadOffers();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setCreating(false);
    }
  }

  async function declineOrExpire(o: OfferView, status: "DECLINED" | "EXPIRED") {
    try {
      await patch(`/career/offers/${o.id}?applicationId=${appId}`, { status });
      showToast(status === "DECLINED" ? "已标记婉拒" : "已标记过期");
      loadOffers();
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  async function acceptOffer(o: OfferView) {
    if (!window.confirm("接受该 Offer 会把申请置为「已接受」，并自动生成入职计划（消耗 1 次入职计划配额）。确定？")) return;
    setAcceptingId(o.id);
    setPlanReady(false);
    try {
      const raw = await post<unknown>(`/career/offers/${o.id}/accept?applicationId=${appId}&requestId=${newRequestId()}`);
      const body = asRecord(raw);
      if (body.onboardingPlanGenerated === true) {
        showToast("Offer 已接受，入职计划已生成");
        setPlanReady(true);
      } else {
        showToast(strOf(body.onboardingPlanError, "Offer 已接受；入职计划生成失败，可稍后在入职计划页重试"), true);
      }
      loadOffers();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setAcceptingId("");
    }
  }

  async function compare() {
    if (selected.length < 2) { showToast("请至少勾选 2 个 Offer", true); return; }
    setComparing(true);
    setCompareFailed(false);
    try {
      const raw = await post<unknown>(`/career/offers/compare?requestId=${newRequestId()}`, {
        offerIds: selected,
        preference: preference.trim() ? { priority: preference.trim() } : undefined,
      });
      const body = asRecord(raw);
      const analysis = parseOfferCompareAnalysis(body.analysis);
      if (body.generated === true && analysis) {
        setCompareResult(analysis);
        setCompareFailed(false);
      } else {
        setCompareResult(null);
        setCompareFailed(true);
        showToast(strOf(body.error, "AI 服务暂不可用，可稍后重试"), true);
      }
    } catch (e) {
      setCompareFailed(true);
      showToast(errText(e), true);
    } finally {
      setComparing(false);
    }
  }

  return (
    <div className="page">
      <header className="page-heading">
        <h1>Offer 对比</h1>
        <p className="hint">按申请录入多个 Offer，勾选 2 个以上交给 AI 做量化对比与风险提示；「接受」将联动申请状态并自动生成入职计划。</p>
      </header>

      <div className="toolbar">
        <label className="hint" style={{ display: "grid", gap: 4, minWidth: 320 }}>
          选择申请
          <select value={appId} onChange={(e) => { setAppId(e.target.value); setSelected([]); setCompareResult(null); setCompareFailed(false); setPlanReady(false); }}>
            <option value="">选择申请</option>
            {apps.map((a) => (
              <option key={a.id} value={a.id}>
                {companyNames.get(a.companyId) || "未知公司"} · {positionTitles.get(a.positionId) || "未知职位"}（{a.status}）
              </option>
            ))}
          </select>
        </label>
      </div>

      {appId && (
        <section className="card" style={{ padding: 16 }}>
          <div className="section-title" style={{ marginTop: 0 }}>录入 Offer</div>
          <div className="career-form-grid">
            <label>基本薪资<input value={offerForm.baseSalary} onChange={(e) => setOfferForm({ ...offerForm, baseSalary: e.target.value })} placeholder="如 30k × 12" /></label>
            <label>奖金<input value={offerForm.bonus} onChange={(e) => setOfferForm({ ...offerForm, bonus: e.target.value })} placeholder="如 年终 3 个月" /></label>
            <label>股权 / 期权<input value={offerForm.equity} onChange={(e) => setOfferForm({ ...offerForm, equity: e.target.value })} placeholder="如 RSU 40 万 / 4 年" /></label>
            <label>福利<input value={offerForm.benefits} onChange={(e) => setOfferForm({ ...offerForm, benefits: e.target.value })} placeholder="如 五险一金 + 补贴" /></label>
            <label>工作地点<input value={offerForm.location} onChange={(e) => setOfferForm({ ...offerForm, location: e.target.value })} placeholder="如 北京·海淀" /></label>
            <label>收到时间<input type="datetime-local" value={offerForm.receivedAt} onChange={(e) => setOfferForm({ ...offerForm, receivedAt: e.target.value })} /></label>
            <label>答复截止<input type="datetime-local" value={offerForm.deadlineAt} onChange={(e) => setOfferForm({ ...offerForm, deadlineAt: e.target.value })} /></label>
          </div>
          <button onClick={createOffer} disabled={creating}>{creating ? "录入中…" : "录入 Offer"}</button>
        </section>
      )}

      <div className="section-head">
        <h2 className="section-title">Offer 列表</h2>
        <p className="hint">{appId ? "勾选后对比；状态流转与后端一致。" : "先选择一个申请。"}</p>
      </div>
      {!appId && <p className="empty" role="status">请先在上方选择申请</p>}
      {appId && offers === null && <p className="hint" role="status">正在加载 Offer…</p>}
      {appId && offers !== null && offers.length === 0 && <p className="empty" role="status">还没有 Offer，先录入一个</p>}
      {(offers ?? []).map((o) => (
        <article className="card" key={o.id} style={{ padding: 16, marginTop: 12 }}>
          <div style={{ display: "flex", gap: 10, alignItems: "flex-start" }}>
            {o.status === "RECEIVED" && (
              <input type="checkbox" aria-label={`选择 Offer ${o.id}`} checked={selected.includes(o.id)} onChange={() => toggleSelect(o.id)} style={{ marginTop: 4 }} />
            )}
            <div style={{ flex: 1, minWidth: 0 }}>
              <div>
                <span className={`badge ${o.status === "RECEIVED" ? "amber" : o.status === "ACCEPTED" ? "green" : "red"}`}>
                  {o.status === "RECEIVED" ? "待决策" : o.status === "ACCEPTED" ? "已接受" : o.status === "DECLINED" ? "已婉拒" : "已过期"}
                </span>
                <b style={{ marginLeft: 8 }}>{o.baseSalary || "薪资未填"}</b>
                {o.location && <span className="hint" style={{ marginLeft: 8 }}>{o.location}</span>}
              </div>
              <div className="meta">
                {[o.bonus && `奖金 ${o.bonus}`, o.equity && `股权 ${o.equity}`, o.benefits].filter(Boolean).join(" · ") || "—"}
              </div>
              <div className="meta">
                收到 {isoTime(o.receivedAt)}{o.deadlineAt ? ` · 截止 ${isoTime(o.deadlineAt)}` : ""}
              </div>
              {o.status === "RECEIVED" && (
                <div className="toolbar" style={{ margin: "8px 0 0" }}>
                  <button className="btn-sm" onClick={() => acceptOffer(o)} disabled={acceptingId === o.id}>
                    {acceptingId === o.id ? "接受中…" : "接受（联动入职计划）"}
                  </button>
                  <button className="ghost btn-sm" onClick={() => declineOrExpire(o, "DECLINED")}>婉拒</button>
                  <button className="ghost btn-sm" onClick={() => declineOrExpire(o, "EXPIRED")}>标记过期</button>
                </div>
              )}
            </div>
          </div>
        </article>
      ))}

      {appId && (offers ?? []).filter((o) => o.status === "RECEIVED").length >= 2 && (
        <section className="card" style={{ padding: 16, marginTop: 14 }}>
          <div className="section-title" style={{ marginTop: 0 }}>AI 对比（消耗 1 次 offerCompare 配额）</div>
          <div className="toolbar" style={{ margin: 0 }}>
            <input value={preference} onChange={(e) => setPreference(e.target.value)} placeholder="你的偏好，如：更看重薪资与成长" style={{ flex: 1, minWidth: 220 }} />
            <button onClick={compare} disabled={comparing || selected.length < 2}>
              {comparing ? "对比中…" : `对比选中（${selected.length}）`}
            </button>
          </div>
          {compareResult && <CompareResultCard analysis={compareResult} />}
          {compareFailed && <p className="hint" style={{ marginTop: 8 }}>生成失败可重试（配额已退回）</p>}
        </section>
      )}

      {planReady && (
        <div className="toolbar" style={{ marginTop: 14 }}>
          <Link className="btn-sm" href={`/onboarding?application=${encodeURIComponent(appId)}`}>查看入职计划 ↗</Link>
        </div>
      )}
    </div>
  );
}

export default function OffersPage() {
  return (
    <Shell>
      <OffersContent />
    </Shell>
  );
}
