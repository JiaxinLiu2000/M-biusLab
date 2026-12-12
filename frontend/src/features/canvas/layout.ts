// Lane layout: people/machines strip top-left, master hub centre-top with AI endpoints beside it, labs as regions in a row
// (each followed by the instruments its members use), shared stores in a band below; plus per-project position memory.
import { itemSize, type Item, type Link } from './model';

/** Position (relative to parent group when grouped) and size for one item. */
export interface Placed { x: number; y: number; w: number; h: number; parent: string | null }
export type Placement = Record<string, Placed>;

const PAD = 28;
const HEADER = 68;
const GAP_LANE = 120;

/** Orders lab members so data flows read left→right, top→bottom (Kahn order on flow links, stable ties). */
function flowOrder(ids: string[], links: Link[]): string[] {
  const inDeg = new Map(ids.map((i) => [i, 0]));
  const out = new Map<string, string[]>();
  for (const l of links) if (l.kind === 'flow' && inDeg.has(l.source) && inDeg.has(l.target)) {
    inDeg.set(l.target, inDeg.get(l.target)! + 1);
    out.set(l.source, [...(out.get(l.source) ?? []), l.target]);
  }
  const order: string[] = [];
  const left = [...ids];
  while (left.length) {
    const i = left.findIndex((x) => inDeg.get(x) === 0);
    const [x] = left.splice(i < 0 ? 0 : i, 1);
    order.push(x);
    for (const t of out.get(x) ?? []) inDeg.set(t, inDeg.get(t)! - 1);
  }
  return order;
}

/** Computes placements keyed by item id; `metrics` adds room for the callouts under cards. */
export function runLayout(items: Item[], links: Link[], metrics: boolean): Placement {
  const placed: Placement = {};
  const byId = new Map(items.map((i) => [i.id, i]));
  const gx = 40;
  const gy = metrics ? 64 : 36;
  const users = new Map<string, string[]>();
  for (const l of links) if (l.kind === 'use') users.set(l.target, [...(users.get(l.target) ?? []), l.source]);
  const groupOfId = (id: string) => { const it = byId.get(id); return it?.kind === 'agent' ? it.group : it?.kind === 'group' ? it.id : null; };

  const groups = items.filter((i): i is Extract<Item, { kind: 'group' }> => i.kind === 'group');
  const agents = items.filter((i): i is Extract<Item, { kind: 'agent' }> => i.kind === 'agent');
  const masters = agents.filter((a) => a.agent.kind === 'MASTER' && !a.group);
  const loose = agents.filter((a) => !a.group && a.agent.kind !== 'MASTER');
  const res = items.filter((i): i is Extract<Item, { kind: 'resource' }> => i.kind === 'resource');
  // a device / tool belongs to the lab most of its users sit in
  const labOf = (id: string) => {
    const count = new Map<string | null, number>();
    for (const u of users.get(id) ?? []) { const g = groupOfId(u); count.set(g, (count.get(g) ?? 0) + 1); }
    let best: string | null = null;
    let n = 0;
    for (const [g, c] of count) if (g && c > n) { best = g; n = c; }
    return best;
  };
  const devices = res.filter((r) => r.cls === 'device' || r.cls === 'software');
  const tools = res.filter((r) => r.cls === 'tool');
  const band = res.filter((r) => r.cls === 'memory' || r.cls === 'workspace');
  const externals = res.filter((r) => r.cls === 'external');

  // ---- lab row (regions + their device columns)
  let x = 0;
  let rowBottom = 0;
  const yLab = 0; // shifted down once the top rows are known
  const blocks: { ids: string[]; region: string | null }[] = [
    ...groups.map((g) => ({ ids: agents.filter((a) => a.group === g.id).map((a) => a.id), region: g.id })),
    ...(loose.length ? [{ ids: loose.map((a) => a.id), region: null }] : []),
  ];
  const devPlaced = new Set<string>();
  const toolPlaced = new Set<string>();
  for (const b of blocks) {
    const g = b.region ? (byId.get(b.region) as Extract<Item, { kind: 'group' }>) : null;
    const ids = flowOrder(b.ids, links);
    const benchTools = g ? tools.filter((t) => labOf(t.id) === g.id) : [];
    let w: number;
    let h: number;
    if (g?.collapsed) { w = 300; h = HEADER; }
    else {
      const n = ids.length;
      const cols = n <= 1 ? 1 : n <= 6 ? 2 : 3;
      const rows = Math.ceil(n / cols);
      const aw = 228;
      const ah = 84;
      const innerW = cols * aw + (cols - 1) * gx;
      const top = g ? HEADER : 0;
      const pad = g ? PAD : 0;
      ids.forEach((id, i) => {
        const c = i % cols;
        const r = Math.floor(i / cols);
        const px = pad + c * (aw + gx);
        const py = top + r * (ah + gy);
        placed[id] = g ? { x: px, y: py, w: aw, h: ah, parent: g.id } : { x: x + px, y: yLab + py, w: aw, h: ah, parent: null };
      });
      let benchH = 0;
      if (benchTools.length) {
        const per = Math.max(1, Math.floor((innerW + 12) / (156 + 12)));
        const y0 = top + rows * (ah + gy) - gy + 28;
        benchTools.forEach((t, i) => {
          const p = { x: pad + (i % per) * 168, y: y0 + Math.floor(i / per) * 42, w: 156, h: 30 };
          placed[t.id] = g ? { ...p, parent: g.id } : { ...p, x: x + p.x, y: yLab + p.y, parent: null };
          toolPlaced.add(t.id);
        });
        benchH = 28 + Math.ceil(benchTools.length / per) * 42 - 12;
      }
      w = innerW + pad * 2;
      h = top + rows * ah + (rows - 1) * gy + benchH + pad + (metrics ? 28 : 0);
    }
    if (g) placed[g.id] = { x, y: yLab, w, h, parent: null };
    rowBottom = Math.max(rowBottom, h);
    x += w;
    // instruments used by this lab stand in a column right next to it
    const devs = devices.filter((d) => !devPlaced.has(d.id) && labOf(d.id) === b.region && b.region);
    if (devs.length) {
      const dh = 156;
      const dgap = metrics ? 76 : 36;
      const perCol = Math.max(1, Math.floor((Math.max(h, dh) + dgap) / (dh + dgap)));
      const cols = Math.ceil(devs.length / perCol);
      devs.forEach((d, i) => {
        placed[d.id] = { x: x + 56 + Math.floor(i / perCol) * (208 + 40), y: yLab + (i % perCol) * (dh + dgap), w: 208, h: dh, parent: null };
        devPlaced.add(d.id);
      });
      rowBottom = Math.max(rowBottom, Math.min(devs.length, perCol) * (dh + dgap) - dgap);
      x += 56 + cols * 208 + (cols - 1) * 40;
    }
    x += GAP_LANE;
  }
  // instruments no lab uses: a final column group on the right
  const idle = devices.filter((d) => !devPlaced.has(d.id));
  if (idle.length) {
    const perCol = Math.max(1, Math.floor((Math.max(rowBottom, 156) + 36) / (156 + 36)));
    idle.forEach((d, i) => { placed[d.id] = { x: x + Math.floor(i / perCol) * 248, y: yLab + (i % perCol) * 192, w: 208, h: 156, parent: null }; });
    rowBottom = Math.max(rowBottom, Math.min(idle.length, perCol) * 192 - 36);
    x += Math.ceil(idle.length / perCol) * 248;
  } else if (blocks.length) x -= GAP_LANE;
  const rowW = Math.max(x, 0);
  const rowIds = Object.keys(placed).filter((id) => !placed[id].parent);

  // ---- top rows: people + machines strip, then master with AI endpoints beside it
  const strip = items.filter((i) => i.kind === 'person' || i.kind === 'machine');
  let stripH = 0;
  {
    let sx = 0;
    let sy = 0;
    let lineH = 0;
    const wrap = Math.max(760, rowW * 0.55);
    for (const it of strip) {
      const { w, h } = itemSize(it);
      if (sx && sx + w > wrap) { sx = 0; sy += lineH + 14; lineH = 0; }
      placed[it.id] = { x: sx, y: sy, w, h, parent: null };
      sx += w + 14; lineH = Math.max(lineH, h);
    }
    stripH = strip.length ? sy + lineH : 0;
  }
  const yMaster = stripH ? stripH + 84 : 0;
  const cx = rowW / 2;
  masters.forEach((m, i) => {
    const { w, h } = itemSize(m);
    placed[m.id] = { x: cx - w / 2 + i * (w + 40), y: yMaster, w, h, parent: null };
  });
  const mBox = masters.length ? placed[masters[0].id] : { x: cx - 150, y: yMaster, w: 300, h: 128 };
  externals.forEach((e, i) => {
    const { w, h } = itemSize(e);
    placed[e.id] = { x: mBox.x + mBox.w + 120 + i * (w + 32), y: mBox.y + (mBox.h - h) / 2, w, h, parent: null };
  });
  const masterBottom = masters.length || externals.length ? yMaster + mBox.h : stripH;
  const shift = masterBottom + (metrics ? 148 : 128);
  for (const id of rowIds) placed[id].y += shift;

  // ---- shared band: stores under the labs that use them, swept left→right without overlap
  const yBand = shift + rowBottom + GAP_LANE;
  const centre = (id: string) => { const p = placed[id]; if (!p) return null; const par = p.parent ? placed[p.parent] : null; return (par?.x ?? 0) + p.x + p.w / 2; };
  const rest = [...band, ...tools.filter((t) => !toolPlaced.has(t.id))];
  const anchored = rest.map((r) => {
    const xs = (users.get(r.id) ?? []).map(centre).filter((v): v is number => v != null);
    return { r, ax: xs.length ? xs.reduce((a, b) => a + b, 0) / xs.length : cx };
  }).sort((a, b) => a.ax - b.ax);
  let right = -Infinity;
  for (const { r, ax } of anchored) {
    const { w, h } = itemSize(r);
    const px = Math.max(ax - w / 2, right + 48);
    placed[r.id] = { x: px, y: yBand, w, h, parent: null };
    right = px + w;
  }
  return placed;
}

/** localStorage key for a project's remembered positions (v2: lane layout). */
const key = (projectId: string) => 'mobius.ui.canvas.pos2.' + projectId;

/** Remembered placement for a project (user drags). */
export function loadPositions(projectId: string): Placement {
  try { return JSON.parse(localStorage.getItem(key(projectId)) ?? '{}') as Placement; } catch { return {}; }
}
/** Persists placement for a project. */
export function savePositions(projectId: string, p: Placement) {
  try { localStorage.setItem(key(projectId), JSON.stringify(p)); } catch { /* quota or private mode */ }
}
