import type { Metadata } from "next";
import "./globals.css";
import { Providers } from "./components/Providers";

export const metadata: Metadata = {
  title: "AI 面试助手",
  description: "面试实时辅助与复盘工作台",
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
