"use client";

import Link from "next/link";
import { useEffect, useState, type CSSProperties } from "react";
import { asRecord, get } from "@/lib/api";
import { QUESTION_TYPE_LABEL, type QuestionType } from "@/lib/career";
import styles from "./operations.module.css";

type CountMap = Record<string, number>;
type TrendKey = "registrations" | "interviews" | "paidOrders" | "revenueCents";
type Trends = { dates: string[]; series: Partial<Record<TrendKey, number[]>> };
const ZONE = "Asia/Shanghai";
const numberFormat = new Intl.NumberFormat("zh-CN");
const moneyFormat = new Intl.NumberFormat("zh-CN", { style: "currency", currency: "CNY" });
const dateFormat = new Intl.DateTimeFormat("zh-CN", { timeZone: ZONE, dateStyle: "long" });
const dayFormat = new Intl.DateTimeFormat("en-CA", { timeZone: ZONE, year: "numeric", month: "2-digit", day: "2-digit" });
const weekdayFormat = new Intl.DateTimeFormat("zh-CN", { timeZone: ZONE, weekday: "long" });
const timeFormat = new Intl.DateTimeFormat("zh-CN", { timeZone: ZONE, hour: "2-digit", minute: "2-digit", hourCycle: "h23" });
const hourFormat = new Intl.DateTimeFormat("zh-CN", { timeZone: ZONE, hour: "numeric", hourCycle: "h23" });
const METRICS: { key: TrendKey; label: string; unit: string }[] = [
  { key: "registrations", label: "新增注册", unit: "人" },
  { key: "interviews", label: "发起面试", unit: "场" },
  { key: "paidOrders", label: "已支付订单", unit: "笔" },
  { key: "revenueCents", label: "实收金额", unit: "元" },
];
const SOURCES = { user: "用户", interview: "面试", scenario: "场景", payment: "支付", report: "报告", career: "求职管道" };
const CAREER_LABELS: Record<string, string> = { WISHLIST: "意向", APPLIED: "已投递", INTERVIEWING: "面试中", OFFER: "已获录用", ACCEPTED: "已接受", REJECTED: "未通过", CLOSED: "已关闭" };

function count(input: unknown): number | null {
  return typeof input === "number" && Number.isFinite(input) && input >= 0 ? input : null;
}

function formatted(value: number | null, money = false) {
  if (value === null) return "—";
  return money ? moneyFormat.format(value / 100) : numberFormat.format(value);
}

function remaining(total: number | null, ...parts: (number | null)[]) {
  if (total === null || parts.some((part) => part === null)) return null;
  const value = parts.reduce<number>((left, part) => left - (part ?? 0), total);
  return value < 0 ? null : value;
}

function namedCounts(input: unknown): CountMap {
  return Object.fromEntries(Object.entries(asRecord(input)).flatMap(([key, raw]) => {
    const value = count(raw);
    return value === null ? [] : [[key, value]];
  }));
}

function useResource<T>(path: string | null, revision: number) {
  const [result, setResult] = useState<{ path: string; revision: number; data: T | null; failed: boolean }>();
  useEffect(() => {
    if (path === null) return;
    let current = true;
    get<T>(path).then((data) => {
      if (current) setResult({ path, revision, data, failed: data == null });
    }).catch(() => {
      if (current) setResult({ path, revision, data: null, failed: true });
    });
    return () => { current = false; };
  }, [path, revision]);
  const match = result?.path === path && result.revision === revision;
  return { loading: path !== null && !match, failed: match && result.failed, data: match ? result.data : null };
}

function overviewCount(overview: unknown, source: keyof typeof SOURCES, field: string) {
  const data = asRecord(overview);
  return asRecord(data.services)[source] === "UP" ? count(data[field]) : null;
}

function getSeries(trends: Trends | null, key: TrendKey): number[] | null {
  const values = trends?.series?.[key];
  return Array.isArray(values) && values.length > 0 && values.length === trends?.dates.length && values.every((v) => count(v) !== null) ? values : null;
}

function Refresh({ onClick, busy }: { onClick: () => void; busy: boolean }) {
  return <button type="button" className={`ghost ${styles.control}`} onClick={onClick} disabled={busy}>{busy ? "刷新中…" : "刷新数据"}</button>;
}

function Metrics({ rows }: { rows: { label: string; value: number | null; detail?: string; money?: boolean }[] }) {
  return <dl className={styles.metrics}>{rows.map(({ label, value, detail, money }) => (
    <div key={label}>
      <dt>{label}</dt><dd>{formatted(value, money)}</dd>
      {detail && <p>{detail}</p>}
    </div>
  ))}</dl>;
}

export function Dashboard({ nickname, canReadQuestions, canReadScenarios }: { nickname: string; canReadQuestions: boolean; canReadScenarios: boolean }) {
  const [revision, setRevision] = useState(0);
  const overview = useResource<unknown>("/admin/overview", revision);
  const questions = useResource<unknown>(canReadQuestions ? "/admin/questions/stats" : null, revision);
  const trends = useResource<Trends>("/admin/statistics/trends?days=7", revision);
  const busy = overview.loading || questions.loading || trends.loading;
  const now = new Date();
  const hour = Number(hourFormat.format(now));
  const greeting = hour < 6 || hour >= 18 ? "晚上好" : hour < 12 ? "上午好" : hour < 14 ? "中午好" : "下午好";
  const parts = dayFormat.formatToParts(now);
  const today = ["year", "month", "day"].map((part) => parts.find(({ type }) => type === part)?.value).join("-");
  const latest = (key: TrendKey) => trends.data?.dates.at(-1) === today ? getSeries(trends.data, key)?.at(-1) ?? null : null;
  const metric = (source: keyof typeof SOURCES, field: string) => overviewCount(overview.data, source, field);
  const services = asRecord(asRecord(overview.data).services);
  const checked = asRecord(overview.data).checkedAt;
  const checkTime = typeof checked === "string" && Number.isFinite(Date.parse(checked)) ? timeFormat.format(new Date(checked)) : null;
  const todos = [
    { visible: canReadQuestions, title: "题库草稿", detail: "检查题目内容，确认后发布。", value: count(asRecord(questions.data).draft), href: "/admin?section=questions&status=DRAFT", loading: questions.loading, action: "查看草稿" },
    { visible: canReadScenarios, title: "未启用场景", detail: "检查尚未对用户开放的面试场景。", value: remaining(metric("scenario", "scenarioCount"), metric("scenario", "activeScenarios")), href: "/admin?section=scenarios&status=disabled", loading: overview.loading, action: "查看场景" },
  ].filter(({ visible }) => visible);
  const unavailable = Object.keys(SOURCES).filter((key) => services[key] !== "UP").length;
  return <div className={styles.stack}>
    <section className={styles.welcome} aria-labelledby="admin-greeting">
      <div>
        <h2 id="admin-greeting">{greeting}，{nickname.trim() || "管理员"}</h2>
        <p>{dateFormat.format(now)} · {weekdayFormat.format(now)}</p>
      </div>
      <Link href="/admin/statistics" className={styles.linkButton}>查看数据统计 <Arrow /></Link>
    </section>

    <section aria-labelledby="core-metrics" aria-busy={busy}>
      <div className={styles.heading}>
        <div><h2 id="core-metrics">核心指标</h2><p>{busy ? "正在读取统计数据…" : checkTime ? `累计数据更新于 ${checkTime}（北京时间）` : "累计及今日数据 · 北京时间"}</p></div>
        <Refresh busy={busy} onClick={() => setRevision((value) => value + 1)} />
      </div>
      {!busy && (overview.failed || trends.failed || !getSeries(trends.data, "registrations") || !getSeries(trends.data, "interviews") || !getSeries(trends.data, "paidOrders")) && <p className={styles.notice} role="status">部分指标暂不可用，显示为「—」。可刷新重试。</p>}
      <Metrics rows={[
        { label: "累计注册用户", value: metric("user", "userCount"), detail: `今日新增 ${formatted(latest("registrations"))}` },
        { label: "累计面试场次", value: metric("interview", "interviewCount"), detail: `今日发起 ${formatted(latest("interviews"))}` },
        { label: "累计已支付订单", value: metric("payment", "orderCount"), detail: `今日支付 ${formatted(latest("paidOrders"))}` },
        { label: "累计实收金额", value: metric("payment", "revenueCents"), detail: `今日实收 ${formatted(latest("revenueCents"), true)}`, money: true },
      ]} />
    </section>

    <div className={styles.dashboardGrid}>
      <section className={styles.panel} aria-labelledby="dashboard-todos">
        <div className={styles.heading}><div><h2 id="dashboard-todos">运营待办</h2><p>打开已筛选的列表，确认哪些内容需要发布或启用。</p></div></div>
        {todos.length === 0 && <p className={styles.empty}>当前账号没有可查看的运营待办。</p>}
        <ul className={styles.todoList}>{todos.map(({ title, detail, value, href, loading, action }) => (
          <li key={title}>
            <Link href={href} className={styles.todoLink}>
              <span><strong>{title}</strong><small>{detail}</small></span>
              <span className={styles.todoEnd}><span className={`badge ${value !== null && value > 0 ? "amber" : ""}`}>{value === null ? (loading ? "读取中" : "暂不可用") : `${formatted(value)} 项`}</span><span className={styles.todoAction}>{action}</span><Arrow /></span>
            </Link>
          </li>
        ))}</ul>
      </section>
      <section className={styles.panel} aria-labelledby="dashboard-status">
        <div className={styles.heading}><div><h2 id="dashboard-status">数据源状态</h2><p>{overview.loading ? "正在检查数据源…" : !Object.keys(services).length ? "暂未获取状态" : unavailable > 0 ? `${unavailable} 个数据源暂不可用` : "各数据源均已响应"}</p></div></div>
        <ul className={styles.sourceList}>{Object.entries(SOURCES).map(([key, label]) => (
          <li key={key}><span>{label}</span><span className={`badge ${services[key] === "UP" ? "green" : services[key] === "DOWN" ? "red" : ""}`}>{services[key] === "UP" ? "正常" : services[key] === "DOWN" ? "不可用" : "未检测"}</span></li>
        ))}</ul>
      </section>
    </div>
  </div>;
}

function Arrow() {
  return <svg aria-hidden="true" viewBox="0 0 20 20" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round"><path d="M4 10h11m-4-4 4 4-4 4" /></svg>;
}

function TrendChart({ trends, metric }: { trends: Trends; metric: (typeof METRICS)[number] }) {
  const values = getSeries(trends, metric.key);
  if (!values) return <p className={styles.notice}>该指标的数据源暂不可用，其他指标仍可切换查看。</p>;
  if (values.every((value) => value === 0)) return <p className={styles.empty}>所选区间内暂无{metric.label}记录。</p>;
  const peak = Math.max(...values);
  const total = values.reduce((sum, value) => sum + value, 0);
  const money = metric.key === "revenueCents";
  const labels = [trends.dates[0], trends.dates[Math.floor(trends.dates.length / 2)], trends.dates[trends.dates.length - 1]];
  return <div className={styles.trend}>
    <p><strong>{formatted(total, money)}</strong> <span>{money ? "区间实收" : `区间合计 · ${metric.unit}`}</span></p>
    <div className={styles.plot} aria-hidden="true">
      <div className={styles.axis}><span>{formatted(peak, money)}</span><span>0</span></div>
      <div className={styles.barArea}>
        <svg viewBox={`0 0 ${values.length * 10} 100`} preserveAspectRatio="none" className={styles.chart}>
          {values.map((value, index) => {
            const height = value / peak * 100;
            return <rect key={trends.dates[index]} x={index * 10 + 1} y={100 - height} width="8" height={height}><title>{trends.dates[index]}：{formatted(value, money)}</title></rect>;
          })}
        </svg>
        <div className={styles.chartDates}>{labels.map((date) => <span key={date}>{date.slice(5).replace("-", "/")}</span>)}</div>
      </div>
    </div>
  </div>;
}

function DailyTable({ data }: { data: Trends }) {
  const series = METRICS.map(({ key }) => getSeries(data, key));
  return <details className={styles.daily}>
    <summary>查看每日明细（{data.dates.length} 天）</summary>
    <div className={styles.tableScroll} role="region" aria-label="每日统计明细" tabIndex={0}>
      <table className="table">
        <thead><tr><th scope="col">日期</th>{METRICS.map(({ key, label }) => <th key={key} scope="col">{label}</th>)}</tr></thead>
        <tbody>{data.dates.slice().reverse().map((date, index) => <tr key={date}><th scope="row">{date}</th>{METRICS.map(({ key }, metricIndex) => <td key={key}>{formatted(series[metricIndex]?.[data.dates.length - index - 1] ?? null, key === "revenueCents")}</td>)}</tr>)}</tbody>
      </table>
    </div>
  </details>;
}

function Breakdown({ title, rows }: { title: string; rows: { label: string; value: number | null }[] }) {
  const total = rows.reduce((sum, row) => sum + (row.value ?? 0), 0);
  const complete = rows.every((row) => row.value !== null);
  return <div className={styles.breakdown}>
    <h3>{title}</h3>
    {rows.length === 0 ? <p className={styles.empty}>暂无可展示的分布。</p> : <dl>{rows.map(({ label, value }) => (
      <div key={label}>
        <dt>{label}</dt><dd>{formatted(value)}</dd>
        {complete && total > 0 && value !== null && <span aria-hidden="true" className={styles.track}><span style={{ "--share": `${value / total * 100}%` } as CSSProperties} /></span>}
      </div>
    ))}</dl>}
  </div>;
}

function DetailPanel({ id, title, note, error, children }: { id: string; title: string; note: string; error?: boolean; children: React.ReactNode }) {
  return <section className={styles.panel} aria-labelledby={id}>
    <div className={styles.heading}><div><h2 id={id}>{title}</h2><p>{note}</p></div></div>
    {error && <p className={styles.notice}>部分统计暂不可用，显示为「—」。</p>}
    {children}
  </section>;
}

export function Statistics({ canReadQuestions }: { canReadQuestions: boolean }) {
  const [revision, setRevision] = useState(0);
  const [days, setDays] = useState(7);
  const [selected, setSelected] = useState<TrendKey>("registrations");
  const trends = useResource<Trends>(`/admin/statistics/trends?days=${days}`, revision);
  const overview = useResource<unknown>("/admin/overview", revision);
  const question = useResource<unknown>(canReadQuestions ? "/admin/questions/stats" : null, revision);
  const career = useResource<unknown>("/admin/career/stats", revision);
  const busy = trends.loading || overview.loading || question.loading || career.loading;
  const metric = (source: keyof typeof SOURCES, field: string) => overviewCount(overview.data, source, field);
  const selectedMetric = METRICS.find((item) => item.key === selected) ?? METRICS[0];
  const users = metric("user", "userCount");
  const enabled = metric("user", "activeUsers");
  const interviews = metric("interview", "interviewCount");
  const finished = metric("interview", "finishedInterviews");
  const live = metric("interview", "activeInterviews");
  const orders = metric("payment", "totalOrders");
  const paid = metric("payment", "orderCount");
  const revenue = metric("payment", "revenueCents");
  const questionData = asRecord(question.data);
  const questionTypes = namedCounts(questionData.byType);
  const questionCategories = namedCounts(questionData.byCategory);
  const careerData = asRecord(career.data);
  const careerCounts = namedCounts(careerData.applicationStatusCounts);
  const rate = interviews && finished !== null && finished <= interviews ? `${(finished / interviews * 100).toFixed(1)}%` : "—";
  return <div className={styles.stack}>
    <section className={styles.panel} aria-labelledby="daily-trends" aria-busy={trends.loading}>
      <div className={styles.heading}>
        <div><h2 id="daily-trends">每日趋势</h2><p>按北京时间统计，包含尚未结束的今天。</p></div>
        <Refresh busy={busy} onClick={() => setRevision((value) => value + 1)} />
      </div>
      <div className={styles.filters}>
        <label>统计区间<select value={days} onChange={(event) => setDays(Number(event.target.value))}><option value={7}>最近 7 天</option><option value={30}>最近 30 天</option><option value={90}>最近 90 天</option></select></label>
        <label>趋势指标<select value={selected} onChange={(event) => setSelected(event.target.value as TrendKey)}>{METRICS.map(({ key, label }) => <option key={key} value={key}>{label}</option>)}</select></label>
      </div>
      {trends.loading && <p className={styles.empty} role="status">正在读取趋势数据…</p>}
      {trends.failed && <p className={styles.notice} role="status">趋势数据加载失败。可点击「刷新数据」重试。</p>}
      {trends.data && <><TrendChart trends={trends.data} metric={selectedMetric} /><DailyTable data={trends.data} /></>}
    </section>

    <div className={styles.heading}><div><h2>累计统计</h2><p>{busy ? "正在更新统计…" : "以下为全量数据，不随上方日期区间变化。"}</p></div></div>
    <div className={styles.detailGrid} aria-busy={busy}>
      <DetailPanel id="stats-users" title="用户与用量" note="启用账号不等于近期活跃用户。" error={!overview.loading && users === null}>
        <Metrics rows={[{ label: "注册用户", value: users }, { label: "扣减面试时长（分钟）", value: metric("user", "debitedMinutes") }, { label: "扣减复盘额度（次）", value: metric("user", "debitedCredits") }]} />
        <Breakdown title="账号状态" rows={[{ label: "已启用", value: enabled }, { label: "已禁用", value: remaining(users, enabled) }]} />
      </DetailPanel>
      <DetailPanel id="stats-interviews" title="面试与复盘" note="面试完成率 = 已完成场次 / 总场次。" error={!overview.loading && (interviews === null || metric("report", "reportCount") === null)}>
        <Metrics rows={[{ label: "面试总场次", value: interviews, detail: `完成率 ${rate}` }, { label: "累计面试分钟", value: metric("interview", "interviewMinutes") }, { label: "启用场景", value: metric("scenario", "activeScenarios"), detail: `全部场景 ${formatted(metric("scenario", "scenarioCount"))}` }]} />
        <div className={styles.breakdownGrid}>
          <Breakdown title="面试状态" rows={[{ label: "已完成", value: finished }, { label: "进行中", value: live }, { label: "其他", value: remaining(interviews, finished, live) }]} />
          <Breakdown title="复盘报告状态" rows={[{ label: "已生成", value: metric("report", "reportCount") }, { label: "生成中", value: metric("report", "pendingReports") }, { label: "失败", value: metric("report", "failedReports") }]} />
        </div>
      </DetailPanel>
      <DetailPanel id="stats-payments" title="订单与收入" note="实收按已支付订单金额汇总，单位为人民币。" error={!overview.loading && paid === null}>
        <Metrics rows={[{ label: "订单总数", value: orders }, { label: "累计实收", value: revenue, money: true }, { label: "平均实收 / 笔", value: paid && revenue !== null ? revenue / paid : null, money: true }]} />
        <Breakdown title="订单状态" rows={[{ label: "已支付", value: paid }, { label: "待支付", value: metric("payment", "pendingOrders") }, { label: "已取消", value: metric("payment", "cancelledOrders") }]} />
      </DetailPanel>
      <DetailPanel id="stats-career" title="求职管道" note="申请状态按当前状态统计，不代表转化率。" error={!career.loading && count(careerData.totalApplications) === null}>
        <Metrics rows={[{ label: "求职申请", value: count(careerData.totalApplications) }, { label: "职位", value: count(careerData.totalPositions) }, { label: "简历", value: count(careerData.totalResumes) }]} />
        <Breakdown title="申请状态分布" rows={Object.entries(CAREER_LABELS).map(([key, label]) => ({ label, value: count(careerCounts[key]) }))} />
      </DetailPanel>
      {canReadQuestions && <DetailPanel id="stats-questions" title="题库运营" note="分类显示题量最多的 8 项。" error={!question.loading && count(questionData.total) === null}>
        <Metrics rows={[{ label: "题目总数", value: count(questionData.total) }, { label: "已发布", value: count(questionData.published) }, { label: "草稿", value: count(questionData.draft) }, { label: "已下架", value: count(questionData.disabled) }]} />
        <div className={styles.breakdownGrid}>
          <Breakdown title="题型分布" rows={Object.entries(questionTypes).map(([key, value]) => ({ label: QUESTION_TYPE_LABEL[key as QuestionType] ?? key, value }))} />
          <Breakdown title="分类题量 · 前 8" rows={Object.entries(questionCategories).sort(([nameA, a], [nameB, b]) => b - a || nameA.localeCompare(nameB, "zh-CN")).slice(0, 8).map(([label, value]) => ({ label: label || "未分类", value }))} />
        </div>
      </DetailPanel>}
    </div>
  </div>;
}
