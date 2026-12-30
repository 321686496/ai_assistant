"use client";

/**
 * 轻量富文本渲染：把智能体回复里的常见 Markdown 片段（标题/列表/表格/分隔线/引用/
 * 加粗/行内代码/代码块/链接）渲染为 React 节点。不引入第三方依赖，也不使用
 * dangerouslySetInnerHTML，天然免疫 HTML 注入。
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

type Align = "left" | "right" | "center" | null;
type Block =
  | { kind: "p"; lines: string[] }
  | { kind: "ul"; items: string[] }
  | { kind: "ol"; items: string[] }
  | { kind: "h"; text: string }
  | { kind: "code"; lines: string[] }
  | { kind: "quote"; lines: string[] }
  | { kind: "hr" }
  | { kind: "table"; header: string[]; aligns: Align[]; rows: string[][] };

const UL_ITEM = /^[-*•]\s+/;
const OL_ITEM = /^\d+[.、)]\s+/;
const HEADING = /^#{1,4}\s+/;
const QUOTE = /^>\s?/;
const HR = /^(?:-{3,}|\*{3,}|_{3,})$/;
const DELIMITER_CELL = /^:?-+:?$/;

/** 行内代码里的 `|` 不应被当作列分隔符；转义的 \| 还原为普通竖线 */
function splitTableRow(line: string): string[] {
  let value = line.trim();
  if (value.startsWith("|")) value = value.slice(1);
  if (value.endsWith("|") && !value.endsWith("\\|")) value = value.slice(0, -1);
  const cells: string[] = [];
  let cell = "";
  let inCode = false;
  for (let i = 0; i < value.length; i++) {
    const ch = value[i];
    if (ch === "\\" && value[i + 1] === "|") {
      cell += "|";
      i += 1;
    } else if (ch === "`") {
      inCode = !inCode;
      cell += ch;
    } else if (ch === "|" && !inCode) {
      cells.push(cell.trim());
      cell = "";
    } else {
      cell += ch;
    }
  }
  cells.push(cell.trim());
  return cells;
}

function isTableRow(line: string): boolean {
  const trimmed = line.trim();
  return trimmed.includes("|") && splitTableRow(trimmed).some((cell) => cell.length > 0);
}

function parseAligns(line: string): Align[] | null {
  const cells = splitTableRow(line);
  if (!cells.length) return null;
  const aligns: Align[] = [];
  for (const cell of cells) {
    if (!DELIMITER_CELL.test(cell)) return null;
    if (cell.startsWith(":") && cell.endsWith(":")) aligns.push("center");
    else if (cell.endsWith(":")) aligns.push("right");
    else if (cell.startsWith(":")) aligns.push("left");
    else aligns.push(null);
  }
  return aligns;
}

function isTableStart(lines: string[], index: number): boolean {
  if (index + 1 >= lines.length) return false;
  const header = lines[index].trim();
  const delimiter = lines[index + 1].trim();
  if (!header.includes("|") || !delimiter.includes("|")) return false;
  const aligns = parseAligns(delimiter);
  return aligns !== null && splitTableRow(header).length === aligns.length;
}

function isBlockStart(lines: string[], index: number): boolean {
  const trimmed = lines[index].trim();
  return (
    !trimmed ||
    trimmed.startsWith("```") ||
    HEADING.test(trimmed) ||
    UL_ITEM.test(trimmed) ||
    OL_ITEM.test(trimmed) ||
    QUOTE.test(trimmed) ||
    HR.test(trimmed) ||
    isTableStart(lines, index)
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
    if (HR.test(trimmed)) {
      blocks.push({ kind: "hr" });
      i += 1;
      continue;
    }
    if (HEADING.test(trimmed)) {
      blocks.push({ kind: "h", text: trimmed.replace(HEADING, "") });
      i += 1;
      continue;
    }
    if (isTableStart(lines, i)) {
      const header = splitTableRow(lines[i].trim());
      const aligns = parseAligns(lines[i + 1].trim()) ?? [];
      i += 2;
      const rows: string[][] = [];
      // 流式输出时最后一行可能只写到一半，按表头宽度补齐即可正常展示
      while (i < lines.length && isTableRow(lines[i])) {
        const cells = splitTableRow(lines[i].trim()).slice(0, header.length);
        if (!cells.length) break;
        while (cells.length < header.length) cells.push("");
        rows.push(cells);
        i += 1;
      }
      blocks.push({ kind: "table", header, aligns, rows });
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
    if (QUOTE.test(trimmed)) {
      const quoteLines: string[] = [];
      while (i < lines.length && QUOTE.test(lines[i].trim())) {
        quoteLines.push(lines[i].trim().replace(QUOTE, ""));
        i += 1;
      }
      blocks.push({ kind: "quote", lines: quoteLines });
      continue;
    }
    const para: string[] = [];
    while (i < lines.length && !isBlockStart(lines, i)) {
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
          case "quote":
            return (
              <blockquote key={key} className="assistant-rich-quote">
                {block.lines.map((line, j) => (
                  <Fragment key={j}>
                    {j > 0 && <br />}
                    {renderInline(line, `${key}-${j}`)}
                  </Fragment>
                ))}
              </blockquote>
            );
          case "hr":
            return <hr key={key} className="assistant-rich-hr" />;
          case "table":
            return (
              <div key={key} className="assistant-rich-table-wrap">
                <table className="assistant-rich-table">
                  <thead>
                    <tr>
                      {block.header.map((cell, j) => (
                        <th key={j} style={{ textAlign: block.aligns[j] ?? undefined }}>
                          {renderInline(cell, `${key}-h-${j}`)}
                        </th>
                      ))}
                    </tr>
                  </thead>
                  <tbody>
                    {block.rows.map((row, r) => (
                      <tr key={r}>
                        {row.map((cell, c) => (
                          <td key={c} style={{ textAlign: block.aligns[c] ?? undefined }}>
                            {renderInline(cell, `${key}-${r}-${c}`)}
                          </td>
                        ))}
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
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
