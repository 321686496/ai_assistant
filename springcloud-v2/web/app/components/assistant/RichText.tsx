"use client";

/**
 * 轻量富文本渲染：把智能体回复里的常见 Markdown 片段（标题/列表/加粗/行内代码/代码块/链接）
 * 渲染为 React 节点。不引入第三方依赖，也不使用 dangerouslySetInnerHTML，天然免疫 HTML 注入。
 */
import { Fragment, type ReactNode } from "react";

/** 行内标记：**加粗**、`行内代码`、[文字](http/https 链接)；内部不含捕获组，便于用 split 切分 */
const INLINE = /(\*\*[^*\n]+\*\*|`[^`\n]+`|\[[^\]\n]+\]\(https?:\/\/[^\s)]+\))/;
const LINK = /^\[([^\]]+)\]\((https?:\/\/[^\s)]+)\)$/;

function renderInline(text: string, keyPrefix: string): ReactNode[] {
  const nodes: ReactNode[] = [];
  const parts = text.split(INLINE);
  parts.forEach((part, index) => {
    if (!part) return;
    const key = `${keyPrefix}-${index}`;
    if (part.startsWith("**") && part.endsWith("**") && part.length > 4) {
      nodes.push(<strong key={key}>{part.slice(2, -2)}</strong>);
    } else if (part.startsWith("`") && part.endsWith("`") && part.length > 2) {
      nodes.push(<code key={key}>{part.slice(1, -1)}</code>);
    } else {
      const link = LINK.exec(part);
      if (link) {
        nodes.push(
          <a key={key} href={link[2]} target="_blank" rel="noopener noreferrer">
            {link[1]}
          </a>,
        );
      } else {
        nodes.push(part);
      }
    }
  });
  return nodes;
}

type Block =
  | { kind: "p"; lines: string[] }
  | { kind: "ul"; items: string[] }
  | { kind: "ol"; items: string[] }
  | { kind: "h"; text: string }
  | { kind: "code"; lines: string[] };

const UL_ITEM = /^[-*•]\s+/;
const OL_ITEM = /^\d+[.、)]\s+/;
const HEADING = /^#{1,4}\s+/;

function isBlockStart(line: string): boolean {
  const trimmed = line.trim();
  return (
    !trimmed ||
    trimmed.startsWith("```") ||
    HEADING.test(trimmed) ||
    UL_ITEM.test(trimmed) ||
    OL_ITEM.test(trimmed)
  );
}

function parseBlocks(content: string): Block[] {
  const blocks: Block[] = [];
  const lines = content.replace(/\r\n?/g, "\n").split("\n");
  let i = 0;
  while (i < lines.length) {
    const trimmed = lines[i].trim();
    if (!trimmed) {
      i += 1;
      continue;
    }
    if (trimmed.startsWith("```")) {
      const body: string[] = [];
      i += 1;
      while (i < lines.length && !lines[i].trim().startsWith("```")) {
        body.push(lines[i]);
        i += 1;
      }
      i += 1; // 跳过收尾围栏；模型漏写时直接容忍
      blocks.push({ kind: "code", lines: body });
      continue;
    }
    if (HEADING.test(trimmed)) {
      blocks.push({ kind: "h", text: trimmed.replace(HEADING, "") });
      i += 1;
      continue;
    }
    if (UL_ITEM.test(trimmed)) {
      const items: string[] = [];
      while (i < lines.length && UL_ITEM.test(lines[i].trim())) {
        items.push(lines[i].trim().replace(UL_ITEM, ""));
        i += 1;
      }
      blocks.push({ kind: "ul", items });
      continue;
    }
    if (OL_ITEM.test(trimmed)) {
      const items: string[] = [];
      while (i < lines.length && OL_ITEM.test(lines[i].trim())) {
        items.push(lines[i].trim().replace(OL_ITEM, ""));
        i += 1;
      }
      blocks.push({ kind: "ol", items });
      continue;
    }
    const para: string[] = [];
    while (i < lines.length && !isBlockStart(lines[i])) {
      para.push(lines[i].trim());
      i += 1;
    }
    blocks.push({ kind: "p", lines: para });
  }
  return blocks;
}

export function RichText({ content }: { content: string }) {
  const blocks = parseBlocks(content);
  return (
    <div className="assistant-rich">
      {blocks.map((block, index) => {
        const key = `b${index}`;
        switch (block.kind) {
          case "h":
            return (
              <p key={key} className="assistant-rich-h">
                {renderInline(block.text, key)}
              </p>
            );
          case "ul":
            return (
              <ul key={key}>
                {block.items.map((item, j) => (
                  <li key={j}>{renderInline(item, `${key}-${j}`)}</li>
                ))}
              </ul>
            );
          case "ol":
            return (
              <ol key={key}>
                {block.items.map((item, j) => (
                  <li key={j}>{renderInline(item, `${key}-${j}`)}</li>
                ))}
              </ol>
            );
          case "code":
            return (
              <pre key={key}>
                <code>{block.lines.join("\n")}</code>
              </pre>
            );
          default:
            return (
              <p key={key}>
                {block.lines.map((line, j) => (
                  <Fragment key={j}>
                    {j > 0 && <br />}
                    {renderInline(line, `${key}-${j}`)}
                  </Fragment>
                ))}
              </p>
            );
        }
      })}
    </div>
  );
}
