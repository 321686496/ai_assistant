"use client";

import { Shell } from "../components/Shell";

function PracticeContent() {
  return (
    <div className="page">
      <header className="page-heading">
        <h1>刷题</h1>
        <p className="hint">按职位与简历推荐题目，或让 AI 生成练习卷。</p>
      </header>
      <p className="empty">功能建设中，即将上线</p>
    </div>
  );
}

export default function PracticePage() {
  return (
    <Shell>
      <PracticeContent />
    </Shell>
  );
}
