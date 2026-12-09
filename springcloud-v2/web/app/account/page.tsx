"use client";

import { useAuth } from "@/lib/auth";
import { planLabel } from "@/lib/format";
import { Shell } from "../components/Shell";

function AccountContent() {
  const { user } = useAuth();
  if (!user) return null;
  return (
    <div className="page" style={{ maxWidth: 560 }}>
      <div className="section-title" style={{ marginTop: 0 }}>账号信息</div>
      <div className="card">
        <div className="list-item"><span className="hint">邮箱</span><b>{user.email}</b></div>
        <div className="list-item"><span className="hint">昵称</span><b>{user.nickname || "-"}</b></div>
        <div className="list-item"><span className="hint">当前方案</span><b>{planLabel(user.plan)}</b></div>
        <div className="list-item">
          <span className="hint">会员到期</span>
          <b>{user.plan_expires_at ? new Date(user.plan_expires_at * 1000).toLocaleDateString("zh-CN") : "—"}</b>
        </div>
        <div className="list-item"><span className="hint">剩余面试时长</span><b>{user.quota_minutes} 分钟</b></div>
        <div className="list-item"><span className="hint">剩余复盘次数</span><b>{user.report_credits} 次</b></div>
        {user.is_admin && <div className="list-item"><span className="hint">角色</span><b>管理员</b></div>}
      </div>
      <p className="hint" style={{ marginTop: 14 }}>
        复盘分析每次消耗 1 次额度；面试按实际时长向上取整按分钟扣减。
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
