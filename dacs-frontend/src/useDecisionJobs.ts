import { useCallback, useEffect, useRef, useState } from 'react'
import { requestJson } from './api'
import type { SavedStatus } from './recommendations'

export type DecisionJob = {
  id: string; status: string; total: number; processed: number; saved: number; skipped: number
  failedIds: string[]; error: string | null; recommendationIds: string[]; decision: SavedStatus
}

export function useDecisionJobs(base: string) {
  const [jobs, setJobs] = useState<DecisionJob[]>([])
  const current = useRef<DecisionJob[]>([])
  const [error, setError] = useState<unknown>()
  const [revision, setRevision] = useState(0)
  const refresh = useCallback(() => setRevision(value => value + 1), [])
  const register = useCallback((job: DecisionJob) => {
    current.current = [job, ...current.current.filter(item => item.id !== job.id)]
    setJobs(current.current)
    refresh()
  }, [refresh])
  useEffect(() => {
    const controller = new AbortController()
    let timer: ReturnType<typeof setTimeout>
    async function poll() {
      let active = current.current.some(job => job.status === 'RUNNING')
      try {
        const received = await requestJson<DecisionJob[]>(base + '/bulk-jobs', { signal: controller.signal })
        // A completed older task can disappear from the recent history window.
        // Resolve it explicitly instead of retaining RUNNING forever.
        const missing = current.current.filter(job => job.status === 'RUNNING' && !received.some(item => item.id === job.id))
        const recovered = await Promise.all(missing.map(job => requestJson<DecisionJob>(base + '/bulk-jobs/' + encodeURIComponent(job.id), { signal: controller.signal })))
        if (controller.signal.aborted) return
        current.current = [...received, ...recovered]
        active = current.current.some(job => job.status === 'RUNNING')
        setJobs(current.current); setError(undefined)
      } catch (failure) {
        if (controller.signal.aborted) return
        setError(failure)
      }
      // Start the next request after this one finishes, including slow responses.
      timer = setTimeout(() => void poll(), active ? 1000 : 5000)
    }
    void poll()
    return () => { controller.abort(); clearTimeout(timer) }
  }, [base, revision])
  return { jobs, error, refresh, register }
}
