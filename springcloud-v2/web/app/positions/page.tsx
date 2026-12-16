"use client";

import { Shell } from "../components/Shell";

function PositionsContent() {
  return (
    <div className="page">
      <header className="page-heading">
        <h1>职位</h1>
        <p className="hint">维护目标公司与职位 JD，并查看解析结果。</p>
      </header>
      <p className="empty">功能建设中，即将上线</p>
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
