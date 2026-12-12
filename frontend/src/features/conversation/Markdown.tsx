// Markdown-light renderer: paragraphs, bullet/numbered lists, fenced code, pipe tables, inline code and bold.
import type { ReactNode } from 'react';

/** Renders inline `code` and **bold** spans. */
function inline(text: string, key: string): ReactNode[] {
  return text.split(/(`[^`]+`|\*\*[^*]+\*\*)/g).filter(Boolean).map((part, i) => {
    if (part.startsWith('`') && part.endsWith('`')) return <code key={key + i}>{part.slice(1, -1)}</code>;
    if (part.startsWith('**') && part.endsWith('**')) return <strong key={key + i}>{part.slice(2, -2)}</strong>;
    return part;
  });
}

/** Splits a pipe-table row into trimmed cells. */
const cells = (row: string) => row.trim().replace(/^\||\|$/g, '').split('|').map((c) => c.trim());

/** Block-level markdown-light rendering of a message body. */
export function Markdown({ text }: { text: string }) {
  const lines = text.replace(/\r/g, '').split('\n');
  const out: ReactNode[] = [];
  let i = 0;
  while (i < lines.length) {
    const l = lines[i];
    const k = 'b' + i;
    if (l.startsWith('```')) {
      const body: string[] = [];
      i += 1;
      while (i < lines.length && !lines[i].startsWith('```')) body.push(lines[i++]);
      i += 1;
      out.push(<pre key={k} className="cv-md-code"><code>{body.join('\n')}</code></pre>);
    } else if (/^\s*\|/.test(l) && i + 1 < lines.length && /^\s*\|?\s*:?-{2,}/.test(lines[i + 1])) {
      const head = cells(l);
      i += 2;
      const rows: string[][] = [];
      while (i < lines.length && /^\s*\|/.test(lines[i])) rows.push(cells(lines[i++]));
      out.push(
        <div key={k} className="cv-md-table"><table>
          <thead><tr>{head.map((h, j) => <th key={j}>{inline(h, k + 'h' + j)}</th>)}</tr></thead>
          <tbody>{rows.map((r, ri) => <tr key={ri}>{r.map((c, j) => <td key={j}>{inline(c, k + ri + j)}</td>)}</tr>)}</tbody>
        </table></div>,
      );
    } else if (/^\s*([-*]|\d+\.)\s+/.test(l)) {
      const ordered = /^\s*\d+\./.test(l);
      const items: string[] = [];
      while (i < lines.length && /^\s*([-*]|\d+\.)\s+/.test(lines[i])) items.push(lines[i++].replace(/^\s*([-*]|\d+\.)\s+/, ''));
      const Tag = ordered ? 'ol' : 'ul';
      out.push(<Tag key={k}>{items.map((it, j) => <li key={j}>{inline(it, k + j)}</li>)}</Tag>);
    } else if (!l.trim()) {
      i += 1;
    } else {
      const para: string[] = [];
      while (i < lines.length && lines[i].trim() && !/^(```|\s*\||\s*([-*]|\d+\.)\s+)/.test(lines[i])) para.push(lines[i++]);
      if (!para.length) para.push(lines[i++]);
      out.push(<p key={k}>{inline(para.join(' '), k)}</p>);
    }
  }
  return <div className="cv-md">{out}</div>;
}
