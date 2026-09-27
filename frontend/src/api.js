// Thin fetch wrapper. Errors carry the RFC 7807 problem body so callers can branch on status/type.

export class ApiError extends Error {
  constructor(status, problem) {
    super(problem?.detail || problem?.title || `HTTP ${status}`)
    this.status = status
    this.problem = problem
  }
}

async function request(method, path, body, headers = {}) {
  const res = await fetch(path, {
    method,
    headers: { 'Content-Type': 'application/json', ...headers },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  const text = await res.text()
  const data = text ? JSON.parse(text) : null
  if (!res.ok) throw new ApiError(res.status, data)
  return { data, headers: res.headers }
}

export const api = {
  preview: (text, forceRules) =>
    request('POST', '/api/intake/preview', { text, forceRules }).then((r) => r.data),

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
