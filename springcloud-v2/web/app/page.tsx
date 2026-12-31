"use client";

import Link from "next/link";
import { useRef, useState } from "react";
import { useAuth } from "@/lib/auth";
import { Logo } from "./components/Logo";
import { ThemeToggle } from "./components/Providers";

const sections = [
  ["overview", "产品总览"], ["how", "使用指南"], ["features", "核心功能"],
  ["pricing", "定价"], ["about", "关于我们"],
] as const;

const walkthrough = [
  { title: "面试准备", heading: "先把岗位和经历对上", description: "整理目标岗位、简历和项目经历，从职位要求里挑出最值得准备的几段故事。" },
  { title: "模拟面试", heading: "把答案完整说一遍", description: "选择练习场景，跟着题目作答。遇到答不顺的问题，先记下来，再回头补足细节。" },
  { title: "实时辅助", heading: "听清问题，跟上对话", description: "开启实时面试并授权麦克风后，可查看转写内容和 AI 参考回答。请先确认对方允许录音及使用辅助工具。" },
  { title: "面试复盘", heading: "回听原话，再改答案", description: "对照转写和复盘报告，看看哪些回答缺少例子、过程或结果，带着具体问题开始下一轮练习。" },
] as const;

const examples = [
  { label: "模拟练习", title: "介绍一个你主导的项目。", note: "练习目标", detail: "先说你负责什么，再讲一个关键决策和它带来的结果。", context: "行为面试 · 第 1 题" },
  { label: "实时转写", title: "当时为什么选择这个方案？", note: "参考思路", detail: "说明当时的限制、比较过的方案，以及最后取舍的依据。", context: "实时面试 · 转写片段" },
  { label: "面试复盘", title: "方案讲清楚了，结果还能更具体。", note: "下一轮练习", detail: "补上一项可以核实的结果，并说明它是怎么衡量的。", context: "复盘报告 · 表达反馈" },
] as const;

const features = [
  { title: "岗位与简历", desc: "整理求职方向，用岗位要求、简历和项目经历做针对性准备。", href: "/interview-prep" },
  { title: "模拟面试与题库", desc: "按技术、产品、算法或行为等场景练题，熟悉常见提问。", href: "/practice" },
  { title: "实时转写与参考回答", desc: "边听边看文字转写，识别问题后查看参考回答。", href: "/live" },
  { title: "个人知识库", desc: "保存面试笔记、项目资料和答题模板，让参考回答结合你的准备内容。", href: "/kb" },
  { title: "录音回听与复盘报告", desc: "对照录音、转写和评分，定位值得重练的回答。", href: "/review" },
  { title: "求职进度管理", desc: "在一处整理投递和面试进度，知道接下来要跟进哪一步。", href: "/pipeline" },
] as const;

function Arrow({ down = false }: { down?: boolean }) {
  return <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
    <path d={down ? "M12 5v14m-5-5 5 5 5-5" : "M4 12h15m-6-6 6 6-6 6"} />
  </svg>;
}

export default function LandingPage() {
  const { user } = useAuth();
  const [demo, setDemo] = useState(0);
  const mobileMenu = useRef<HTMLDetailsElement>(null);
  const example = examples[demo];
  const startHref = user ? "/home" : "/register";
  const startLabel = user ? "进入工作台" : "免费开始";
  const billingHref = user ? "/billing" : "/login?next=billing";

  return (
    <div className="product-site" data-type="software">
      <header className="product-header">
        <div className="product-wrap product-nav">
          <a className="product-skip" href="#content">跳到主要内容</a>
          <Link href="/" className="brand"><Logo /><span>AI 面试助手</span></Link>
          <nav className="product-nav-links" aria-label="官网导航">
            {sections.map(([id, label]) => <a key={id} href={`#${id}`}>{label}</a>)}
          </nav>
          <div className="product-nav-actions">
            {!user && <Link href="/login" className="product-login">登录</Link>}
            <Link href={startHref} className="product-button product-primary product-nav-start">{startLabel}</Link>
            <details className="product-menu" ref={mobileMenu} onKeyDown={(event) => {
              if (event.key === "Escape" && event.currentTarget.open) {
                event.currentTarget.open = false;
                event.currentTarget.querySelector("summary")?.focus();
              }
            }}>
              <summary>菜单</summary>
              <nav aria-label="移动端官网导航">
                {sections.map(([id, label]) => <a key={id} href={`#${id}`} onClick={() => { if (mobileMenu.current) mobileMenu.current.open = false; }}>{label}</a>)}
                {!user && <Link href="/login">登录</Link>}
                <Link href={startHref}>{startLabel}</Link>
              </nav>
            </details>
          </div>
        </div>
      </header>

      <main id="content" tabIndex={-1}>
        <section className="product-hero" id="overview" aria-labelledby="overview-title" data-enter>
          <div className="product-wrap product-hero-grid">
            <div className="product-intro">
              <h1 id="overview-title">用 AI 面试助手<br />提前练一遍</h1>
              <p>围绕目标岗位练习面试。正式面试时查看实时转写，结束后回听录音、对照反馈，把没讲清楚的回答再练一遍。</p>
              <div className="product-actions">
                <Link href={startHref} className="product-button product-primary">{startLabel}<Arrow /></Link>
                <a href="#how" className="product-button product-secondary">查看使用指南<Arrow down /></a>
              </div>
              <p className="product-hero-note">新账号含 30 分钟面试时长和 3 次复盘分析</p>
            </div>

            <div className="product-demo" aria-label="面试工作台演示">
              <div className="product-demo-bar"><span><Logo size={22} /> 面试工作台</span><span>产品演示</span></div>
              <div className="product-demo-controls" role="group" aria-label="切换演示场景">
                {examples.map((item, index) => <button type="button" key={item.label} aria-pressed={demo === index} aria-controls="demo-preview" onClick={() => setDemo(index)}>{item.label}</button>)}
              </div>
              <div className="product-demo-content" id="demo-preview" aria-live="polite">
                <span className="product-demo-context">{example.context}</span>
                <p className="product-demo-question">{example.title}</p>
                <div className="product-demo-feedback">
                  <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" aria-hidden="true"><path d="M2 12h2m3-4v8m5-13v18m5-13v8m3-4h2" /></svg>
                  <div><strong>{example.note}</strong><p>{example.detail}</p></div>
                </div>
              </div>
            </div>
          </div>
        </section>

        <section className="product-section" id="how" aria-labelledby="how-title">
          <div className="product-wrap product-split">
            <div className="product-section-head">
              <h2 id="how-title">一场面试，怎么用</h2>
              <p>如果近期就有面试，可以从模拟练习开始。不必按顺序完成所有步骤。</p>
            </div>
            <ol className="product-steps">
              {walkthrough.map((step, index) => <li key={step.title}>
                <span className="product-step-number" aria-hidden="true">0{index + 1}</span>
                <div><h3>{step.title}：{step.heading}</h3><p>{step.description}</p></div>
              </li>)}
            </ol>
          </div>
        </section>

        <section className="product-section product-surface" id="features" aria-labelledby="features-title">
          <div className="product-wrap">
            <div className="product-section-head">
              <h2 id="features-title">面试工作台的核心功能</h2>
              <p>题库、转写、个人资料和复盘都在同一个工作台，不用在不同工具里来回找。</p>
            </div>
            <div className="product-feature-list">
              {features.map((feature) => <article key={feature.href}>
                <h3>{user ? <Link href={feature.href}>{feature.title}<Arrow /></Link> : feature.title}</h3>
                <p>{feature.desc}</p>
              </article>)}
            </div>
          </div>
        </section>

        <section className="product-section" id="pricing" aria-labelledby="pricing-title">
          <div className="product-wrap">
            <div className="product-section-head"><h2 id="pricing-title">定价与会员方案</h2><p>可以先用免费额度练习，面试较密集时，再按需要选择会员方案。</p></div>
            <div className="product-plans">
              <article>
                <h3>免费体验</h3><p className="product-plan-price">¥0</p>
                <ul><li>30 分钟面试时长</li><li>3 次复盘分析</li></ul>
                <Link href={startHref} className="product-button product-secondary">{user ? "查看工作台" : "创建免费账号"}<Arrow /></Link>
              </article>
              <article>
                <h3>付费会员</h3><p className="product-plan-price">按套餐</p>
                <ul><li>按需选择面试时长与复盘次数</li><li>价格、有效期和权益以会员页展示为准</li></ul>
                <Link href={billingHref} className="product-button product-secondary">{user ? "查看会员方案" : "登录查看会员方案"}<Arrow /></Link>
              </article>
            </div>
          </div>
        </section>

        <section className="product-section product-about" id="about" aria-labelledby="about-title">
          <div className="product-wrap product-split">
            <div className="product-section-head">
              <h2 id="about-title">关于我们</h2>
              <p>AI 面试助手是一款面向求职者的面试工具。我们把练习、转写和复盘放在一起，是为了让每次面试留下下一次能用的准备材料。</p>
              <p>AI 反馈仅供参考。正式面试请遵守招聘方对录音和辅助工具的规定，回答也始终以你的真实经历为准。</p>
            </div>
            <div className="product-faq">
              <h3>常见问题</h3>
              <details><summary>我还没确定目标岗位，可以开始吗？</summary><p>可以先选择一个练习场景，从自我介绍或常见行为题开始；有明确岗位后，再整理与职位相关的经历。</p></details>
              <details><summary>实时转写需要什么权限？</summary><p>需要在浏览器里允许麦克风访问。使用前请确认面试方允许录音和使用辅助工具。</p></details>
              <details><summary>怎么查看剩余面试时长与复盘次数？</summary><p>登录后，进入工作台的「会员方案」查看当前方案和剩余额度。</p></details>
            </div>
          </div>
        </section>
      </main>

      <footer className="product-footer">
        <div className="product-wrap">
          <div className="product-footer-close"><h2>从第一道面试题开始</h2><Link href={startHref} className="product-button product-primary">{startLabel}<Arrow /></Link></div>
          <div className="product-footer-links">
            <Link href="/" className="brand"><Logo /><span>AI 面试助手</span></Link>
            <nav aria-label="页脚导航">{sections.map(([id, label]) => <a key={id} href={`#${id}`}>{label}</a>)}</nav>
            <ThemeToggle />
          </div>
          <small>© 2026 AI 面试助手</small>
        </div>
      </footer>
    </div>
  );
}
