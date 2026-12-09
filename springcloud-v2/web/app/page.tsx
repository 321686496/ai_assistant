"use client";

/**
 * 对外首页（Landing）：仅展示产品真实能力——实时参考回答 / 模拟面试 / 复盘报告 / 知识库。
 * 未登录可浏览，右上角提供注册与登录入口；已登录用户可直接进入工作台。
 */
import Link from "next/link";
import { useAuth } from "@/lib/auth";
import { Logo } from "./components/Logo";

export default function LandingPage() {
  const { user } = useAuth();

  return (
    <div className="land">
      {/* 顶部导航 */}
      <header className="land-nav">
        <Link href="/" className="brand">
          <Logo />
          <span>AI 面试助手</span>
        </Link>
        <nav>
          <a href="#features">功能</a>
          <a href="#how">使用流程</a>
        </nav>
        <div className="acts">
          {user ? (
            <Link href="/home"><button>进入工作台</button></Link>
          ) : (
            <>
              <Link href="/login" className="more" style={{ color: "var(--text-dim)", padding: "8px 12px" }}>登录</Link>
              <Link href="/register"><button>免费注册</button></Link>
            </>
          )}
        </div>
      </header>

      {/* 首屏 */}
      <section className="land-hero">
        <span className="kicker">面试实时副驾</span>
        <h1>面试官话音落下，参考答案已经就绪</h1>
        <p className="lead">
          打开录音，AI 实时转写双方对话；面试官提问结束后，秒级给出答题思路与要点。
          对话全程保存，结束后自动生成 100 分制复盘报告。
        </p>
        <div className="acts">
          {user ? (
            <Link href="/home"><button className="cta-primary">进入工作台</button></Link>
          ) : (
            <>
              <Link href="/register"><button className="cta-primary">免费开始使用</button></Link>
              <Link href="/login" className="more">已有账号，直接登录</Link>
            </>
          )}
        </div>

        {/* 产品界面示意（与实时面试页一致的结构：左侧转写流 / 右侧参考回答） */}
        <div className="mock" aria-hidden="true">
          <div className="mock-bar">
            <i /><i /><i />
            <span className="cap">实时面试 · 转写与参考回答</span>
          </div>
          <div className="mock-body">
            <div className="mini-flow">
              <div className="bubble">
                <div className="who">面试官</div>
                请讲讲 MySQL 索引为什么使用 B+ 树，而不是哈希表或 B 树。
              </div>
              <div className="bubble me">
                <div className="who">我（点击可标注发言人）</div>
                B+ 树更矮胖，非叶子节点不存数据，单页能放更多索引项，磁盘 IO 次数更少……
              </div>
            </div>
            <div className="mini-flow">
              <div className="bubble" style={{ borderColor: "var(--accent-line)", background: "linear-gradient(165deg, rgba(107,134,245,0.1), var(--bg-card) 60%)" }}>
                <div className="who" style={{ color: "var(--accent-strong)" }}>AI 参考回答</div>
                <span style={{ color: "var(--text)" }}>
                  ① 哈希表不支持范围查询与排序；② B 树数据分散在所有节点，扇出小、层高更高；③ B+ 树叶子节点成有序链表，范围扫描与分页更高效。
                </span>
                <span className="cursor-blink" />
              </div>
              <div className="row">
                <span className="pill hl">知识库引用：MySQL 实战笔记</span>
                <span className="pill">手动出答</span>
              </div>
            </div>
          </div>
        </div>
      </section>

      {/* 功能 */}
      <section className="land-sec" id="features">
        <h2>四项核心能力，覆盖面试前后</h2>
        <p className="sub">从旁听辅助到上场演练，再到赛后复盘——每一项都基于你的真实面试数据工作。</p>
        <div className="bento">
          <div className="cell">
            <span className="tag">实时辅助</span>
            <h3>参考回答即时呈现</h3>
            <p>识别面试官提问后自动作答，也可点「手动出答」立即获取；支持暂停、发言人标注，答错的问题面试后可回溯。</p>
          </div>
          <div className="cell">
            <span className="tag">模拟面试</span>
            <h3>AI 面试官逐题演练</h3>
            <p>内置后端、前端、产品、行为、算法等场景，也可由运营自定义题库。AI 按题目逐题提问，你语音作答，提前适应面试节奏。</p>
          </div>
          <div className="cell w2">
            <span className="tag">复盘报告</span>
            <h3>100 分制评分与错误点对照</h3>
            <p>按维度拆解强弱项，指出回答中的具体错误并给出理想答案；报告关联录音与逐句转写，点击即可回听原话。</p>
          </div>
          <div className="cell w2">
            <span className="tag">知识库</span>
            <h3>用你自己的资料作答</h3>
            <p>上传面试方法论、高分模板（支持 txt / md / pdf / docx），AI 的实时参考回答与复盘评分都会优先参考这些内容。</p>
          </div>
        </div>
      </section>

      {/* 使用流程 */}
      <section className="land-sec" id="how">
        <h2>三步开始</h2>
        <p className="sub">注册即赠送免费面试时长与复盘次数，无需安装，浏览器打开即用。</p>
        <div className="steps">
          <div className="step">
            <span className="n">01</span>
            <h3>注册并登录</h3>
            <p>邮箱注册后进入工作台，免费额度开箱即用；也可在会员页升级更多时长与复盘次数。</p>
          </div>
          <div className="step">
            <span className="n">02</span>
            <h3>开始实时面试</h3>
            <p>点击「开始实时面试」授权麦克风，AI 开始转写；面试官提问后参考答案自动出现在右侧。</p>
          </div>
          <div className="step">
            <span className="n">03</span>
            <h3>查看复盘报告</h3>
            <p>结束后自动进入复盘页，生成评分、错误点与理想回答；也可上传资料完善知识库，让下次回答更贴合你。</p>
          </div>
        </div>
      </section>

      {/* 行动召唤 */}
      <section className="cta-band">
        <div className="inner">
          <h2>下一场面试，带上一个 AI 副驾</h2>
          <p>免费额度开箱即用，支持微信支付 / 支付宝升级会员（上线时开放）。</p>
          {user ? (
            <Link href="/home"><button className="cta-primary">进入工作台</button></Link>
          ) : (
            <Link href="/register"><button className="cta-primary">免费注册</button></Link>
          )}
        </div>
      </section>

      <footer className="land-footer">
        <span>© 2026 AI 面试助手 · 面试实时辅助平台</span>
        <nav>
          <Link href="/login">登录</Link>
          <Link href="/register">注册</Link>
        </nav>
      </footer>
    </div>
  );
}
