"use client";

import { Shell } from "../components/Shell";

function ResumesContent() {
  return (
    <div className="page">
      <header className="page-heading">
        <h1>简历</h1>
        <p className="hint">管理简历版本与结构化档案。</p>
      </header>
      <p className="empty">功能建设中，即将上线</p>
    </div>
  );
}

export default function ResumesPage() {
  return (
    <Shell>
      <ResumesContent />
    </Shell>
  );
}
