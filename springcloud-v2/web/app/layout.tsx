import type { Metadata } from "next";
import "./globals.css";
import { Providers } from "./components/Providers";

export const metadata: Metadata = {
  title: "AI 面试助手",
  description: "面向求职者的 AI 面试工具，提供面试准备、模拟练习、实时转写与面试复盘。",
  openGraph: {
    title: "AI 面试助手",
    description: "围绕目标岗位练习面试，回听录音并对照反馈，准备下一场面试。",
    type: "website",
    locale: "zh_CN",
  },
};

export default function RootLayout({ children }: Readonly<{ children: React.ReactNode }>) {
  return (
    <html lang="zh-CN" suppressHydrationWarning>
      <head>
        <script dangerouslySetInnerHTML={{ __html: `
          (() => {
            let saved;
            try { saved = localStorage.getItem('interview-theme'); } catch {}
            document.documentElement.dataset.theme = saved === 'light' || saved === 'dark'
              ? saved
              : 'light';
          })();
        ` }} />
      </head>
      <body>
        <Providers>{children}</Providers>
      </body>
    </html>
  );
}
