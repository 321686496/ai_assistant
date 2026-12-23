"use client";

import Link from "next/link";
import { useAuth } from "@/lib/auth";
import { Logo } from "./components/Logo";
import { ThemeToggle } from "./components/Providers";

export default function LandingPage() {
  const { user } = useAuth();
  const startHref = user ? "/home" : "/register";
  const startLabel = user ? "进入工作台" : "免费开始";

  return (
    <div className="land">
      <header className="land-header">
        <div className="land-nav">
          <Link href="/" className="brand"><Logo /><span>AI 面试助手</span></Link>
          <nav aria-label="首页导航">
            <a href="#features">产品功能</a>
            <a href="#how">使用流程</a>
          </nav>
          <div className="acts">
            <ThemeToggle />
            {!user && <Link href="/login" className="more land-login">登录</Link>}
            <Link href={startHref} className="action-link land-nav-start">{startLabel}</Link>
          </div>
        </div>
      </header>

      <main>
        <section className="land-hero">
          <div className="land-intro">
            <h1>下一场面试，<br /><span>提前练一遍</span></h1>
            <p className="lead">用 AI 模拟真实面试，练习把答案说清楚。正式面试时查看实时转写，结束后回听录音、复盘回答。</p>
            <div className="acts">
              <Link href={startHref} className="action-link cta-primary">{startLabel}<span aria-hidden="true">↗</span></Link>
              <a href="#features" className="land-secondary">了解产品功能</a>
            </div>
          </div>
          <figure className="land-portrait">
            <div className="land-portrait-frame land-decor" role="img" aria-label="模拟面试实时转写与参考答案界面示意">
              <span className="land-decor-grid" aria-hidden="true" />
              <span className="land-decor-orb" aria-hidden="true" />
              <span className="land-decor-badge" aria-hidden="true">
                <Logo size={18} />
                <span>AI 实时转写</span>
              </span>
              <span className="land-decor-card land-decor-card-a" aria-hidden="true">
                <i /><i /><i />
              </span>
              <span className="land-decor-card land-decor-card-b" aria-hidden="true">
                <i /><i />
              </span>
            </div>
            <figcaption className="land-caption">
              <span className="land-caption-icon" aria-hidden="true"><Logo /></span>
              <span><strong>模拟面试</strong><small>AI 逐题提问，你用语音作答</small></span>
            </figcaption>
          </figure>
        </section>

        <section className="land-sec" id="features">
          <h2>面试前练习，面试后复盘</h2>
          <p className="sub">从第一遍开口练习，到回听正式面试里的每个回答。</p>
          <div className="bento">
            <article className="cell cell-practice">
              <span className="tag">模拟面试</span>
              <h3>把想好的答案，<br />真正说一遍</h3>
              <p>选择岗位场景，跟着 AI 面试官逐题练习。支持前后端、产品、行为面试和算法等题库。</p>
              <div className="practice-wave" aria-hidden="true">{[16, 30, 22, 42, 56, 32, 22, 40, 60, 48, 24, 34, 18, 28, 15].map((height, index) => <i key={index} style={{ height }} />)}</div>
            </article>
            <article className="cell cell-live">
              <span className="tag">实时辅助</span>
              <h3>边听边转写</h3>
              <p>识别面试官的问题并生成参考回答，也可手动出答。</p>
            </article>
            <article className="cell cell-library">
              <span className="tag">个人知识库</span>
              <h3>参考你的资料</h3>
              <p>上传面试笔记和答题模板，让参考回答贴合你的准备内容。</p>
            </article>
            <article className="cell cell-review">
              <div>
                <span className="tag">复盘报告</span>
                <h3>回到答错的那一句</h3>
                <p>按维度查看评分和理想回答，点开转写即可回听原话。</p>
              </div>
              <div className="review-scale"><strong>100</strong><span>满分</span></div>
            </article>
          </div>
        </section>

        <section className="land-sec land-how" id="how">
          <h2>三步开始</h2>
          <ol className="steps">
            <li><h3>创建账号</h3><p>注册后即可使用免费面试时长和复盘次数。</p></li>
            <li><h3>开始一场面试</h3><p>选好模拟场景，或开启实时面试并授权麦克风。</p></li>
            <li><h3>回看回答</h3><p>结合录音、评分和参考答案，找出下次可以改进的地方。</p></li>
          </ol>
        </section>

        <section className="cta-band">
          <div className="inner">
            <h2>从第一道面试题开始</h2>
            <Link href={startHref} className="action-link cta-primary">{startLabel}<span aria-hidden="true">↗</span></Link>
          </div>
        </section>
      </main>

      <footer className="land-footer">
        <span>© 2026 AI 面试助手</span>
        <nav aria-label="页脚导航"><Link href="/login">登录</Link><Link href="/register">注册</Link></nav>
      </footer>
    </div>
  );
}
