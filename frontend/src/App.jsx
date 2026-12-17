import { useCallback, useEffect, useRef, useState } from 'react'
import { api } from './api.js'
import IntakePanel from './components/IntakePanel.jsx'
import RequestsBoard from './components/RequestsBoard.jsx'
import DetailDrawer from './components/DetailDrawer.jsx'
import AnalyticsCard from './components/AnalyticsCard.jsx'
import PolicyPanel from './components/PolicyPanel.jsx'

export default function App() {
  const [requests, setRequests] = useState([])
  const [analytics, setAnalytics] = useState(null)
  const [selectedId, setSelectedId] = useState(null)
  const [busyId, setBusyId] = useState(null)
  const [actor, setActor] = useState('manager.priya')
  const [toasts, setToasts] = useState([])
  const toastSeq = useRef(0)

  const toast = useCallback((message, kind = 'info') => {
    const id = ++toastSeq.current
    setToasts((t) => [...t, { id, message, kind }])
    setTimeout(() => setToasts((t) => t.filter((x) => x.id !== id)), 4500)
  }, [])

  // No polling or refetch-on-focus: a second tab keeps its (possibly stale) version until the
  // user refreshes, which is exactly what the optimistic-locking demo needs.
  const refresh = useCallback(async () => {
    try {
      const [list, summary] = await Promise.all([api.list(), api.analytics()])
      setRequests(list)
      setAnalytics(summary)
    } catch (e) {
      toast(`Could not reach the API: ${e.message}`, 'error')
    }
  }, [toast])

  useEffect(() => {
    refresh()
  }, [refresh])

  const onAction = async (request, action, label) => {
    setBusyId(request.id)
    try {
      await api.action(request.id, action, { actor, expectedVersion: request.version })
      toast(`#${request.id}: ${label} done`, 'success')
    } catch (e) {
      if (e.status === 409 && e.problem?.type?.endsWith('/stale-version')) {
        toast(`#${request.id} was updated by someone else. Refreshed; check it and try again.`, 'warn')
      } else if (e.status === 409) {
        toast(`#${request.id}: ${e.message}`, 'warn')
      } else {
        toast(e.message, 'error')
      }
    } finally {
      setBusyId(null)
      refresh()
    }
  }

  const selected = requests.find((r) => r.id === selectedId) ?? null

  return (
    <div className="app">
      <header className="topbar">
        <div className="brand">
          <span className="logo">IQ</span>
          <div>
            <h1>ProcureIQ</h1>
            <span className="muted small">AI procurement intake copilot</span>
          </div>
        </div>
        <div className="topbar-right">
          <label className="inline">
            <span className="muted small">Acting as</span>
            <input value={actor} onChange={(e) => setActor(e.target.value)} />
          </label>
          <a className="btn ghost small" href="/swagger-ui.html" target="_blank" rel="noreferrer">API docs</a>
        </div>
      </header>

      <main className="layout">
        <IntakePanel
          toast={toast}
          onCreated={(id) => {
            refresh()
            setSelectedId(id)
          }}
        />
        <div className="right">
          <AnalyticsCard data={analytics} />
          <PolicyPanel toast={toast} />
          <RequestsBoard
            requests={requests}
            onAction={onAction}
            onSelect={setSelectedId}
            onRefresh={refresh}
            busyId={busyId}
            selectedId={selectedId}
          />
        </div>
      </main>

      <DetailDrawer request={selected} onClose={() => setSelectedId(null)} />

      <div className="toasts" aria-live="polite">
        {toasts.map((t) => (
          <div key={t.id} className={`toast toast-${t.kind}`}>{t.message}</div>
        ))}
      </div>
    </div>
  )
}
