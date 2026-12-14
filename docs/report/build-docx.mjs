// Render the final report markdown to a Word file: node docs/report/build-docx.mjs
// Needs the docx package (npm install docx; NODE_PATH may point at a global install).
import { createRequire } from "node:module";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const require = createRequire(import.meta.url);
const {
  Document, Packer, Paragraph, TextRun, ImageRun, Table, TableRow, TableCell,
  AlignmentType, WidthType, BorderStyle, HeadingLevel,
} = require("docx");

const HERE = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.dirname(path.dirname(HERE));
const SRC = path.join(HERE, "final-report.md");
const OUT = path.join(HERE, "final-report.docx");

const BODY_FONT = "Times New Roman";
const MONO_FONT = "Consolas";
const BODY_SIZE = 22; // half-points: 11 pt
const CONTENT_DXA = 9360; // Letter minus 1" margins
const NO_BORDER = { style: BorderStyle.NONE, size: 0, color: "FFFFFF" };
const HAIRLINE = { style: BorderStyle.SINGLE, size: 4, color: "000000" };

/** Splits one markdown line into bold / italic / code runs. */
function runs(text, base = {}) {
  const out = [];
  const re = /(\*\*[^*]+\*\*|\*[^*]+\*|`[^`]+`)/g;
  let last = 0;
  for (const m of text.matchAll(re)) {
    if (m.index > last) out.push(run(text.slice(last, m.index), base));
    const token = m[0];
    if (token.startsWith("**")) out.push(run(token.slice(2, -2), { ...base, bold: true }));
    else if (token.startsWith("`")) out.push(run(token.slice(1, -1), { ...base, mono: true }));
    else out.push(run(token.slice(1, -1), { ...base, italics: true }));
    last = m.index + token.length;
  }
  if (last < text.length) out.push(run(text.slice(last), base));
  return out;
}

/** One styled text run. */
function run(text, { bold, italics, mono, size } = {}) {
  return new TextRun({
    text: text.replace(/\\([_*$`])/g, "$1"), bold: !!bold, italics: !!italics,
    font: mono ? MONO_FONT : BODY_FONT,
    size: size ?? (mono ? BODY_SIZE - 2 : BODY_SIZE),
  });
}

/** A justified body paragraph. */
function para(text, opts = {}) {
  return new Paragraph({
    children: runs(text, opts),
    alignment: opts.alignment ?? AlignmentType.JUSTIFIED,
    spacing: { after: opts.after ?? 120, line: 240 },
  });
}

/** Splits a markdown table row into trimmed cells. */
function cells(line) {
  return line.trim().replace(/^\|/, "").replace(/\|$/, "").split("|").map((c) => c.trim());
}

/** Builds a bordered table whose columns share the content width. */
function table(rows) {
  const columns = rows[0].length;
  const width = Math.floor(CONTENT_DXA / columns);
  const widths = Array(columns).fill(width);
  return new Table({
    columnWidths: widths,
    width: { size: CONTENT_DXA, type: WidthType.DXA },
    rows: rows.map((cols, r) => new TableRow({
      children: cols.map((text, c) => new TableCell({
        width: { size: widths[c], type: WidthType.DXA },
        borders: {
          top: r === 0 || r === 1 ? HAIRLINE : NO_BORDER,
          bottom: r === rows.length - 1 ? HAIRLINE : NO_BORDER,
          left: NO_BORDER, right: NO_BORDER,
        },
        margins: { top: 40, bottom: 40, left: 60, right: 60 },
        children: [new Paragraph({
          children: runs(text, { bold: r === 0, size: BODY_SIZE - 4 }),
          spacing: { after: 0, line: 220 },
        })],
      })),
    })),
  });
}

/** Scales an image to fit the text column, in points. */
function imageParagraph(relPath) {
  const file = path.resolve(ROOT, relPath.replace(/^(\.\.\/)+/, ""));
  const data = fs.readFileSync(file);
  const png = { width: data.readUInt32BE(16), height: data.readUInt32BE(20) };
  const maxWidth = 450; // pt, inside 6.5" column
  const maxHeight = 165; // pt, matches the 2.3 in cap of the PDF build
  const scale = Math.min(maxWidth / png.width, maxHeight / png.height);
  return new Paragraph({
    alignment: AlignmentType.CENTER,
    spacing: { after: 120 },
    children: [new ImageRun({
      type: "png", data,
      transformation: { width: Math.round(png.width * scale), height: Math.round(png.height * scale) },
    })],
  });
}

/** Turns the report markdown into docx paragraphs, tables and images. */
function convert(markdown) {
  const lines = markdown.split(/\r?\n/);
  const children = [];
  let pending = [];
  for (let i = 0; i < lines.length; i += 1) {
    const line = lines[i];
    if (line.startsWith("|")) {
      if (/^\|[-\s|]+\|$/.test(line)) continue; // separator row
      pending.push(cells(line));
      const next = lines[i + 1] ?? "";
      if (!next.startsWith("|")) { children.push(table(pending)); pending = []; }
      continue;
    }
    if (line.startsWith("```")) {
      const block = [];
      for (i += 1; i < lines.length && !lines[i].startsWith("```"); i += 1) block.push(lines[i]);
      for (const code of block) {
        children.push(new Paragraph({
          children: [run(code, { mono: true, size: BODY_SIZE - 5 })],
          spacing: { after: 0, line: 220 },
        }));
      }
      children.push(new Paragraph({ children: [], spacing: { after: 120 } }));
      continue;
    }
    const image = line.match(/^!\[[^\]]*\]\(([^)]+)\)$/);
    if (image) { children.push(imageParagraph(image[1])); continue; }
    if (!line.trim()) continue;
    if (line.startsWith("## ")) {
      children.push(new Paragraph({
        children: runs(line.slice(3), { bold: true }),
        heading: HeadingLevel.HEADING_2,
        spacing: { before: 180, after: 100 },
      }));
      continue;
    }
    if (line.startsWith("# ")) {
      children.push(new Paragraph({
        children: runs(line.slice(2), { bold: true, size: BODY_SIZE + 2 }),
        heading: HeadingLevel.HEADING_1,
        spacing: { before: 220, after: 120 },
      }));
      continue;
    }
    const isTitleBlock = children.length < 3;
    children.push(para(line, {
      alignment: isTitleBlock ? AlignmentType.CENTER : AlignmentType.JUSTIFIED,
      after: isTitleBlock ? 60 : 120,
    }));
  }
  return children;
}

const doc = new Document({
  styles: {
    default: {
      document: { run: { font: BODY_FONT, size: BODY_SIZE } },
      heading1: {
        run: { font: BODY_FONT, size: BODY_SIZE + 2, bold: true, color: "000000" },
        paragraph: { spacing: { before: 220, after: 120 }, keepNext: true },
      },
      heading2: {
        run: { font: BODY_FONT, size: BODY_SIZE, bold: true, color: "000000" },
        paragraph: { spacing: { before: 180, after: 100 }, keepNext: true },
      },
    },
  },
  sections: [{
    properties: {
      page: {
        size: { width: 12240, height: 15840 },
        margin: { top: 1440, bottom: 1440, left: 1440, right: 1440 },
      },
    },
    children: convert(fs.readFileSync(SRC, "utf8")),
  }],
});

fs.writeFileSync(OUT, await Packer.toBuffer(doc));
console.log("wrote", path.relative(ROOT, OUT), fs.statSync(OUT).size, "bytes");
