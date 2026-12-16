"use client";

import { useEffect, useState } from "react";
import { post } from "@/lib/api";
import { showToast } from "../../components/Toast";
import { ThemeToggle } from "../../components/Providers";

export default function DummyPayPage() {
  const [orderId, setOrderId] = useState("");
  const [done, setDone] = useState(false);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    const id = new URLSearchParams(window.location.search).get("order_id") || "";
    setOrderId(id);
  }, []);

  async function pay() {
    if (!orderId) {
      showToast("缺少订单号", true);
      return;
    }
    setBusy(true);
    try {
      await post("/payments/callbacks/dummy", { orderId });
      setDone(true);
      try {
        window.opener?.postMessage({ type: "payment-done", orderId }, "*");
      } catch {
        /* ignore */
      }
    } catch (e) {
      showToast((e as Error).message, true);
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="auth-main checkout">
      <div className="standalone-controls"><ThemeToggle /></div>
      <div className="card auth-card">
        <h1 style={{ fontSize: "1.3rem" }}>测试收银台</h1>
        <p className="hint" style={{ marginBottom: 14 }}>
          当前为本地测试支付通道，不会产生真实扣款。订单号：<b style={{ color: "var(--text)" }}>{orderId || "—"}</b>
        </p>
        {done ? (
          <>
            <div className="badge green" style={{ marginBottom: 12 }}>支付成功</div>
            <p className="hint">会员权益已到账，可关闭本页返回会员页查看。</p>
            <button style={{ width: "100%", marginTop: 12 }} onClick={() => window.close()}>关闭页面</button>
          </>
        ) : (
          <button style={{ width: "100%" }} onClick={pay} disabled={busy || !orderId}>
            {busy ? "处理中…" : "模拟支付成功"}
          </button>
        )}
      </div>
    </div>
  );
}
