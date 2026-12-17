import { formatInr, humanize } from '../api.js'

const ACTIONS = {
  PENDING_APPROVAL: [
    ['approve', 'Approve', 'primary'],
    ['reject', 'Reject', 'danger'],
  ],
  APPROVED: [['issue-po', 'Issue PO', 'primary']],
}

export default function RequestsBoard({ requests, onAction, onSelect, onRefresh, busyId, selectedId }) {
  return (
    <section className="panel board">
      <header className="panel-head row between">
        <div>
          <h2>Requests</h2>
          <span className="muted small">{requests.length} total · actions send the version you see (stale → 409)</span>
        </div>
        <button className="btn ghost small" onClick={onRefresh}>↻ Refresh</button>
      </header>

      {requests.length === 0 ? (
        <p className="empty">No requests yet. Analyze one on the left and submit it.</p>
      ) : (
        <div className="table-wrap">
          <table className="requests">
            <thead>
              <tr>
                <th>#</th>
                <th>Item</th>
                <th className="num">Qty</th>
                <th className="num">Total</th>
                <th>Route</th>
                <th>Status</th>
                <th>Supplier</th>
                <th aria-label="Actions" />
              </tr>
            </thead>
            <tbody>
              {requests.map((r) => (
                <tr key={r.id} data-testid={`request-${r.id}`} onClick={() => onSelect(r.id)} className={selectedId === r.id ? 'active' : ''}>
                  <td className="muted">
                    {r.id}
                    <span className="version" title="Optimistic-lock version">v{r.version}</span>
                  </td>
                  <td>
                    <div className="item">{r.itemDescription}</div>
                    <div className="muted small">
                      {r.requester} · <span className={`src src-${r.extractedBy.toLowerCase()}`}>{r.extractedBy}</span>
                      {r.riskFlags.length > 0 && <span className="flag-count" title={r.riskFlags.map(humanize).join(', ')}> · ⚠ {r.riskFlags.length}</span>}
                    </div>
                  </td>
                  <td className="num">{r.quantity}</td>
                  <td className="num">{formatInr(r.totalAmount)}</td>
                  <td><span className={`level level-${r.approvalLevel.toLowerCase()}`}>{humanize(r.approvalLevel)}</span></td>
                  <td><span className={`status status-${r.status.toLowerCase()}`}>{humanize(r.status)}</span></td>
                  <td className="small">{r.supplierName ?? '—'}</td>
                  <td className="actions" onClick={(e) => e.stopPropagation()}>
                    {(ACTIONS[r.status] ?? []).map(([action, label, kind]) => (
                      <button key={action} className={`btn small ${kind}`} disabled={busyId === r.id}
                              onClick={() => onAction(r, action, label)}>
                        {label}
                      </button>
                    ))}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  )
}
