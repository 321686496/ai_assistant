"use client";

import type { ResumeProfile } from "@/lib/career";

/** 简历档案（计划二 §2.1），字段缺失即隐藏；列表展开与实时查看弹窗共用 */
export function ResumeProfileCard({ profile }: { profile: ResumeProfile }) {
  return (
    <div className="ai-card">
      {profile.summary && <p className="hint">{profile.summary}</p>}
      {profile.education.length > 0 && (
        <>
          <h4>教育经历</h4>
          <ul className="ai-plain">
            {profile.education.map((item, i) => (
              <li key={i}>{[item.school, item.major, item.degree, [item.start, item.end].filter(Boolean).join(" ~ ")].filter(Boolean).join(" · ")}</li>
            ))}
          </ul>
        </>
      )}
      {profile.experiences.length > 0 && (
        <>
          <h4>工作经历</h4>
          <ul className="ai-plain">
            {profile.experiences.map((item, i) => (
              <li key={i}>
                <strong>{[item.company, item.title].filter(Boolean).join(" · ")}</strong>
                <span className="hint" style={{ marginLeft: 6 }}>{[item.start, item.end].filter(Boolean).join(" ~ ")}</span>
                {item.highlights.length > 0 && <ul className="ai-list">{item.highlights.map((h, j) => <li key={j}>{h}</li>)}</ul>}
              </li>
            ))}
          </ul>
        </>
      )}
      {profile.projects.length > 0 && (
        <>
          <h4>项目经历</h4>
          <ul className="ai-plain">
            {profile.projects.map((item, i) => (
              <li key={i}>
                <strong>{[item.name, item.role].filter(Boolean).join(" · ")}</strong>
                {item.description && <div className="hint">{item.description}</div>}
                {item.techStack.length > 0 && (
                  <div className="ai-chips" style={{ marginTop: 4 }}>{item.techStack.map((t, j) => <span className="badge" key={j}>{t}</span>)}</div>
                )}
                {item.metrics.length > 0 && <ul className="ai-list">{item.metrics.map((m, j) => <li key={j}>{m}</li>)}</ul>}
              </li>
            ))}
          </ul>
        </>
      )}
      {profile.skills.length > 0 && (
        <>
          <h4>技能</h4>
          <ul className="ai-plain">
            {profile.skills.map((item, i) => (
              <li key={i}>{item.name} <span className={`badge ${item.level === "精通" ? "green" : item.level === "熟练" ? "amber" : ""}`}>{item.level}</span>
                {item.evidence && <span className="hint" style={{ marginLeft: 6 }}>{item.evidence}</span>}
              </li>
            ))}
          </ul>
        </>
      )}
      {profile.highlights.length > 0 && (
        <>
          <h4>亮点</h4>
          <ul className="ai-list">{profile.highlights.map((item, i) => <li key={i}>{item}</li>)}</ul>
        </>
      )}
      {profile.riskPoints.length > 0 && (
        <>
          <h4>风险点（面试可能被追问）</h4>
          <ul className="ai-list" style={{ color: "var(--red)" }}>{profile.riskPoints.map((item, i) => <li key={i}>{item}</li>)}</ul>
        </>
      )}
    </div>
  );
}
