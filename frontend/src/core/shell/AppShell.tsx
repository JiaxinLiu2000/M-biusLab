// The layout shell: top bar, rail, outlet, dock, floating safety slot, global halt overlay slot.
import { useEffect } from 'react';
import { useMobius, selectHalted } from '../data';
import { TopBar } from './TopBar';
import { Rail } from './Rail';
import { Dock } from './Dock';
import { Outlet } from './Outlet';
import { useRegistry } from './registry';
import { useTheme } from './useTheme';
import { FakeCursor } from '../demo/FakeCursor';
import { CautionTape } from '../ui';
import { useT } from '../i18n';

/** Fallback halt band used until a feature module fills the halt slot. */
function DefaultHalt() {
  const reason = useMobius((s) => s.safety.halt?.reason);
  const t = useT();
  return <div className="shell-halt-default"><CautionTape level="halt">{reason ? t('shell.halt.withReason', { reason }) : t('shell.halt')}</CautionTape></div>;
}

/** Root layout; data-halted dims content when the project is halted. */
export function AppShell() {
  useTheme();
  const halted = useMobius(selectHalted);
  const { slot } = useRegistry();
  const t = useT();
  useEffect(() => {
    void useMobius.getState().init();
  }, []);
  return (
    <div className="shell" data-halted={halted || undefined}>
      <a href="#main" className="sr-only">{t('shell.skip')}</a>
      <TopBar />
      <div className="shell-body">
        <Rail />
        <Outlet />
        <Dock />
      </div>
      <div className="shell-safety">{slot('safety').map((r, i) => <div key={i}>{r()}</div>)}</div>
      {slot('halt').map((r, i) => <div key={i} className="shell-halt-layer">{r()}</div>)}
      {halted && !slot('halt').length && <DefaultHalt />}
      <FakeCursor />
    </div>
  );
}
