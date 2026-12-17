// Thin fetch wrapper. Errors carry the RFC 7807 problem body so callers can branch on status/type.

export class ApiError extends Error {
  constructor(status, problem) {
    super(problem?.detail || problem?.title || `HTTP ${status}`)
    this.status = status
    this.problem = problem
  }
}

// Every API call is logged to the browser console (F12 -> Console, filter "ProcureIQ").
const TAG = '%c[ProcureIQ]'
const STYLE = 'color:#4f46e5;font-weight:600'

// The bearer token of the user picked in "Acting as". The server decides who you are from it.
let token = null
export const setToken = (t) => {
  token = t
}

async function request(method, path, body, headers = {}) {
  const started = performance.now()
  const res = await fetch(path, {
    method,
    headers: {
      'Content-Type': 'application/json',
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...headers,
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  const text = await res.text()
  const data = text ? JSON.parse(text) : null
  const line = `${method} ${path} -> ${res.status} (${Math.round(performance.now() - started)} ms)`
  if (!res.ok) {
    console.warn(TAG, STYLE, line, data?.type ?? '', data?.detail ?? '')
    throw new ApiError(res.status, data)
  }
  console.info(TAG, STYLE, line, headers['Idempotency-Key'] ? `Idempotency-Key ${headers['Idempotency-Key']}` : '')
  return { data, headers: res.headers }
}

export const api = {
  preview: (text, forceRules) =>
    request('POST', '/api/intake/preview', { text, forceRules }).then((r) => {
      const ex = r.data.extraction
      console.info(TAG, STYLE, `extracted by ${ex.source}`, ex, r.data.policy ? `route ${r.data.policy.approvalLevel}` : 'not actionable')
      return r.data
    }),

  create: (body, idempotencyKey) =>
    request('POST', '/api/requests', body, { 'Idempotency-Key': idempotencyKey }).then((r) => ({
      request: r.data,
      replayed: r.headers.get('Idempotent-Replayed') === 'true',
    })),

  list: () => request('GET', '/api/requests').then((r) => r.data),

  action: (id, action, body) =>
    request('POST', `/api/requests/${id}/${action}`, body).then((r) => r.data),

  audit: (id) => request('GET', `/api/requests/${id}/audit`).then((r) => r.data),

  analytics: () => request('GET', '/api/analytics/summary').then((r) => r.data),

  quotes: (category, qty) =>
    request('GET', `/api/suppliers/quotes?category=${category}&qty=${qty}`).then((r) => r.data),

  demoUsers: () => request('GET', '/api/demo/users').then((r) => r.data),

  policyStatus: () => request('GET', '/api/policy/status').then((r) => r.data),

  askPolicy: (question) => request('POST', '/api/policy/ask', { question }).then((r) => r.data),
}

const inr = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR', maximumFractionDigits: 0 })
export const formatInr = (v) => (v === null || v === undefined ? '—' : inr.format(v))

export const formatDate = (iso) =>
  iso ? new Date(iso + (iso.length === 10 ? 'T00:00:00' : '')).toLocaleDateString('en-IN', { day: 'numeric', month: 'short', year: 'numeric' }) : '—'

export const formatTime = (iso) =>
  iso ? new Date(iso).toLocaleString('en-IN', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' }) : ''

export const humanize = (s) => (s ? s.toLowerCase().replace(/_/g, ' ').replace(/\bpo\b/, 'PO').replace(/\bit\b/, 'IT') : '—')

export const newKey = () =>
  typeof crypto !== 'undefined' && crypto.randomUUID
    ? crypto.randomUUID()
    : `${Date.now()}-${Math.random().toString(16).slice(2)}`
