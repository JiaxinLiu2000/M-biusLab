"""Render the final report to PDF and report its page count (body excludes references)."""
import asyncio
import os
import re
import tempfile

import markdown
from playwright.async_api import async_playwright

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
SRC = os.path.join(HERE, "final-report.md")
STYLE = """
@page { size: Letter; margin: 1in; }
body { font-family: 'Times New Roman', serif; font-size: 11pt; line-height: 1.2; }
h1 { font-size: 13pt; margin: 14pt 0 6pt; }
h2 { font-size: 11.5pt; margin: 12pt 0 4pt; }
p { margin: 0 0 5pt; text-align: justify; }
table { border-collapse: collapse; width: 100%; font-size: 9pt; margin-bottom: 6pt; }
th, td { border-top: .5pt solid #000; border-bottom: .5pt solid #000; padding: 2pt 4pt; text-align: left; vertical-align: top; }
img { max-width: 5in; max-height: 2.3in; width: auto; height: auto; display: block; margin: 4pt auto; }
code { font-size: 9.5pt; }
pre { font-size: 8.5pt; margin: 4pt 0; white-space: pre; }
img, table { break-inside: avoid; }
p:has(+ p > img), p:has(+ p + p > img) { break-after: avoid; }
"""


def html_for(md_text):
    """Convert report markdown to standalone HTML with absolute figure paths."""
    body = markdown.markdown(md_text, extensions=["tables", "fenced_code"])
    figures = "file:///" + os.path.join(ROOT, "results").replace("\\", "/") + "/"
    body = body.replace("../../results/", figures)
    return f"<html><head><meta charset='utf-8'><style>{STYLE}</style></head><body>{body}</body></html>"


async def render(html, pdf_path):
    """Print one HTML string to a Letter-sized PDF and return its page count."""
    handle, html_path = tempfile.mkstemp(suffix=".html")
    os.close(handle)
    open(html_path, "w", encoding="utf-8").write(html)
    async with async_playwright() as p:
        browser = await p.chromium.launch()
        page = await browser.new_page()
        await page.goto("file:///" + html_path.replace("\\", "/"))
        await page.pdf(path=pdf_path, format="Letter", print_background=True,
                       margin={"top": "1in", "bottom": "1in", "left": "1in", "right": "1in"})
        await browser.close()
    os.remove(html_path)
    return len(re.findall(rb"/Type\s*/Page[^s]", open(pdf_path, "rb").read()))


async def main():
    """Render the whole report, then the body alone, and print both page counts."""
    md_text = open(SRC, encoding="utf-8").read()
    full = await render(html_for(md_text), os.path.join(HERE, "final-report.pdf"))
    body = await render(html_for(md_text.split("# References")[0]), os.path.join(HERE, ".body.pdf"))
    os.remove(os.path.join(HERE, ".body.pdf"))
    print("pages: %d total, %d excluding references (limit 5)" % (full, body))


if __name__ == "__main__":
    asyncio.run(main())
