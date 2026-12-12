// Workspace route: shared / private / project file browser with text preview, lock activity and sandbox runs.
import { useMemo, useState } from 'react';
import { useMobius } from '../../core/data/store';
import type { FileEntry, FilePreview, MonitorEvent } from '../../core/data/types';
import { Badge, EmptyState, Spinner, Table, Tabs } from '../../core/ui';
import { Card, Page, enumLabel, fmtBytes, fmtTime, isDemo, parsePayload, useApi } from './shared';
import { useT } from '../../core/i18n';
import { demoFiles, demoPreview, demoSandbox } from './mock';

type Area = 'SHARED' | 'PRIVATE' | 'PROJECT';

/** Query string for an area (project maps to the shared area under projects/<id>). */
function areaQuery(area: Area, agentId: string, pid: string | null, extra: string) {
  if (area === 'PRIVATE') return `area=PRIVATE&agentId=${encodeURIComponent(agentId)}&${extra}`;
  if (area === 'PROJECT') return `area=SHARED&${extra.replace(/(dir|path)=/, (m) => m + encodeURIComponent(`projects/${pid ?? ''}/`))}`;
  return 'area=SHARED&' + extra;
}

/** File browser with breadcrumb, listing and preview. */
function Browser() {
  const t = useT();
  const agents = useMobius((s) => s.agents);
  const pid = useMobius((s) => s.currentProjectId);
  const [area, setArea] = useState<Area>('SHARED');
  const [agentId, setAgentId] = useState('');
  const [dir, setDir] = useState('');
  const [file, setFile] = useState<string | null>(null);
  const agent = agentId || agents[0]?.id || '';
  const listPath = area === 'PRIVATE' && !agent ? null : '/workspace/files?' + areaQuery(area, agent, pid, 'dir=' + encodeURIComponent(dir));
  const [files, loading] = useApi<FileEntry[]>(listPath, [], () => demoFiles(area, dir), [area, dir, agent]);
  const previewPath = file ? '/workspace/file?' + areaQuery(area, agent, pid, 'path=' + encodeURIComponent(file)) : null;
  const [preview, pLoading] = useApi<FilePreview | null>(previewPath, null, () => (file ? { path: file, size: 0, modifiedEpochMs: 0, binary: /\.(tif|pdf)$/.test(file), truncated: false, content: demoPreview(file) } : null), [file, area, agent]);
  const crumbs = dir ? dir.split('/') : [];
  const rows = (Array.isArray(files) ? files : []).slice().sort((a, b) => Number(b.directory) - Number(a.directory) || a.path.localeCompare(b.path));
  return (
    <Card title="insights.workspace.files.title" span={3} demoId="workspace-files" actions={area === 'PRIVATE' && agents.length ? (
      <label className="ins-select"><span>{t('insights.col.agent')}</span><select value={agent} onChange={(e) => { setAgentId(e.target.value); setDir(''); setFile(null); }}>{agents.map((a) => <option key={a.id} value={a.id}>{a.role}</option>)}</select></label>
    ) : undefined}>
      <Tabs label={t('insights.workspace.area')} value={area} onChange={(v) => { setArea(v as Area); setDir(''); setFile(null); }} tabs={[{ id: 'SHARED', label: t('insights.workspace.shared') }, { id: 'PRIVATE', label: t('insights.workspace.private') }, { id: 'PROJECT', label: t('insights.workspace.project') }]} />
      <nav className="ins-crumbs" aria-label={t('insights.workspace.folder')}>
        <button onClick={() => { setDir(''); setFile(null); }}>{t('insights.workspace.' + area.toLowerCase()).toLowerCase()}</button>
        {crumbs.map((c, i) => <span key={i}> / <button onClick={() => setDir(crumbs.slice(0, i + 1).join('/'))}>{c}</button></span>)}
      </nav>
      <div className="ins-browser">
        <div>
          {loading ? <Spinner /> : area === 'PRIVATE' && !agent ? <EmptyState text={t('insights.workspace.noPrivate')} /> : (
            <Table<FileEntry> rows={rows} rowKey={(f) => f.path} empty={t('insights.workspace.emptyFolder')} onRow={(f) => (f.directory ? (setDir(f.path.replace(/\/$/, '')), setFile(null)) : setFile(f.path))} columns={[
              { key: 'n', label: t('insights.workspace.name'), render: (f) => <span className={f.path === file ? 'ins-sel' : ''}>{f.directory ? '▸ ' : ''}{f.path.split('/').filter(Boolean).pop()}</span> },
              { key: 's', label: t('insights.workspace.size'), align: 'right', mono: true, render: (f) => (f.directory ? '' : fmtBytes(f.size)) },
              { key: 'm', label: t('insights.workspace.modified'), align: 'right', mono: true, render: (f) => (f.modifiedEpochMs ? new Date(f.modifiedEpochMs).toLocaleString([], { hour12: false, month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit' }) : '') },
            ]} />
          )}
        </div>
        <div className="ins-preview" aria-live="polite">
          {!file ? <EmptyState text={t('insights.workspace.select')} /> : pLoading ? <Spinner /> : !preview ? <EmptyState text={t('insights.workspace.unreadable')} tone="alert" />
            : preview.binary ? <EmptyState text={t('insights.workspace.binary')} /> : <><header className="mono">{preview.path}{preview.truncated && <Badge>{t('insights.workspace.truncated')}</Badge>}</header><pre>{preview.content}</pre></>}
        </div>
      </div>
    </Card>
  );
}

/** Lock activity from WORKSPACE monitor events. */
function LocksCard() {
  const t = useT();
  const events = useMobius((s) => s.monitorEvents);
  const agents = useMobius((s) => s.agents);
  const rows = useMemo(() => events.filter((e) => e.sourceKind === 'WORKSPACE' || /^res_ws/.test(e.targetId ?? '') || /lock/i.test(e.summary ?? '')).slice(-12).reverse(), [events]);
  return (
    <Card title="insights.workspace.locks.title" demoId="workspace-locks">
      <Table<MonitorEvent> rows={rows} rowKey={(e) => e.eventId} empty={t('insights.workspace.locks.empty')} columns={[
        { key: 't', label: t('insights.workspace.time'), mono: true, render: (e) => fmtTime(e.ts) },
        { key: 'a', label: t('insights.col.agent'), render: (e) => agents.find((a) => a.id === e.agentId)?.role ?? e.agentId ?? e.sourceId },
        { key: 's', label: t('insights.workspace.locks.event'), render: (e) => e.summary ?? e.type.toLowerCase() },
      ]} />
    </Card>
  );
}

/** Sandbox (python-runner) runs from TOOL_CALL events. */
function SandboxCard() {
  const t = useT();
  const events = useMobius((s) => s.monitorEvents);
  const agents = useMobius((s) => s.agents);
  const rows = useMemo(() => {
    const live = events.filter((e) => e.type === 'TOOL_CALL' && /python|sandbox|runner/i.test(`${e.targetId} ${e.sourceId} ${e.summary}`)).slice(-12).reverse();
    return live.length || !isDemo() ? live : demoSandbox();
  }, [events]);
  return (
    <Card title="insights.workspace.sandbox.title" span={2} demoId="workspace-sandbox">
      <Table<MonitorEvent> rows={rows} rowKey={(e) => e.eventId} empty={t('insights.workspace.sandbox.empty')} columns={[
        { key: 't', label: t('insights.workspace.time'), mono: true, render: (e) => fmtTime(e.ts) },
        { key: 'a', label: t('insights.col.agent'), render: (e) => agents.find((a) => a.id === e.agentId)?.role ?? e.agentId ?? '' },
        { key: 's', label: t('insights.workspace.sandbox.run'), render: (e) => e.summary ?? String(parsePayload(e.payload).script ?? 'python') },
        { key: 'l', label: t('insights.workspace.sandbox.taken'), align: 'right', mono: true, render: (e) => e.latencyMs + ' ms' },
        { key: 'r', label: t('insights.workspace.sandbox.result'), render: (e) => <Badge tone={/fail|error/i.test(e.status) ? 'alert' : 'default'}>{enumLabel(e.status)}</Badge> },
      ]} />
    </Card>
  );
}

/** The /workspace page. */
export function WorkspacePage() {
  const t = useT();
  return (
    <Page title="insights.workspace.title" demoId="workspace-page" summary={t('insights.workspace.summary')}>
      <Browser />
      <SandboxCard />
      <LocksCard />
    </Page>
  );
}
