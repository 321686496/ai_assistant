"use client";

import { Shell } from "../components/Shell";

function PipelineContent() {
  return (
    <div className="page">
      <header className="page-heading">
        <h1>求职管道</h1>
        <p className="hint">按投递阶段跟踪全部申请。</p>
      </header>
      <p className="empty">功能建设中，即将上线</p>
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
