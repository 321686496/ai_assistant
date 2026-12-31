"use client";

import { useAuth } from "@/lib/auth";
import { planLabel } from "@/lib/format";
import { Shell } from "../components/Shell";

function AccountContent() {
  const { user } = useAuth();
  if (!user) return null;
  return (
    <div className="page account-page">
      <header className="page-heading"><h1>账号信息</h1></header>
      <div className="card account-details">
        <div className="list-item"><span className="hint">邮箱</span><b>{user.email}</b></div>
        <div className="list-item"><span className="hint">昵称</span><b>{user.nickname || "-"}</b></div>
        <div className="list-item"><span className="hint">当前方案</span><b>{planLabel(user.plan)}</b></div>
        <div className="list-item">
          <span className="hint">会员到期</span>
          <b>{user.plan_expires_at ? new Date(user.plan_expires_at * 1000).toLocaleDateString("zh-CN") : "—"}</b>
        </div>
        <div className="list-item"><span className="hint">剩余面试时长</span><b>{user.quota_minutes} 分钟</b></div>
        <div className="list-item"><span className="hint">剩余复盘次数</span><b>{user.report_credits} 次</b></div>
        <div className="list-item"><span className="hint">剩余简历解析次数</span><b>{user.resume_parse_credits} 次</b></div>
        {user.is_admin && <div className="list-item"><span className="hint">角色</span><b>管理员</b></div>}
      </div>
      <p className="hint" style={{ marginTop: 14 }}>
        面试按实际时长按分钟扣减；复盘分析、Offer 对比、入职计划和 AI 出题每次消耗 1 次复盘次数；上传或重新解析简历每次消耗 1 次简历解析次数，两者互不占用。
      </p>
    </div>
  );
}

export default function AccountPage() {
  return (
    <Shell>
      <AccountContent />
    </Shell>
  );
}
