import { formatInr, humanize } from '../api.js'

const STATUS_ORDER = ['PENDING_APPROVAL', 'APPROVED', 'PO_ISSUED', 'REJECTED']

export default function AnalyticsCard({ data }) {
  if (!data) return null
  const { extraction: ex } = data
  const max = Math.max(1, ...data.spendByCategory.map((c) => Number(c.total)))
  const hitRate = ex.cache.hits + ex.cache.misses === 0 ? null : ex.cache.hits / (ex.cache.hits + ex.cache.misses)

  return (
    <section className="panel analytics">
      <div className="tiles">
        <Tile label="Requests" value={data.totalRequests} />
        <Tile label="Committed spend" value={formatInr(data.totalSpend)} hint="All requests except rejected" />
        <Tile
          label="Parser cache hit rate"
          value={hitRate == null ? '—' : `${Math.round(hitRate * 100)}%`}
          hint={`${ex.cache.hits} hits · ${ex.cache.misses} misses · ${ex.cache.size}/${ex.cache.capacity} entries`}
        />
        <Tile
          label="LLM"
          value={ex.llmEnabled ? ex.provider : 'off'}
          hint={ex.llmEnabled
            ? `${ex.model} · ${ex.llmSuccesses}/${ex.llmCalls} ok · ${ex.fallbacks} fell back · ${ex.ruleCorrections} rule fixes`
            : 'Rule-based parser only'}
        />
      </div>

      <div className="analytics-body">
        <div className="spend">
          <h3>Spend by category</h3>
          {data.spendByCategory.length === 0 ? (
            <p className="muted small">No spend yet.</p>
          ) : (
            <ul className="bars">
              {data.spendByCategory.map((c) => (
                <li key={c.category} className="bar-row"
                    title={`${humanize(c.category)}: ${formatInr(c.total)} across ${c.count} request${c.count === 1 ? '' : 's'}`}>
                  <span className="bar-label">{humanize(c.category)}</span>
                  <span className="bar-track">
                    <span className="bar-fill" style={{ width: `${(Number(c.total) / max) * 100}%` }} />
                  </span>
                  <span className="bar-value">{formatInr(c.total)}</span>
                </li>
              ))}
            </ul>
          )}
        </div>
        <div className="status-counts">
          <h3>By status</h3>
          <ul>
            {STATUS_ORDER.map((s) => (
              <li key={s}>
                <span className={`status status-${s.toLowerCase()}`}>{humanize(s)}</span>
                <b>{data.countByStatus[s] ?? 0}</b>
              </li>
            ))}
          </ul>
        </div>
      </div>
    </section>
  )
}

function Tile({ label, value, hint }) {
  return (
    <div className="tile" title={hint}>
      <div className="tile-label">{label}</div>
      <div className="tile-value">{value}</div>
      {hint && <div className="tile-hint">{hint}</div>}
    </div>
  )
}
