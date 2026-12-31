"use client";

import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { asArray, asRecord, get, post } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { errText, fmtMoney, planLabel } from "@/lib/format";
import { showToast } from "../components/Toast";
import { Shell } from "../components/Shell";
import styles from "./billing.module.css";

interface Plan {
  code: string;
  name: string;
  description: string;
  price_cents: number;
  duration_days: number;
  quota_minutes: number;
  report_credits: number;
  resume_parse_credits: number;
  features: string[];
}

interface OrderItem {
  id: string;
  planCode: string;
  planName: string;
  amountCents: number;
  status: string;
  provider: string;
  createdAt: unknown;
  paidAt: unknown;
  durationDays: number;
  quotaMinutes: number;
  reportCredits: number;
  resumeParseCredits: number;
}

interface UsageLogItem {
  id: string;
  kind: string;
  minutes: number;
  credits: number;
  resumeCredits: number;
  balanceMinutes: number;
  balanceCredits: number;
  balanceResumeCredits: number;
  refId: string;
  note: string;
  createdAt: unknown;
}

type LoadState = "loading" | "ready" | "error";
type RecordTab = "orders" | "logs";
type OrderFilter = "all" | "paid" | "pending" | "cancelled";

interface DeltaItem {
  key: string;
  label: string;
  text: string;
  tone: "plus" | "minus" | "neutral";
}

const KIND_LABELS: Record<string, string> = {
  GRANT: "套餐发放",
  MIGRATION_GRANT: "权益升级赠送",
  AI_DEBIT: "权益使用",
  DEBIT: "权益使用",
  AI_REFUND: "权益退回",
  REFUND: "权益退回",
  ADMIN_ADJUST: "管理员调整",
};

const QUOTA_ACTION_LABELS: Record<string, string> = {
  resumeParse: "简历解析",
  offerCompare: "Offer 对比",
  onboardingPlan: "入职计划",
  aiQuestionGen: "AI 出题",
};

const DEBIT_KINDS = new Set(["DEBIT", "AI_DEBIT"]);
const CREDIT_KINDS = new Set(["REFUND", "AI_REFUND", "GRANT", "MIGRATION_GRANT"]);

function toNumber(value: unknown): number {
  const parsed = typeof value === "number" ? value : Number(value);
  return Number.isFinite(parsed) ? parsed : 0;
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
    price_cents: toNumber(item.priceCents ?? item.price_cents),
    duration_days: toNumber(item.durationDays ?? item.duration_days),
    quota_minutes: toNumber(item.quotaMinutes ?? item.quota_minutes),
    report_credits: toNumber(item.reportCredits ?? item.report_credits),
    resume_parse_credits: toNumber(item.resumeParseCredits ?? item.resume_parse_credits),
    features: normalizeFeatures(item.features),
  }));
}

function normalizeOrders(raw: unknown): OrderItem[] {
  const list = Array.isArray(raw) ? raw : asRecord(raw).items;
  return asArray(list).map((item) => ({
    id: String(item.id ?? item.orderId ?? ""),
    planCode: String(item.planCode ?? item.plan_code ?? ""),
    planName: String(item.planName ?? item.plan_name ?? ""),
    amountCents: toNumber(item.amountCents ?? item.amount_cents),
    status: String(item.status ?? "").toLowerCase(),
    provider: String(item.provider ?? ""),
    createdAt: item.createdAt ?? item.created_at ?? null,
    paidAt: item.paidAt ?? item.paid_at ?? null,
    durationDays: toNumber(item.durationDays ?? item.duration_days),
    quotaMinutes: toNumber(item.quotaMinutes ?? item.quota_minutes),
    reportCredits: toNumber(item.reportCredits ?? item.report_credits),
    resumeParseCredits: toNumber(item.resumeParseCredits ?? item.resume_parse_credits),
  }));
}

function normalizeLogs(raw: unknown): UsageLogItem[] {
  const list = Array.isArray(raw) ? raw : asRecord(raw).items;
  return asArray(list).map((item) => ({
    id: String(item.id ?? ""),
    kind: String(item.kind ?? "").toUpperCase(),
    minutes: toNumber(item.minutes),
    credits: toNumber(item.credits),
    resumeCredits: toNumber(item.resumeCredits ?? item.resume_credits),
    balanceMinutes: toNumber(item.balanceMinutes ?? item.balance_minutes),
    balanceCredits: toNumber(item.balanceCredits ?? item.balance_credits),
    balanceResumeCredits: toNumber(item.balanceResumeCredits ?? item.balance_resume_credits),
    refId: String(item.refId ?? item.ref_id ?? ""),
    note: String(item.note ?? ""),
    createdAt: item.createdAt ?? item.created_at ?? null,
  }));
}

function pad(value: number): string {
  return String(value).padStart(2, "0");
}

function formatTime(value: unknown): string {
  if (value === null || value === undefined || value === "") return "—";
  let date: Date;
  if (typeof value === "number") {
    date = new Date(value < 1e12 ? value * 1000 : value);
  } else {
    date = new Date(String(value));
  }
  if (Number.isNaN(date.getTime())) return "—";
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

function formatDate(date: Date): string {
  return date.toLocaleDateString("zh-CN", { year: "numeric", month: "long", day: "numeric" });
}

function orderStatusLabel(status: string): string {
  const map: Record<string, string> = {
    pending: "待支付",
    paid: "已支付",
    cancelled: "已取消",
    canceled: "已取消",
  };
  return map[status] || status || "未知状态";
}

function orderStatusBadge(status: string): string {
  if (status === "paid") return "badge green";
  if (status === "pending") return "badge amber";
  if (status === "cancelled" || status === "canceled") return "badge red";
  return "badge";
}

function logDeltas(log: UsageLogItem): DeltaItem[] {
  const signed = (value: number): number => {
    if (value === 0) return 0;
    if (log.kind === "ADMIN_ADJUST") return value;
    if (DEBIT_KINDS.has(log.kind)) return -Math.abs(value);
    if (CREDIT_KINDS.has(log.kind)) return Math.abs(value);
    return value;
  };
  const signedText = (value: number, unit: string): string => `${value > 0 ? "+" : ""}${value} ${unit}`;
  const deltas: DeltaItem[] = [];
  const minutes = signed(log.minutes);
  if (minutes !== 0) {
    deltas.push({ key: "minutes", label: "面试时长", text: signedText(minutes, "分钟"), tone: minutes > 0 ? "plus" : "minus" });
  }
  // 旧版简历解析与复盘共用 report_credits，历史流水按当时的实际情况展示，不改写旧账。
  const legacyResume =
    (log.kind === "AI_DEBIT" || log.kind === "AI_REFUND") &&
    log.refId === "resumeParse" &&
    log.resumeCredits === 0 &&
    log.credits !== 0;
  if (legacyResume) {
    const credits = signed(log.credits);
    deltas.push({
      key: "legacyResume",
      label: "简历解析（旧版共用复盘次数）",
      text: signedText(credits, "次"),
      tone: credits > 0 ? "plus" : "minus",
    });
  } else {
    const credits = signed(log.credits);
    if (credits !== 0) {
      deltas.push({ key: "credits", label: "复盘次数", text: signedText(credits, "次"), tone: credits > 0 ? "plus" : "minus" });
    }
    const resumeCredits = signed(log.resumeCredits);
    if (resumeCredits !== 0) {
      deltas.push({
        key: "resume",
        label: "简历解析",
        text: signedText(resumeCredits, "次"),
        tone: resumeCredits > 0 ? "plus" : "minus",
      });
    }
  }
  if (deltas.length === 0) {
    deltas.push({ key: "none", label: "权益", text: "方案调整", tone: "neutral" });
  }
  return deltas;
}

function planBenefitExtras(features: string[]): string[] {
  return features.filter((feature) => !/(?:\d+\s*分钟面试时长|\d+\s*次复盘分析|\d+\s*次简历解析)/.test(feature));
}

function BillingContent() {
  const { user, refreshUser } = useAuth();
  const [plans, setPlans] = useState<Plan[]>([]);
  const [plansState, setPlansState] = useState<LoadState>("loading");
  const [plansError, setPlansError] = useState("");
  const [orders, setOrders] = useState<OrderItem[]>([]);
  const [ordersState, setOrdersState] = useState<LoadState>("loading");
  const [ordersError, setOrdersError] = useState("");
  const [logs, setLogs] = useState<UsageLogItem[]>([]);
  const [logsState, setLogsState] = useState<LoadState>("loading");
  const [logsError, setLogsError] = useState("");
  const [activeTab, setActiveTab] = useState<RecordTab>("orders");
  const [orderFilter, setOrderFilter] = useState<OrderFilter>("all");
  const [busyCode, setBusyCode] = useState("");
  const [pendingOrderId, setPendingOrderId] = useState("");
  const [pendingError, setPendingError] = useState("");
  const timerRef = useRef<number | null>(null);
  const pendingRef = useRef("");
  const paidHandled = useRef("");

  useEffect(() => {
    pendingRef.current = pendingOrderId;
  }, [pendingOrderId]);

  const loadPlans = useCallback(async () => {
    setPlansState("loading");
    setPlansError("");
    try {
      const raw = await get<unknown>("/payments/plans");
      setPlans(normalizePlans(raw));
      setPlansState("ready");
    } catch (e) {
      setPlansError(errText(e));
      setPlansState("error");
    }
  }, []);

  const loadOrders = useCallback(async () => {
    setOrdersState("loading");
    setOrdersError("");
    try {
      const raw = await get<unknown>("/payments/orders");
      setOrders(normalizeOrders(raw));
      setOrdersState("ready");
    } catch (e) {
      setOrdersError(errText(e));
      setOrdersState("error");
    }
  }, []);

  const loadLogs = useCallback(async () => {
    setLogsState("loading");
    setLogsError("");
    try {
      const raw = await get<unknown>("/users/usage-logs?limit=100");
      setLogs(normalizeLogs(raw));
      setLogsState("ready");
    } catch (e) {
      setLogsError(errText(e));
      setLogsState("error");
    }
  }, []);

  const stopPolling = useCallback(() => {
    if (timerRef.current) {
      window.clearInterval(timerRef.current);
      timerRef.current = null;
    }
  }, []);

  useEffect(() => {
    void loadPlans();
    void loadOrders();
    void loadLogs();
    return () => stopPolling();
  }, [loadPlans, loadOrders, loadLogs, stopPolling]);

  const finishPaid = useCallback(
    async (orderId: string) => {
      if (paidHandled.current === orderId) return;
      paidHandled.current = orderId;
      stopPolling();
      setPendingOrderId("");
      setPendingError("");
      showToast("支付成功，权益已到账");
      try {
        await refreshUser();
      } catch {
        /* 用户信息刷新失败不阻断记录刷新 */
      }
      await Promise.all([loadOrders(), loadLogs()]);
    },
    [stopPolling, refreshUser, loadOrders, loadLogs],
  );

  const confirmPaidFromMessage = useCallback(
    async (orderId: string) => {
      try {
        const raw = await get<unknown>(`/payments/orders/${encodeURIComponent(orderId)}`);
        const status = String(asRecord(raw).status ?? "").toLowerCase();
        if (status === "paid") await finishPaid(orderId);
      } catch {
        /* 由订单轮询兜底 */
      }
    },
    [finishPaid],
  );

  const startPolling = useCallback(
    (orderId: string) => {
      stopPolling();
      let polls = 0;
      timerRef.current = window.setInterval(async () => {
        polls += 1;
        if (polls > 300) {
          stopPolling();
          setPendingOrderId("");
          setPendingError("暂未检测到支付完成，订单保持待支付，可稍后在订单记录中查看或继续支付。");
          void loadOrders();
          return;
        }
        try {
          const rawOrders = await get<unknown>("/payments/orders");
          const list = normalizeOrders(rawOrders);
          const found = list.find((item) => item.id === orderId);
          if (!found) return;
          if (found.status === "paid") {
            void finishPaid(orderId);
          } else if (found.status === "cancelled" || found.status === "canceled") {
            stopPolling();
            setPendingOrderId("");
            setPendingError("订单已取消，可重新选择套餐下单。");
            void loadOrders();
          }
        } catch {
          /* 轮询失败时忽略，等待下一次重试 */
        }
      }, 2000);
    },
    [stopPolling, finishPaid, loadOrders],
  );

  useEffect(() => {
    function onMessage(event: MessageEvent) {
      const data = asRecord(event.data);
      if (data.type !== "payment-done") return;
      const current = pendingRef.current;
      if (!current) return;
      const orderId = typeof data.orderId === "string" ? data.orderId : "";
      if (orderId && orderId !== current) return;
      void confirmPaidFromMessage(current);
    }
    window.addEventListener("message", onMessage);
    return () => window.removeEventListener("message", onMessage);
  }, [confirmPaidFromMessage]);

  const buy = useCallback(
    async (code: string) => {
      if (busyCode) return;
      setBusyCode(code);
      setPendingError("");
      paidHandled.current = "";
      let payWindow: Window | null = null;
      try {
        // 在点击事件内先开窗口，避免异步创建订单后被浏览器拦截弹窗
        payWindow = window.open("about:blank", "_blank");
        const raw = await post<unknown>("/payments/orders", { planCode: code });
        const body = asRecord(raw);
        const orderId = String(body.id ?? body.orderId ?? "");
        const payUrl = String(body.payUrl ?? body.pay_url ?? "");
        if (!orderId) throw new Error("订单创建失败，请稍后重试");
        if (!payWindow) {
          setPendingError("浏览器拦截了支付窗口，请在订单记录中点击“继续支付”打开收银台。");
          void loadOrders();
          return;
        }
        const basePath = process.env.NEXT_PUBLIC_BASE_PATH ?? "";
        payWindow.location.href = payUrl || `${basePath}/pay/dummy?order_id=${encodeURIComponent(orderId)}`;
        setPendingOrderId(orderId);
        void loadOrders();
        startPolling(orderId);
      } catch (e) {
        payWindow?.close();
        showToast(errText(e), true);
      } finally {
        setBusyCode("");
      }
    },
    [busyCode, loadOrders, startPolling],
  );

  const resumePay = useCallback(
    (order: OrderItem) => {
      paidHandled.current = "";
      setPendingError("");
      const basePath = process.env.NEXT_PUBLIC_BASE_PATH ?? "";
      const payWindow = window.open(`${basePath}/pay/dummy?order_id=${encodeURIComponent(order.id)}`, "_blank");
      if (!payWindow) {
        setPendingError("浏览器拦截了支付窗口，请允许弹窗后重试。");
        return;
      }
      setPendingOrderId(order.id);
      startPolling(order.id);
    },
    [startPolling],
  );

  const planNameByCode = useMemo(() => {
    const map: Record<string, string> = {};
    plans.forEach((plan) => {
      map[plan.code] = plan.name;
    });
    return map;
  }, [plans]);

  const filteredOrders = useMemo(() => {
    if (orderFilter === "all") return orders;
    if (orderFilter === "cancelled") {
      return orders.filter((order) => order.status === "cancelled" || order.status === "canceled");
    }
    return orders.filter((order) => order.status === orderFilter);
  }, [orders, orderFilter]);

  if (!user) return null;

  const rawPlan = user.plan || "free";
  const currentPlan = plans.find((plan) => plan.code === rawPlan);
  const currentPlanName = currentPlan?.name || planLabel(rawPlan);
  const expiresAt = user.plan_expires_at ? new Date(user.plan_expires_at * 1000) : null;
  const expired = expiresAt !== null && expiresAt.getTime() <= Date.now();
  const isFreePlan = rawPlan === "free";
  const statusText = isFreePlan ? "免费版" : expired ? "已到期" : "生效中";
  const statusBadge = isFreePlan ? "badge" : expired ? "badge red" : "badge green";

  const orderCounts: Record<OrderFilter, number> = {
    all: orders.length,
    paid: orders.filter((order) => order.status === "paid").length,
    pending: orders.filter((order) => order.status === "pending").length,
    cancelled: orders.filter((order) => order.status === "cancelled" || order.status === "canceled").length,
  };

  const logTitle = (log: UsageLogItem): string => {
    // 记录左侧已有类型徽标，标题只展示动作或套餐名，避免重复。
    if (log.kind === "AI_DEBIT" || log.kind === "AI_REFUND") {
      return QUOTA_ACTION_LABELS[log.refId] || log.refId || "AI 动作";
    }
    if (log.kind === "GRANT" && log.note.startsWith("套餐发放：")) {
      const code = log.note.slice("套餐发放：".length);
      return planNameByCode[code] || planLabel(code);
    }
    if (log.kind === "MIGRATION_GRANT") return "赠送简历解析次数";
    return log.note || KIND_LABELS[log.kind] || "权益变动";
  };

  const logBalance = (log: UsageLogItem): string => {
    const showResumeBalance =
      log.resumeCredits !== 0 || log.balanceResumeCredits > 0 || log.kind === "MIGRATION_GRANT";
    return `变动后余额：面试 ${log.balanceMinutes} 分钟 · 复盘 ${log.balanceCredits} 次${
      showResumeBalance ? ` · 简历解析 ${log.balanceResumeCredits} 次` : ""
    }`;
  };

  return (
    <div className="page">
      <header className="page-heading">
        <h1>会员中心</h1>
        <p className="hint">查看当前会员权益、购买套餐，以及全部订单和权益的获取与使用记录。</p>
      </header>

      <section className={styles.overview} aria-label="当前会员与权益余额">
        <div className={styles.memberCard}>
          <div className={styles.memberHead}>
            <div>
              <p className={styles.eyebrow}>当前会员</p>
              <h2>{currentPlanName}</h2>
            </div>
            <span className={statusBadge}>{statusText}</span>
          </div>
          <dl className={styles.memberMeta}>
            <div>
              <dt>会员方案</dt>
              <dd>{currentPlanName}</dd>
            </div>
            <div>
              <dt>会员到期</dt>
              <dd>{expiresAt ? formatDate(expiresAt) : isFreePlan ? "免费版长期有效" : "—"}</dd>
            </div>
          </dl>
          <p className={styles.memberHint}>
            面试时长、复盘次数和简历解析次数是三个独立的余额池。购买套餐后，面试时长与各类次数会叠加到账户，会员有效期在当前有效期基础上顺延。
          </p>
          <div className={styles.memberActions}>
            <a href="#plans" className={styles.primaryLink}>
              {isFreePlan ? "查看并购买套餐" : "续费或升级套餐"}
            </a>
            <a href="#records" className={styles.secondaryLink}>
              查看订单与权益流水
            </a>
          </div>
        </div>

        <div className={styles.balanceGrid}>
          <div className={styles.balanceCard}>
            <p className={styles.balanceLabel}>剩余面试时长</p>
            <p className={styles.balanceValue}>
              <span className="num">{user.quota_minutes}</span>
              <span className={styles.balanceUnit}>分钟</span>
            </p>
            <p className={styles.balanceDesc}>面试按实际时长按分钟扣减</p>
          </div>
          <div className={styles.balanceCard}>
            <p className={styles.balanceLabel}>剩余复盘次数</p>
            <p className={styles.balanceValue}>
              <span className="num">{user.report_credits}</span>
              <span className={styles.balanceUnit}>次</span>
            </p>
            <p className={styles.balanceDesc}>复盘分析、Offer 对比、入职计划、AI 出题每次消耗 1 次</p>
          </div>
          <div className={styles.balanceCard}>
            <p className={styles.balanceLabel}>剩余简历解析次数</p>
            <p className={styles.balanceValue}>
              <span className="num">{user.resume_parse_credits}</span>
              <span className={styles.balanceUnit}>次</span>
            </p>
            <p className={styles.balanceDesc}>上传或重新解析简历每次消耗 1 次，与复盘次数独立</p>
          </div>
        </div>
      </section>

      {pendingOrderId && (
        <div className={styles.pendingBanner} role="status">
          <span>
            订单 <b className="num">{pendingOrderId}</b> 等待支付确认：请在新打开的收银台完成支付，本页会自动刷新会员权益。
          </span>
          <button
            type="button"
            className="ghost btn-sm"
            onClick={() => {
              stopPolling();
              setPendingOrderId("");
            }}
          >
            停止等待
          </button>
        </div>
      )}
      {pendingError && (
        <p className={styles.errorText} role="alert">
          {pendingError}
        </p>
      )}

      <section id="plans" className={styles.section} aria-labelledby="plans-title">
        <div className={styles.sectionHead}>
          <div>
            <h2 id="plans-title">可购套餐</h2>
            <p className="hint">套餐价格与权益以下单时展示为准。当前使用测试支付通道，正式支付渠道上线后开放真实扣款。</p>
          </div>
        </div>

        {plansState === "loading" && <p className={styles.stateText}>正在加载套餐…</p>}
        {plansState === "error" && (
          <div className={styles.stateBox} role="alert">
            <span>套餐加载失败：{plansError || "请稍后重试"}</span>
            <button type="button" className="ghost btn-sm" onClick={() => void loadPlans()}>
              重新加载
            </button>
          </div>
        )}
        {plansState === "ready" && plans.length === 0 && (
          <div className={styles.stateBox}>暂无可购买的套餐，请稍后再试。</div>
        )}
        {plans.length > 0 && (
          <>
            <div className={styles.planGrid}>
              {plans.map((plan) => {
                const isCurrent = plan.code === rawPlan;
                const extras = planBenefitExtras(plan.features);
                return (
                  <article
                    key={plan.code}
                    className={`${styles.planCard}${isCurrent ? ` ${styles.planCardCurrent}` : ""}`}
                    aria-label={`${plan.name}套餐`}
                  >
                    <div className={styles.planTop}>
                      <h3>{plan.name}</h3>
                      {isCurrent && <span className="badge green">{expired ? "当前方案（已到期）" : "当前方案"}</span>}
                    </div>
                    {plan.description && <p className={styles.planDesc}>{plan.description}</p>}
                    <p className={styles.price}>
                      <span className="num">{fmtMoney(plan.price_cents)}</span>
                      <small> / {plan.duration_days} 天</small>
                    </p>
                    <dl className={styles.planQuota}>
                      <div>
                        <dt>面试时长</dt>
                        <dd>{plan.quota_minutes} 分钟</dd>
                      </div>
                      <div>
                        <dt>复盘次数</dt>
                        <dd>{plan.report_credits} 次</dd>
                      </div>
                      <div>
                        <dt>简历解析</dt>
                        <dd>{plan.resume_parse_credits} 次</dd>
                      </div>
                    </dl>
                    {extras.length > 0 && (
                      <ul className={styles.planFeatures}>
                        {extras.map((feature, index) => (
                          <li key={index}>{feature}</li>
                        ))}
                      </ul>
                    )}
                    <button
                      type="button"
                      disabled={busyCode !== ""}
                      onClick={() => void buy(plan.code)}
                      aria-label={`${isCurrent ? "续费或再次购买" : "购买"}${plan.name}，${fmtMoney(plan.price_cents)}`}
                    >
                      {busyCode === plan.code
                        ? "创建订单…"
                        : busyCode
                          ? "请稍候…"
                          : isCurrent
                            ? `续费 / 再次购买 ${fmtMoney(plan.price_cents)}`
                            : `立即购买 ${fmtMoney(plan.price_cents)}`}
                    </button>
                  </article>
                );
              })}
            </div>
            <p className={`hint ${styles.plansNote}`}>
              购买成功后，面试时长、复盘次数和简历解析次数会分别入账，可在下方权益流水查看每一笔发放记录。
            </p>
          </>
        )}
      </section>

      <section id="records" className={styles.section} aria-labelledby="records-title">
        <div className={styles.sectionHead}>
          <div>
            <h2 id="records-title">交易与权益记录</h2>
            <p className="hint">订单记录你在本平台支付的全部订单；权益流水记录套餐发放、管理员调整以及每次使用和退回。</p>
          </div>
          <div className={styles.tabs} role="tablist" aria-label="记录类型">
            <button
              type="button"
              role="tab"
              aria-selected={activeTab === "orders"}
              className={activeTab === "orders" ? styles.tabActive : styles.tab}
              onClick={() => setActiveTab("orders")}
            >
              我的订单（{orders.length}）
            </button>
            <button
              type="button"
              role="tab"
              aria-selected={activeTab === "logs"}
              className={activeTab === "logs" ? styles.tabActive : styles.tab}
              onClick={() => setActiveTab("logs")}
            >
              权益流水（{logs.length}）
            </button>
          </div>
        </div>

        {activeTab === "orders" ? (
          <div role="tabpanel" aria-label="我的订单">
            <div className={styles.toolbar}>
              <div className={styles.filters} role="group" aria-label="订单状态筛选">
                {(
                  [
                    ["all", "全部"],
                    ["paid", "已支付"],
                    ["pending", "待支付"],
                    ["cancelled", "已取消"],
                  ] as [OrderFilter, string][]
                ).map(([key, label]) => (
                  <button
                    key={key}
                    type="button"
                    aria-pressed={orderFilter === key}
                    className={orderFilter === key ? styles.filterChipActive : styles.filterChip}
                    onClick={() => setOrderFilter(key)}
                  >
                    {label} {orderCounts[key]}
                  </button>
                ))}
              </div>
              <button type="button" className="ghost btn-sm" onClick={() => void loadOrders()}>
                刷新订单
              </button>
            </div>

            {ordersState === "loading" && <p className={styles.stateText}>正在加载订单…</p>}
            {ordersState === "error" && (
              <div className={styles.stateBox} role="alert">
                <span>订单加载失败：{ordersError || "请稍后重试"}</span>
                <button type="button" className="ghost btn-sm" onClick={() => void loadOrders()}>
                  重新加载
                </button>
              </div>
            )}
            {ordersState === "ready" && orders.length === 0 && (
              <div className={styles.stateBox}>还没有订单。购买任意套餐后，支付订单会显示在这里。</div>
            )}
            {ordersState === "ready" && orders.length > 0 && filteredOrders.length === 0 && (
              <div className={styles.stateBox}>该状态下暂无订单。</div>
            )}
            {ordersState === "ready" && filteredOrders.length > 0 && (
              <ul className={styles.recordList}>
                {filteredOrders.map((order) => (
                  <li key={order.id} className={styles.recordItem}>
                    <div className={styles.recordMain}>
                      <div className={styles.recordTitleRow}>
                        <strong>{order.planName || planLabel(order.planCode)}</strong>
                        <span className={orderStatusBadge(order.status)}>{orderStatusLabel(order.status)}</span>
                      </div>
                      <p className={styles.recordMeta}>
                        订单号 <span className={`num ${styles.recordId}`}>{order.id}</span>
                      </p>
                      <p className={styles.recordMeta}>
                        权益快照：{order.durationDays} 天 · 面试 {order.quotaMinutes} 分钟 · 复盘 {order.reportCredits} 次 · 简历解析{" "}
                        {order.resumeParseCredits} 次
                      </p>
                      <p className={styles.recordMeta}>
                        下单时间 {formatTime(order.createdAt)}
                        {order.paidAt ? ` · 支付时间 ${formatTime(order.paidAt)}` : ""}
                        {order.provider ? ` · 支付通道 ${order.provider === "dummy" ? "测试通道" : order.provider}` : ""}
                      </p>
                    </div>
                    <div className={styles.recordSide}>
                      <span className={`num ${styles.recordAmount}`}>{fmtMoney(order.amountCents)}</span>
                      {order.status === "pending" && order.provider === "dummy" && (
                        <button type="button" className="ghost btn-sm" onClick={() => resumePay(order)}>
                          继续支付
                        </button>
                      )}
                    </div>
                  </li>
                ))}
              </ul>
            )}
          </div>
        ) : (
          <div role="tabpanel" aria-label="权益流水">
            <div className={styles.toolbar}>
              <span className="hint">最多展示最近 100 条流水</span>
              <button type="button" className="ghost btn-sm" onClick={() => void loadLogs()}>
                刷新流水
              </button>
            </div>

            {logsState === "loading" && <p className={styles.stateText}>正在加载权益流水…</p>}
            {logsState === "error" && (
              <div className={styles.stateBox} role="alert">
                <span>权益流水加载失败：{logsError || "请稍后重试"}</span>
                <button type="button" className="ghost btn-sm" onClick={() => void loadLogs()}>
                  重新加载
                </button>
              </div>
            )}
            {logsState === "ready" && logs.length === 0 && (
              <div className={styles.stateBox}>暂无权益流水。套餐发放、管理员调整或使用权益后，记录会显示在这里。</div>
            )}
            {logsState === "ready" && logs.length > 0 && (
              <ul className={styles.recordList}>
                {logs.map((log) => (
                  <li key={log.id} className={styles.recordItem}>
                    <div className={styles.recordMain}>
                      <div className={styles.recordTitleRow}>
                        <span className="badge">{KIND_LABELS[log.kind] || log.kind || "权益变动"}</span>
                        <strong>{logTitle(log)}</strong>
                      </div>
                      <div className={styles.deltaList}>
                        {logDeltas(log).map((delta) => (
                          <span
                            key={delta.key}
                            className={
                              delta.tone === "plus"
                                ? styles.deltaPlus
                                : delta.tone === "minus"
                                  ? styles.deltaMinus
                                  : styles.deltaNeutral
                            }
                          >
                            {delta.label} {delta.text}
                          </span>
                        ))}
                      </div>
                      <p className={styles.balanceNote}>{logBalance(log)}</p>
                    </div>
                    <div className={styles.recordSide}>
                      <span className={`hint num`}>{formatTime(log.createdAt)}</span>
                    </div>
                  </li>
                ))}
              </ul>
            )}
          </div>
        )}
      </section>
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
