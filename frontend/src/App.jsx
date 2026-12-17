import { useCallback, useEffect, useRef, useState } from 'react'
import { api, setToken } from './api.js'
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
  const [users, setUsers] = useState([])
  const [actor, setActor] = useState(null) // { name, role, token }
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

  // Demo users come from the server (only while demo tokens are configured). Start as the requester.
  useEffect(() => {
    api.demoUsers()
      .then((list) => {
        setUsers(list)
        const first = list.find((u) => u.role === 'REQUESTER') ?? list[0]
        if (first) {
          setToken(first.token)
          setActor(first)
        }
      })
      .catch((e) => toast(`Could not load demo users: ${e.message}`, 'error'))
  }, [toast])

  useEffect(() => {
    if (actor) refresh()
  }, [actor, refresh])

  const switchUser = (name) => {
    const u = users.find((x) => x.name === name)
    setToken(u.token)
    setActor(u)
  }

  const onAction = async (request, action, label) => {
    setBusyId(request.id)
    try {
      await api.action(request.id, action, { expectedVersion: request.version })
      toast(`#${request.id}: ${label} done by ${actor.name}`, 'success')
    } catch (e) {
      if (e.status === 403) {
        toast(`Not allowed: ${e.message}`, 'warn')
      } else if (e.status === 409 && e.problem?.type?.endsWith('/stale-version')) {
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
          <label className="inline" title="Each demo user has a bearer token; the server decides the role from it">
            <span className="muted small">Acting as</span>
            <select value={actor?.name ?? ''} onChange={(e) => switchUser(e.target.value)} disabled={!users.length}>
              {users.map((u) => (
                <option key={u.name} value={u.name}>{u.name} · {u.role.toLowerCase()}</option>
              ))}
            </select>
          </label>
          <a className="btn ghost small" href="/swagger-ui.html" target="_blank" rel="noreferrer">API docs</a>
        </div>
      </header>

      <main className="layout">
        <IntakePanel
          toast={toast}
          actor={actor}
          onCreated={(id) => {
            refresh()
            setSelectedId(id)
          }}
        />
        <div className="right">
          <AnalyticsCard data={analytics} />
          {actor && <PolicyPanel toast={toast} key={actor.name} />}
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
