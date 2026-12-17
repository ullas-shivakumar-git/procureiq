import { useEffect, useState } from 'react'
import { api, humanize } from '../api.js'

const SAMPLES = [
  "What is ErgoNest's late delivery penalty?",
  'Who approves a ₹12L laptop order?',
  'What is the travel expense limit for international flights?',
]

// Ask a question about purchasing policies and supplier contracts. Answers cite the sections they
// come from; amounts are routed by the policy engine, not the model. Needs the postgres profile.
export default function PolicyPanel({ toast }) {
  const [status, setStatus] = useState(null)
  const [question, setQuestion] = useState('')
  const [result, setResult] = useState(null)
  const [loading, setLoading] = useState(false)

  useEffect(() => {
    api.policyStatus().then(setStatus).catch(() => setStatus({ enabled: false }))
  }, [])

  const ask = async (value = question) => {
    if (!value.trim()) return
    setLoading(true)
    setResult(null)
    try {
      setResult(await api.askPolicy(value))
    } catch (e) {
      toast(e.message, e.status === 503 ? 'warn' : 'error')
    } finally {
      setLoading(false)
    }
  }

  if (!status) return null
  if (!status.enabled) {
    return (
      <section className="panel policy-panel">
        <h2>Ask policy</h2>
        <p className="muted small">Policy search runs in the Postgres mode (pgvector). Start the app with the postgres profile to use it.</p>
      </section>
    )
  }

  return (
    <section className="panel policy-panel">
      <header className="panel-head">
        <h2>Ask policy</h2>
        <span className="muted small">
          {status.documents} policies and contracts · {status.chunks} sections · {status.mode} search
        </span>
      </header>

      <div className="row gap">
        <input
          className="grow"
          value={question}
          maxLength={500}
          placeholder="e.g. What warranty does Techwave give on laptops?"
          onChange={(e) => setQuestion(e.target.value)}
          onKeyDown={(e) => e.key === 'Enter' && ask()}
        />
        <button className="btn primary" disabled={loading || !question.trim()} onClick={() => ask()}>
          {loading ? 'Searching…' : 'Ask'}
        </button>
      </div>
      <div className="chips">
        {SAMPLES.map((q) => (
          <button key={q} className="chip" onClick={() => { setQuestion(q); ask(q) }}>{q}</button>
        ))}
      </div>

      {result && <PolicyResult result={result} />}
    </section>
  )
}

function PolicyResult({ result }) {
  if (!result.covered) {
    return <p className="notice warn">The policies and contracts do not cover this question.</p>
  }
  return (
    <div className="policy-answer">
      {result.approval && (
        <div className="row between policy-engine">
          <span className="small">{result.approval.explanation}</span>
          <span className={`level level-${result.approval.level.toLowerCase()}`}>{humanize(result.approval.level)}</span>
        </div>
      )}
      {result.answer ? (
        <p className="answer">
          {result.answer} <span className="badge badge-llm" title="Written by the LLM from the cited sections">LLM</span>
        </p>
      ) : (
        <p className="muted small">{result.note}</p>
      )}
      <ol className="citations">
        {result.citations.map((c) => (
          <li key={`${c.slug}#${c.section}`}>
            <div className="row between">
              <strong className="small">{c.title} · {c.section}</strong>
              {c.similarity != null && (
                <span className="muted small" title="Cosine similarity to the question">{c.similarity.toFixed(2)}</span>
              )}
            </div>
            <div className="small cite-text">{c.text}</div>
          </li>
        ))}
      </ol>
    </div>
  )
}
