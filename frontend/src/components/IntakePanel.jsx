import { useState } from 'react'
import { api, formatDate, formatInr, humanize, newKey } from '../api.js'

const SAMPLES = [
  { label: 'Laptops · ₹20L', text: 'Need 25 laptops for new joiners in Bangalore by 15 Oct, budget around 20 lakh' },
  { label: 'Chairs · ₹12k each', text: 'Order 40 ergonomic office chairs for the Pune office within 3 weeks, around ₹12,000 each' },
  { label: 'Markers · auto', text: '20 whiteboard markers for the Chennai office next week at 60 each' },
]

const FIELDS = [
  ['itemDescription', 'Item'],
  ['category', 'Category', humanize],
  ['quantity', 'Quantity'],
  ['unitPrice', 'Unit price', formatInr],
  ['totalBudget', 'Budget', formatInr],
  ['neededBy', 'Needed by', formatDate],
  ['location', 'Location'],
]

export default function IntakePanel({ onCreated, toast }) {
  const [text, setText] = useState('')
  const [forceRules, setForceRules] = useState(false)
  const [requester, setRequester] = useState('asha')
  const [preview, setPreview] = useState(null)
  const [supplierId, setSupplierId] = useState(null)
  const [idemKey, setIdemKey] = useState(null)
  const [loading, setLoading] = useState(false)
  const [submitting, setSubmitting] = useState(false)
  const [quotes, setQuotes] = useState(null)
  const [quotesLoading, setQuotesLoading] = useState(false)

  const analyze = async (value = text) => {
    if (!value.trim()) return
    setLoading(true)
    setQuotes(null)
    try {
      const p = await api.preview(value, forceRules)
      setPreview(p)
      setSupplierId(p.suppliers[0]?.supplierId ?? null)
      setIdemKey(newKey()) // one key per previewed request: double-clicking Submit can't create two
    } catch (e) {
      toast(e.message, 'error')
    } finally {
      setLoading(false)
    }
  }

  const submit = async () => {
    setSubmitting(true)
    try {
      const { request, replayed } = await api.create({ text, requester, supplierId, forceRules }, idemKey)
      toast(
        replayed
          ? `Already submitted as #${request.id}`
          : `Request #${request.id} created: ${humanize(request.status)}`,
        replayed ? 'warn' : 'success',
      )
      setPreview(null)
      setText('')
      onCreated(request.id)
    } catch (e) {
      toast(e.message, 'error')
    } finally {
      setSubmitting(false)
    }
  }

  const loadQuotes = async () => {
    const { category, quantity } = preview.extraction
    setQuotesLoading(true)
    try {
      setQuotes(await api.quotes(category, quantity))
    } catch (e) {
      toast(e.message, 'error')
    } finally {
      setQuotesLoading(false)
    }
  }

  const ex = preview?.extraction
  const missing = new Set(preview?.missingFields ?? [])

  return (
    <section className="panel intake">
      <header className="panel-head">
        <h2>New request</h2>
        <span className="muted small">Describe what you need in plain language</span>
      </header>

      <textarea
        value={text}
        rows={4}
        placeholder="e.g. Need 25 laptops for new joiners in Bangalore by 15 Oct, budget around 20 lakh"
        onChange={(e) => setText(e.target.value)}
        onKeyDown={(e) => {
          if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) analyze()
        }}
      />

      <div className="chips">
        {SAMPLES.map((s) => (
          <button
            key={s.label}
            className="chip"
            onClick={() => {
              setText(s.text)
              analyze(s.text)
            }}
          >
            {s.label}
          </button>
        ))}
      </div>

      <div className="row between">
        <label className="toggle" title="Skip the LLM to show the deterministic fallback">
          <input type="checkbox" checked={forceRules} onChange={(e) => setForceRules(e.target.checked)} />
          Force rule-based parser
        </label>
        <button className="btn primary" disabled={loading || !text.trim()} onClick={() => analyze()}>
          {loading ? 'Analyzing…' : 'Analyze'}
        </button>
      </div>

      {preview && (
        <div className="preview">
          <div className="row between">
            <h3>Preview</h3>
            <span className={`badge ${ex.source === 'LLM' ? 'badge-llm' : 'badge-rules'}`}
                  title={ex.source === 'LLM' ? 'Parsed by the LLM and validated' : 'Parsed by the deterministic rule-based extractor'}>
              {ex.source}
            </span>
          </div>

          <dl className="fields">
            {FIELDS.map(([key, label, fmt]) => {
              const isMissing =
                missing.has(key) || (key === 'totalBudget' && missing.has('budget') && ex.unitPrice == null)
              const value = ex[key]
              if (key === 'unitPrice' && value == null) return null
              if (key === 'totalBudget' && value == null && ex.unitPrice != null) return null
              return (
                <div key={key} className={isMissing ? 'field missing' : 'field'}>
                  <dt>{label}</dt>
                  <dd>{value == null ? 'missing' : fmt ? fmt(value) : value}</dd>
                </div>
              )
            })}
          </dl>

          {!preview.actionable && (
            <p className="notice warn">
              Add at least a category and a quantity before submitting.
            </p>
          )}

          {preview.policy && (
            <div className="policy">
              <div className="row between">
                <span className="muted small">Policy (top supplier)</span>
                <span className={`level level-${preview.policy.approvalLevel.toLowerCase()}`}>
                  {preview.policy.approvalLevel === 'AUTO' ? 'Auto-approve' : `${humanize(preview.policy.approvalLevel)} approval`}
                </span>
              </div>
              <div className="total">{formatInr(preview.policy.totalAmount)}</div>
              <ul className="reasons">
                {preview.policy.reasons.map((r) => <li key={r}>{r}</li>)}
              </ul>
              <Flags flags={preview.policy.riskFlags} />
            </div>
          )}

          {preview.suppliers.length > 0 && (
            <div className="suppliers">
              <div className="row between">
                <span className="muted small">Suggested suppliers</span>
                <button className="btn ghost small" onClick={loadQuotes} disabled={quotesLoading || !ex.quantity}>
                  {quotesLoading ? 'Fetching…' : 'Live quotes'}
                </button>
              </div>
              {preview.suppliers.map((s, i) => (
                <label key={s.supplierId} className={`supplier ${supplierId === s.supplierId ? 'selected' : ''}`}>
                  <input type="radio" name="supplier" checked={supplierId === s.supplierId}
                         onChange={() => setSupplierId(s.supplierId)} />
                  <div className="supplier-body">
                    <div className="row between">
                      <strong>{i === 0 && '★ '}{s.name}</strong>
                      <span className="score" title="Score out of 100">{s.score}</span>
                    </div>
                    <div className="muted small">
                      {s.city} · {s.rating.toFixed(1)}★ · ~{s.avgDeliveryDays} days · typ. {formatInr(s.typicalUnitPrice)}
                    </div>
                    <ul className="reasons compact">
                      {s.reasons.map((r) => <li key={r}>{r}</li>)}
                    </ul>
                    <Flags flags={s.riskFlags} />
                  </div>
                </label>
              ))}
            </div>
          )}

          {quotes && <QuotesTable quotes={quotes} />}

          <div className="row between submit-row">
            <label className="inline">
              <span className="muted small">Requester</span>
              <input value={requester} onChange={(e) => setRequester(e.target.value)} />
            </label>
            <button className="btn primary" disabled={!preview.actionable || submitting || !requester.trim()} onClick={submit}>
              {submitting ? 'Submitting…' : 'Submit request'}
            </button>
          </div>
        </div>
      )}
    </section>
  )
}

export function Flags({ flags }) {
  if (!flags || flags.length === 0) return null
  return (
    <div className="flags">
      {flags.map((f) => (
        <span key={f} className="flag">⚠ {humanize(f)}</span>
      ))}
    </div>
  )
}

function QuotesTable({ quotes }) {
  return (
    <div className="quotes">
      <div className="muted small">
        {quotes.quotes.length} quotes in {quotes.elapsedMs} ms (parallel, {quotes.timeoutMs} ms deadline)
      </div>
      <table>
        <thead>
          <tr><th>Supplier</th><th className="num">Unit</th><th className="num">Total</th><th className="num">Replied</th></tr>
        </thead>
        <tbody>
          {quotes.quotes.map((q) => (
            <tr key={q.supplierId}>
              <td>{q.supplierName}</td>
              <td className="num">{formatInr(q.unitPrice)}</td>
              <td className="num">{formatInr(q.total)}</td>
              <td className="num">{q.latencyMs} ms</td>
            </tr>
          ))}
          {quotes.timedOut.map((name) => (
            <tr key={name} className="dropped">
              <td>{name}</td>
              <td colSpan={3} className="num">timed out, dropped</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}
