"use client";

import { Shell } from "../components/Shell";

function OnboardingContent() {
  return (
    <div className="page">
      <header className="page-heading">
        <h1>入职计划</h1>
        <p className="hint">接受 Offer 后的清单与前三个月目标。</p>
      </header>
      <p className="empty">功能建设中，即将上线</p>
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
