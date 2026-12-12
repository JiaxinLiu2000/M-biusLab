// Minimal fetch wrapper: JSON, researcher header, typed errors.
import type { ApiErrorBody } from './types';

let researcher = 'user';

/** Sets the X-Mobius-Researcher identity for all requests. */
export function setResearcherHeader(id: string) {
  researcher = id;
}
/** Current researcher identity. */
export function currentResearcher() {
  return researcher;
}

/** Error carrying the backend error body. */
export class ApiError extends Error {
  constructor(public status: number, public body: ApiErrorBody | null) {
    super(body?.message ?? 'HTTP ' + status);
  }
}

/** JSON request against /api; throws ApiError on non-2xx. */
export async function api<T>(path: string, init: { method?: string; body?: unknown; headers?: Record<string, string> } = {}): Promise<T> {
  const res = await fetch('/api' + path, {
    method: init.method ?? (init.body === undefined ? 'GET' : 'POST'),
    headers: { Accept: 'application/json', 'X-Mobius-Researcher': researcher, ...(init.body !== undefined ? { 'Content-Type': 'application/json' } : {}), ...init.headers },
    body: init.body === undefined ? undefined : JSON.stringify(init.body),
  });
  if (!res.ok) {
    let body: ApiErrorBody | null = null;
    try { body = await res.json(); } catch { /* not json */ }
    throw new ApiError(res.status, body);
  }
  const text = await res.text();
  return (text ? JSON.parse(text) : null) as T;
}

/** Like api() but resolves fallback on any failure (missing endpoints, backend down). */
export async function apiOr<T>(path: string, fallback: T): Promise<T> {
  try {
    return (await api<T>(path)) ?? fallback;
  } catch {
    return fallback;
  }
}
