// Floating hairline toolbar: view controls, layer toggles, group-by, agent search, minimap, flow play/pause, legend toggle.
import { forwardRef, type ReactNode } from 'react';
import { Glyph, Kbd } from '../../core/ui';
import { useT } from '../../core/i18n';
import { LAYERS, type GroupBy, type LayerId } from './model';

/** Toolbar-only glyph paths (same 24px / 1.25 stroke language as core glyphs). */
const TB_PATHS: Record<string, ReactNode> = {
  fit: <path d="M4 9V5.5A1.5 1.5 0 0 1 5.5 4H9M15 4h3.5A1.5 1.5 0 0 1 20 5.5V9M20 15v3.5a1.5 1.5 0 0 1-1.5 1.5H15M9 20H5.5A1.5 1.5 0 0 1 4 18.5V15" />,
  zoomIn: <><circle cx="11" cy="11" r="6.5" /><path d="M16 16l4.5 4.5M8.5 11h5M11 8.5v5" /></>,
  zoomOut: <><circle cx="11" cy="11" r="6.5" /><path d="M16 16l4.5 4.5M8.5 11h5" /></>,
  minimap: <><rect x="3.5" y="5" width="17" height="14" rx="1.5" /><rect x="12.5" y="12" width="5.5" height="4.5" rx="0.75" /></>,
  legend: <><circle cx="12" cy="12" r="8.5" /><path d="M12 11v5.5M12 7.8h.01" /></>,
};

/** Toolbar glyph. */
function TbIcon({ name }: { name: string }) {
  if (!TB_PATHS[name]) return <Glyph name={name} size={16} />;
  return (
    <svg width={16} height={16} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth={1.25} strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      {TB_PATHS[name]}
    </svg>
  );
}

/** One square toolbar button with a stable demo id. */
function TbButton({ action, label, icon, active, onClick, children }: { action: string; label: string; icon?: string; active?: boolean; onClick: () => void; children?: ReactNode }) {
  return (
    <button type="button" className={`cv-tb__btn ${active ? 'is-on' : ''} ${children ? 'cv-tb__btn--text' : ''}`} aria-label={label} title={label}
      aria-pressed={active} data-demo-id={`canvas-toolbar-${action}`} onClick={onClick}>
      {icon && <TbIcon name={icon} />}
      {children}
    </button>
  );
}

export interface ToolbarProps {
  layers: Set<LayerId>; onToggleLayer: (id: LayerId) => void;
  groupBy: GroupBy; onGroupBy: (g: GroupBy) => void;
  query: string; onQuery: (q: string) => void; onSearchSubmit: () => void; matchCount: number;
  minimap: boolean; onMinimap: () => void; playing: boolean; onPlay: () => void; legend: boolean; onLegend: () => void;
  onFit: () => void; onZoomIn: () => void; onZoomOut: () => void;
}

/** The floating toolbar (bottom-centre of the canvas). */
export const Toolbar = forwardRef<HTMLInputElement, ToolbarProps>(function Toolbar(p, searchRef) {
  const t = useT();
  return (
    <div className="cv-tb" role="toolbar" aria-label={t('canvas.toolbar.label')}>
      <div className="cv-tb__grp">
        <span className="cv-tb__cap sl-kicker">{t('canvas.toolbar.view')}</span>
        <TbButton action="fit" label={t('canvas.toolbar.fit')} icon="fit" onClick={p.onFit} />
        <TbButton action="zoom-in" label={t('canvas.toolbar.zoomIn')} icon="zoomIn" onClick={p.onZoomIn} />
        <TbButton action="zoom-out" label={t('canvas.toolbar.zoomOut')} icon="zoomOut" onClick={p.onZoomOut} />
      </div>
      <div className="cv-tb__grp cv-tb__seg" aria-label={t('canvas.toolbar.layers')}>
        <span className="cv-tb__cap sl-kicker">{t('canvas.toolbar.layers')}</span>
        {LAYERS.map((l, i) => (
          <TbButton key={l.id} action={`layer-${l.id}`} label={t('canvas.toolbar.layerTitle', { label: t(`canvas.layer.${l.id}`), n: i + 1 })} active={p.layers.has(l.id)} onClick={() => p.onToggleLayer(l.id)}>
            <span>{t(`canvas.layer.${l.id}`)}</span>
          </TbButton>
        ))}
      </div>
      <div className="cv-tb__grp cv-tb__seg" role="radiogroup" aria-label={t('canvas.toolbar.groupBy')} data-demo-id="canvas-toolbar-group-by">
        <span className="cv-tb__cap sl-kicker">{t('canvas.toolbar.group')}</span>
        {(['lab', 'role', 'none'] as GroupBy[]).map((g) => (
          <button key={g} type="button" role="radio" aria-checked={p.groupBy === g} className={`cv-tb__btn cv-tb__btn--text ${p.groupBy === g ? 'is-on' : ''}`}
            data-demo-id={`canvas-toolbar-group-${g}`} onClick={() => p.onGroupBy(g)}>{t(`canvas.toolbar.group.${g}`)}</button>
        ))}
      </div>
      <div className="cv-tb__grp">
        <label className="cv-tb__search" data-demo-id="canvas-toolbar-search">
          <Glyph name="search" size={14} />
          <input ref={searchRef} value={p.query} placeholder={t('canvas.toolbar.findPlaceholder')} aria-label={t('canvas.toolbar.findLabel')}
            onChange={(e) => p.onQuery(e.target.value)}
            onKeyDown={(e) => { if (e.key === 'Enter') p.onSearchSubmit(); if (e.key === 'Escape') { p.onQuery(''); e.currentTarget.blur(); } }} />
          {p.query ? <span className="cv-tb__count mono">{p.matchCount}</span> : <Kbd>/</Kbd>}
        </label>
      </div>
      <div className="cv-tb__grp">
        <span className="cv-tb__cap sl-kicker">{t('canvas.toolbar.run')}</span>
        <TbButton action="play" label={t(p.playing ? 'canvas.toolbar.pause' : 'canvas.toolbar.play')} icon={p.playing ? 'pause' : 'play'} active={p.playing} onClick={p.onPlay} />
        <TbButton action="minimap" label={t('canvas.toolbar.minimap')} icon="minimap" active={p.minimap} onClick={p.onMinimap} />
        <TbButton action="legend" label={t('canvas.toolbar.legend')} icon="legend" active={p.legend} onClick={p.onLegend} />
      </div>
    </div>
  );
});
