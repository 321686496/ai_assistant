"use client";

import { Shell } from "../components/Shell";

function ReviewContent() {
  return (
    <div className="page">
      <header className="page-heading">
        <h1>错题复盘</h1>
        <p className="hint">回顾未掌握的题目与薄弱分类、标签。</p>
      </header>
      <p className="empty">功能建设中，即将上线</p>
    </div>
  );
}

export default function ReviewPage() {
  return (
    <Shell>
      <ReviewContent />
    </Shell>
  );
}
