# Mobius Lab icon style guide

Sources (read 2026-10-17):
- Hairline, https://github.com/lucasmarkes/hairline — README (theme tokens, reduced motion) and `skills/hairline-create/rules.md` ("The ten rules").
- Taste Skill, https://github.com/leonxlnx/taste-skill — `skills/taste-skill/SKILL.md` (house rules, step 9 "Move") and `skills/taste-skill/references/motion.md` (budget, easing tokens, reduced motion).

Hairline draws large isometric figures for a 400 x 320 viewBox driven by a JS kernel; Mobius Lab icons are small,
self-contained SVGs on a canvas. The rules below adapt Hairline's line language and Taste Skill's motion and
anti-ornament discipline to that format. Every rule is checkable on the SVG text.

## 1. Frame
- Root `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24">` (or `0 0 48 48` for detailed hardware). No `width`/`height` attributes; the canvas sizes the icon.
- Keep 1 unit of padding inside the viewBox (24 grid: draw within 1..23).
- The silhouette must read at 24 px. At most ~12 drawn shapes; parts smaller than 1.5 units disappear.
- One `<title>` naming the object (accessibility). No other text.

## 2. Line
- Line drawing only: every drawn shape has `fill="none"` (set on the root `<g>`), `stroke="currentColor"`.
- Stroke width 1.25 on the 24 grid (2.5 on the 48 grid). One width per icon; never vary width for emphasis (Hairline rule 04).
- `stroke-linecap="round"` and `stroke-linejoin="round"` everywhere.
- Round every corner (Hairline rule 09): rectangles use `rx` 1.5–3 on the 24 grid; no sharp corners except where the real object has one.
- Draw less: the silhouette plus one or two inner lines ("bright outside, dim inside"). Inner/secondary lines use `opacity="0.45"`; the silhouette stays at full strength.
- Small solid dots (r <= 1.25) may use `fill="currentColor"`; they are the only fills.

## 3. Colour
- Only `currentColor`. No hex colours, gradients, filters, shadows or glows (Hairline rule 04; Taste Skill: "No gradients", "No shadows ... No glows").
- Exactly one accent place: the animated part. Accent is expressed by motion or full opacity, never by a second colour.

## 4. Identity
- Geometry carries identity (Hairline rule 10): no letters, digits, words, logos or emoji drawn inside the icon. A terminal is a window with a prompt chevron and cursor, not the word "sh".
- Only details the real object has (a pipette's plunger, a GPU's fans). No decorative shapes (Taste Skill: "No emoji, no gradient blobs, no decorative shapes").
- Rest is designed (Hairline rule 05): the still frame (and the reduced-motion frame) must be a complete, composed icon.

## 5. Motion
- Every icon animates exactly one idea: one part moves (a cursor blinks, a fan turns, a drop falls, a scan line passes).
- Loop, subtle, duration <= 3 s, `infinite`. Prefer CSS `@keyframes` in an inline `<style>`; SMIL (`animate`, `animateTransform`) is allowed.
- Animate only `transform`, `opacity` and `stroke-dashoffset` (Taste Skill: "Transform and opacity only"). Never animate layout, colour or stroke width.
- Easing: `cubic-bezier(0.22, 1, 0.36, 1)` (ease-out) for arrivals, `cubic-bezier(0.76, 0, 0.24, 1)` (ease-in-out) for travel, `linear` only for constant rotation. No bounce or elastic easing; never `ease-in` (Taste Skill motion tokens).
- Rotating parts set `transform-box: fill-box; transform-origin: center`.
- Reduced motion: include `@media (prefers-reduced-motion: reduce) { * { animation: none !important; } }`. SMIL icons must also look complete when frozen at t = 0.
- Class names are prefixed with the icon's short name (e.g. `.gpu-fan`) so inline icons do not collide.

## 6. Safety and size
- Allowed elements: svg, g, path, circle, ellipse, line, polyline, polygon, rect, defs, linearGradient, radialGradient, stop, clipPath, mask, title, desc, style, animate, animateTransform, animateMotion, set.
- No scripts, event attributes, `foreignObject`, `image`, `use`, external URLs, `@import` or `url(...)` other than `url(#id)`.
- Preset files <= 6 KB; any icon <= 20 KB.

## 7. Don'ts (checklist)
- No text, digits or logos. No gradients, shadows, filters, glows. No second colour. No varying stroke widths.
- No sharp-cornered boxes. No more than one animated idea. No animation longer than 3 s or without a reduced-motion rule.
- No ornament to fill space: leave space empty instead (Taste Skill: "Removing ornament leaves space. Never fill it with another ornament.").
