// Shared helpers for the conversation feature: researcher lookup, initials, time formatting, multipart upload.
import { currentResearcher } from '../../core/data/http';
import type { ProjectUpload, Researcher } from '../../core/data';
import { translate } from '../../core/i18n';

/** Translates a backend enum value under `prefix`; unknown values fall back to the raw value in lowercase words. */
export function enumLabel(prefix: string, raw: string) {
  const key = prefix + '.' + raw;
  const text = translate(key);
  return text === key ? raw.toLowerCase().replace(/_/g, ' ') : text;
}

/** Translated display label of a monitor event type (the raw type stays in the data). */
export const eventLabel = (type: string) => enumLabel('conversation.event', type);

/** Initials for an avatar chip ("Ana Ruiz" → "AR"). */
export function initials(name: string) {
  return name.split(/\s+/).filter(Boolean).slice(0, 2).map((w) => w[0]!.toUpperCase()).join('') || '?';
}

/** Display name of a researcher id, falling back to the id. */
export function researcherName(list: Researcher[], id: string | null | undefined) {
  return list.find((r) => r.id === id)?.displayName ?? id ?? translate('conversation.researcher.fallback');
}

/** Short local clock time (HH:MM) of an ISO instant. */
export function clock(iso: string | null | undefined) {
  if (!iso) return '';
  const d = new Date(iso);
  return isNaN(d.getTime()) ? '' : d.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', hour12: false });
}

/** Relative "last seen" text ("2 min ago"). */
export function ago(iso: string | null | undefined) {
  if (!iso) return translate('conversation.ago.never');
  const s = Math.max(0, (Date.now() - new Date(iso).getTime()) / 1000);
  if (s < 60) return translate('conversation.ago.now');
  if (s < 3600) return translate('conversation.ago.min', { n: Math.round(s / 60) });
  if (s < 86400) return translate('conversation.ago.hour', { n: Math.round(s / 3600) });
  return translate('conversation.ago.day', { n: Math.round(s / 86400) });
}

/** Uploads a file to the project workspace (multipart POST /api/projects/{id}/uploads). */
export async function uploadFile(projectId: string, file: File): Promise<ProjectUpload> {
  const fd = new FormData();
  fd.append('file', file);
  const res = await fetch(`/api/projects/${projectId}/uploads`, { method: 'POST', body: fd, headers: { 'X-Mobius-Researcher': currentResearcher() } });
  if (!res.ok) throw new Error(translate('conversation.upload.failed', { status: res.status }));
  return res.json();
}

/** True when the user asked the OS for reduced motion. */
export const reducedMotion = () => matchMedia('(prefers-reduced-motion: reduce)').matches;
