import { useEffect, useState } from 'react'
import { api, formatDate, formatInr, formatTime, humanize } from '../api.js'
import { Flags } from './IntakePanel.jsx'

export default function DetailDrawer({ request, onClose }) {
  const [audit, setAudit] = useState([])

  // Refetch the timeline whenever the request changes version (i.e. after any action).
  useEffect(() => {
    if (!request) return
    api.audit(request.id).then(setAudit).catch(() => setAudit([]))
  }, [request?.id, request?.version])

  useEffect(() => {
    const onKey = (e) => e.key === 'Escape' && onClose()
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [onClose])

  if (!request) return null
  const r = request

  return (
    <>
      <div className="scrim" onClick={onClose} />
      <aside className="drawer" role="dialog" aria-label={`Request ${r.id}`}>
        <header className="row between">
          <h2>Request #{r.id}</h2>
          <button className="btn ghost small" onClick={onClose} aria-label="Close">✕</button>
        </header>

        <blockquote className="raw">“{r.rawText}”</blockquote>

        <div className="row gap">
          <span className={`status status-${r.status.toLowerCase()}`}>{humanize(r.status)}</span>
          <span className={`level level-${r.approvalLevel.toLowerCase()}`}>{humanize(r.approvalLevel)}</span>
          <span className={`badge ${r.extractedBy === 'LLM' ? 'badge-llm' : 'badge-rules'}`}>{r.extractedBy}</span>
          <span className="muted small">version {r.version}</span>
        </div>

        <dl className="fields">
          <div className="field"><dt>Item</dt><dd>{r.itemDescription}</dd></div>
          <div className="field"><dt>Category</dt><dd>{humanize(r.category)}</dd></div>
          <div className="field"><dt>Quantity</dt><dd>{r.quantity}</dd></div>
          <div className="field"><dt>Unit price</dt><dd>{formatInr(r.estimatedUnitPrice)}</dd></div>
          <div className="field"><dt>Total</dt><dd>{formatInr(r.totalAmount)}</dd></div>
          <div className="field"><dt>Needed by</dt><dd>{formatDate(r.neededBy)}</dd></div>
          <div className="field"><dt>Location</dt><dd>{r.location ?? '—'}</dd></div>
          <div className="field"><dt>Supplier</dt><dd>{r.supplierName ?? '—'}</dd></div>
          <div className="field"><dt>Requester</dt><dd>{r.requester}</dd></div>
        </dl>
        <Flags flags={r.riskFlags} />

        <h3>Audit trail</h3>
        <ol className="timeline">
          {audit.map((e) => (
            <li key={e.id}>
              <div className="row between">
                <strong>
                  {e.fromStatus ? `${humanize(e.fromStatus)} → ` : 'Created → '}
                  {humanize(e.toStatus)}
                </strong>
                <span className="muted small">{formatTime(e.at)}</span>
              </div>
              <div className="small">by <b>{e.actor}</b></div>
              {e.note && <div className="muted small">{e.note}</div>}
            </li>
          ))}
        </ol>
      </aside>
    </>
  )
}
