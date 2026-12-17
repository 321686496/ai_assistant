"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useState } from "react";
import { asRecord, del, get, patch, post } from "@/lib/api";
import { errText } from "@/lib/format";
import {
  ApplicationView, CompanyView, PositionView, RoundBriefing, RoundView,
  normalizeApplications, normalizeCompanies, normalizePositions, normalizeRounds,
  newRequestId, localInputToIso, isoTime, strOf,
} from "@/lib/career";
import { showToast } from "../components/Toast";
import { Shell } from "../components/Shell";

const ROUND_TYPE_SUGGESTIONS = ["WRITTEN", "TECH1", "TECH2", "CROSS", "HR", "FINAL"];
const emptyRoundForm = { roundType: "TECH1", scheduledAt: "", locationOrLink: "", notes: "" };

// 前情提要卡片：严格按计划二 §2.3 schema 渲染，字段缺失即隐藏该区块
function RoundBriefingCard({ briefing }: { briefing: RoundBriefing }) {
  return (
    <div className="ai-card">
      <div className="ai-card-head"><h4>前情提要</h4></div>
      {briefing.summary && <p className="hint"><b>本轮重点：</b>{briefing.summary}</p>}
      {briefing.companyOverview.length > 0 && (
        <>
          <h4>公司速览</h4>
          <ul className="ai-list">{briefing.companyOverview.map((item, i) => <li key={i}>{item}</li>)}</ul>
        </>
      )}
      {briefing.predictedQuestions.length > 0 && (
        <>
          <h4>高频问题预测</h4>
          <ul className="ai-plain">
            {briefing.predictedQuestions.map((item, i) => (
              <li key={i}>
                <span className="badge">{item.source}</span> {item.question}
                {item.tip && <div className="hint">要点：{item.tip}</div>}
              </li>
            ))}
          </ul>
        </>
      )}
      {briefing.selfIntroPoints.length > 0 && (
        <>
          <h4>自我介绍要点</h4>
          <ol className="ai-list">{briefing.selfIntroPoints.map((item, i) => <li key={i}>{item}</li>)}</ol>
        </>
      )}
      {briefing.weaknessMitigation.length > 0 && (
        <>
          <h4>弱化策略</h4>
          <ul className="ai-plain">
            {briefing.weaknessMitigation.map((item, i) => (
              <li key={i}>{item.weakness} → {item.strategy}</li>
            ))}
          </ul>
        </>
      )}
      {briefing.questionsToAsk.length > 0 && (
        <>
          <h4>反问建议</h4>
          <ul className="ai-list">{briefing.questionsToAsk.map((item, i) => <li key={i}>{item}</li>)}</ul>
        </>
      )}
    </div>
  );
}

function InterviewPrepContent() {
  const router = useRouter();
  const [apps, setApps] = useState<ApplicationView[]>([]);
  const [companies, setCompanies] = useState<CompanyView[]>([]);
  const [positions, setPositions] = useState<PositionView[]>([]);
  const [appId, setAppId] = useState("");
  const [rounds, setRounds] = useState<RoundView[] | null>(null);
  const [roundForm, setRoundForm] = useState(emptyRoundForm);
  const [creating, setCreating] = useState(false);
  const [briefingId, setBriefingId] = useState("");
  const [expandedId, setExpandedId] = useState("");

  // 支持从看板/智能体带 ?application= 跳入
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

  const loadRounds = useCallback(() => {
    if (!appId) { setRounds(null); return; }
    get<unknown>(`/career/applications/${appId}/rounds`)
      .then((raw) => setRounds(normalizeRounds(raw).sort((a, b) => a.scheduledAt - b.scheduledAt)))
      .catch((e) => showToast(errText(e), true));
  }, [appId]);
  useEffect(loadRounds, [loadRounds]);

  const companyNames = new Map(companies.map((c) => [c.id, c.name]));
  const positionTitles = new Map(positions.map((p) => [p.id, p.title]));

  async function createRound() {
    if (!appId) { showToast("请先选择申请", true); return; }
    if (!roundForm.roundType.trim()) { showToast("轮次类型必填", true); return; }
    setCreating(true);
    try {
      await post(`/career/applications/${appId}/rounds`, {
        roundType: roundForm.roundType.trim(),
        scheduledAt: localInputToIso(roundForm.scheduledAt),
        locationOrLink: roundForm.locationOrLink.trim() || undefined,
        notes: roundForm.notes.trim() || undefined,
      });
      showToast("轮次已创建");
      setRoundForm(emptyRoundForm);
      loadRounds();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setCreating(false);
    }
  }

  async function changeStatus(r: RoundView, status: "COMPLETED" | "CANCELLED") {
    try {
      await patch(`/career/applications/${appId}/rounds/${r.id}`, { status });
      showToast(status === "COMPLETED" ? "轮次已完成" : "轮次已取消");
      loadRounds();
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  async function removeRound(r: RoundView) {
    if (!window.confirm(`确定删除轮次「${r.roundType}」？`)) return;
    try {
      await del(`/career/applications/${appId}/rounds/${r.id}`);
      showToast("轮次已删除");
      loadRounds();
    } catch (e) {
      showToast(errText(e), true);
    }
  }

  async function generateBriefing(r: RoundView) {
    setBriefingId(r.id);
    try {
      // 后端合同：applicationId 必填（归属校验），requestId 幂等不扣配额
      const raw = await post<unknown>(`/career/rounds/${r.id}/briefing?applicationId=${encodeURIComponent(appId)}&requestId=${newRequestId()}`);
      const body = asRecord(raw);
      if (body.generated === true) {
        showToast("前情提要已生成");
        setExpandedId(r.id);
      } else {
        showToast(strOf(body.error, "AI 服务暂不可用，可稍后重试"), true);
      }
      loadRounds();
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setBriefingId("");
    }
  }

  function startMock(r: RoundView) {
    router.push(`/live?application=${encodeURIComponent(appId)}&round=${encodeURIComponent(r.id)}`);
  }

  return (
    <div className="page">
      <header className="page-heading">
        <h1>面试准备</h1>
        <p className="hint">记录每轮笔试/面试日程，轮次前生成前情提要（公司速览/高频问题/自我介绍/弱化策略/反问建议），也可直接发起关联该轮次的模拟面试。</p>
      </header>

      <div className="toolbar">
        <label className="hint" style={{ display: "grid", gap: 4, minWidth: 320 }}>
          选择申请
          <select value={appId} onChange={(e) => setAppId(e.target.value)}>
            <option value="">选择要准备的申请</option>
            {apps.map((a) => (
              <option key={a.id} value={a.id}>
                {companyNames.get(a.companyId) || "未知公司"} · {positionTitles.get(a.positionId) || "未知职位"}（{a.status}）
              </option>
            ))}
          </select>
        </label>
        <Link className="ghost btn-sm" href="/pipeline">去管道看板</Link>
      </div>

      {appId && (
        <section className="card" style={{ padding: 16 }}>
          <div className="section-title" style={{ marginTop: 0 }}>新建轮次</div>
          <div className="career-form-grid">
            <label>轮次类型 *<input list="round-types" value={roundForm.roundType} onChange={(e) => setRoundForm({ ...roundForm, roundType: e.target.value })} placeholder="选择或自由输入" />
              <datalist id="round-types">
                {ROUND_TYPE_SUGGESTIONS.map((t) => <option key={t} value={t} />)}
              </datalist>
            </label>
            <label>日程时间<input type="datetime-local" value={roundForm.scheduledAt} onChange={(e) => setRoundForm({ ...roundForm, scheduledAt: e.target.value })} /></label>
            <label>地点 / 会议链接<input value={roundForm.locationOrLink} onChange={(e) => setRoundForm({ ...roundForm, locationOrLink: e.target.value })} placeholder="会议室或腾讯会议链接" /></label>
            <label style={{ gridColumn: "1 / -1" }}>备注<input value={roundForm.notes} onChange={(e) => setRoundForm({ ...roundForm, notes: e.target.value })} placeholder="面试官背景、注意事项" /></label>
          </div>
          <button onClick={createRound} disabled={creating}>{creating ? "创建中…" : "创建轮次"}</button>
        </section>
      )}

      <div className="section-head">
        <h2 className="section-title">轮次日程</h2>
        <p className="hint">{appId ? "按日程时间升序。" : "先选择一个申请。"}</p>
      </div>
      {!appId && <p className="empty" role="status">请先在上方选择申请</p>}
      {appId && rounds === null && <p className="hint" role="status">正在加载轮次…</p>}
      {appId && rounds !== null && rounds.length === 0 && <p className="empty" role="status">还没有轮次，先创建一个</p>}
      {(rounds ?? []).map((r) => {
        const expanded = expandedId === r.id;
        return (
          <article className="card" key={r.id} style={{ padding: 16, marginTop: 12 }}>
            <div style={{ display: "flex", justifyContent: "space-between", gap: 10, flexWrap: "wrap", alignItems: "center" }}>
              <div style={{ cursor: "pointer", flex: 1, minWidth: 0 }} onClick={() => setExpandedId(expanded ? "" : r.id)}>
                <strong>{r.roundType}</strong>
                <span className={`badge ${r.status === "PLANNED" ? "amber" : r.status === "COMPLETED" ? "green" : ""}`} style={{ marginLeft: 8 }}>
                  {r.status === "PLANNED" ? "待进行" : r.status === "COMPLETED" ? "已完成" : "已取消"}
                </span>
                <div className="meta">{r.scheduledAt ? isoTime(r.scheduledAt) : "未定日程"}{r.locationOrLink && ` · ${r.locationOrLink}`}{r.notes && ` · ${r.notes}`}</div>
              </div>
              <div style={{ display: "flex", gap: 6, flexWrap: "wrap" }}>
                {r.status === "PLANNED" && (
                  <>
                    <button className="btn-sm" onClick={() => startMock(r)}>关联模拟面试</button>
                    <button className="ghost btn-sm" onClick={() => changeStatus(r, "COMPLETED")}>标记完成</button>
                    <button className="ghost btn-sm" onClick={() => changeStatus(r, "CANCELLED")}>取消</button>
                  </>
                )}
                <button className="btn-sm" onClick={() => generateBriefing(r)} disabled={briefingId === r.id}>
                  {briefingId === r.id ? "生成中…" : r.briefing ? "重新生成提纲" : "生成前情提要"}
                </button>
                <button className="ghost btn-sm" onClick={() => removeRound(r)}>删除</button>
              </div>
            </div>
            {expanded && (
              r.briefing
                ? <RoundBriefingCard briefing={r.briefing} />
                : <p className="hint" style={{ marginTop: 8 }}>暂无前情提要，点击「生成前情提要」重试（JD 分析 + 简历档案 + 公司信息作为输入，失败不扣费）</p>
            )}
          </article>
        );
      })}
    </div>
  );
}

export default function InterviewPrepPage() {
  return (
    <Shell>
      <InterviewPrepContent />
    </Shell>
  );
}
