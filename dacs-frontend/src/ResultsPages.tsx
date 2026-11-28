import { useCallback, useEffect, useId, useMemo, useRef, useState } from 'react'
import type { FormEvent, PointerEvent as ReactPointerEvent, ReactNode, WheelEvent as ReactWheelEvent } from 'react'
import { Archive, ArrowLeft, ArrowRight, File, Info, Maximize2, RefreshCw, ZoomIn, ZoomOut } from 'lucide-react'
import { ApiError, KEYCLOAK_LOGIN_URL, requestJson, requestVoid } from './api'
import { signalLabels, usageLabels } from './recommendations'
import { centerGraphPoint, graphCoverageMessage, graphEdgesForFilter, layoutGraph, noGraphResultMessage,
  referenceProofLabel, relationLabel, runUnavailableMessage, selectGraphPath, targetMissing, uniqueGraphEdges,
  zoomGraphView } from './dependencyGraph'
import type { GraphEdge, RelationFilter, RelationKind } from './dependencyGraph'

export const S3_SOURCE = 'a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a14'
export const FILE_STORAGE_SOURCE = 'a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a15'

export function supportsCollection(sourceId: string) {
  return sourceId === S3_SOURCE || sourceId === FILE_STORAGE_SOURCE
}
const PAGE_SIZE = 25

export type Connection = { id: string; name: string; sourceId: string }
export type RunStatus = { requestId: string; status: 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'FAILED'; processed: number; error: string | null }
export type RunEntry = RunStatus & { createdAt: string }
export type Page<T> = { items: T[]; nextOffset: number | null }
type Location = { bucket: string; key: string }
type DocumentTemplate = { id: string; name: string; pathContains: string; nameContains: string; contentContains: string; retentionDays: number | null; retentionYears: number | null }
type RelatedDocument = {
  path: string; kind: RelationKind; sharedFragments: number; basis: string; algorithm: string
  similarityPercent: number | null; preferredPath: string | null; preferredReason: string | null; groupSize: number
}
type ReferenceProof = { value: string; kind: 'DOCUMENT_LINK' | 'FILE_MENTION' | 'REFERENCE_SOURCE_UNKNOWN' }
type ReferenceEdge = { fromPath: string; toPath: string; direction: 'INCOMING' | 'OUTGOING'; algorithm: string; evidence: ReferenceProof[] }
type FileFacts = {
  extension: string | null; sizeBytes: number | null; creationTime: string | null; modificationTime: string | null; lastAccessTime: string | null
  owner: { id: string | null; displayName: string | null } | null
  accessRights: { type: string | null; principal: string | null; permission: string | null }[] | null
  accessStatistics: { successfulReads: number | null; lastReadTime: string | null; coverageStart: string | null; coverageEnd: string | null; quality: string | null; qualityReason: string | null } | null
  sha256: string | null; simhash: string | null
}
type AgingAssessment = {
  path: string; u: number | null; b: number; s: number | null; status: string; usageReason: string
  signals: { rule: string; weight: number }[]; preferredPath: string | null; recommendation: string
  responseState: string; piiStatus: string | null
  evidence: { usageBasis: string; auditQuality: string; coverageStart: string | null; coverageEnd: string | null
    lastReadTime: string | null; successfulReads: number | null; usageKnown: boolean; usageReason: string
    rotSignals: { rule: string; weight: number }[]; b: number; s: number | null; status: string
    limitations: string[]; rotEvidenceComplete: boolean; coolingThreshold: number; obsoleteThreshold: number
    trace: { schemaVersion: number; metrics: { metric: string; formulaVersion: string
      inputs: { id: string; value: string | null; source: string; confidence: string; reason: string | null
        observedAt: string | null; validFrom: string | null; validUntil: string | null }[]
      rules: { ruleId: string; applied: boolean; evaluated?: boolean; coefficient: number; explanation: string }[]
      intermediateValues: number[]; result: number | null; classification: string; limitations: string[] }[] } | null } | null
}
type DocumentItem = {
  path: string; templates: { id: string; name: string; retainUntil: string | null; active: boolean }[]
  needsScan: boolean; deleteBlocked: boolean; references: string[]; referencedBy: string[]; related: RelatedDocument[]
  facts: FileFacts | null; aging: AgingAssessment | null; preferredPath: string | null; referenceEdges: ReferenceEdge[]
  relatedTotal: number; relatedNextOffset: number | null; relatedComplete: boolean
}
type DocumentPage = Page<DocumentItem> & { runId: string; complete: boolean }
type ArchiveEntry = { id: string; state: string; createdAt: string; details: { source: Location; destination: Location; sizeBytes: number } }
type ArchivePreview = { source: Location; destination: Location; sizeBytes: number }

export const runLabels = { QUEUED: 'В очереди', RUNNING: 'Выполняется', COMPLETED: 'Завершён', FAILED: 'Ошибка' }
const archiveLabels: Record<string, string> = { ARCHIVED: 'В архиве', RESTORED: 'Восстановлены', PENDING: 'Ожидают завершения', DELETED: 'Удалены' }

export const url = (path: string, params: Record<string, string | number | null> = {}) => {
  const query = new URLSearchParams()
  for (const [key, value] of Object.entries(params)) if (value !== null) query.set(key, String(value))
  return query.size ? path + '?' + query : path
}
const implPath = (id: string) => '/api/impls/' + encodeURIComponent(id) + '/s3'
export const collected = (id: string) => '/api/collect/runs/' + encodeURIComponent(id)
export const date = (value: string) => new Intl.DateTimeFormat('ru', { dateStyle: 'short', timeStyle: 'short' }).format(new Date(value))
const location = (value: Location) => 's3://' + value.bucket + '/' + value.key
const size = (bytes: number | null) => bytes === null ? '—' : new Intl.NumberFormat('ru').format(bytes) + ' Б'

export function useQuery<T>(path: string, load: (path: string, init: RequestInit) => Promise<T> = requestJson<T>) {
  const [revision, setRevision] = useState(0)
  const refresh = useCallback(() => setRevision(value => value + 1), [])
  const [result, setResult] = useState<{ path: string; revision: number; data?: T; error?: unknown }>()
  useEffect(() => {
    if (!path) return
    const controller = new AbortController()
    load(path, { signal: controller.signal }).then(
      data => { if (!controller.signal.aborted) setResult({ path, revision, data }) },
      error => { if (!controller.signal.aborted) setResult({ path, revision, error }) },
    )
    return () => controller.abort()
  }, [load, path, revision])
  const current = result?.path === path ? result : undefined
  return {
    data: current?.data, error: current?.revision === revision ? current.error : undefined,
    loading: Boolean(path && (!current || current.revision !== revision)),
    refresh,
  }
}

export function Status({ loading, error, empty, refresh }: {
  loading: boolean; error?: unknown; empty?: string; refresh?: () => void
}) {
  if (error) return <div className="action-feedback error-feedback" role="alert">
    <span>{error instanceof Error ? error.message : 'Не удалось выполнить запрос.'}</span>
    {error instanceof ApiError && error.kind === 'auth'
      ? <a href={KEYCLOAK_LOGIN_URL}>Войти</a>
      : refresh && <button className="text-action" type="button" onClick={refresh}>Повторить</button>}
  </div>
  if (loading) return <p className="loading-row" role="status">Загрузка…</p>
  return empty ? <p className="empty-note">{empty}</p> : null
}

function Heading({ title, tail }: { title: string; tail: string }) {
  return <div className="page-heading-row"><div><h1>{title} <span>{tail}</span></h1></div></div>
}

export function Paging({ index, busy, hasNext, onBack, onNext }: {
  index: number; busy: boolean; hasNext: boolean; onBack: () => void; onNext: () => void
}) {
  if (!index && !hasNext) return null
  return <div className="results-pagination">
    <button className="button button-light" type="button" onClick={onBack} disabled={busy || !index}><ArrowLeft size={14} /> Назад</button>
    <span>Страница {index + 1}</span>
    <button className="button button-light" type="button" onClick={onNext} disabled={busy || !hasNext}>Далее <ArrowRight size={14} /></button>
  </div>
}

export function ConnectionPicker({ items, value, onChange }: { items: Connection[]; value: string; onChange: (id: string) => void }) {
  return <label className="results-field">Источник данных
    <select value={value} onChange={event => onChange(event.target.value)}>
      <option value="">Выберите подключение</option>
      {items.filter(item => supportsCollection(item.sourceId)).map(item => <option key={item.id} value={item.id}>{item.name}</option>)}
    </select>
  </label>
}

export function RunPicker({ implId, value, onChange, completedOnly = false, latestByDefault = false,
  selectedLabel, onRefresh, formatError }: {
  implId: string; value: string; onChange: (id: string) => void; completedOnly?: boolean; latestByDefault?: boolean
  selectedLabel?: string; onRefresh?: () => void; formatError?: (error: unknown) => unknown
}) {
  const [offset, setOffset] = useState(0)
  const history = useQuery<Page<RunEntry>>(implId ? url('/api/collect/' + encodeURIComponent(implId) + '/runs', { offset, limit: PAGE_SIZE }) : '')
  const entries = (history.data?.items ?? []).filter(run => !completedOnly || run.status === 'COMPLETED')
  const latestRun = history.data?.items[0]
  const runNotice = completedOnly && latestRun?.status === 'RUNNING'
    ? 'Сбор выполняется. Здесь показан последний завершённый результат; обновите список после завершения.'
    : completedOnly && latestRun?.status === 'QUEUED'
      ? 'Новый сбор ожидает запуска. Здесь показан последний завершённый результат.'
    : completedOnly && latestRun?.status === 'FAILED'
        ? `Последний сбор завершился ошибкой${latestRun.error ? ': ' + latestRun.error : ''}.${entries.length ? ' Показан последний завершённый сбор.' : ' Запустите сбор повторно.'}`
        : completedOnly && history.data && !entries.length
          ? 'Нет завершённых сборов. Сначала запустите сбор для этого подключения.' : undefined
  return <div className="results-run-picker">
    <label className="results-field">Сбор
      <select value={value} disabled={!implId} onChange={event => onChange(event.target.value)}>
        <option value="">{latestByDefault ? 'Последний завершённый сбор' : 'Выберите запуск'}</option>
        {value && !entries.some(run => run.requestId === value) && <option value={value}>{selectedLabel ?? value.slice(0, 8)}</option>}
        {entries.map(run => <option key={run.requestId} value={run.requestId}>{date(run.createdAt)} · {runLabels[run.status]} · {run.processed} файлов</option>)}
      </select>
    </label>
    <Status {...history} error={formatError ? formatError(history.error) : history.error}
      empty={implId && history.data && !entries.length ? 'На этой странице нет подходящих запусков.' : undefined} />
    {runNotice && <p className="empty-note" role="status">{runNotice}</p>}
    <Paging index={offset / PAGE_SIZE} busy={history.loading} hasNext={history.data?.nextOffset != null}
      onBack={() => setOffset(offset - PAGE_SIZE)} onNext={() => setOffset(history.data?.nextOffset ?? offset)} />
    {implId && <button type="button" className="text-action" onClick={() => { history.refresh(); onRefresh?.() }}><RefreshCw size={14} /> Обновить запуски</button>}
  </div>
}

export function ResultsPage({ items, implId, runId, onImpl, onRun, onGraph, onTemplates }: {
  items: Connection[]; implId: string; runId: string;
  onImpl: (id: string) => void; onRun: (id: string) => void; onGraph: (path: string) => void; onTemplates: () => void
}) {
  const run = useQuery<RunStatus>(runId ? collected(runId) : '')
  const pending = run.data?.status === 'QUEUED' || run.data?.status === 'RUNNING'
  useEffect(() => {
    if (!pending) return
    const timer = window.setInterval(run.refresh, 3000)
    return () => window.clearInterval(timer)
  }, [pending, run.refresh])

  return <>
    <Heading title="Персональные" tail="данные." />
    <button className="button button-light" type="button" onClick={onTemplates}>Управлять шаблонами <ArrowRight size={14} /></button>
    <section className="panel results-panel">
      <div className="results-toolbar">
        <ConnectionPicker items={items} value={implId} onChange={onImpl} />
        <RunPicker key={implId} implId={implId} value={runId} onChange={onRun} />
      </div>
      <Status {...run} />
      {run.data && <p className="results-run-state" role="status">{runLabels[run.data.status]} · {run.data.processed} файлов{run.data.error ? ' · ' + run.data.error : ''}</p>}
      {!runId && <p className="empty-note">Выберите подключение и запуск, чтобы открыть отчёт.</p>}
    </section>
    {run.data?.status === 'COMPLETED' && <DocumentBrowser key={runId} implId={implId} runId={runId} onGraph={onGraph} />}
  </>
}

const templatesPath = '/api/documents/templates'
const emptyTemplate = { id: '', name: '', pathContains: '', nameContains: '', contentContains: '', retentionDays: 365, retentionYears: null }

export function TemplatesPage() {
  return <><Heading title="Шаблоны" tail="документов." /><TemplateEditor /></>
}

function TemplateEditor() {
  const templates = useQuery<DocumentTemplate[]>(templatesPath)
  const [draft, setDraft] = useState<DocumentTemplate | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<unknown>()
  const inYears = draft?.retentionYears != null

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!draft || busy) return
    setBusy(true); setError(undefined)
    try {
      await requestJson(draft.id ? templatesPath + '/' + draft.id : templatesPath,
        { method: draft.id ? 'PUT' : 'POST', body: JSON.stringify(draft) })
      setDraft(null); templates.refresh()
    } catch (failure) { setError(failure) }
    finally { setBusy(false) }
  }

  async function remove(template: DocumentTemplate) {
    if (!window.confirm(`Удалить шаблон «${template.name}»? Его срок хранения перестанет применяться.`)) return
    setBusy(true); setError(undefined)
    try {
      await requestVoid(templatesPath + '/' + template.id, { method: 'DELETE' })
      if (draft?.id === template.id) setDraft(null)
      templates.refresh()
    } catch (failure) { setError(failure) }
    finally { setBusy(false) }
  }

  return <section className="panel results-panel">
    <div className="panel-header"><h2>Шаблоны документов</h2>
      <button className="button button-light" type="button" disabled={busy} onClick={() => { setError(undefined); setDraft(emptyTemplate) }}>Добавить шаблон</button>
    </div>
    <Status {...templates} empty={templates.data?.length === 0 ? 'Создайте шаблон, чтобы применять срок хранения к подходящим документам.' : undefined} />
    <div className="result-list">{templates.data?.map(template => <div className="document-template-row" key={template.id}>
      <span><strong>{template.name}</strong><small>{template.retentionYears != null ? template.retentionYears + ' г.' : template.retentionDays + ' дн.'} с последнего изменения</small></span>
      <button className="button button-light" type="button" disabled={busy} onClick={() => { setError(undefined); setDraft(template) }}>Изменить</button>
      <button className="button button-light" type="button" disabled={busy} onClick={() => void remove(template)}>Удалить</button>
    </div>)}</div>
    {draft && <form className="document-template-form" onSubmit={save}>
      <div className="impl-field-grid">
        <label className="results-field">Название<input required maxLength={120} value={draft.name} onChange={event => setDraft({ ...draft, name: event.target.value })} /></label>
        <div className="template-duration">
          <label className="results-field">Срок хранения<input required type="number" min={1} max={inYears ? 100 : 36500}
            value={(inYears ? draft.retentionYears : draft.retentionDays) || ''}
            onChange={event => setDraft({ ...draft, [inYears ? 'retentionYears' : 'retentionDays']: Number(event.target.value) })} /></label>
          <label className="results-field">Единица<select value={inYears ? 'years' : 'days'} onChange={event => {
            const useYears = event.target.value === 'years'
            setDraft({ ...draft, retentionDays: useYears ? null : 0, retentionYears: useYears ? 0 : null })
          }}><option value="days">Дни</option><option value="years">Годы</option></select></label>
        </div>
        {([['pathContains', 'Фрагмент пути'], ['nameContains', 'Фрагмент имени'], ['contentContains', 'Фрагмент содержимого']] as const).map(([key, title]) =>
          <label className="results-field" key={key}>{title}<input maxLength={512} value={draft[key]} onChange={event => setDraft({ ...draft, [key]: event.target.value })} /></label>)}
      </div>
      <p className="page-lead">Заполните хотя бы одно условие. Все заполненные условия должны совпасть. После изменения условия по содержимому запустите сбор заново.</p>
      <div className="results-toolbar">
        <button className="button button-dark" disabled={busy || ![draft.pathContains, draft.nameContains, draft.contentContains].some(value => value.trim())}>Сохранить шаблон</button>
        <button className="button button-light" type="button" disabled={busy} onClick={() => { setError(undefined); setDraft(null) }}>Отмена</button>
      </div>
    </form>}
    <Status loading={false} error={error} />
  </section>
}

function DocumentBrowser({ implId, runId, onGraph }: {
  implId: string; runId: string; onGraph?: (path: string) => void
}) {
  const [search, setSearch] = useState('')
  const [mode, setMode] = useState('matched')
  const [offset, setOffset] = useState(0)
  const data = useQuery<DocumentPage>(url('/api/documents/' + encodeURIComponent(implId), {
    run: runId || null, search, mode, offset, limit: PAGE_SIZE,
  }))
  return <section className="panel results-panel">
    <h2>Сопоставление с шаблонами</h2>
    <div className="results-toolbar">
      <label className="results-field">Поиск по пути<input type="search" value={search} onChange={event => { setSearch(event.target.value); setOffset(0) }} /></label>
      <label className="results-field">Показать<select value={mode} onChange={event => { setMode(event.target.value); setOffset(0) }}>
        <option value="matched">Совпадения и ожидающие сбора</option>
        <option value="all">Все документы</option>
      </select></label>
    </div>
    <Status {...data} error={data.error} empty={data.data?.items.length === 0 ? noGraphResultMessage(mode) : undefined} />
    <div className="result-list">{data.data?.items.map(item => <details className="result-row" key={item.path}>
      <summary><span><strong>{item.path.slice(item.path.lastIndexOf('/') + 1)}</strong><small>{item.path}</small></span>
        <span className={'result-badge' + (item.deleteBlocked ? ' attention' : '')}>{item.needsScan ? 'Требуется новый сбор' : item.deleteBlocked ? 'Удаление заблокировано' : item.templates.length ? 'Срок хранения истёк' : 'Без шаблона'}</span>
      </summary>
      {item.templates.map(template => <p key={template.id}>{template.name} · {template.retainUntil ? `хранить до ${date(template.retainUntil)}` : 'дата изменения неизвестна'}</p>)}
      {onGraph && <button className="button button-light" type="button" onClick={() => onGraph(item.path)}>Открыть связи <ArrowRight size={14} /></button>}
    </details>)}</div>
    <Paging index={offset / PAGE_SIZE} busy={data.loading} hasNext={data.data?.nextOffset != null}
      onBack={() => setOffset(offset - PAGE_SIZE)} onNext={() => setOffset(data.data?.nextOffset ?? offset)} />
  </section>
}

function FileDetails({ focus }: { focus: DocumentItem }) {
  const facts = focus.facts
  const aging = focus.aging
  const fileName = focus.path.slice(focus.path.lastIndexOf('/') + 1)
  const extension = facts?.extension ? facts.extension.toUpperCase() : null
  const bytes = facts?.sizeBytes
  const sizeLabel = bytes == null ? 'Нет данных от источника' : new Intl.NumberFormat('ru').format(bytes) + ' Б'
  const ageLabels: Record<string, string> = {
    ACTIVE: 'Активен', COOLING: 'Остывает', OBSOLETE: 'Устарел', INSUFFICIENT_DATA: 'Недостаточно данных',
  }
  const qualityLabels: Record<string, string> = {
    VERIFIED: 'подтверждён', INCOMPLETE: 'неполон', INVALID: 'недостоверен', NOT_PROVIDED: 'не предоставлен',
  }
  const confidenceLabels: Record<string, string> = {
    CONFIRMED: 'подтверждён', INFERRED: 'выведен из данных', MISSING: 'отсутствует',
    INCOMPLETE: 'неполон', INVALID: 'некорректен', CONFLICTING: 'противоречив',
  }
  const limitationLabels: Record<string, string> = {
    OWNER_ACTIVITY_UNKNOWN: 'нет данных об активности владельца',
    MODIFICATION_TIME_UNKNOWN: 'источник не предоставил дату изменения',
    FILE_SIZE_UNKNOWN: 'источник не предоставил размер файла',
    AUDIT_LOG_NOT_PROVIDED: 'журнал обращений не предоставлен',
    AUDIT_QUALITY_NOT_PROVIDED: 'качество журнала не определено',
    AUDIT_COVERAGE_NOT_DECLARED: 'период покрытия журнала не указан',
    AUDIT_LOG_UNAVAILABLE: 'журнал обращений недоступен',
    AUDIT_EVENTS_INVALID: 'журнал содержит некорректные события',
    AUDIT_QUALITY_INCOMPLETE: 'журнал обращений неполон',
    AUDIT_QUALITY_INVALID: 'журнал обращений содержит некорректные события',
    AUDIT_COVERAGE_INVALID: 'период покрытия аудита некорректен',
    AUDIT_COVERAGE_STALE: 'период покрытия аудита устарел',
    AUDIT_READ_COUNT_MISSING: 'в аудите отсутствует счётчик чтений',
    AUDIT_READ_OUTSIDE_COVERAGE: 'время чтения выходит за период аудита',
    AUDIT_READ_STATISTICS_INCONSISTENT: 'счётчик чтений не согласуется с последним чтением',
  }
  const usageLabel = aging ? usageLabels[aging.usageReason] ?? 'Основание оценки не определено' : 'Оценка недоступна'
  const preferred = focus.preferredPath ?? aging?.preferredPath ?? null
  return <section className="graph-file-details" aria-label="Подробности выбранного файла">
    <div className="graph-detail-section">
      <h3>Основная информация</h3>
      <dl className="result-details">
        <div><dt>Файл</dt><dd>{fileName}</dd></div>
        <div><dt>Расположение</dt><dd>{focus.path}</dd></div>
        <div><dt>Формат</dt><dd>{extension ?? 'Нет данных от источника'}</dd></div>
        <div><dt>Размер</dt><dd>{sizeLabel}</dd></div>
        <div><dt>Создан</dt><dd>{facts?.creationTime ? date(facts.creationTime) : 'Нет данных от источника'}</dd></div>
        <div><dt>Изменён</dt><dd>{facts?.modificationTime ? date(facts.modificationTime) : 'Нет данных от источника'}</dd></div>
        <div><dt>Владелец</dt><dd>{facts?.owner?.displayName || facts?.owner?.id || 'Нет данных от источника'}</dd></div>
        <div><dt>Последний доступ</dt><dd>{facts?.lastAccessTime
          ? `${date(facts.lastAccessTime)} · метаданные источника, не журнал обращений`
          : 'Нет данных от источника'}</dd></div>
      </dl>
      <details className="graph-technical-details"><summary>Права доступа и технические данные</summary>
        {facts?.sha256 && <p>SHA‑256: <code>{facts.sha256}</code></p>}
        {facts?.simhash && <p>SimHash: <code>{facts.simhash}</code> · в графе не используется для оценки процента сходства.</p>}
        {facts?.accessRights == null
          ? <p>Права доступа не предоставлены источником.</p>
          : facts.accessRights.length === 0 ? <p>Источник вернул пустой список прав.</p>
            : <ul>{facts.accessRights.map((grant, index) => <li key={`${grant.principal}-${index}`}>
              {[grant.type, grant.principal, grant.permission].filter(Boolean).join(' · ') || 'Право без описания'}
            </li>)}</ul>}
      </details>
    </div>
    <div className="graph-detail-section">
      <h3>Оценка состояния</h3>
      {aging ? <>
        <p><span className="result-badge">{ageLabels[aging.status] ?? aging.status}</span>
          {' · '}Скор старения S: {aging.s == null ? 'не рассчитан' : aging.s.toLocaleString('ru', { maximumFractionDigits: 1 })}
        </p>
        <p className="recommendation-muted">{usageLabel}. Качество аудита: {qualityLabels[aging.evidence?.auditQuality ?? facts?.accessStatistics?.quality ?? 'NOT_PROVIDED'] ?? 'не определено'}.
          {!aging.evidence?.usageKnown && ' U и S не рассчитаны, потому что данных недостаточно.'}
          {aging.evidence?.usageKnown && !aging.evidence.rotEvidenceComplete && ' ROT B рассчитан по подтверждённым сигналам; часть исходных признаков отсутствует.'}</p>
        <dl className="result-details">
          <div><dt>Использование U</dt><dd>{aging.u == null ? 'Нет данных' : aging.u.toLocaleString('ru', { maximumFractionDigits: 2 })}</dd></div>
          <div><dt>ROT B</dt><dd>{aging.b.toLocaleString('ru', { maximumFractionDigits: 2 })}{aging.evidence && !aging.evidence.rotEvidenceComplete ? ' · по доступным признакам' : ''}</dd></div>
          {facts?.accessStatistics?.successfulReads != null && <div><dt>Чтения по журналу</dt><dd>
            {new Intl.NumberFormat('ru').format(facts.accessStatistics.successfulReads)}
            {facts.accessStatistics.coverageStart && facts.accessStatistics.coverageEnd
              ? ` · ${date(facts.accessStatistics.coverageStart)} — ${date(facts.accessStatistics.coverageEnd)}` : ' · покрытие не указано'}
            {facts.accessStatistics.quality ? ` · аудит ${qualityLabels[facts.accessStatistics.quality] ?? facts.accessStatistics.quality}` : ''}
          </dd></div>}
        </dl>
        {aging.signals.length > 0 && <ul className="result-signals" aria-label="Признаки оценки">
          {aging.signals.map(signal => <li key={signal.rule}>{signalLabels[signal.rule] ?? signal.rule} · вес {signal.weight}</li>)}
        </ul>}
        {aging.evidence && <p className="recommendation-muted">
          Статус рассчитан Core по S и порогам: охлаждение от {aging.evidence.coolingThreshold}, устаревание от {aging.evidence.obsoleteThreshold}.
        </p>}
        {aging.evidence?.limitations.length ? <p className="recommendation-muted">
          Ограничения: {aging.evidence.limitations.map(item => limitationLabels[item] ?? item).join('; ')}
        </p> : null}
        {aging.evidence?.trace && <details className="graph-technical-details">
          <summary>Трассировка расчёта · схема {aging.evidence.trace.schemaVersion}</summary>
          {aging.evidence.trace.metrics.map(metric => <section key={`${metric.metric}-${metric.formulaVersion}`}>
            <h4>{metric.metric} · {metric.formulaVersion}</h4>
            <p>{metric.classification}{metric.result == null ? ' · результат не рассчитан' : ` · результат ${metric.result}`}</p>
            {metric.inputs.length > 0 && <ul>{metric.inputs.map(fact => <li key={fact.id}>
              {fact.id}: {fact.value ?? 'нет значения'} · {fact.source} · {confidenceLabels[fact.confidence] ?? fact.confidence}
              {fact.reason ? ` · ${fact.reason}` : ''}
            </li>)}</ul>}
            {metric.rules.length > 0 && <ul>{metric.rules.map(rule => <li key={rule.ruleId}>
              {rule.ruleId}: {rule.evaluated === false ? 'не оценено' : rule.applied ? 'применено' : 'не применено'} · коэффициент {rule.coefficient} · {rule.explanation}
            </li>)}</ul>}
            {metric.intermediateValues.length > 0 && <p className="recommendation-muted">
              Промежуточные значения: {metric.intermediateValues.join(' → ')}
            </p>}
            {metric.limitations.length > 0 && <p className="recommendation-muted">
              Ограничения расчёта: {metric.limitations.map(item => limitationLabels[item] ?? item).join('; ')}
            </p>}
          </section>)}
        </details>}
      </> : <p>Оценка старения недоступна для выбранного результата.</p>}
      {preferred && <p className="graph-preferred-note">
        Предпочтительный файл в группе точных копий: <code>{preferred}</code>. Он выбран по более поздней дате изменения; при равенстве — по пути.
      </p>}
    </div>
  </section>
}

type GraphResponse = { runId: string; items: DocumentItem[]; edges: GraphEdge[]; complete: boolean }
const noGraphItems: DocumentItem[] = []
const minGraphScale = 0.04

function DependencyGraphBrowser({ implId, runId, target }: { implId: string; runId: string; target: string }) {
  const graph = useQuery<GraphResponse>(url('/api/documents/' + encodeURIComponent(implId) + '/graph', { run: runId || null }))
  const nodes = graph.data?.items ?? noGraphItems
  const paths = useMemo(() => new Set(nodes.map(node => node.path)), [nodes])
  const [selectedPath, setSelectedPath] = useState(target)
  const [relationType, setRelationType] = useState<RelationFilter>('ALL')
  const focus = nodes.find(node => node.path === selectedPath)
  const missingTarget = targetMissing(nodes, target, target, graph.loading)
  const error = graph.error instanceof ApiError && runUnavailableMessage(graph.error.status)
    ? new Error(runUnavailableMessage(graph.error.status)!) : graph.error
  const coverageMessage = graph.data ? graphCoverageMessage(nodes.length, graph.data.complete) : null

  useEffect(() => {
    if (!graph.data) return
    setSelectedPath(current => {
      if (current && (paths.has(current) || current === target)) return current
      return nodes[0]?.path ?? ''
    })
  }, [graph.data, nodes, paths, target])

  const open = useCallback((path: string) => {
    setSelectedPath(current => selectGraphPath(paths, path, current))
  }, [paths])

  return <section className="panel results-panel graph-browser">
    <div className="graph-browser-heading"><div><h2>Граф выбранного сбора</h2>
      <p className="graph-snapshot">Узлы и связи строятся по всему завершённому сбору, карточки ниже относятся к выбранному файлу.</p></div>
      <label className="results-field">Тип связи<select value={relationType} onChange={event => setRelationType(event.target.value as RelationFilter)}>
        <option value="ALL">Все подтверждённые связи</option>
        <option value="DOCUMENT_REFERENCE">Явные ссылки</option>
        <option value="IDENTICAL_CONTENT">Точные дубликаты по SHA‑256</option>
        <option value="SHARED_IDENTIFIERS">Общие идентификаторы</option>
        <option value="SHARED_FRAGMENTS">Общие фрагменты текста</option>
      </select></label>
    </div>
    <Status {...graph} error={error} />
    {missingTarget && <p className="action-feedback error-feedback" role="alert">Выбранный файл отсутствует в этом результате сбора.</p>}
    {graph.data && <>
      <p className="graph-snapshot">Сбор <code>{graph.data.runId}</code> · {nodes.length} файлов · {graph.data.edges.length} связей.</p>
      {coverageMessage && <p className="empty-note" role="status">{coverageMessage}</p>}
      {nodes.length > 0 && <label className="results-field graph-selected-field">Выбранный файл<select value={focus?.path ?? ''}
        onChange={event => open(event.target.value)}>
        {!focus && <option value="">Выберите файл</option>}
        {nodes.map(node => <option key={node.path} value={node.path}>{node.path}</option>)}
      </select></label>}
      {focus && <>
        <FileDetails focus={focus} />
        <ReferenceGraph nodes={nodes} edges={graph.data.edges} selectedPath={focus.path}
          relationType={relationType} onOpen={open} centerOnSelect={Boolean(target)} />
        {!focus.needsScan && !focus.templates.some(template => template.active) &&
          <ArchiveButton key={focus.path} implId={implId} path={focus.path} />}
      </>}
      {nodes.length === 0 && <p className="empty-note">{coverageMessage}</p>}
    </>}
  </section>
}

function ReferenceGraph({ nodes, edges, selectedPath, relationType, onOpen, centerOnSelect }: {
  nodes: DocumentItem[]; edges: GraphEdge[]; selectedPath: string; relationType: RelationFilter; onOpen: (path: string) => void
  centerOnSelect: boolean
}) {
  const marker = 'graph-arrow-' + useId().replace(/:/g, '')
  const viewportRef = useRef<HTMLDivElement>(null)
  const drag = useRef<{ x: number; y: number; panX: number; panY: number } | null>(null)
  const previousSelection = useRef(selectedPath)
  const initialCenterPending = useRef(centerOnSelect)
  const [viewport, setViewport] = useState({ width: 0, height: 620 })
  const [view, setView] = useState({ scale: 1, x: 0, y: 0 })
  const paths = useMemo(() => new Set(nodes.map(node => node.path)), [nodes])
  const allEdges = useMemo(() => uniqueGraphEdges(edges, paths), [edges, paths])
  const visibleEdges = useMemo(() => graphEdgesForFilter(allEdges, relationType), [allEdges, relationType])
  const layout = useMemo(() => layoutGraph(nodes, allEdges), [nodes, allEdges])
  const latestView = useRef({ layout, viewport, view })
  useEffect(() => { latestView.current = { layout, viewport, view } }, [layout, viewport, view])

  const fit = useCallback(() => {
    if (!layout.width || !layout.height || !viewport.width || !viewport.height) return
    const scale = Math.max(minGraphScale, Math.min(1, viewport.width / layout.width, viewport.height / layout.height) * .9)
    setView({ scale, x: (viewport.width - layout.width * scale) / 2, y: (viewport.height - layout.height * scale) / 2 })
  }, [layout, viewport])

  useEffect(() => {
    const element = viewportRef.current
    if (!element) return
    const measure = () => setViewport({ width: element.clientWidth, height: element.clientHeight })
    measure()
    const observer = new ResizeObserver(measure)
    observer.observe(element)
    return () => observer.disconnect()
  }, [])

  useEffect(() => { fit() }, [fit])
  useEffect(() => {
    const current = latestView.current
    const point = current.layout.positions.get(selectedPath)
    const changed = previousSelection.current && previousSelection.current !== selectedPath
    if (point && current.viewport.width && current.viewport.height && (changed || initialCenterPending.current)) {
      setView(value => ({ ...value, ...centerGraphPoint(point, current.viewport.width, current.viewport.height, value.scale) }))
      initialCenterPending.current = false
    }
    previousSelection.current = selectedPath
  }, [selectedPath, layout, viewport])

  const beginPan = (event: ReactPointerEvent<HTMLDivElement>) => {
    if (event.button !== 0 || (event.target as HTMLElement).closest('.graph-node-button')) return
    drag.current = { x: event.clientX, y: event.clientY, panX: view.x, panY: view.y }
    event.currentTarget.setPointerCapture(event.pointerId)
  }
  const movePan = (event: ReactPointerEvent<HTMLDivElement>) => {
    if (!drag.current) return
    setView(value => ({ ...value, x: drag.current!.panX + event.clientX - drag.current!.x,
      y: drag.current!.panY + event.clientY - drag.current!.y }))
  }
  const endPan = () => { drag.current = null }
  const zoomWheel = (event: ReactWheelEvent<HTMLDivElement>) => {
    event.preventDefault()
    const rect = event.currentTarget.getBoundingClientRect()
    const anchorX = event.clientX - rect.left
    const anchorY = event.clientY - rect.top
    setView(current => {
      const scale = Math.max(minGraphScale, Math.min(2.5, current.scale * (event.deltaY < 0 ? 1.08 : 1 / 1.08)))
      const ratio = scale / current.scale
      return { scale, x: anchorX - (anchorX - current.x) * ratio, y: anchorY - (anchorY - current.y) * ratio }
    })
  }
  const zoom = (direction: -1 | 1) => setView(current => zoomGraphView(current, viewport.width, viewport.height,
    Math.max(minGraphScale, Math.min(2.5, current.scale * (direction > 0 ? 1.15 : 1 / 1.15)))))
  const filename = (path: string) => path.slice(path.lastIndexOf('/') + 1)
  const selectedMatches = visibleEdges.filter(edge => !edge.directed
    && (edge.fromPath === selectedPath || edge.toPath === selectedPath))
  const selectedReferences = visibleEdges.filter(edge => edge.directed
    && (edge.fromPath === selectedPath || edge.toPath === selectedPath))
  const parallelOffsets = new Map<string, number[]>()
  visibleEdges.forEach((edge, index) => {
    const pair = [edge.fromPath, edge.toPath].sort().join('\u0000')
    parallelOffsets.set(pair, [...(parallelOffsets.get(pair) ?? []), index])
  })

  const edgePath = (edge: GraphEdge) => {
    const from = layout.positions.get(edge.fromPath)
    const to = layout.positions.get(edge.toPath)
    if (!from || !to) return ''
    const dx = to.x - from.x, dy = to.y - from.y
    const length = Math.max(1, Math.hypot(dx, dy))
    const ux = dx / length, uy = dy / length
    const boundary = Math.min(94 / Math.max(.001, Math.abs(ux)), 31 / Math.max(.001, Math.abs(uy)))
    const sx = from.x + ux * boundary, sy = from.y + uy * boundary
    const ex = to.x - ux * boundary, ey = to.y - uy * boundary
    const pair = [edge.fromPath, edge.toPath].sort().join('\u0000')
    const offsets = parallelOffsets.get(pair) ?? [0]
    const index = offsets.indexOf(visibleEdges.indexOf(edge))
    const curve = (index - (offsets.length - 1) / 2) * 18
    const cx = (sx + ex) / 2 - uy * curve
    const cy = (sy + ey) / 2 + ux * curve
    return curve ? `M ${sx} ${sy} Q ${cx} ${cy} ${ex} ${ey}` : `M ${sx} ${sy} L ${ex} ${ey}`
  }

  return <figure className="reference-graph">
    <div className="graph-controls" aria-label="Управление графом">
      <button type="button" className="button button-light" aria-label="Уменьшить масштаб" onClick={() => zoom(-1)}><ZoomOut size={15} /></button>
      <span aria-live="polite">{Math.round(view.scale * 100)}%</span>
      <button type="button" className="button button-light" aria-label="Увеличить масштаб" onClick={() => zoom(1)}><ZoomIn size={15} /></button>
      <button type="button" className="button button-light" onClick={fit}><Maximize2 size={14} /> Вписать граф</button>
      <small>{nodes.length} узлов · {visibleEdges.length} связей · прокрутка меняет масштаб · перетаскивайте поле</small>
    </div>
    <div className="reference-graph-canvas graph-network-viewport" ref={viewportRef}
      onPointerDown={beginPan} onPointerMove={movePan} onPointerUp={endPan} onPointerCancel={endPan} onWheel={zoomWheel}>
      <div className="graph-network-scene" style={{ width: layout.width, height: layout.height,
        transform: `translate(${view.x}px, ${view.y}px) scale(${view.scale})` }}>
        <svg className="graph-network-svg" width={layout.width} height={layout.height}
          viewBox={`0 0 ${layout.width} ${layout.height}`} role="group" aria-label="Сеть документов и подтверждённых связей">
          <defs><marker id={marker} markerWidth="10" markerHeight="8" refX="9" refY="4" orient="auto" markerUnits="userSpaceOnUse">
            <path d="M 0 0 L 10 4 L 0 8 z" fill="#6e8b4c" />
          </marker></defs>
          {visibleEdges.map(edge => {
            const connected = edge.fromPath === selectedPath || edge.toPath === selectedPath
            return <path key={`${edge.kind}-${edge.fromPath}-${edge.toPath}`} d={edgePath(edge)}
              className={`graph-network-edge graph-edge-${edge.kind.toLowerCase()}${connected ? ' is-connected' : ''}`}
              markerEnd={edge.directed ? `url(#${marker})` : undefined}>
              <title>{edge.directed ? 'Направленная явная ссылка' : relationLabel(edge.kind as RelationKind, edge.sharedFragments)}
                {' · '}{filename(edge.fromPath)}{edge.directed ? ' → ' : ' — '}{filename(edge.toPath)}</title>
            </path>
          })}
          {nodes.map(node => {
            const point = layout.positions.get(node.path)
            if (!point) return null
            const linked = visibleEdges.some(edge => edge.fromPath === node.path || edge.toPath === node.path)
            return <foreignObject key={node.path} x={point.x - 94} y={point.y - 31} width="188" height="62"
              className={`graph-network-node${node.path === selectedPath ? ' is-selected' : ''}${linked ? '' : ' is-isolated'}`}>
              <button type="button" className="graph-node-button"
                aria-pressed={node.path === selectedPath} title={node.path} onClick={() => onOpen(node.path)}>
                <File size={15} aria-hidden="true" /><span>{filename(node.path)}</span>
              </button>
            </foreignObject>
          })}
        </svg>
      </div>
    </div>
    <p className="graph-network-caption">Каждый узел — файл этого сбора. Явные ссылки направлены; остальные линии показывают совпадение данных.</p>
    {selectedReferences.length > 0 && <section className="graph-evidence">
      <h3>Основания явных ссылок выбранного файла</h3>
      {selectedReferences.map(edge => <div className="graph-evidence-row" key={`${edge.fromPath}-${edge.toPath}`}>
        <strong>{edge.fromPath === selectedPath ? 'Выбранный файл ссылается на' : 'На выбранный файл ссылается'}
          {' '}{filename(edge.fromPath === selectedPath ? edge.toPath : edge.fromPath)}</strong>
        <small>Алгоритм: {edge.algorithm}</small>
        {edge.evidence.map((proof, index) => <small key={`${proof.kind}-${index}`}>
          {referenceProofLabel(proof.kind)}: <code>{proof.value}</code>
        </small>)}
      </div>)}
    </section>}
    <section className="related-documents">
      <h3>Совпадения содержимого выбранного файла</h3>
      {selectedMatches.length === 0 && <small>В этом сборе у выбранного файла не найдено точных копий, общих идентификаторов или фрагментов.</small>}
      {selectedMatches.map(edge => {
        const path = edge.fromPath === selectedPath ? edge.toPath : edge.fromPath
        return <article className="related-document" key={`${edge.kind}-${edge.fromPath}-${edge.toPath}`}>
          <File size={15} /><div className="related-document-copy"><strong>{filename(path)}</strong><small>{path}</small>
            <span className="result-badge">{relationLabel(edge.kind as RelationKind, edge.sharedFragments)}</span>
            <small>{edge.basis}</small>
            {edge.kind === 'IDENTICAL_CONTENT' && <small>Связь не означает, что файл нужно удалять.</small>}
          </div>
          <button type="button" className="button button-light" onClick={() => onOpen(path)}>Открыть</button>
        </article>
      })}
    </section>
  </figure>
}

export function GraphPage({ items, implId, runId, target, onImpl, onRun }: {
  items: Connection[]; implId: string; runId: string; target: string; onImpl: (id: string) => void; onRun: (id: string) => void
}) {
  return <><Heading title="Граф" tail="зависимостей." />
    <section className="graph-intro" aria-label="О графе">
      <Info size={18} /><p>Граф показывает ссылки, точные копии и совпадения найденных фрагментов в одном завершённом сборе.
        Общие фрагменты не доказывают бизнес-зависимость, а связь сама по себе не означает, что файл нужно удалять.</p>
    </section>
    <section className="graph-legend" aria-label="Легенда графа">
      <strong>Как читать граф</strong>
      <span><i className="legend-arrow" />Направленная явная ссылка в документе</span>
      <span><i className="legend-exact" />Точный дубликат: совпадает SHA‑256</span>
      <span><i className="legend-shared" />Общие идентификаторы или текстовые фрагменты</span>
      <span><i className="legend-single" />Файл без найденных связей</span>
      <small>SimHash собирается, но сейчас не используется для процента сходства. Почти-дубликаты отдельно не рассчитываются.</small>
    </section>
    <section className="panel results-panel"><div className="results-toolbar">
      <ConnectionPicker items={items} value={implId} onChange={onImpl} />
      <RunPicker key={implId} implId={implId} value={runId} onChange={onRun} completedOnly latestByDefault />
    </div></section>
    {!implId && <p className="empty-note">Выберите файловое или S3‑подключение, чтобы открыть граф выбранного сбора.</p>}
    {implId && <DependencyGraphBrowser key={JSON.stringify([implId, runId, target])} implId={implId} runId={runId} target={target} />}
  </>
}

function parseLocation(path: string): Location | null {
  const match = /^s3:\/\/([^/]+)\/(.+)$/s.exec(path)
  return match ? { bucket: match[1], key: match[2] } : null
}

const filesystemArchivePath = (implId: string) => '/api/documents/' + encodeURIComponent(implId) + '/archive'

export function ArchiveButton({ implId, path, label = 'Архивировать', onArchived, formatError }: {
  implId: string; path: string; label?: string; onArchived?: () => void; formatError?: (error: unknown) => unknown
}) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<unknown>()
  const [done, setDone] = useState(false)
  async function archiveFile() {
    setBusy(true)
    setError(undefined)
    try {
      if (path.startsWith('file:///')) {
        if (window.confirm('Создать архивную копию?\\n' + path)) {
          await requestJson(filesystemArchivePath(implId), { method: 'POST', body: JSON.stringify({ path }) })
          setDone(true)
          onArchived?.()
        }
        return
      }
      const source = parseLocation(path)
      if (!source) throw new Error('Неизвестный формат пути документа.')
      const base = implPath(implId) + '/archive'
      const preview = await requestJson<ArchivePreview>(base + '/preview', { method: 'POST', body: JSON.stringify(source) })
      if (window.confirm('Создать архивную копию?\n' + location(preview.source) + '\n→ ' + location(preview.destination))) {
        await requestJson(base + '/confirm', { method: 'POST', body: JSON.stringify({ confirmed: true, preview }) })
        setDone(true)
        onArchived?.()
      }
    } catch (failure) { setError(failure) }
    finally { setBusy(false) }
  }
  return <div><button type="button" className="button button-light" disabled={busy || done} onClick={() => void archiveFile()}>
    <Archive size={14} /> {done ? 'Копия в архиве' : busy ? 'Обработка…' : label}
  </button><Status loading={false} error={formatError ? formatError(error) : error} /></div>
}

export function ArchivePage({ items, implId, onImpl, onGraph }: { items: Connection[]; implId: string; onImpl: (id: string) => void; onGraph: () => void }) {
  const source = items.find(item => item.id === implId)?.sourceId
  return <><Heading title="Архив" tail="файлов." />
    <section className="panel results-panel"><ConnectionPicker items={items} value={implId} onChange={onImpl} /></section>
    {source === S3_SOURCE && <ArchiveEntries key={implId} implId={implId} />}
    {source === FILE_STORAGE_SOURCE && <FilesystemArchiveEntries key={implId} implId={implId} onGraph={onGraph} />}
  </>
}

type FilesystemCopy = { id: string; path: string; sizeBytes: number; createdAt: string }

function FilesystemArchiveEntries({ implId, onGraph }: { implId: string; onGraph: () => void }) {
  const [offset, setOffset] = useState(0)
  const base = filesystemArchivePath(implId)
  const entries = useQuery<Page<FilesystemCopy>>(url(base, { offset, limit: PAGE_SIZE }))
  return <section className="panel results-panel">
    <div className="panel-header"><h2>Архивные копии</h2>
      <button className="button button-light" type="button" onClick={onGraph}>Выбрать документ <ArrowRight size={14} /></button>
    </div>
    <Status {...entries} empty={entries.data?.items.length === 0 ? 'Архивных копий пока нет.' : undefined} />
    <div className="result-list">{entries.data?.items.map(item => <div className="document-template-row" key={item.id}>
      <span><strong>{item.path.slice(item.path.lastIndexOf('/') + 1)}</strong><small>{item.path} · {date(item.createdAt)} · {size(item.sizeBytes)}</small></span>
      <a className="button button-light" href={base + '/' + encodeURIComponent(item.id) + '/download'}>Скачать</a>
    </div>)}</div>
    <Paging index={offset / PAGE_SIZE} busy={entries.loading} hasNext={entries.data?.nextOffset != null}
      onBack={() => setOffset(offset - PAGE_SIZE)} onNext={() => setOffset(entries.data?.nextOffset ?? offset)} />
  </section>
}

function ArchiveEntries({ implId }: { implId: string }) {
  const [state, setState] = useState('ARCHIVED')
  const [offset, setOffset] = useState(0)
  const [busy, setBusy] = useState('')
  const [error, setError] = useState<unknown>()
  const [notice, setNotice] = useState('')
  const base = implPath(implId) + '/archive'
  const entries = useQuery<Page<ArchiveEntry>>(url(base, { state, offset, limit: PAGE_SIZE }))
  async function change(item: ArchiveEntry, action: 'restore' | 'undo-restore' | 'delete', cascade = false) {
    setBusy(item.id); setError(undefined); setNotice('')
    try {
      const entry = base + '/' + encodeURIComponent(item.id)
      if (action === 'delete') {
        const plan = await requestJson<{ ids: string[]; paths: string[] }>(url(entry + '/delete-plan', { cascade: String(cascade) }))
        const question = cascade ? 'Удалить перечисленные файлы и их архивные копии?' : 'Удалить только этот документ и его архивную копию?'
        if (!window.confirm(question + '\n' + plan.paths.join('\n'))) return
        await requestJson(url(entry, { cascade: String(cascade) }),
          { method: 'DELETE', body: JSON.stringify({ ids: plan.ids }) })
      } else {
        await requestJson(entry + '/' + action, { method: 'POST' })
      }
      setNotice(action === 'delete' ? 'Файл и архивная копия удалены.' : action === 'restore' ? 'Файл восстановлен.' : 'Восстановление отменено.')
      if (entries.data?.items.length === 1 && offset > 0) setOffset(offset - PAGE_SIZE)
      else entries.refresh()
    } catch (failure) { setError(failure) }
    finally { setBusy('') }
  }
  return <section className="panel results-panel">
    <label className="results-field">Состояние
      <select value={state} onChange={event => { setState(event.target.value); setOffset(0); setNotice(''); setError(undefined) }}>
        {Object.entries(archiveLabels).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
      </select>
    </label>
    <Status {...entries} empty={entries.data?.items.length === 0 ? 'В этом состоянии файлов нет.' : undefined} />
    <Status loading={false} error={error} />
    {notice && <p className="action-feedback success-feedback" role="status">{notice}</p>}
    <div className="result-list">{entries.data?.items.map(item => <details className="result-row" key={item.id}>
      <summary><span><strong>{location(item.details.source)}</strong><small>{date(item.createdAt)} · {size(item.details.sizeBytes)}</small></span></summary>
      <dl className="result-details"><div><dt>Архивная копия</dt><dd>{location(item.details.destination)}</dd></div></dl>
      <div className="result-actions">
        {item.state === 'ARCHIVED' && <ArchiveAction disabled={Boolean(busy)} onClick={() => void change(item, 'restore')}>Восстановить</ArchiveAction>}
        {item.state === 'RESTORED' && <ArchiveAction disabled={Boolean(busy)} onClick={() => void change(item, 'undo-restore')}>Отменить восстановление</ArchiveAction>}
        {['ARCHIVED', 'RESTORED'].includes(item.state) && <>
          <ArchiveAction disabled={Boolean(busy)} onClick={() => void change(item, 'delete')}>Удалить только этот файл</ArchiveAction>
          <ArchiveAction disabled={Boolean(busy)} onClick={() => void change(item, 'delete', true)}>Удалить каскадно</ArchiveAction>
        </>}
      </div>
    </details>)}</div>
    <Paging index={offset / PAGE_SIZE} busy={entries.loading} hasNext={entries.data?.nextOffset != null}
      onBack={() => setOffset(offset - PAGE_SIZE)} onNext={() => setOffset(entries.data?.nextOffset ?? offset)} />
  </section>
}

function ArchiveAction({ children, disabled, onClick }: { children: ReactNode; disabled: boolean; onClick: () => void }) {
  return <button type="button" className="button button-light" disabled={disabled} onClick={onClick}>{children}</button>
}
