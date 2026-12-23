"use client";

import { useCallback, useEffect, useState } from "react";
import { ApiError, asRecord, get, patch, post } from "@/lib/api";
import { errText } from "@/lib/format";
import {
  ApplicationView, ChecklistItem, GoalKey, Goals, GoalStage, OnboardingPlanView,
  normalizeApplications, normalizeOnboardingPlan, isoTime, strOf,
} from "@/lib/career";
import { showToast } from "../components/Toast";
import { Shell } from "../components/Shell";

const PHASES = ["入职前", "第一周", "第一个月"];
const PRIORITIES = ["必须", "建议"];
const PHASE_BADGE: Record<string, string> = { 入职前: "red", 第一周: "amber", 第一个月: "green" };

function emptyGoals(): Goals {
  return {
    "30": { theme: "", items: [], successCriteria: [] },
    "60": { theme: "", items: [], successCriteria: [] },
    "90": { theme: "", items: [], successCriteria: [] },
  };
}

const GOAL_TITLES: Record<GoalKey, string> = { "30": "30 天", "60": "60 天", "90": "90 天" };

function cleanLines(lines: string[]): string[] {
  return lines.map((line) => line.trim()).filter(Boolean);
}

// 保存前清理：逐行输入过程中的空行与首尾空格不落库
function cleanGoals(goals: Goals): Goals {
  const clean = (stage: GoalStage): GoalStage => ({
    theme: stage.theme.trim(),
    items: cleanLines(stage.items),
    successCriteria: cleanLines(stage.successCriteria),
  });
  return { "30": clean(goals["30"]), "60": clean(goals["60"]), "90": clean(goals["90"]) };
}

function OnboardingContent() {
  const [apps, setApps] = useState<ApplicationView[]>([]);
  const [appId, setAppId] = useState("");
  const [plan, setPlan] = useState<OnboardingPlanView | null>(null);
  const [loading, setLoading] = useState(false);
  const [editing, setEditing] = useState(false);
  const [draftChecklist, setDraftChecklist] = useState<ChecklistItem[]>([]);
  const [draftGoals, setDraftGoals] = useState<Goals>(emptyGoals());
  const [saving, setSaving] = useState(false);
  const [generating, setGenerating] = useState(false);
  const [loadFailed, setLoadFailed] = useState(false);

  // 支持从 Offer 对比页 / 管道看板带 ?application= 预选
  useEffect(() => {
    const id = new URLSearchParams(window.location.search).get("application") || "";
    if (id) setAppId(id);
  }, []);

  const loadApps = useCallback(() => {
    get<unknown>("/career/applications")
      .then((raw) => {
        const list = normalizeApplications(raw);
        // 已接受的申请排前（入职计划只在其上生成）
        list.sort((a, b) => (a.status === "ACCEPTED" ? -1 : 1) - (b.status === "ACCEPTED" ? -1 : 1));
        setApps(list);
      })
      .catch((e) => showToast(errText(e), true));
  }, []);
  useEffect(loadApps, [loadApps]);

  // 预选的申请不存在（已删除/他人资源）时清空
  useEffect(() => {
    if (apps.length && appId && !apps.some((a) => a.id === appId)) setAppId("");
  }, [apps, appId]);

  const loadPlan = useCallback(() => {
    if (!appId) { setPlan(null); setLoadFailed(false); return; }
    setLoading(true);
    setLoadFailed(false);
    setEditing(false);
    setPlan(null);
    get<unknown>(`/career/onboarding-plans/${appId}`)
      .then((raw) => setPlan(normalizeOnboardingPlan(raw)))
      .catch((e) => {
        setPlan(null);
        // 404 视为无计划（展示空态）；其他错误提示后可重试
        if (!(e instanceof ApiError && e.status === 404)) {
          setLoadFailed(true);
          showToast(errText(e), true);
        }
      })
      .finally(() => setLoading(false));
  }, [appId]);
  useEffect(loadPlan, [loadPlan]);

  async function generatePlan() {
    if (!appId || generating) return;
    if (plan && !window.confirm("重新生成将覆盖当前入职计划内容，确定继续？")) return;
    setGenerating(true);
    try {
      const body = asRecord(await post<unknown>(`/career/onboarding-plans/${appId}/generate`));
      if (body.generated === true) {
        const next = normalizeOnboardingPlan(body.plan);
        if (next) {
          setEditing(false);
          setPlan(next);
        } else {
          loadPlan();
        }
        showToast("入职计划已生成");
      } else {
        showToast(strOf(body.error) || "AI 暂不可用，请稍后重试", true);
      }
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setGenerating(false);
    }
  }

  function startEdit() {
    if (!plan) return;
    setDraftChecklist((plan.checklist ?? []).map((item) => ({ ...item })));
    const goals = plan.goals;
    setDraftGoals(goals
      ? {
          "30": { theme: goals["30"].theme, items: [...goals["30"].items], successCriteria: [...goals["30"].successCriteria] },
          "60": { theme: goals["60"].theme, items: [...goals["60"].items], successCriteria: [...goals["60"].successCriteria] },
          "90": { theme: goals["90"].theme, items: [...goals["90"].items], successCriteria: [...goals["90"].successCriteria] },
        }
      : emptyGoals());
    setEditing(true);
  }

  async function save() {
    if (!appId) return;
    setSaving(true);
    try {
      const raw = await patch<unknown>(`/career/onboarding-plans/${appId}`, {
        checklist: draftChecklist,
        goals: cleanGoals(draftGoals),
      });
      setPlan(normalizeOnboardingPlan(raw));
      setEditing(false);
      showToast("入职计划已保存");
    } catch (e) {
      showToast(errText(e), true);
    } finally {
      setSaving(false);
    }
  }

  function updateChecklist(index: number, patchItem: Partial<ChecklistItem>) {
    setDraftChecklist((prev) => prev.map((item, i) => (i === index ? { ...item, ...patchItem } : item)));
  }

  function textareaToList(value: string): string[] {
    // 输入过程中保留空行（否则回车换行会被立刻过滤，无法逐行输入）；保存时由 cleanGoals 过滤空行
    return value.split("\n");
  }

  return (
    <div className="page">
      <header className="page-heading">
        <h1>入职计划</h1>
        <p className="hint">接受 Offer 后自动生成入职清单与 30/60/90 天目标草案；所有内容可人工编辑覆盖，修改不触发重解析。</p>
      </header>

      <div className="toolbar">
        <label className="hint" style={{ display: "grid", gap: 4, minWidth: 320 }}>
          选择申请
          <select value={appId} onChange={(e) => setAppId(e.target.value)}>
            <option value="">选择申请（已接受的排前）</option>
            {apps.map((a) => (
              <option key={a.id} value={a.id}>{a.status === "ACCEPTED" ? "【已接受】" : ""}{a.companyId.slice(0, 8)}… · {a.positionId.slice(0, 8)}…（{a.status}）</option>
            ))}
          </select>
        </label>
        {appId && !loading && !loadFailed && !editing && (
          <button className="btn-sm" onClick={generatePlan} disabled={generating}>
            {generating ? "AI 生成中…" : plan ? "重新生成" : "AI 生成计划"}
          </button>
        )}
        <span className="hint">提示：申请名称在管道页更易识别，此处展示 ID 前缀。</span>
      </div>

      {!appId && <p className="empty" role="status">请先在上方选择申请</p>}
      {appId && loading && <p className="hint" role="status">正在加载入职计划…</p>}
      {appId && !loading && plan === null && (
        <div className="card" style={{ padding: 24, textAlign: "center" }}>
          <p>该申请还没有入职计划</p>
          <p className="hint">接受 Offer（Offer 对比页「接受」按钮）后自动生成；生成失败可重新接受触发（幂等不重复扣费）。</p>
        </div>
      )}

      {plan && !editing && (
        <>
          <div className="toolbar">
            <span className="hint">生成于 {isoTime(plan.generatedAt)} · 更新于 {isoTime(plan.updatedAt)}</span>
            <span style={{ flex: 1 }} />
            <button className="btn-sm" onClick={startEdit}>编辑</button>
          </div>

          <section className="card" style={{ padding: 16 }}>
            <div className="section-title" style={{ marginTop: 0 }}>入职清单</div>
            {(plan.checklist ?? []).length === 0 && <p className="hint">清单为空，点击「编辑」添加</p>}
            <ul className="ai-plain">
              {(plan.checklist ?? []).map((item, i) => (
                <li key={i}>
                  <span className={`badge ${PHASE_BADGE[item.phase] ?? ""}`}>{item.phase}</span>
                  {" "}<span className={`badge ${item.priority === "必须" ? "red" : ""}`}>{item.priority}</span>
                  {" "}<strong>{item.item}</strong>
                  {item.detail && <div className="hint">{item.detail}</div>}
                </li>
              ))}
            </ul>
          </section>

          <div className="grid-2" style={{ marginTop: 14 }}>
            {(["30", "60", "90"] as GoalKey[]).map((key) => (
              <section className="card" key={key} style={{ padding: 16 }}>
                <div className="section-title" style={{ marginTop: 0 }}>{GOAL_TITLES[key]}目标</div>
                {plan.goals?.[key].theme && <p className="hint"><b>主题：</b>{plan.goals?.[key].theme}</p>}
                {(plan.goals?.[key].items ?? []).length === 0 && <p className="hint">目标项为空</p>}
                <ul className="ai-list">{(plan.goals?.[key].items ?? []).map((item, i) => <li key={i}>{item}</li>)}</ul>
                {(plan.goals?.[key].successCriteria ?? []).length > 0 && (
                  <>
                    <h4>验收标准</h4>
                    <ul className="ai-list">{(plan.goals?.[key].successCriteria ?? []).map((item, i) => <li key={i}>{item}</li>)}</ul>
                  </>
                )}
              </section>
            ))}
          </div>
        </>
      )}

      {plan && editing && (
        <>
          <section className="card" style={{ padding: 16 }}>
            <div className="section-title" style={{ marginTop: 0 }}>编辑入职清单</div>
            {draftChecklist.map((item, i) => (
              <div className="career-form-grid" key={i} style={{ alignItems: "end", borderBottom: "1px dashed var(--border)", paddingBottom: 8 }}>
                <label>阶段
                  <select value={item.phase} onChange={(e) => updateChecklist(i, { phase: e.target.value })}>
                    {PHASES.map((p) => <option key={p} value={p}>{p}</option>)}
                  </select>
                </label>
                <label>待办<input value={item.item} onChange={(e) => updateChecklist(i, { item: e.target.value })} /></label>
                <label style={{ gridColumn: "span 2" }}>怎么做 / 验收标准<input value={item.detail} onChange={(e) => updateChecklist(i, { detail: e.target.value })} /></label>
                <label>优先级
                  <select value={item.priority} onChange={(e) => updateChecklist(i, { priority: e.target.value })}>
                    {PRIORITIES.map((p) => <option key={p} value={p}>{p}</option>)}
                  </select>
                </label>
                <button className="ghost btn-sm" onClick={() => setDraftChecklist((prev) => prev.filter((_, index) => index !== i))}>删除</button>
              </div>
            ))}
            <button className="ghost btn-sm" onClick={() => setDraftChecklist((prev) => [...prev, { phase: "入职前", item: "", detail: "", priority: "建议" }])}>+ 添加清单项</button>
          </section>

          <div className="grid-2" style={{ marginTop: 14 }}>
            {(["30", "60", "90"] as GoalKey[]).map((key) => (
              <section className="card" key={key} style={{ padding: 16 }}>
                <div className="section-title" style={{ marginTop: 0 }}>{GOAL_TITLES[key]}目标</div>
                <label className="hint" style={{ display: "grid", gap: 4 }}>阶段主题
                  <input value={draftGoals[key].theme} onChange={(e) => setDraftGoals({ ...draftGoals, [key]: { ...draftGoals[key], theme: e.target.value } })} />
                </label>
                <label className="hint" style={{ display: "grid", gap: 4 }}>目标项（每行一条）
                  <textarea rows={4} value={draftGoals[key].items.join("\n")}
                    onChange={(e) => setDraftGoals({ ...draftGoals, [key]: { ...draftGoals[key], items: textareaToList(e.target.value) } })} />
                </label>
                <label className="hint" style={{ display: "grid", gap: 4 }}>验收标准（每行一条）
                  <textarea rows={4} value={draftGoals[key].successCriteria.join("\n")}
                    onChange={(e) => setDraftGoals({ ...draftGoals, [key]: { ...draftGoals[key], successCriteria: textareaToList(e.target.value) } })} />
                </label>
              </section>
            ))}
          </div>

          <div className="toolbar" style={{ marginTop: 14 }}>
            <button onClick={save} disabled={saving}>{saving ? "保存中…" : "保存（全量覆盖）"}</button>
            <button className="ghost" onClick={() => setEditing(false)}>取消</button>
          </div>
        </>
      )}
    </div>
  );
}

export default function OnboardingPage() {
  return (
    <Shell>
      <OnboardingContent />
    </Shell>
  );
}
