// Minimal typed fetch wrapper for the Pramaan backend.
import { currentPersona } from '../pages/PersonaLogin'

/** Scheduler / source-connection / system-status calls carry the declared persona (demo-mode authorization, not authentication). */
const SCHEDULER_PATH = /^\/api\/v1\/(scheduler|schedules|sources|system|notifications|security|observations|dashboard|retention|evidence-query)(\/|$)|^\/api\/v1\/evidence\/[^/]+\/observations$|^\/api\/v1\/evidence\/bulk\/upload$|^\/api\/v1\/evidence\/[^/]+\/metadata$/

function personaHeaders(path: string): Record<string, string> {
  const p = SCHEDULER_PATH.test(path) ? currentPersona() : undefined
  return p ? { 'X-Pramaan-Role': p.code, 'X-Pramaan-User': p.name } : {}
}

export class ApiError extends Error {
  status: number
  /** True when the backend could not be reached at all (network / DNS / refused). */
  offline: boolean
  /**
   * True when the backend responded (it is up, data is live) but a configured
   * AI/embedding service it depends on is unreachable — distinct from `offline`.
   * See GlobalExceptionHandler.AiErrorBody on the backend.
   */
  aiUnavailable: boolean
  body?: unknown

  constructor(
    message: string,
    opts: { status?: number; offline?: boolean; aiUnavailable?: boolean; body?: unknown } = {},
  ) {
    super(message)
    this.name = 'ApiError'
    this.status = opts.status ?? 0
    this.offline = opts.offline ?? false
    this.aiUnavailable = opts.aiUnavailable ?? false
    this.body = opts.body
  }
}

export function apiBaseUrl(): string {
  try {
    const v = import.meta.env?.VITE_API_BASE_URL
    if (typeof v === 'string' && v.length > 0) return v.replace(/\/$/, '')
  } catch {
    /* not in a Vite context (tests) */
  }
  return ''
}

export function buildQuery(params: Record<string, unknown>): string {
  const q = new URLSearchParams()
  for (const [k, v] of Object.entries(params)) {
    if (v === undefined || v === null || v === '') continue
    q.set(k, String(v))
  }
  const s = q.toString()
  return s ? `?${s}` : ''
}

export interface RequestOptions {
  method?: string
  body?: unknown
  signal?: AbortSignal
  timeoutMs?: number
  headers?: Record<string, string>
}

export async function apiFetch<T>(path: string, opts: RequestOptions = {}): Promise<T> {
  const url = `${apiBaseUrl()}${path}`
  const controller = new AbortController()
  const timeout = setTimeout(() => controller.abort(), opts.timeoutMs ?? 8000)

  let res: Response
  try {
    res = await fetch(url, {
      method: opts.method ?? 'GET',
      headers: {
        ...(opts.body !== undefined ? { 'Content-Type': 'application/json' } : {}),
        Accept: 'application/json',
        ...personaHeaders(path),
        ...opts.headers,
      },
      body: opts.body !== undefined ? JSON.stringify(opts.body) : undefined,
      signal: opts.signal ?? controller.signal,
    })
  } catch (e) {
    throw new ApiError(`Cannot reach backend at ${url}`, { offline: true, body: e })
  } finally {
    clearTimeout(timeout)
  }

  const text = await res.text()
  const parsed = text ? safeJson(text) : undefined

  if (!res.ok) {
    const msg =
      parsed && typeof parsed === 'object' && parsed !== null && 'message' in parsed
        ? String((parsed as { message: unknown }).message)
        : `${res.status} ${res.statusText}`
    const aiUnavailable =
      parsed !== null &&
      typeof parsed === 'object' &&
      (parsed as { aiUnavailable?: unknown }).aiUnavailable === true
    throw new ApiError(msg, { status: res.status, aiUnavailable, body: parsed })
  }
  return parsed as T
}

/** Like `apiFetch`, but sends a `FormData` body as multipart instead of JSON
 *  (the browser sets the boundary header itself — never set Content-Type manually here). */
export async function apiFetchMultipart<T>(
  path: string,
  form: FormData,
  opts: { timeoutMs?: number; signal?: AbortSignal } = {},
): Promise<T> {
  const url = `${apiBaseUrl()}${path}`
  const controller = new AbortController()
  const timeout = setTimeout(() => controller.abort(), opts.timeoutMs ?? 30000)

  let res: Response
  try {
    res = await fetch(url, {
      method: 'POST',
      headers: { Accept: 'application/json', ...personaHeaders(path) },
      body: form,
      signal: opts.signal ?? controller.signal,
    })
  } catch (e) {
    throw new ApiError(`Cannot reach backend at ${url}`, { offline: true, body: e })
  } finally {
    clearTimeout(timeout)
  }

  const text = await res.text()
  const parsed = text ? safeJson(text) : undefined

  if (!res.ok) {
    const msg =
      parsed && typeof parsed === 'object' && parsed !== null && 'message' in parsed
        ? String((parsed as { message: unknown }).message)
        : `${res.status} ${res.statusText}`
    const aiUnavailable =
      parsed !== null &&
      typeof parsed === 'object' &&
      (parsed as { aiUnavailable?: unknown }).aiUnavailable === true
    throw new ApiError(msg, { status: res.status, aiUnavailable, body: parsed })
  }
  return parsed as T
}

function safeJson(text: string): unknown {
  try {
    return JSON.parse(text)
  } catch {
    return text
  }
}
