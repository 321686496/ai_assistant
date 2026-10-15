import { useCallback, useEffect, useState } from "react";
import { post } from "../api/client";
import { showToast } from "../App";
import { useAuth } from "../stores";

interface Plan {
  code: string;
  name: string;
  description: string;
  price_cents: number;
  duration_days: number;
  quota_minutes: number;
  report_credits: number;
  features: string[];
}

export default function Billing() {
  const [plans, setPlans] = useState<Plan[]>([]);
  const [busyCode, setBusyCode] = useState("");
  const setUser = useAuth((s) => s.setUser);
  const me = useAuth((s) => s.user);

  useEffect(() => {
    fetch("/api/pay/plans")
      .then((r) => r.json())
      .then(setPlans)
      .catch(() => {});
  }, []);

  const buy = useCallback(async (code: string) => {
    setBusyCode(code);
    try {
      const order = await post<{ id: string; pay_url: string }>("/api/pay/orders", { plan_code: code });
      if (!order.pay_url) {
        showToast("支付通道暂未开放", true);
        return;
      }
      // 打开收银台（dummy 占位页 / 未来微信或支付宝页面）
      window.open(order.pay_url, "_blank");
      // 轮询订单状态，支付成功后刷新配额
      const timer = window.setInterval(async () => {
        try {
          const o = await (await fetch(`/api/pay/orders/${order.id}`, {
            headers: { Authorization: `Bearer ${useAuth.getState().token}` },
          })).json();
          if (o.status === "paid") {
            window.clearInterval(timer);
            showToast("支付成功，权益已到账");
            const me2 = await (await fetch("/api/auth/me", {
              headers: { Authorization: `Bearer ${useAuth.getState().token}` },
            })).json();
            setUser(me2);
          }
        } catch {
          /* ignore */
        }
      }, 2000);
      window.setTimeout(() => window.clearInterval(timer), 10 * 60 * 1000);
    } catch (e) {
      showToast((e as Error).message, true);
    } finally {
      setBusyCode("");
    }
  }, [setUser]);

  return (
    <div className="page">
      <div className="section-title" style={{ marginTop: 0 }}>会员方案</div>
      <p className="hint">
        当前方案：{me?.plan === "free" ? "免费版" : me?.plan} · 剩余 {me?.quota_minutes} 分钟面试时长 · {me?.report_credits} 次复盘分析
      </p>
      <div className="plans-grid">
        {plans.map((p, idx) => (
          <div className={`card plan-card ${idx === 0 ? "hot" : ""}`} key={p.code}>
            {idx === 0 && <span className="badge" style={{ position: "absolute", top: 12, right: 12 }}>推荐</span>}
            <div style={{ fontWeight: 700, fontSize: "1.1rem" }}>{p.name}</div>
            <div className="price">
              ¥{(p.price_cents / 100).toFixed(0)}
              <small> / {p.duration_days} 天</small>
            </div>
            <ul>
              {p.features.map((f, i) => <li key={i}>{f}</li>)}
            </ul>
            <button style={{ width: "100%" }} disabled={busyCode === p.code} onClick={() => buy(p.code)}>
              {busyCode === p.code ? "创建订单…" : "立即购买"}
            </button>
          </div>
        ))}
      </div>
      <p className="hint" style={{ marginTop: 16 }}>
        支持微信支付 / 支付宝（上线时开放）。支付遇到问题请联系客服。
      </p>
    </div>
  );
}
