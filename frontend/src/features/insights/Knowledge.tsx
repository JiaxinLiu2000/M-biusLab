// Knowledge route: 3D vault graph (grey by scope, shape by kind) with growth animation, filters, note drawer, skills, growth timeline.
import { useEffect, useMemo, useRef, useState } from 'react';
import { useMobius } from '../../core/data/store';
import type { GraphNode, Skill } from '../../core/data/types';
import { Drawer, EmptyState, Sparkline, Table } from '../../core/ui';
import { Card, Page, enumLabel, fmtPct, isDemo, useApi } from './shared';
import { useT } from '../../core/i18n';
import { demoSkills } from './mock';
import { Graph2D, Graph3D, hasWebGL, kindOf, kindToken, scopeOf, type FGLink, type FGNode } from './Graph';

export const KINDS = ['PLATFORM_DOC', 'SKILL', 'LESSON', 'SOURCE', 'FACT', 'PERSON'];
export const SCOPES = ['public', 'group', 'private'];
/** Module-level first-seen times so the growth timeline survives remounts. */
const firstSeen = new Map<string, number>();

/** Keeps stable node/link objects across store updates so existing nodes keep positions and new ones fly in. */
function useStableGraph(nodes: GraphNode[], links: { source: string; target: string }[]) {
  const nodeRef = useRef(new Map<string, FGNode>());
  const linkRef = useRef(new Map<string, FGLink>());
  return useMemo(() => {
    const now = Date.now();
    const nm = new Map<string, FGNode>();
    for (const n of nodes) {
      if (!firstSeen.has(n.id)) firstSeen.set(n.id, now);
      const old = nodeRef.current.get(n.id);
      if (old) { Object.assign(old, { data: n }); nm.set(n.id, old); continue; }
      // New nodes start far out on a ring and fly into the cluster.
      const a = nm.size * 2.4;
      nm.set(n.id, { id: n.id, data: n, bornAt: now, x: Math.cos(a) * 260, y: Math.sin(a) * 260, z: 140 });
    }
    const lm = new Map<string, FGLink>();
    for (const l of links) {
      if (!nm.has(l.source) || !nm.has(l.target)) continue;
      const k = l.source + '>' + l.target;
      lm.set(k, linkRef.current.get(k) ?? { key: k, source: l.source, target: l.target, bornAt: now });
    }
    nodeRef.current = nm;
    linkRef.current = lm;
    return { nodes: [...nm.values()], links: [...lm.values()] };
  }, [nodes, links]);
}

/** Note drawer as a citation card: serif title, [author year, note id], source, version, supersedes. */
function NoteDrawer({ node, onClose }: { node: GraphNode | null; onClose: () => void }) {
  const t = useT();
  const agents = useMobius((s) => s.agents);
  const path = node ? `vault/${node.scope}/${node.groupId ? node.groupId + '/' : ''}${node.id}.md` : '';
  const author = node ? agents.find((a) => a.id === node.ownerAgentId)?.role ?? node.ownerAgentId ?? t('insights.knowledge.platform') : '';
  return (
    <Drawer open={!!node} title={t('insights.knowledge.citation')} onClose={onClose} width={440}>
      {node && <div className="ins-note" data-demo-id={'knowledge-note-' + node.id}>
        <h3 className="ins-cite__title">{node.title}</h3>
        <p className="ins-cite__ref mono">[{author} {new Date().getFullYear()}, {node.id}]</p>
        <dl className="ins-dl">
          <dt>{t('insights.col.kind')}</dt><dd className="mono">{node.kind}</dd>
          <dt>{t('insights.knowledge.scope')}</dt><dd>{enumLabel(node.scope)}{node.groupId ? ' / ' + node.groupId : ''}</dd>
          <dt>{t('insights.knowledge.source')}</dt><dd className="mono">{path}</dd>
          <dt>{t('insights.knowledge.version')}</dt><dd className="mono">{node.invalidated ? t('insights.knowledge.retracted') : t('insights.knowledge.current')}</dd>
          <dt>{t('insights.knowledge.supersedes')}</dt><dd>{node.invalidated ? t('insights.knowledge.superseded') : '—'}</dd>
        </dl>
        <p className="ins-note__body">{isDemo()
          ? t('insights.knowledge.demoBody', { title: node.title, author })
          : t('insights.knowledge.liveBody')}</p>
      </div>}
    </Drawer>
  );
}

/** Small select used by the filters. */
function Select({ label, value, onChange, options }: { label: string; value: string; onChange: (v: string) => void; options: Array<[string, string]> }) {
  const t = useT();
  return (
    <label className="ins-select">
      <span>{label}</span>
      <select value={value} onChange={(e) => onChange(e.target.value)}>
        <option value="">{t('insights.knowledge.all')}</option>
        {options.map(([v, l]) => <option key={v} value={v}>{l}</option>)}
      </select>
    </label>
  );
}

/** The /knowledge page. */
export function KnowledgePage() {
  const t = useT();
  const graph = useMobius((s) => s.memoryGraph);
  const agents = useMobius((s) => s.agents);
  const [scope, setScope] = useState('');
  const [owner, setOwner] = useState('');
  const [kind, setKind] = useState('');
  const [open, setOpen] = useState<GraphNode | null>(null);
  const [skills] = useApi<Skill[]>('/knowledge/skills?limit=50', [], demoSkills);
  const webgl = useMemo(hasWebGL, []);
  const filtered = useMemo(() => graph.nodes.filter((n) => (!scope || scopeOf(n) === scope) && (!owner || n.ownerAgentId === owner) && (!kind || kindOf(n) === kind)), [graph.nodes, scope, owner, kind]);
  const data = useStableGraph(filtered, graph.links);
  const [tick, setTick] = useState(0);
  useEffect(() => { const t = setInterval(() => setTick((x) => x + 1), 2000); return () => clearInterval(t); }, []);
  const timeline = useMemo(() => {
    const times = [...firstSeen.values()].sort((a, b) => a - b);
    if (!times.length) return [];
    const t0 = times[0], t1 = Math.max(Date.now(), t0 + 1);
    return Array.from({ length: 24 }, (_, i) => times.filter((t) => t <= t0 + ((t1 - t0) * (i + 1)) / 24).length);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [graph.nodes, tick]);
  const owners = [...new Set(graph.nodes.map((n) => n.ownerAgentId).filter(Boolean) as string[])].map((id) => [id, agents.find((a) => a.id === id)?.role ?? id] as [string, string]);
  const invalid = graph.nodes.filter((n) => n.invalidated).length;
  const byKind = KINDS.map((k) => [k, graph.nodes.filter((n) => kindOf(n) === k).length] as const);

  return (
    <Page title="insights.knowledge.title" demoId="knowledge-page" summary={graph.nodes.length ? t('insights.knowledge.summary', { notes: graph.nodes.length, links: graph.links.length, invalid }) : t('insights.knowledge.summaryEmpty')}>
      <Card title="insights.knowledge.graph.title" span={3} demoId="knowledge-graph" note={t('insights.knowledge.graph.note', { n: filtered.length, links: graph.links.length, view: webgl ? t('insights.knowledge.graph.view3d') : t('insights.knowledge.graph.view2d') })} actions={<>
        <Select label={t('insights.knowledge.scope')} value={scope} onChange={setScope} options={SCOPES.map((s) => [s, enumLabel(s)])} />
        <Select label={t('insights.knowledge.owner')} value={owner} onChange={setOwner} options={owners} />
        <Select label={t('insights.col.kind')} value={kind} onChange={setKind} options={KINDS.map((k) => [k, enumLabel(k)])} />
      </>}>
        <div className="ins-graph">
          {graph.nodes.length === 0 ? <EmptyState text={t('insights.knowledge.graph.empty')} />
            : webgl ? <Graph3D data={data} onNode={(n) => setOpen(n.data)} /> : <Graph2D data={data} onNode={(n) => setOpen(n.data)} />}
          <ul className="ins-legend" aria-label={t('insights.knowledge.legend')}>
            {SCOPES.map((s) => <li key={s}><span className={'ins-sw ins-sw--' + s} />{enumLabel(s)}</li>)}
            {byKind.map(([k, n]) => <li key={k} style={{ ['--k' as string]: `var(${kindToken(k)})` }}><span className={'ins-shape ins-kshape ins-shape--' + k.toLowerCase()} />{enumLabel(k)} <span className="mono muted">{n}</span></li>)}
            <li><span className="ins-sw ins-sw--ghost" />{t('insights.knowledge.invalidated')}</li>
          </ul>
        </div>
      </Card>
      <Card title="insights.knowledge.skills.title" span={2} demoId="knowledge-skills" note={skills.length ? t('insights.knowledge.skills.note', { n: skills.length }) : undefined}>
        <Table<Skill> rows={[...skills].sort((a, b) => b.uses - a.uses)} rowKey={(s) => s.skillId} empty={t('insights.knowledge.skills.empty')} columns={[
          { key: 'n', label: t('insights.knowledge.skills.skill'), render: (s) => <span title={s.summary}>{s.name}</span> },
          { key: 'v', label: t('insights.knowledge.skills.ver'), align: 'right', mono: true, render: (s) => 'v' + s.version },
          { key: 'o', label: t('insights.knowledge.skills.origin'), render: (s) => enumLabel(s.origin) },
          { key: 'u', label: t('insights.knowledge.skills.uses'), align: 'right', mono: true, render: (s) => s.uses },
          { key: 'r', label: t('insights.knowledge.skills.success'), align: 'right', mono: true, render: (s) => <span className={s.successRate < 0.7 ? 'ins-tone-warn' : ''}>{fmtPct(s.successRate)}</span> },
        ]} />
      </Card>
      <Card title="insights.knowledge.growth.title" demoId="knowledge-growth" note={t('insights.knowledge.growth.note')}>
        {timeline.length > 1 ? <>
          <p className="ins-bignum mono">{graph.nodes.length}</p>
          <Sparkline values={timeline} width={260} height={48} label={t('insights.knowledge.growth.spark')} />
        </> : <EmptyState text={t('insights.knowledge.growth.empty')} />}
      </Card>
      <NoteDrawer node={open} onClose={() => setOpen(null)} />
    </Page>
  );
}
