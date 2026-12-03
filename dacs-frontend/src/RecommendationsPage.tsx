import { DialogClose } from './DialogControls'
import { PolicyEventEvidence, retentionLabel } from './retention'
import { piiStatusLabel } from './pii'
import { Select } from './Select'
import { systemText } from './systemText'
import { t, locale } from './i18n'
import { useEffect, useId, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { ArrowRight, MessageSquare, RefreshCw } from 'lucide-react'
import { PageHeading } from './PageHeading'
import { useNotify } from './Notifications'
import { useConfirm } from './ConfirmDialog'
import { useDecisionJobs } from './useDecisionJobs'
import type { DecisionJob } from './useDecisionJobs'
import { ApiError, requestJson } from './api'
import { ArchiveButton, ConnectionPicker, Paging, RunPicker, Status, latestCompleted, collected, date, runLabels, url, useQuery } from './ResultsPages'
import type { Connection, RunStatus } from './ResultsPages'
import {
  checkLabels, confidenceLabels, displayError, eligibilityLabels, evidenceLabels, findingLabels,
  formatBytes, formatNumber, formatScore, recommendationTypes, restrictionLabels, retentionLabels, signalLabels, statusLabels, usageLabels,
} from './recommendations'
import type {
  DecisionInput, Recommendation, RecommendationDetail, RecommendationObject, RecommendationPage,
  RecommendationStatus, SavedStatus, Sort,
} from './recommendations'

const PAGE_SIZE = 25
const statuses = Object.keys(statusLabels) as RecommendationStatus[]
const actionLabels = { get APPROVED() { return t("Согласиться") }, get REJECTED() { return t("Отклонить") }, get POSTPONED() { return t("Отложить") } }
const savedMessages = { get APPROVED() { return t("Согласие с предложением сохранено") }, get REJECTED() { return t("Рекомендация отклонена") }, get POSTPONED() { return t("Рекомендация отложена") } }

export function RecommendationsPage({ items, implId, runId, onImpl, onRun, onGraph, onDiscuss }:  {
  items: Connection[]; implId: string; runId: string; onImpl: (id: string) => void; onRun: (id: string) => void;
  onDiscuss: (impl: string, run: string) => void
  onGraph: (path: string, runId: string) => void
}) {
  const latest = useQuery(implId && !runId ? '/api/collect/' + encodeURIComponent(implId) + '/runs' : '', latestCompleted)
  const selected = useQuery<RunStatus>(runId ? collected(runId) : '')
  const run = runId ? selected.data : latest.data
  const pending = run?.status === 'QUEUED' || run?.status === 'RUNNING'
  useEffect(() => {
    if (!pending) return
    const timer = window.setInterval(selected.refresh, 3000)
    return () => window.clearInterval(timer)
  }, [pending, selected.refresh])
  const runQuery = runId ? selected : latest

  function showLatest() {
    if (runId) onRun('')
    else latest.refresh()
  }

  return <>
    <PageHeading title={t("Рекомендации")} description={t("Проверяйте предложения по оптимизации хранения и принимайте решения по файлам.")} action={run?.status === 'COMPLETED' && <button className="button button-light discuss-agent" type="button" onClick={() => onDiscuss(implId, run.requestId)}><MessageSquare size={17} /> {t(" Обсудить результаты")}</button>} />
    <section className="panel results-panel">
      <div className="results-toolbar">
        <ConnectionPicker items={items} value={implId} onChange={onImpl} />
        <RunPicker key={implId} implId={implId} value={runId} onChange={onRun} completedOnly latestByDefault
          selectedLabel={t("Выбранный сбор")} onRefresh={runQuery.refresh} formatError={displayError} />
      </div>
      <Status {...runQuery} loading={runQuery.loading && !run}
        error={displayError(runQuery.error, t("Не удалось получить сведения о сборе."))}
        empty={!implId ? t("Выберите подключение.") : latest.data === null ? t("У подключения пока нет завершённых сборов.") : undefined} />
      {run && <p className="results-run-state" role="status">
        {runLabels[run.status]} {t(" · файлов: ")}{formatNumber(run.processed)}
        {run.status === 'FAILED' && t(" · Сбор не завершён. Рекомендации доступны по успешным сборам.")}
      </p>}
      {runId && run?.status !== 'COMPLETED' && <button className="text-action" type="button" onClick={showLatest}>
        {t(" Показать последний завершённый сбор ")}</button>}
    </section>
    {run?.status === 'COMPLETED' && <RecommendationQueue key={JSON.stringify([implId, run.requestId])}
      implId={implId} runId={run.requestId} onLatest={showLatest} onGraph={path => onGraph(path, run.requestId)} />}
  </>
}

function RecommendationQueue({ implId, runId, onLatest, onGraph }: {
  implId: string; runId: string; onLatest: () => void; onGraph: (path: string) => void
}) {
  const confirm = useConfirm()
  const notify = useNotify()
  const storageKey = 'dacs-recommendation-selection:' + implId + ':' + runId
  const [restored] = useState(() => {
    try { return JSON.parse(sessionStorage.getItem(storageKey) ?? '{}') as { ids?: string[]; status?: RecommendationStatus; type?: string; sort?: Sort; offset?: number; info?: Record<string, { count: number; title: string }> } }
    catch { return {} }
  })
  const [bulkScope, setBulkScope] = useState('selected')
  const [bulkAction, setBulkAction] = useState<SavedStatus>('APPROVED')
  const [checked, setChecked] = useState<Set<string>>(() => new Set(restored.ids ?? []))
  const [selectionInfo, setSelectionInfo] = useState(restored.info ?? {})
  const [pendingRequests, setPendingRequests] = useState<Map<string, Set<string>>>(new Map())
  const requests = useRef(new Map<string, Set<string>>())
  const [bulkSubmitting, setBulkSubmitting] = useState(false)
  const [pendingAll, setPendingAll] = useState<{ status: RecommendationStatus; type: string } | null>(null)
  const observedJobs = useRef(new Set<string>())
  const notifiedJobs = useRef(new Set<string>())
  const [status, setStatus] = useState<RecommendationStatus>(restored.status && statuses.includes(restored.status) ? restored.status : 'PENDING')
  const currentStatus = useRef(status)
  currentStatus.current = status
  const [type, setType] = useState(restored.type ?? '')
  const [temporaryOnly, setTemporaryOnly] = useState(false)
  const [sort, setSort] = useState<Sort>(restored.sort === 'SAVINGS' ? 'SAVINGS' : 'SIGNIFICANCE')
  const [offset, setOffset] = useState(Math.max(0, Number(restored.offset) || 0))
  useEffect(() => {
    try { sessionStorage.setItem(storageKey, JSON.stringify({ ids: [...checked], info: selectionInfo, status, type, sort, offset })) } catch { /* Keep the current selection when storage is unavailable. */ }
  }, [checked, selectionInfo, status, type, sort, offset, storageKey])
  const [selected, setSelected] = useState('')
  const currentSelection = useRef(selected)
  currentSelection.current = selected
  const [action, setAction] = useState<SavedStatus | null>(null)
  const [mutationError, setMutationError] = useState<unknown>()
  const base = collected(runId) + '/recommendations'
  const list = useQuery<RecommendationPage>(url(base, { type: type || null, status, sort, offset, limit: PAGE_SIZE,
    finding: temporaryOnly ? 'TEMPORARY_WITHOUT_HISTORY' : null }))
  const jobHistory = useDecisionJobs(base)
  const activeJobs = jobHistory.jobs.filter(job => job.status === 'RUNNING')
  const activeIds = new Set(activeJobs.flatMap(job => job.recommendationIds ?? []))
  const pendingAllIds = pendingAll ? (list.data?.items ?? []).filter(card => card.status === pendingAll.status && (!pendingAll.type || card.type === pendingAll.type)).map(card => card.id) : []
  const busyIds = new Set([...activeIds, ...pendingAllIds, ...[...pendingRequests.values()].flatMap(ids => [...ids])])
  const activeKey = [...activeIds].sort().join(',')
  const availableChecked = [...checked].filter(id => !busyIds.has(id))
  const preparingJob = pendingRequests.size > 0
  const saving = Boolean(selected && busyIds.has(selected))
  const listBlocked = list.loading && (!list.data || list.changingPage)
  const [invalidation, setInvalidation] = useState(0)
  const appliedInvalidation = useRef(0)
  useEffect(() => {
    if (invalidation !== appliedInvalidation.current && !list.loading) {
      appliedInvalidation.current = invalidation
      list.refresh()
    }
  }, [invalidation, list.loading, list.refresh])
  useEffect(() => {
    setChecked(current => {
      if (![...current].some(id => activeIds.has(id))) return current
      return new Set([...current].filter(id => !activeIds.has(id)))
    })
  }, [activeKey])
  const detailPath = selected ? base + '/' + encodeURIComponent(selected) : ''
  const detail = useQuery<RecommendationDetail>(detailPath)
  const detailId = useId()
  const detailPanel = useRef<HTMLDialogElement>(null)
  const cards = (list.data?.items ?? []).filter(card => card.type !== 'KEEP')
  const selectableCards = cards.filter(card => !busyIds.has(card.id))
  const filteredTotal = list.data ? (type ? list.data.summary.byType[type] ?? 0 : list.data.summary.total) : 0
  useEffect(() => {
    setSelectionInfo(current => {
      const next = Object.fromEntries(Object.entries(current).filter(([id]) => checked.has(id)))
      for (const card of list.data?.items ?? []) if (checked.has(card.id)) next[card.id] = { count: card.objectCount, title: card.title }
      return next
    })
  }, [checked, list.data])
  const writable = list.data?.decisionsWritable === true && !list.error
  const currentDetail = detail.loading || detail.error ? undefined : detail.data
  useEffect(() => {
    if (!writable || !restored.ids?.length) return
    const controller = new AbortController()
    const original = new Set(restored.ids)
    const queue = currentStatus.current
    requestJson<{ ids: string[] }>(base + '/selection', { method: 'POST', signal: controller.signal,
      body: JSON.stringify({ ids: [...original], status: queue }) }).then(result => {
      if (controller.signal.aborted || currentStatus.current !== queue) return
      const valid = new Set(result.ids)
      setChecked(current => new Set([...current].filter(id => !original.has(id) || valid.has(id))))
    }).catch(() => { /* Keep the selection on a network error; the server validates it again on submission. */ })
    return () => controller.abort()
  }, [base, writable, restored])

  useEffect(() => {
    let changed = false
    for (const job of jobHistory.jobs) {
      if (job.status === 'RUNNING') { observedJobs.current.add(job.id); continue }
      if (notifiedJobs.current.has(job.id)) continue
      notifiedJobs.current.add(job.id)
      changed = true
      if ((job.recommendationIds ?? []).includes(selected)) detail.refresh()
      if (!observedJobs.current.has(job.id)) continue
      const warning = job.status !== 'COMPLETED' || job.failedIds.length > 0 || job.skipped > 0
      const message = job.total === 1 && job.saved === 1 ? savedMessages[job.decision]
        : `${t('Обработка завершена')}. ${t('Сохранено:')} ${job.saved} · ${t('Пропущено:')} ${job.skipped} · ${t('Ошибок:')} ${job.failedIds.length}`
      notify(job.error || message, warning ? 'warning' : 'success')
    }
    if (changed) setInvalidation(value => value + 1)
  }, [jobHistory.jobs, selected, detail.refresh, notify])

  function beginRequest(ids: string[]) {
    const token = crypto.randomUUID()
    requests.current.set(token, new Set(ids)); setPendingRequests(new Map(requests.current))
    return token
  }
  function endRequest(token: string) {
    requests.current.delete(token); setPendingRequests(new Map(requests.current))
  }
  function isBusy(id: string) {
    return busyIds.has(id) || [...requests.current.values()].some(ids => ids.has(id))
  }
  function registerJob(job: DecisionJob) {
    observedJobs.current.add(job.id)
    jobHistory.register(job)
    const submitted = new Set(job.recommendationIds ?? [])
    setChecked(current => new Set([...current].filter(id => !submitted.has(id))))
  }
  function reportFailure(error: unknown, fallback?: string) {
    const message = displayError(error, fallback)
    if (!currentSelection.current) setMutationError(message)
    else notify(message instanceof Error ? message.message : t('Не удалось сохранить решение. Повторите запрос.'), 'error')
  }

  useEffect(() => {
    if (offset > 0 && !list.loading && !list.error && list.data?.items.length === 0) {
      setOffset(Math.max(0, offset - PAGE_SIZE))
    }
  }, [offset, list.loading, list.error, list.data])

  useEffect(() => {
    const dialog = detailPanel.current
    if (!selected || !dialog) return
    if (action) dialog.close()
    else if (!dialog.open) dialog.showModal()
  }, [selected, action])

  function resetView() {
    setOffset(0)
    setSelected('')
    setAction(null)
    setMutationError(undefined)
  }

  function open(id: string, intent: SavedStatus | null = null) {
    if (intent && isBusy(id)) return
    setMutationError(undefined)
    if (id === selected) {
      detailPanel.current?.scrollIntoView({ block: 'nearest' })
      detailPanel.current?.focus({ preventScroll: true })
      if (intent) detail.refresh()
    }
    setSelected(id)
    setAction(intent)
  }

  function reload() {
    list.refresh()
    detail.refresh()
  }

  async function save(input: DecisionInput) {
    if (!currentDetail || !writable || isBusy(currentDetail.recommendation.id)) return
    if (input.status === 'APPROVED' && currentDetail.recommendation.canApprove !== true) return
    const snapshot = currentDetail
    const token = beginRequest([snapshot.recommendation.id])
    setSelected(''); setAction(null); setMutationError(undefined)
    try {
      const job = await requestJson<DecisionJob>(base + '/bulk-jobs', { method: 'POST', body: JSON.stringify({ ids: [snapshot.recommendation.id], all: false, type: null, queueStatus: snapshot.recommendation.status, decision: input.status, comment: input.comment, postponedUntil: input.postponedUntil, basisFingerprint: snapshot.basisFingerprint }) })
      registerJob(job)
    } catch (failure) {
      reportFailure(failure, t('Не удалось сохранить решение. Повторите запрос.'))
      jobHistory.refresh()
      if (failure instanceof ApiError && failure.status === 409) setInvalidation(value => value + 1)
    } finally { endRequest(token) }
  }

  async function decideMany(action: SavedStatus, all: boolean) {
    if (!writable || listBlocked || bulkSubmitting) return
    const ids = [...checked].filter(id => !isBusy(id))
    if (!(all ? filteredTotal : ids.length)) return
    const label = action === 'APPROVED' ? t('Принять предложения') : action === 'REJECTED' ? t('Отклонить предложения') : t('Отложить на 7 дней')
    const question = all ? t('Применить решение ко всем доступным рекомендациям выбранного фильтра? Уже обрабатываемые рекомендации будут пропущены.')
      : `${label}: ${ids.length}.`
    if (!await confirm(question + ' ' + t('Сохраняется только решение. Файловые операции выполняются отдельно.'), label)) return
    const token = beginRequest(all ? selectableCards.map(card => card.id) : ids)
    if (all) setPendingAll({ status, type })
    setBulkSubmitting(true); setMutationError(undefined)
    try {
      const job = await requestJson<DecisionJob>(base + '/bulk-jobs', { method: 'POST', body: JSON.stringify({ ids: all ? [] : ids, all, type: type || null, queueStatus: status, decision: action }) })
      registerJob(job)
    } catch (error) {
      reportFailure(error)
      jobHistory.refresh()
      if (error instanceof ApiError && error.status === 409) {
        setInvalidation(value => value + 1)
        if (!all) {
          try {
            const valid = await requestJson<{ ids: string[] }>(base + '/selection', { method: 'POST', body: JSON.stringify({ ids, status }) })
            const submitted = new Set(ids), available = new Set(valid.ids)
            if (currentStatus.current === status) setChecked(current => new Set([...current].filter(id => !submitted.has(id) || available.has(id))))
          } catch { /* Leave a recoverable selection when the service is unavailable. */ }
        }
      }
    } finally { endRequest(token); setBulkSubmitting(false); if (all) setPendingAll(null) }
  }

  if (list.data && !list.data.summary.volumeUncertainty) {
    return <section className="panel results-panel">
      <Status loading={false} error={new Error(t("Для этой страницы нужна обновлённая версия сервиса рекомендаций."))}
        refresh={list.refresh} />
    </section>
  }

  return <>
    {list.data?.decisionsWritable === false && <div className="action-feedback" role="status">
      <span>{t("Выбран исторический сбор. Принимать решения можно только по последнему завершённому сбору.")}</span>
      <button className="text-action" type="button" onClick={onLatest}>{t("Открыть актуальный сбор")}</button>
    </div>}
    {list.data && <QueueSummary data={list.data} status={status} />}
    <section className="panel results-panel recommendation-queue" aria-label={t("Очередь рекомендаций")}>
      <div className="recommendation-statuses" role="group" aria-label={t("Статус рекомендаций")}>
        {statuses.map(value => <button className={'button ' + (status === value ? 'button-dark' : 'button-light')}
          key={value} type="button" aria-pressed={status === value} disabled={listBlocked} onClick={() => {
            if (value !== status) { setChecked(new Set()); setStatus(value); resetView() }
          }}>
          {statusLabels[value]} {list.data && <span>{formatNumber(list.data.byStatus[value])}</span>}
        </button>)}
      </div>
      <div className="results-toolbar recommendation-filters">
        <label className="results-field">{t("Тип рекомендации ")}<select value={type} disabled={listBlocked} onChange={event => { setType(event.target.value); setTemporaryOnly(false); resetView() }}>
            <option value="">{t("Все типы")}</option>
            {Object.entries(recommendationTypes).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
          </select>
        </label>
        <label className="results-field">{t("Сортировка ")}<Select value={sort} disabled={listBlocked} onChange={event => { setSort(event.target.value as Sort); resetView() }}>
            <option value="SIGNIFICANCE">{t("По значимости")}</option>
            <option value="SAVINGS">{t("По потенциальной экономии")}</option>
          </Select>
        </label>
        <button className="button button-light" type="button" disabled={listBlocked} onClick={reload}>
          <RefreshCw size={14} /> {t(" Обновить ")}</button>
        <button className={'button ' + (temporaryOnly ? 'button-dark' : 'button-light')} type="button" aria-pressed={temporaryOnly} disabled={listBlocked}
          onClick={() => { setTemporaryOnly(!temporaryOnly); setType(''); setBulkScope('selected'); setChecked(new Set()); resetView() }}>
          {t('Временные файлы без истории')}</button>
      </div>
      {list.data && <p className="filtered-count" role="status">{t("Найдено по фильтру: ")}<strong>{(type ? list.data.summary.byType[type as keyof typeof list.data.summary.byType] ?? 0 : list.data.summary.total).toLocaleString(locale())}</strong> {t(" · на странице: ")}{cards.length}</p>}
      <Status {...list} error={displayError(list.error)} empty={list.data && cards.length === 0
        ? type ? t("Нет рекомендаций выбранного типа в этой очереди.") : t("В этой очереди нет рекомендаций.")
        : undefined} />
      {checked.size > 0 && <aside className="selection-summary" aria-label={t("Выбранные рекомендации")} role="status"><div><strong>{t("Выбрано рекомендаций:")} {checked.size}</strong><span>{t("Файлов в группах:")} {Object.values(selectionInfo).reduce((sum, item) => sum + item.count, 0)} · {statusLabels[status]}</span></div><button className="button button-light" disabled={listBlocked} onClick={() => setChecked(new Set())}>{t("Снять выделение")}</button></aside>}
      <div className="recommendation-toolbar-row">
      {writable && ((list.data?.summary.total ?? 0) > 1 || checked.size > 0) && <section className="bulk-decisions" aria-label={t("Групповые решения")}>
        <label className="checkbox-label"><input type="checkbox" aria-label={t("Выбрать все рекомендации на странице")} ref={element => { if (element) element.indeterminate = selectableCards.some(card => checked.has(card.id)) && !selectableCards.every(card => checked.has(card.id)) }} disabled={listBlocked} checked={selectableCards.length > 0 && selectableCards.every(card => checked.has(card.id))}
          onChange={event => setChecked(current => { const next = new Set(current); selectableCards.forEach(card => event.target.checked ? next.add(card.id) : next.delete(card.id)); return next })} />{t("Вся страница")}</label>
        <div className="bulk-controls">
          <label><span className="sr-only">{t("Область решения")}</span><Select aria-label={t("Область решения")} value={bulkScope} disabled={listBlocked} onChange={event => setBulkScope(event.target.value)}><option value="selected">{t("Выбранные (")}{checked.size})</option><option value="all" disabled={temporaryOnly}>{t("Все по фильтру")}</option></Select></label>
          <label><span className="sr-only">{t("Решение")}</span><Select aria-label={t("Решение")} value={bulkAction} disabled={listBlocked} onChange={event => setBulkAction(event.target.value as SavedStatus)}><option value="APPROVED">{t("Принять")}</option><option value="REJECTED">{t("Отклонить")}</option><option value="POSTPONED">{t("Отложить на 7 дней")}</option></Select></label>
          <button className="button button-dark" disabled={listBlocked || bulkSubmitting || (bulkScope === 'all' && (preparingJob || temporaryOnly)) || (bulkScope === 'selected' && !availableChecked.length)} onClick={() => void decideMany(bulkAction, bulkScope === 'all')}>{bulkSubmitting ? t("Сохранение…") : t("Применить")}</button>
        </div>
      </section>}
      <Paging compact totalPages={Math.max(1, Math.ceil(filteredTotal / PAGE_SIZE))} index={offset / PAGE_SIZE} busy={listBlocked} hasNext={list.data?.nextOffset != null} onPage={page => setOffset(page * PAGE_SIZE)} onBack={() => setOffset(Math.max(0, offset - PAGE_SIZE))} onNext={() => { if (list.data?.nextOffset != null) setOffset(list.data.nextOffset) }} />
      </div>
      {preparingJob && <section className="decision-job-progress" role="status"><div><strong>{t('Подготовка решений')}</strong><span>0%</span></div><progress max={100} value={0} /></section>}
      {activeJobs.length > 0 && <section className="decision-jobs" aria-label={t('Фоновая обработка решений')}>
        <p className="form-help">{t('Задач в обработке:')} {activeJobs.length}. {t('Можно продолжать работу с другими рекомендациями.')}</p>
        <div className="decision-jobs-list">{activeJobs.map(job => <section key={job.id} className="decision-job-progress" aria-live="polite">
          <div><strong>{actionLabels[job.decision] ?? t('Применение решений')}</strong><span>{Math.floor(job.processed * 100 / Math.max(1, job.total))}% · {job.processed} {t('из')} {job.total}</span></div>
          <progress max={job.total || 1} value={job.processed} aria-label={t('Прогресс обработки решений')} />
        </section>)}</div>
      </section>}
      <Status loading={false} error={displayError(jobHistory.error, t('Не удалось обновить состояние обработки. Повторяем подключение.'))} refresh={jobHistory.refresh} />
      {!selected && <Status loading={false} error={mutationError} />}
      <div className="recommendation-list paged-content" aria-busy={list.loading} inert={listBlocked}>
        {cards.map(card => <article className="recommendation-item" key={card.id}>
          <div className="recommendation-item-head">
            {writable && <label className="checkbox-label"><input type="checkbox" disabled={listBlocked || busyIds.has(card.id)} aria-label={t("Выбрать рекомендацию ") + systemText(card.title)}
              checked={checked.has(card.id)} onChange={event => setChecked(current => { const next = new Set(current); if (event.target.checked) next.add(card.id); else next.delete(card.id); return next })} /><span className="sr-only">{t("Выбрать рекомендацию")}</span></label>}
            <div>
              <h3>{systemText(card.title)}</h3>
              <p className="recommendation-muted">{findingLabel(card)} · {objectSummary(card)}</p>
            </div>
            {busyIds.has(card.id) && <span className="result-badge recommendation-processing" role="status">{t('Обрабатывается')}</span>}
            {card.evidence === 'PRELIMINARY' && <span className="recommendation-evidence">{evidenceLabels.PRELIMINARY}</span>}
          </div>
          {list.data?.filePreviews?.[card.id]?.length ? <div className="recommendation-file-preview">
            {list.data.filePreviews[card.id].map(file => <div key={file.path}>
              <strong>{file.path.slice(file.path.lastIndexOf('/') + 1)}</strong>
              <small title={file.path}>{file.path}</small>
              <span>{formatBytes(file.sizeBytes)}{file.modifiedAt ? t(" · изменён ") + date(file.modifiedAt) : ''}{file.role === 'KEEP' ? t(" · сохраняемая копия") : ''}</span>
            </div>)}
            {card.objectCount > list.data.filePreviews[card.id].length && <small>{t("Ещё файлов: ")}{card.objectCount - list.data.filePreviews[card.id].length}{t(". Полный состав — в подробностях.")}</small>}
          </div> : null}
          <p>{systemText(card.explanation)}</p>
          <ExpectedBenefit card={card} compact />
          <p><strong>{t("Следующий шаг:")}</strong> {systemText(card.action)}</p>
          <div className="result-actions">
            <button className="button button-light" type="button" aria-expanded={card.id === selected}
              aria-controls={card.id === selected ? detailId : undefined} disabled={listBlocked} onClick={() => open(card.id)}>
              {t(" Подробнее ")}</button>
            {writable && <DecisionButtons status={card.status} busy={listBlocked || busyIds.has(card.id)}
              approvable={card.canApprove === true} onChoose={value => open(card.id, value)} />}
          </div>
        </article>)}
      </div>
      <Paging compact totalPages={Math.max(1, Math.ceil(filteredTotal / PAGE_SIZE))} index={offset / PAGE_SIZE} busy={listBlocked} hasNext={list.data?.nextOffset != null} onPage={page => setOffset(page * PAGE_SIZE)} onBack={() => setOffset(Math.max(0, offset - PAGE_SIZE))} onNext={() => { if (list.data?.nextOffset != null) setOffset(list.data.nextOffset) }} />
    </section>
    {selected && <dialog className="panel results-panel recommendation-detail" ref={detailPanel} id={detailId}
      aria-label={t("Подробности рекомендации")} onCancel={event => {
        event.preventDefault()
        setSelected(''); setAction(null); setMutationError(undefined)
      }}>
      <div className="panel-header">
        <h2>{t("Подробности рекомендации")}</h2>
        <DialogClose onClose={() => { setSelected(''); setAction(null); setMutationError(undefined) }} />
      </div>
      {!action && <Status loading={false} error={mutationError} />}
      <Status {...detail} error={displayError(detail.error, t("Не удалось загрузить подробности рекомендации."))} />
      {currentDetail && <DetailContent key={selected} detail={currentDetail} implId={implId} writable={writable}
        busy={listBlocked || saving} onGraph={onGraph} onChoose={value => { setMutationError(undefined); setAction(value) }}
        onArchived={() => { notify(t("Архивная копия создана. Исходный файл сохранён.")); reload() }} />}
      {action && detail.error != null && <button className="text-action" type="button" onClick={() => setAction(null)}>
        {t(" Отменить выбор действия ")}</button>}
    </dialog>}
    {action && currentDetail && <DecisionDialog key={selected + action} detail={currentDetail} action={action}
      busy={listBlocked || saving} writable={writable} error={mutationError} onCancel={() => {
        setAction(null); setMutationError(undefined)
      }} onSave={input => void save(input)} />}
  </>
}

function QueueSummary({ data, status }: { data: RecommendationPage; status: RecommendationStatus }) {
  const summary = data.summary
  const metrics = [
    { get label() { return t("Ожидают рассмотрения") }, value: formatNumber(data.byStatus.PENDING) },
    { label: summary.volumeUncertainty.potentialSavings > 0 && summary.potentialSavingsBytes != null
        ? t("Известная условная экономия") : t("Условная экономия"),
      value: formatVolume(summary.potentialSavingsBytes), unknown: summary.volumeUncertainty.potentialSavings },
    { get label() { return t("Рекомендуется к архивированию") }, value: formatVolume(summary.archiveBytes), unknown: summary.volumeUncertainty.archive },
    { get label() { return t("Доступно к освобождению через DACS") }, value: formatVolume(summary.executableSavingsBytes),
      unknown: summary.volumeUncertainty.executableSavings, secondary: true },
  ]
  return <section className="recommendation-summary" aria-label={t("Сводка очереди «") + statusLabels[status] + '»'}>
    <p className="recommendation-muted">{t("Объёмы по всем типам в очереди «")}{statusLabels[status]}»</p>
    <dl className="metrics-grid results-metrics">
      {metrics.map(metric => <div className={'panel result-stat' + (metric.secondary ? ' recommendation-secondary-stat' : '')} key={metric.label}>
        <dt>{metric.label}</dt><dd>{metric.value}</dd>
        {metric.unknown != null && metric.unknown > 0 && <dd className="recommendation-estimate-note">
          {t(" Без оценки: ")}{formatNumber(metric.unknown)} {t(" рекомендаций. ")}</dd>}
      </div>)}
    </dl>
    <p className="recommendation-muted">{t("Условная экономия учитывает рекомендации с доступной оценкой и зависит от проверок перед выполнением.")}</p>
  </section>
}

function DecisionButtons({ status, approvable, busy, onChoose }: {
  status: RecommendationStatus; approvable: boolean; busy: boolean; onChoose: (action: SavedStatus) => void
}) {
  return <>
    {approvable && status !== 'APPROVED' && <button className="button button-dark" type="button"
      disabled={busy} onClick={() => onChoose('APPROVED')}>{t("Согласиться")}</button>}
    {status !== 'REJECTED' && <button className="button button-light" type="button"
      disabled={busy} onClick={() => onChoose('REJECTED')}>{t("Отклонить")}</button>}
    <button className="button button-light" type="button" disabled={busy} onClick={() => onChoose('POSTPONED')}>
      {status === 'POSTPONED' ? t("Изменить срок отсрочки") : t("Отложить")}
    </button>
  </>
}

function DetailContent({ detail, implId, writable, busy, onChoose, onGraph, onArchived }: {
  detail: RecommendationDetail; implId: string; writable: boolean; busy: boolean;
  onChoose: (action: SavedStatus) => void; onGraph: (path: string) => void; onArchived: () => void
}) {
  const card = detail.recommendation
  const decision = detail.decision
  const groups = card.type === 'REMOVE_DUPLICATES' ? [
    { get label() { return t("Предлагается сохранить") }, files: detail.objects.filter(file => file.role === 'KEEP') },
    { get label() { return t("Кандидаты на устранение избыточности") }, files: detail.objects.filter(file => file.role === 'REMOVAL_CANDIDATE') },
  ] : [{ get label() { return t("Файлы") }, files: detail.objects }]
  return <>
    <section className="recommendation-detail-section">
      <h3>{t("Обнаруженная проблема")}</h3>
      <p><strong>{findingLabel(card)}</strong> · {evidenceLabels[card.evidence]}</p>
      <p>{systemText(card.explanation)}</p>
    </section>
    <section className="recommendation-detail-section">
      <h3>{t("Ожидаемая польза")}</h3>
      <ExpectedBenefit card={card} />
    </section>
    <section className="recommendation-detail-section">
      <h3>{t("Что рекомендуется сделать")}</h3>
      <p>{systemText(card.action)}</p>
    </section>
    <section className="recommendation-detail-section">
      <h3>{t("Связанные файлы")}</h3>
      <p className="recommendation-muted">{objectSummary(card)}</p>
      {groups.filter(group => group.files.length > 0).map(group => <section className="recommendation-object-group" key={group.label}>
        {card.type === 'REMOVE_DUPLICATES' && <h4>{group.label} · {formatNumber(group.files.length)}</h4>}
        <ul className="recommendation-linked-files">
          {group.files.map(file => <li key={file.path}>
            <div>
              <strong>{fileName(file.path)}</strong>
              <small>{file.path}</small>
              {file.role === 'KEEP' && <p className="recommendation-muted">{systemText(file.roleReason)}</p>}
            </div>
            <span className="recommendation-muted">{formatBytes(file.sizeBytes)}</span>
            {writable && !busy && card.execution.applicable && card.type === 'ARCHIVE'
              && file.role === 'ARCHIVE_CANDIDATE' && file.eligibility === 'AVAILABLE'
              && <ArchiveButton implId={implId} path={file.path} label={t("Создать архивную копию")}
                onArchived={onArchived} formatError={error => displayError(error, t("Не удалось создать архивную копию."))} />}
          </li>)}
        </ul>
      </section>)}
      {detail.similarities.length > 0 && <details className="recommendation-similarities">
        <summary>{t("Пары с общими фрагментами · ")}{formatNumber(detail.similarities.length)}</summary>
        <ul>{detail.similarities.map(pair => <li key={JSON.stringify([pair.firstPath, pair.secondPath])}>
          {pair.firstPath} ↔ {pair.secondPath}
          <strong>{t("Совпавших фрагментов: ")}{formatNumber(pair.sharedFragments)}</strong>
        </li>)}</ul>
      </details>}
    </section>
    <ExecutionConditions detail={detail} />
    <div className="recommendation-decision">
      <h3>{t("Ваше решение")}</h3>
      <p>{decision ? savedMessages[decision.status] : t("Ожидает решения")}
        {decision && <> · {date(decision.decidedAt)}</>}
      </p>
      {decision?.postponedUntil && <p>{t("Вернётся на рассмотрение ")}{date(decision.postponedUntil)}.</p>}
      {decision?.comment && <p className="recommendation-comment">{decision.comment}</p>}
      {writable && <div className="result-actions">
        <DecisionButtons status={card.status} approvable={card.canApprove === true} busy={busy} onChoose={onChoose} />
      </div>}
    </div>
    <details className="recommendation-technical">
      <summary>{t("Технические сведения")}</summary>
      <dl className="result-details">
        <div><dt>{t("Обоснованность")}</dt><dd>{confidenceLabels[card.confidence]}</dd></div>
        <div><dt>{t("Скор старения S")}</dt><dd>{cardScore(card)}</dd></div>
        <div><dt>{t("Версия оснований решения")}</dt><dd>{formatNumber(detail.basisVersion)}</dd></div>
      </dl>
      {card.execution.checks.includes('GRAPH_INCOMPLETE') &&
        <p className="recommendation-muted">{t("Проверка связей для всего сбора неполная.")}</p>}
      {detail.objects.map(file => <TechnicalObject key={file.path} file={file}
        physical={card.execution.applicable} onGraph={onGraph} />)}
    </details>
  </>
}

function ExecutionConditions({ detail }: { detail: RecommendationDetail }) {
  const { requiredChecks, execution } = detail.recommendation
  const targets = detail.objects.filter(file => file.role === 'REMOVAL_CANDIDATE' || file.role === 'ARCHIVE_CANDIDATE')
  const covered = new Set<string>()
  if (requiredChecks.includes('VERIFY_RETENTION')) covered.add('RETENTION_UNKNOWN')
  if (requiredChecks.includes('VERIFY_DEPENDENCIES')) covered.add('GRAPH_INCOMPLETE')
  if (requiredChecks.includes('RESCAN_DOCUMENTS')) covered.add('RESCAN_REQUIRED')
  const groups = [
    { get title() { return t("Уточнить перед физической операцией") }, codes: execution.checks.filter(code => !covered.has(code)) },
    { get title() { return t("Действующие запреты") }, codes: execution.prohibitions },
    { get title() { return t("Технические ограничения") }, codes: execution.unsupported },
  ].filter(group => group.codes.length > 0)
  if (!requiredChecks.length && !groups.length) return null

  return <section className="recommendation-detail-section recommendation-conditions">
    <h3>{t("Перед выполнением")}</h3>
    {requiredChecks.length > 0 && <ul>
      {requiredChecks.map(code => <li key={code}>{checkLabels[code]}</li>)}
    </ul>}
    {groups.map(group => <div key={group.title}>
      <h4>{group.title}</h4>
      <ul>{[...new Set(group.codes)].map(code => {
        const affected = targets.filter(file => file.restrictions.includes(code)
          || (code === 'RETENTION_DATE_UNVERIFIED' && file.retentionStatus !== 'ACTIVE' && file.restrictions.includes('RETENTION_ACTIVE')))
        return <li key={code}>
          {restrictionLabels[code] ?? t("Требуется уточнить ограничение")}
          {affected.length > 0 && affected.length < targets.length &&
            <DependencyPaths label={t("Затронутые файлы (") + affected.length + t(" из ") + targets.length + ')'}
              paths={affected.map(file => file.path)} />}
        </li>
      })}</ul>
    </div>)}
  </section>
}

function TechnicalObject({ file, physical, onGraph }: {
  file: RecommendationObject; physical: boolean; onGraph: (path: string) => void
}) {
  const constraints = file.constraints
  const usage = file.usage
  const { coverage, linksFound } = file.dependencyAnalysis
  return <details className="result-row recommendation-object">
    <summary><span><strong>{fileName(file.path)}</strong><small>{file.path}</small></span></summary>
    {file.role !== 'KEEP' && <p>{systemText(file.roleReason)}</p>}
    <dl className="result-details">
      {file.sha256 && <div><dt>SHA-256</dt><dd><code>{file.sha256}</code></dd></div>}
      {file.versionTag && <div><dt>{t("Метка версии")}</dt><dd>{file.versionTag}</dd></div>}
      {file.createdAt && <div><dt>{t("Создан")}</dt><dd>{date(file.createdAt)}</dd></div>}
      {file.modifiedAt && <div><dt>{t("Изменён")}</dt><dd>{date(file.modifiedAt)}</dd></div>}
      {usage.lastAuditRead && <div><dt>{t("Последнее чтение по журналу")}</dt><dd>{date(usage.lastAuditRead)}</dd></div>}
      {usage.reportedLastAccess && <div>
        <dt>{file.path.startsWith('file:///')
          ? t("Время доступа по метаданным файловой системы. Источник обращения неизвестен")
          : t("Время доступа по метаданным объекта")}</dt>
        <dd>{date(usage.reportedLastAccess)}</dd>
      </div>}
      <div><dt>{t("История использования")}</dt><dd>{usageLabels[usage.basis] ?? t("Достоверность истории не определена")}</dd></div>
      {usage.auditCoverageStart && <div><dt>{t("Начало покрытия журнала")}</dt><dd>{date(usage.auditCoverageStart)}</dd></div>}
      {usage.auditCoverageEnd && <div><dt>{t("Конец покрытия журнала")}</dt><dd>{date(usage.auditCoverageEnd)}</dd></div>}
      {usage.inactiveDays != null && <div><dt>{t("Наблюдаемый период без чтений")}</dt><dd>{formatNumber(usage.inactiveDays)} {t(" дн.")}</dd></div>}
      <div><dt>ROT B</dt><dd>{formatNumber(file.rotScore)}</dd></div>
      <div><dt>{t("Скор старения S")}</dt><dd>{formatScore(file.agingScore)}</dd></div>
      <div><dt>{t("Персональные данные")}</dt><dd>{piiStatusLabel(file.piiStatus)}</dd></div>
      <div><dt>{t("Политика хранения")}</dt><dd>{retentionLabels[file.retentionStatus]}</dd></div>
      {physical && file.eligibility && <div><dt>{t("Физическое исполнение")}</dt><dd>{eligibilityLabels[file.eligibility]}</dd></div>}
    </dl>
    {file.signals.length > 0 && <ul className="result-signals" aria-label={t("Признаки старения")}>
      {file.signals.map(signal => <li key={signal.rule}>{signalLabels[signal.rule] ?? t("Дополнительный признак")} {t(" · вес ")}{formatNumber(signal.weight)}</li>)}
    </ul>}
    {constraints && constraints.templates.length > 0 && <ul className="result-signals" aria-label={t("Шаблоны хранения")}>
      {constraints.templates.map(template => <li key={template.id}>{template.name} ·
        {retentionLabel(template)}{template.retainUntil && ' · ' + (template.policy ? template.retainUntil.slice(0, 10) : date(template.retainUntil))}
        <PolicyEventEvidence evidence={template.eventEvidence} confirmedYear={template.eventYear} /></li>)}
    </ul>}
    <p className="recommendation-muted">
      {linksFound ? t("Обнаружены связи.") : coverage === 'SCANNED_CONTENT' ? t("В проверенном содержимом связи не найдены.") : ''}
      {coverage === 'LIMITED' && t(" Проверка связей ограничена для этого файла.")}
      {coverage === 'UNKNOWN' && t(" Полнота проверки связей неизвестна.")}
    </p>
    {constraints && <>
      <DependencyPaths label={t("Входящие ссылки")} paths={constraints.referencedBy} />
      <DependencyPaths label={t("Исходящие ссылки")} paths={constraints.references} />
    </>}
    <button className="button button-light" type="button" onClick={() => onGraph(file.path)}>
      {t(" Открыть граф связей ")}<ArrowRight size={14} />
    </button>
  </details>
}

function DependencyPaths({ label, paths }: { label: string; paths: string[] }) {
  if (paths.length === 0) return null
  return <details className="recommendation-similarities">
    <summary>{label} · {formatNumber(paths.length)}</summary>
    <ul>{paths.map(path => <li key={path}>{path}</li>)}</ul>
  </details>
}

function DecisionDialog({ detail, action, busy, writable, error, onCancel, onSave }: {
  detail: RecommendationDetail; action: SavedStatus; busy: boolean; writable: boolean; error: unknown;
  onCancel: () => void; onSave: (input: DecisionInput) => void
}) {
  const dialog = useRef<HTMLDialogElement>(null)
  const heading = useId()
  const [comment, setComment] = useState('')
  const [until, setUntil] = useState('')
  const [validation, setValidation] = useState('')
  const canSubmit = writable && (action !== 'APPROVED' || detail.recommendation.canApprove === true)
  const duplicateCounts = action === 'APPROVED' && detail.recommendation.type === 'REMOVE_DUPLICATES'
    ? { keep: detail.objects.filter(file => file.role === 'KEEP').length,
        remove: detail.objects.filter(file => file.role === 'REMOVAL_CANDIDATE').length }
    : null
  useEffect(() => {
    const element = dialog.current
    if (element && !element.open) element.showModal()
    return () => { if (element?.open) element.close() }
  }, [])

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!canSubmit || busy) return
    const postponed = action === 'POSTPONED' ? new Date(until) : null
    if (postponed && (!Number.isFinite(postponed.getTime()) || postponed.getTime() <= Date.now())) {
      setValidation(t("Выберите дату и время в будущем."))
      return
    }
    setValidation('')
    onSave({ status: action, comment: comment.trim() || null, postponedUntil: postponed ? postponed.toISOString() : null })
  }

  return <dialog className="panel recommendation-dialog" ref={dialog} aria-labelledby={heading} onCancel={event => {
    event.preventDefault()
    onCancel()
  }}>
    <form onSubmit={submit}>
      <div className="dialog-header"><h2 id={heading}>{action === 'APPROVED' ? t("Согласиться с предложением") : actionLabels[action] + t(" рекомендацию")}</h2><DialogClose onClose={onCancel} /></div>
      <p><strong>{systemText(detail.recommendation.title)}</strong></p>
      {action === 'APPROVED' && <>
        <p>{systemText(detail.recommendation.action)}.</p>
        {duplicateCounts
          ? <p>{t("Сохраняемые экземпляры: ")}{formatNumber(duplicateCounts.keep)}{t(". Кандидаты на устранение: ")}{formatNumber(duplicateCounts.remove)}.</p>
          : <p>{t("Связанных объектов: ")}{formatNumber(detail.recommendation.objectCount)}.</p>}
        <p className="recommendation-muted">{t("Сохраняется согласие с предложением. Действия с файлами выполняются отдельно.")}</p>
      </>}
      {action === 'POSTPONED' && <label className="results-field">{t("Дата и время повторного рассмотрения ")}<input type="datetime-local" required min={nextLocalMinute()} value={until} disabled={busy}
          onChange={event => { setUntil(event.target.value); setValidation('') }} />
      </label>}
      {action !== 'APPROVED' && <label className="results-field">{t("Комментарий (необязательно) ")}<textarea value={comment} maxLength={1000} rows={3} disabled={busy} onChange={event => setComment(event.target.value)} />
      </label>}
      {!canSubmit && <p className="action-feedback" role="status">{t("Сохранение решения сейчас недоступно. Обновите рекомендацию.")}</p>}
      <Status loading={false} error={validation ? new Error(validation) : error} />
      <div className="result-actions">
        <button className="button button-light" type="button" onClick={onCancel}>{t("Отмена")}</button>
        <button className="button button-dark" type="submit" disabled={busy || !canSubmit}>
          {busy ? t("Сохранение…") : actionLabels[action]}
        </button>
      </div>
    </form>
  </dialog>
}

function nextLocalMinute() {
  const next = new Date(Math.floor(Date.now() / 60000) * 60000 + 60000)
  return new Date(next.getTime() - next.getTimezoneOffset() * 60000).toISOString().slice(0, 16)
}

function cardScore(card: Recommendation) {
  if (card.objectCount > 1 && card.scoreRange) {
    const { min, max, scoredObjects } = card.scoreRange
    const range = min === max ? formatNumber(min) : formatNumber(min) + '–' + formatNumber(max)
    return range + (scoredObjects < card.objectCount ? t(" · рассчитан для ") + formatNumber(scoredObjects) : '')
  }
  return formatScore(card.agingScore)
}

function formatVolume(value: number | null) {
  return value == null ? t("Не определён") : formatBytes(value)
}

function fileName(path: string) {
  return path.slice(path.lastIndexOf('/') + 1) || path
}

function findingLabel(card: Recommendation) {
  return findingLabels[card.finding] ?? (card.type === 'KEEP' ? t("Оставить без изменений") : recommendationTypes[card.type])
}

function objectSummary(card: Recommendation) {
  const kind = card.finding === 'IDENTICAL_CONTENT' ? t("Идентичных файлов: ") : t("Файлов: ")
  return kind + formatNumber(card.objectCount) + t(" · Общий объём: ") + formatBytes(card.totalBytes)
}

function ExpectedBenefit({ card, compact = false }: { card: Recommendation; compact?: boolean }) {
  if (card.type === 'ARCHIVE') {
    return <>
      <p>{t("Рекомендуется к архивированию: ")}<strong>{formatVolume(card.archiveBytes)}</strong></p>
      {!compact && <p className="recommendation-muted">{t("Архивная копия сохраняет оригинал. Место в исходном хранилище не освобождается.")}</p>}
    </>
  }
  if (card.type === 'REMOVE_DUPLICATES' || card.type === 'DELETE' || card.finding === 'TEMPORARY_WITHOUT_HISTORY') {
    if (compact && card.potentialSavingsBytes == null) return null
    return <>
      <p>{t("Условная экономия: ")}<strong>{card.potentialSavingsBytes == null ? t("Не определена") : formatBytes(card.potentialSavingsBytes)}</strong></p>
      {!compact && <>
        {card.execution.applicable && <p className="recommendation-muted">
          {t(" Доступно к освобождению через DACS: ")}{formatVolume(card.executableSavingsBytes)}
        </p>}
        {card.potentialSavingsBytes != null && card.potentialSavingsBytes > 0 &&
          <p className="recommendation-muted">{t("Оценка зависит от результатов проверок перед устранением копий или файлов.")}</p>}
      </>}
    </>
  }
  if (compact) return null
  return <p>{card.finding === 'SHARED_TEXT_FRAGMENTS'
    ? t("Сравнение поможет определить, какие документы актуальны и что стоит сохранить.")
    : t("Проверка уточнит основания для дальнейшего решения о хранении файлов.")}</p>
}
