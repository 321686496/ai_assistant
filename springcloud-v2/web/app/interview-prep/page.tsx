"use client";

import { Shell } from "../components/Shell";

function InterviewPrepContent() {
  return (
    <div className="page">
      <header className="page-heading">
        <h1>面试准备</h1>
        <p className="hint">安排各轮面试并生成前情提要。</p>
      </header>
      <p className="empty">功能建设中，即将上线</p>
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
