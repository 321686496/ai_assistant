"use client";

import { Shell } from "../components/Shell";

function OffersContent() {
  return (
    <div className="page">
      <header className="page-heading">
        <h1>Offer 对比</h1>
        <p className="hint">录入多个 Offer 并做量化对比与取舍建议。</p>
      </header>
      <p className="empty">功能建设中，即将上线</p>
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
