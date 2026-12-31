"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { asArray, asRecord, get, post } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { fmtMoney, planLabel } from "@/lib/format";
import { showToast } from "../components/Toast";
import { Shell } from "../components/Shell";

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

function normalizeFeatures(value: unknown): string[] {
  if (Array.isArray(value)) return value.map((item) => String(item));
  if (typeof value === "string" && value.trim()) {
    try {
      const parsed = JSON.parse(value);
      if (Array.isArray(parsed)) return parsed.map((item) => String(item));
    } catch {
      return value.split(/[,，\n]/).map((item) => item.trim()).filter(Boolean);
    }
  }
  return [];
}

function normalizePlans(raw: unknown): Plan[] {
  return asArray(raw).map((item) => ({
    code: String(item.code ?? item.planCode ?? ""),
    name: String(item.name ?? ""),
    description: String(item.description ?? ""),
    price_cents: Number(item.priceCents ?? item.price_cents ?? 0) || 0,
    duration_days: Number(item.durationDays ?? item.duration_days ?? 0) || 0,
    quota_minutes: Number(item.quotaMinutes ?? item.quota_minutes ?? 0) || 0,
    report_credits: Number(item.reportCredits ?? item.report_credits ?? 0) || 0,
    features: normalizeFeatures(item.features),
  }));
}

function BillingContent() {
  const [plans, setPlans] = useState<Plan[]>([]);
  const [busyCode, setBusyCode] = useState("");
  const { user, refreshUser } = useAuth();
  const timerRef = useRef<number | null>(null);

  useEffect(() => {
    get<unknown>("/payments/plans")
      .then((raw) => setPlans(normalizePlans(raw)))
      .catch(() => {});
    return () => {
      if (timerRef.current) window.clearInterval(timerRef.current);
    };
  }, []);

  const buy = useCallback(
    async (code: string) => {
      setBusyCode(code);
      try {
        const raw = await post<unknown>("/payments/orders", { planCode: code });
        const body = asRecord(raw);
        const orderId = String(body.id ?? body.orderId ?? "");
        const payUrl = String(body.payUrl ?? body.pay_url ?? "");
        const basePath = process.env.NEXT_PUBLIC_BASE_PATH ?? "";
        window.open(payUrl || `${basePath}/pay/dummy?order_id=${encodeURIComponent(orderId)}`, "_blank");

        if (timerRef.current) window.clearInterval(timerRef.current);
        let polls = 0;
        timerRef.current = window.setInterval(async () => {
          polls += 1;
          if (polls > 300) {
            if (timerRef.current) window.clearInterval(timerRef.current);
            return;
          }
          try {
            const rawOrders = await get<unknown>("/payments/orders");
            const list = Array.isArray(rawOrders) ? rawOrders : asArray(asRecord(rawOrders).items);
            const found = list.find((item) => String(item.id ?? item.orderId ?? "") === orderId);
            const status = String(found?.status ?? "").toLowerCase();
            if (status === "paid") {
              if (timerRef.current) window.clearInterval(timerRef.current);
              showToast("支付成功，权益已到账");
              await refreshUser();
            } else if (status === "cancelled" || status === "canceled") {
              if (timerRef.current) window.clearInterval(timerRef.current);
            }
          } catch {
            /* ignore */
          }
        }, 2000);
      } catch (e) {
        showToast((e as Error).message, true);
      } finally {
        setBusyCode("");
      }
    },
    [refreshUser],
  );

  return (
    <div className="page">
      <header className="page-heading">
        <h1>会员方案</h1>
        <p className="hint">当前方案：{planLabel(user?.plan || "free")} · 剩余 {user?.quota_minutes} 分钟面试时长 · {user?.report_credits} 次复盘分析</p>
      </header>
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
              {p.features.length === 0 && (
                <>
                  <li>{p.quota_minutes} 分钟面试时长</li>
                  <li>{p.report_credits} 次复盘分析</li>
                </>
              )}
            </ul>
            <button style={{ width: "100%" }} disabled={busyCode === p.code} onClick={() => buy(p.code)}>
              {busyCode === p.code ? "创建订单…" : `立即购买 ${fmtMoney(p.price_cents)}`}
            </button>
          </div>
        ))}
        {plans.length === 0 && <div className="hint">暂无可购买的套餐</div>}
      </div>
      <p className="hint" style={{ marginTop: 16 }}>
        支持微信支付 / 支付宝（上线时开放）。支付遇到问题请联系客服。
      </p>
    </div>
  );
}

export default function BillingPage() {
  return (
    <Shell>
      <BillingContent />
    </Shell>
  );
}
