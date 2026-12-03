import { Select } from './Select'
import { t, locale } from './i18n'
import { useCallback, useEffect, useId, useMemo, useRef, useState } from 'react'
import type { FormEvent, ReactNode } from 'react'
import { Archive, Plus, ArrowLeft, ArrowRight, File, RefreshCw, Trash2, ChevronRight } from 'lucide-react'
import { ArchiveCreateDialog } from './ArchiveCreateDialog'
import { DocumentInfoDialog } from './DocumentWorkspace'
import { DialogClose } from './DialogControls'
import { duration } from './i18n'
import { PageHeading } from './PageHeading'
import { useNotify } from './Notifications'
import { useConfirm } from './ConfirmDialog'
import { ApiError, KEYCLOAK_LOGIN_URL, requestJson, requestVoid } from './api'
import { referenceProofLabel, relationLabel, runUnavailableMessage, uniqueGraphEdges } from './dependencyGraph'
import type { GraphEdge, RelationKind } from './dependencyGraph'
import { PolicyDetails, PolicyEventEvidence, retentionLabel } from './retention'
import { RetentionBatchForm } from './RetentionBatchForm'
import type { RetentionMatch, RetentionPolicy } from './retention'
import { PiiCategoryFindings } from './pii'
import type { PiiFinding } from './pii'
import { classificationEvidence, classificationLabel, documentCategories } from './documentCategory'
import type { Category, Classification } from './documentCategory'

export const S3_SOURCE = 'a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a14'
export const FILE_STORAGE_SOURCE = 'a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a15'

export function supportsCollection(sourceId: string) {
  return sourceId === S3_SOURCE || sourceId === FILE_STORAGE_SOURCE
}
const PAGE_SIZE = 25

export type Connection = { id: string; name: string; sourceId: string }
export type RunStatus = { requestId: string; status: 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'FAILED'; processed: number; error: string | null; total?: number | null; finishedAt?: string | null }
export type RunEntry = RunStatus & { createdAt: string }
export type Page<T> = { items: T[]; nextOffset: number | null; total?: number | null }
type Location = { bucket: string; key: string }
type DocumentTemplate = { id: string; name: string; pathContains: string; nameContains: string; contentContains: string; retentionDays: number | null; retentionYears: number | null; category?: Category | null }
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
export type DocumentItem = {
  classification?: Classification
  path: string; templates: RetentionMatch[]
  needsScan: boolean; deleteBlocked: boolean; references: string[]; referencedBy: string[]; related: RelatedDocument[]
  facts: FileFacts | null; aging: AgingAssessment | null; preferredPath: string | null; referenceEdges: ReferenceEdge[]
  relatedTotal: number; relatedNextOffset: number | null; relatedComplete: boolean
}
export type DocumentPage = Page<DocumentItem> & { complete: boolean }
type ArchiveEntry = { id: string; state: string; createdAt: string; details: { source: Location; destination: Location; sizeBytes: number } }
type ArchivePreview = { source: Location; destination: Location; sizeBytes: number }

export const runLabels = { get QUEUED() { return t("В очереди") }, get RUNNING() { return t("Выполняется") }, get COMPLETED() { return t("Завершён") }, get FAILED() { return t("Ошибка") } }
const archiveLabels: Record<string, string> = { get ARCHIVED() { return t("В архиве") }, get RESTORED() { return t("Восстановлены") }, get PENDING() { return t("Ожидают завершения") }, get DELETED() { return t("Удалены") } }

export const url = (path: string, params: Record<string, string | number | null> = {}) => {
  const query = new URLSearchParams()
  for (const [key, value] of Object.entries(params)) if (value !== null) query.set(key, String(value))
  return query.size ? path + '?' + query : path
}
const implPath = (id: string) => '/api/impls/' + encodeURIComponent(id) + '/s3'
export const collected = (id: string) => '/api/collect/runs/' + encodeURIComponent(id)
export const date = (value: string) => new Intl.DateTimeFormat(locale(), { dateStyle: 'short', timeStyle: 'short' }).format(new Date(value))
const location = (value: Location) => 's3://' + value.bucket + '/' + value.key
const size = (bytes: number | null) => bytes === null ? '—' : new Intl.NumberFormat(locale()).format(bytes) + t(" Б")

export async function latestCompleted(path: string, init: RequestInit): Promise<RunEntry | null> {
  let offset = 0
  for (;;) {
    const page = await requestJson<Page<RunEntry>>(url(path, { offset, limit: 100 }), init)
    const match = page.items.find(run => run.status === 'COMPLETED')
    if (match) return match
    if (page.nextOffset == null || page.nextOffset <= offset) return null
    offset = page.nextOffset
  }
}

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
  // Retain the visible list only while paging the same query. A different source,
  // run, filter or search must never display data from the previous context.
  const pageKey = (value: string) => {
    const query = new URL(value, window.location.origin)
    if (!query.searchParams.has('offset')) return null
    query.searchParams.delete('offset')
    return query.pathname + query.search
  }
  const samePageQuery = Boolean(path && result?.data !== undefined && pageKey(path) && pageKey(path) === pageKey(result.path))
  const current = result?.path === path || samePageQuery ? result : undefined
  return {
    data: current?.data, error: current?.path === path && current.revision === revision ? current.error : undefined,
    loading: Boolean(path && (!current || current.path !== path || current.revision !== revision)),
    changingPage: Boolean(samePageQuery && current?.path !== path),
    refresh,
  }
}

export function Status({ loading, error, empty, refresh, data }: {
  loading: boolean; error?: unknown; empty?: string; refresh?: () => void; data?: unknown
}) {
  if (error) return <div className="action-feedback error-feedback" role="alert">
    <span>{error instanceof Error ? error.message : t("Не удалось выполнить запрос.")}</span>
    {error instanceof ApiError && error.kind === 'auth'
      ? <a href={KEYCLOAK_LOGIN_URL}>{t("Войти")}</a>
      : refresh && <button className="text-action" type="button" onClick={refresh}>{t("Повторить")}</button>}
  </div>
  if (loading) return data == null ? <p className="loading-row" role="status">{t("Загрузка…")}</p> : null
  return empty ? <p className="empty-note">{empty}</p> : null
}

function Heading({ title, tail, action }: { title: string; tail: string; action?: ReactNode }) {
  const descriptions: Record<string, string> = {
    get [t("Персональные")]() { return t("Проверьте найденные персональные данные и ограничения хранения документов.") },
    get [t("Шаблоны")]() { return t("Настройте правила распознавания документов и сроки их хранения.") },
    get [t("Граф")]() { return t("Выберите документ, чтобы увидеть его связи и оценить последствия изменений.") },
    get [t("Архив")]() { return t("Создавайте и просматривайте архивные копии документов, скачивайте их и управляйте хранением.") },
  }
  return <PageHeading title={<>{title} <span>{tail}</span></>} description={descriptions[title]} action={action} />
}

export function Paging({ index, busy, hasNext, onBack, onNext, totalPages, onPage, compact = true }: {
  compact?: boolean; onPage?: (index: number) => void; totalPages?: number; index: number; busy: boolean; hasNext: boolean; onBack: () => void; onNext: () => void
}) {
  if (!index && !hasNext && (totalPages ?? 0) <= 1) return null
  return <div className={"results-pagination" + (compact ? " compact-pagination" : "")}>
    <button className="button button-light" type="button" aria-label={t("Назад")} onClick={onBack} disabled={busy || !index}><ArrowLeft size={14} /> {!compact && t(" Назад")}</button>
    {onPage && totalPages ? <Select aria-label={t("Выбрать страницу")} value={index} disabled={busy} onChange={event => onPage(Number(event.target.value))}>{Array.from({ length: Math.max(1, totalPages) }, (_, page) => <option key={page} value={page}>{t("Страница")} {page + 1} {t("из")} {Math.max(1, totalPages)}</option>)}</Select> : <span>{t("Страница ")}{index + 1}{totalPages != null ? t(" из ") + Math.max(1, totalPages) : hasNext ? t(" · есть следующая") : t(" · последняя")}</span>}
    <button className="button button-light" type="button" aria-label={t("Далее")} onClick={onNext} disabled={busy || !hasNext}>{!compact && t("Далее ")}<ArrowRight size={14} /></button>
  </div>
}

export function PagedContent({ children, header, showPagination = true, ...paging }: Parameters<typeof Paging>[0] & { children: ReactNode; header?: ReactNode; showPagination?: boolean }) {
  return <div className="paged-region"><div className="paged-toolbar">{header}{showPagination && <Paging {...paging} />}</div><div className="paged-content" aria-busy={paging.busy} inert={paging.busy}>{children}</div>{showPagination && <Paging {...paging} />}</div>
}

export function ConnectionPicker({ items, value, onChange }: { items: Connection[]; value: string; onChange: (id: string) => void }) {
  const available = items.filter(item => supportsCollection(item.sourceId))
  return <label className="results-field">{t("Источник данных ")}<Select value={value} disabled={!available.length} onChange={event => onChange(event.target.value)}>
      <option value="">{available.length ? t("Выберите подключение") : t("Нет доступных подключений")}</option>
      {available.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}
    </Select>
  </label>
}

export function RunPicker({ implId, value, onChange, completedOnly = false, latestByDefault = false,
  selectedLabel, onRefresh, formatError, inlineRefresh = true }: {
  implId: string; value: string; onChange: (id: string) => void; completedOnly?: boolean; latestByDefault?: boolean
  selectedLabel?: string; onRefresh?: () => void; formatError?: (error: unknown) => unknown; inlineRefresh?: boolean
}) {
  const changeRun = useRef(onChange)
  changeRun.current = onChange
  const [latestError, setLatestError] = useState<unknown>()
  useEffect(() => {
    if (!implId || value || !latestByDefault) return
    const controller = new AbortController()
    setLatestError(undefined)
    latestCompleted('/api/collect/' + encodeURIComponent(implId) + '/runs', { signal: controller.signal })
      .then(run => { if (run && !controller.signal.aborted) changeRun.current(run.requestId) })
      .catch(error => { if (!controller.signal.aborted) setLatestError(error) })
    return () => controller.abort()
  }, [implId, value, latestByDefault])
  const [offset, setOffset] = useState(0)
  const history = useQuery<Page<RunEntry>>(implId ? url('/api/collect/' + encodeURIComponent(implId) + '/runs', { offset, limit: PAGE_SIZE }) : '')
  const entries = (history.data?.items ?? []).filter(run => !completedOnly || run.status === 'COMPLETED')
  const refreshButton = implId && <button type="button" className="text-action run-picker-refresh" aria-label={t('Обновить запуски')}
    onClick={() => { history.refresh(); onRefresh?.() }}><RefreshCw size={14} /><span>{t('Обновить запуски')}</span></button>
  return <div className={'results-run-picker' + (inlineRefresh ? ' inline-run-picker' : '')}>
<PagedContent header={<span className="field-caption">{t("Сбор")}</span>} totalPages={history.data?.total != null ? Math.ceil(history.data.total / PAGE_SIZE) : undefined} index={offset / PAGE_SIZE} busy={history.loading} hasNext={history.data?.nextOffset != null}
      onBack={() => setOffset(offset - PAGE_SIZE)} onNext={() => setOffset(history.data?.nextOffset ?? offset)} onPage={page => setOffset(page * PAGE_SIZE)} >
    <div className="run-picker-controls">
    <label className="results-field"><span className="sr-only">{t("Сбор")}</span><Select value={value} disabled={!implId} onChange={event => onChange(event.target.value)}>
        <option value="">{latestByDefault ? t("Последний завершённый сбор") : t("Выберите запуск")}</option>
        {value && !entries.some(run => run.requestId === value) && <option value={value}>{selectedLabel ?? value.slice(0, 8)}</option>}
        {entries.map(run => <option key={run.requestId} value={run.requestId}>{date(run.createdAt)} · {runLabels[run.status]} · {run.processed} {t(" файлов")}</option>)}
      </Select>
    </label>
    {inlineRefresh && refreshButton}
    </div>
    {latestError != null && <Status loading={false} error={latestError} />}
    <Status {...history} error={formatError ? formatError(history.error) : history.error}
      empty={implId && history.data && !entries.length ? t("На этой странице нет подходящих запусков.") : undefined} />
    </PagedContent>
    {!inlineRefresh && refreshButton}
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
    <Heading title={t("Персональные")} tail={t("данные")} action={<button className="button button-light" type="button" onClick={onTemplates}>{t("Настроить сроки хранения ")}<ArrowRight size={14} /></button>} />
    <section className="panel results-panel">
      <div className="results-toolbar">
        <ConnectionPicker items={items} value={implId} onChange={onImpl} />
        <RunPicker key={implId} implId={implId} value={runId} onChange={onRun} completedOnly latestByDefault />
      </div>
      <Status {...run} />
      {run.data && <p className="results-run-state" role="status">{runLabels[run.data.status]} · {run.data.processed.toLocaleString(locale())} {t(" файлов")}</p>}
      {!implId && <p className="empty-note">{t("Выберите источник данных. Откроется его последний завершённый сбор.")}</p>}
    </section>
    {run.data?.status === 'COMPLETED' && <PiiWorkspace key={runId} implId={implId} runId={runId} onGraph={onGraph} />}
  </>
}

function PiiWorkspace({ implId, runId, onGraph }: { implId: string; runId: string; onGraph: (path: string) => void }) {
  const summary = useQuery<{ total: number; notChecked: number; partiallyScanned: number; byStatus: Record<string, number> }>(collected(runId) + '/pii/summary')
  return <div className="pii-workspace">
    <Status {...summary} />
    {summary.data && <div className="pii-summary" aria-label={t("Итоги проверки")}>
      <div><span>{t("С находками")}</span><strong>{((summary.data.byStatus.DETECTED ?? 0) + (summary.data.byStatus.REVIEW_REQUIRED ?? 0)).toLocaleString(locale())}</strong></div>
      <div><span>{t("Проверены частично")}</span><strong>{summary.data.partiallyScanned.toLocaleString(locale())}</strong></div>
      <div><span>{t("Не удалось проверить")}</span><strong>{summary.data.notChecked.toLocaleString(locale())}</strong></div>
    </div>}
    <PiiFindings implId={implId} runId={runId} onGraph={onGraph} />
  </div>
}

const piiFilters: Record<string, string> = {
  get FINDINGS() { return t("Все находки") }, get DETECTED() { return t("Обнаружены") }, get REVIEW_REQUIRED() { return t("Требуют проверки") },
  get PARTIAL() { return t("Частично проверены без находок") }, get UNSUPPORTED() { return t("Формат не поддерживается") },
  get ERROR() { return t("Ошибка проверки") }, get NOT_SCANNED() { return t("Проверка не проводилась") }, get NOT_DETECTED() { return t("Совпадений не найдено") },
}
const policyLabels: Record<string, string> = {
  get ACTIVE() { return t("Действует правило хранения") }, get RESCAN_REQUIRED() { return t("Для проверки правила нужен новый сбор") },
  get DEPENDENCY() { return t("Удаление ограничено связью с защищённым документом") }, get EXPIRED() { return t("Срок по известным правилам истёк") },
  get NEEDS_DETERMINATION() { return t("Применимый срок хранения не установлен") },
}
type PiiFile = PiiFinding & { path: string; status: string; retentionStatus: string; retentionRules?: RetentionMatch[] }
function PiiFindings({ implId, runId, onGraph }: { implId: string; runId: string; onGraph: (path: string) => void }) {
  const pageSize = 10
  const [filter, setFilter] = useState('FINDINGS')
  const [offset, setOffset] = useState(0)
  const [inspected, setInspected] = useState('')
  const page = useQuery<Page<PiiFile>>(url(collected(runId) + '/pii/files', { status: filter, offset, limit: pageSize }))
  return <section className="panel results-panel">
    <div className="panel-header"><h2>{t("Проверка персональных данных")}</h2></div>

    <Status {...page} empty={page.data?.items.length === 0 ? t("По выбранному фильтру файлов нет.") : undefined} />
<PagedContent header={<label className="results-field">{t("Результат проверки ")}<Select value={filter} onChange={event => { setFilter(event.target.value); setOffset(0) }}>
        {Object.entries(piiFilters).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
      </Select>
    </label>} totalPages={page.data?.total != null ? Math.ceil(page.data.total / pageSize) : undefined} index={offset / pageSize} busy={page.loading} hasNext={page.data?.nextOffset != null}
      onBack={() => setOffset(Math.max(0, offset - pageSize))} onNext={() => setOffset(page.data?.nextOffset ?? offset)} onPage={page => setOffset(page * pageSize)} >
    <div className="pii-file-list">{page.data?.items.map(file => <details className="pii-file file-list-row" key={file.path}>
      <summary><File size={18} /><span><strong>{file.path.slice(file.path.lastIndexOf('/') + 1)}</strong><small title={file.path}>{file.path}</small></span><span className="result-badge">{piiFilters[file.status]}</span><ChevronRight size={16} className="file-list-chevron" /></summary><div className="file-list-details">
      <p className="pii-policy">{policyLabels[file.retentionStatus] ?? t("Срок хранения требует проверки")}</p>
      {file.retentionRules?.map(rule => <p key={rule.id}>{rule.name} · {retentionLabel(rule)}</p>)}
      <PiiCategoryFindings {...file} />
      <div className="result-actions">
        <button className="button button-light" onClick={() => setInspected(file.path)}>{t("Подробнее")}</button>
        <button className="button button-light" onClick={() => onGraph(file.path)}>{t("Открыть связи ")}<ArrowRight size={14} /></button>
      </div></div>
    </details>)}</div>
    </PagedContent>
    {inspected && <DocumentInfoDialog implId={implId} runId={runId} path={inspected}
      onClose={() => setInspected('')} onGraph={onGraph} onRetentionChanged={page.refresh} />}
  </section>
}

const templatesPath = '/api/documents/templates'
const emptyTemplate = { id: '', name: '', pathContains: '', nameContains: '', contentContains: '', retentionDays: 365, retentionYears: null, category: null }

type RuleCounts = { suggested: number; confirmed: number; missingYear: number; active: number; expired: number; total: number }
const noCounts: RuleCounts = { suggested: 0, confirmed: 0, missingYear: 0, active: 0, expired: 0, total: 0 }

export function TemplatesPage({ items, implId, runId, onImpl, onRun, onGraph }: {
  items: Connection[]; implId: string; runId: string; onImpl: (id: string) => void; onRun: (id: string) => void; onGraph: (path: string) => void
}) {
  const catalog = useQuery<RetentionPolicy[]>('/api/documents/retention-catalog')
  const counts = useQuery<Record<string, RuleCounts>>(implId && runId
    ? url('/api/documents/' + encodeURIComponent(implId) + '/rule-counts', { run: runId }) : '')
  const [rule, setRule] = useState<{ mode: string; name: string }>()
  const ruleResults = useRef<HTMLDivElement>(null)
  useEffect(() => { setRule(undefined) }, [implId, runId])
  useEffect(() => { if (rule) ruleResults.current?.scrollIntoView({ block: 'start' }) }, [rule])
  return <>
    <section className="panel results-panel"><div className="results-toolbar">
      <ConnectionPicker items={items} value={implId} onChange={onImpl} />
      <RunPicker key={implId} implId={implId} value={runId} onChange={onRun} completedOnly latestByDefault />
    </div>{runId ? <Status {...counts} /> : <p>{t('Выберите завершённый сбор для подсчёта документов.')}</p>}</section>
    <section className="panel results-panel">
      <h2>{t('Каталог нормативных политик')}</h2>
      <p>{t('Выберите политику в подробностях документа.')}</p>
      <Status {...catalog} />
      {catalog.data?.map(policy => {
        const c = counts.data?.[policy.id] ?? noCounts
        return <details className="file-list-row" key={policy.id}>
          <summary>{policy.category} · {policy.legalBasis} · {t('Минимум, лет')} {policy.minimumYears}
            {counts.data && <> · {t('Потенциально подходят')} {c.suggested} · {t('Применимость подтверждена')} {c.confirmed}</>}</summary><PolicyDetails policy={policy} />
          {counts.data && <div className="file-list-details">
            {c.total === 0 && <p>{t('В выбранном сборе совпадений с этой политикой нет.')}</p>}
            <p>{t('Нужен год события')} {c.missingYear} · {t('Действует нормативный минимум')} {c.active} · {t('Минимальный срок истёк')} {c.expired}</p>
            <div className="result-actions">
              <button className="button button-light" onClick={() => setRule({ mode: 'rule:' + policy.id + ':suggested', name: policy.category })}>{t('Показать кандидатов')}</button>
              <button className="button button-light" onClick={() => setRule({ mode: 'rule:' + policy.id + ':confirmed', name: policy.category })}>{t('Показать подтверждённые')}</button>
            </div>
          </div>}
        </details>
      })}
    </section>
    {rule && runId && <div ref={ruleResults}><DocumentBrowser key={implId + runId + rule.mode} implId={implId} runId={runId} onGraph={onGraph}
      ruleMode={rule.mode} ruleName={rule.name} onRetentionChanged={counts.refresh} /></div>}
    <TemplateEditor counts={counts.data} onSaved={counts.refresh}
      onRule={template => setRule({ mode: 'rule:' + template.id, name: template.name })} />
  </>
}

function TemplateEditor({ counts, onSaved, onRule }: {
  counts?: Record<string, RuleCounts>; onSaved: () => void; onRule: (template: DocumentTemplate) => void
}) {
  const notify = useNotify()
  const confirm = useConfirm()
  const templates = useQuery<DocumentTemplate[]>(templatesPath)
  const [draft, setDraft] = useState<DocumentTemplate | null>(null)
  const [detail, setDetail] = useState<DocumentTemplate | null>(null)
  const [templateSearch, setTemplateSearch] = useState('')
  const matchingTemplates = templates.data?.filter(item => [item.name, item.pathContains, item.nameContains, item.contentContains].some(value => (value ?? '').toLocaleLowerCase().includes(templateSearch.trim().toLocaleLowerCase())))
  const detailsDialog = useRef<HTMLDialogElement>(null)
  useEffect(() => { if (detail) { detailsDialog.current?.showModal(); detailsDialog.current?.querySelector<HTMLElement>('h2')?.focus() } }, [detail])
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<unknown>()
  const editor = useRef<HTMLDialogElement>(null)
  useEffect(() => {
    if (draft && editor.current && !editor.current.open) editor.current.showModal()
  }, [draft])
  async function closeEditor() {
    if (busy) return
    const original = templates.data?.find(item => item.id === draft?.id) ?? emptyTemplate
    const changed = draft && JSON.stringify(draft) !== JSON.stringify(original)
    if (changed && !await confirm(t("В шаблоне есть несохранённые изменения. Закрыть форму?"), t("Закрыть без сохранения"))) return
    setDraft(null)
    setError(undefined)
  }
  const inYears = draft?.retentionYears != null

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!draft || busy) return
    setBusy(true); setError(undefined)
    try {
      await requestJson(draft.id ? templatesPath + '/' + draft.id : templatesPath,
        { method: draft.id ? 'PUT' : 'POST', body: JSON.stringify(draft) })
      notify(draft.id ? t("Шаблон обновлён") : t("Шаблон добавлен"))
      setDraft(null); templates.refresh(); onSaved()
    } catch (failure) { setError(failure) }
    finally { setBusy(false) }
  }

  async function remove(template: DocumentTemplate) {
    if (!await confirm((t("Удалить шаблон «") + (template.name) + t("»? Его срок хранения перестанет применяться.")), t("Удалить"))) return
    setBusy(true); setError(undefined)
    try {
      await requestVoid(templatesPath + '/' + template.id, { method: 'DELETE' })
      notify(t("Шаблон удалён"))
      if (draft?.id === template.id) setDraft(null)
      templates.refresh(); onSaved()
    } catch (failure) { setError(failure) }
    finally { setBusy(false) }
  }

  return <>
    <Heading title={t("Шаблоны")} tail={t("документов")} action={<button className="button button-dark" type="button" disabled={busy} onClick={() => { setError(undefined); setDraft(emptyTemplate) }}><Plus size={16} /> {t(" Добавить шаблон")}</button>} />
    <section className="panel results-panel">
    <div className="panel-header"><h2>{t("Настроенные шаблоны")}</h2>{templates.data && <span className="result-badge">{templates.data.length}</span>}</div>
    <Status {...templates} empty={templates.data?.length === 0 ? t("Создайте шаблон, чтобы применять срок хранения к подходящим документам.") : undefined} />
    <label className="results-field template-search">{t("Поиск шаблонов")}<input type="search" value={templateSearch} placeholder={t("Название или условие шаблона")} onChange={event => setTemplateSearch(event.target.value)} /></label>
    {templates.data && <p className="filtered-count">{t("Найдено:")} {matchingTemplates?.length} {t("из")} {templates.data.length}</p>}
    {templates.data?.length !== 0 && matchingTemplates?.length === 0 && <p className="empty-note">{t("Шаблоны не найдены")}</p>}
    <div className="result-list template-list">{matchingTemplates?.map(template => <div className="template-list-row" key={template.id}>
      <button className="template-name file-list-main" type="button" onClick={() => setDetail(template)}><File size={18} /><span><strong>{template.name}</strong><small>{duration(template.retentionYears, template.retentionDays)} {t(" с последнего изменения")}</small></span></button>
      <div className="file-row-actions"><button className="button button-light" type="button" disabled={busy} onClick={() => { setError(undefined); setDraft(template) }}>{t("Изменить")}</button>
      <button className="button button-light" type="button" disabled={busy} onClick={() => void remove(template)}>{t("Удалить")}</button></div>
      {counts && <button className="button button-light" type="button" onClick={() => onRule(template)}>{t('Документы')} · {counts[template.id]?.total ?? 0}</button>}
    </div>)}</div>
    {detail && <dialog ref={detailsDialog} className="create-dialog template-details-dialog" aria-labelledby="template-details-title" onCancel={() => setDetail(null)}>
      <div className="dialog-header"><h2 id="template-details-title" tabIndex={-1}>{detail.name}</h2><DialogClose onClose={() => setDetail(null)} /></div>
      <dl className="template-detail-grid"><div><dt>{t("Срок хранения")}</dt><dd>{duration(detail.retentionYears, detail.retentionDays)} {t(" с последнего изменения")}</dd></div>
        <div><dt>{t('Категория документа')}</dt><dd>{detail.category ? documentCategories[detail.category] : t('Без ограничения')}</dd></div>
        {([['pathContains', t("Путь содержит")], ['nameContains', t("Имя содержит")], ['contentContains', t("Содержимое содержит")]] as const).map(([key, title]) => <div key={key}><dt>{title}</dt><dd>{detail[key] || t("Без ограничения")}</dd></div>)}
      </dl><p className="form-help">{t("Документ должен соответствовать всем заданным условиям. Срок отсчитывается от даты последнего изменения файла.")}</p>
      <div className="dialog-actions"><button className="button button-light" onClick={() => setDetail(null)}>{t("Закрыть")}</button><button className="button button-dark" onClick={() => { setDraft(detail); setDetail(null); setError(undefined) }}>{t("Изменить шаблон")}</button></div>
    </dialog>}
    {draft && <dialog ref={editor} className="create-dialog document-template-dialog" aria-labelledby="template-title"
      onCancel={event => { event.preventDefault(); void closeEditor() }}>
      <div className="dialog-header"><h2 id="template-title">{draft.id ? t("Изменить шаблон") : t("Новый шаблон")}</h2><DialogClose onClose={() => void closeEditor()} disabled={busy} /></div>
      <form className="document-template-form" onSubmit={save}>
      <div className="impl-field-grid">
        <label className="results-field">{t("Название")}<input autoFocus required maxLength={120} value={draft.name} onChange={event => setDraft({ ...draft, name: event.target.value })} /></label>
        <div className="template-duration">
          <label className="results-field">{t("Срок хранения")}<input required type="number" min={1} max={inYears ? 100 : 36500}
            value={(inYears ? draft.retentionYears : draft.retentionDays) || ''}
            onChange={event => setDraft({ ...draft, [inYears ? 'retentionYears' : 'retentionDays']: Number(event.target.value) })} /></label>
          <label className="results-field">{t("Единица")}<Select value={inYears ? 'years' : 'days'} onChange={event => {
            const useYears = event.target.value === 'years'
            setDraft({ ...draft, retentionDays: useYears ? null : 0, retentionYears: useYears ? 0 : null })
          }}><option value="days">{t("Дни")}</option><option value="years">{t("Годы")}</option></Select></label>
        </div>
        <label className="results-field">{t('Категория документа')}<select value={draft.category ?? ''} onChange={event => setDraft({ ...draft, category: (event.target.value || null) as Category | null })}>
          <option value="">{t('Без ограничения')}</option>
          {Object.entries(documentCategories).map(([id, label]) => <option value={id} key={id}>{label}</option>)}
        </select></label>
        {([['pathContains', t("Фрагмент пути")], ['nameContains', t("Фрагмент имени")], ['contentContains', t("Фрагмент содержимого")]] as const).map(([key, title]) =>
          <label className="results-field" key={key}>{title}<input maxLength={512} value={draft[key]} onChange={event => setDraft({ ...draft, [key]: event.target.value })} /></label>)}
      </div>
      <p className="page-lead">{t("Заполните хотя бы одно условие. Все заполненные условия должны совпасть. После изменения условия по содержимому запустите сбор заново.")}</p>
      {draft.category && <p className="form-help">{t('Шаблон сопоставляется со всеми документами нужной категории. Для предполагаемой категории срок появится после подтверждения.')}</p>}
      <Status loading={false} error={error} />
      <div className="dialog-actions">
        <button className="button button-light" type="button" disabled={busy} onClick={() => void closeEditor()}>{t("Отмена")}</button>
        <button className="button button-dark" disabled={busy || (!draft.category && ![draft.pathContains, draft.nameContains, draft.contentContains].some(value => value.trim()))}>{t("Сохранить шаблон")}</button>
      </div>
    </form></dialog>}
    {!draft && <Status loading={false} error={error} />}
  </section></>
}

export function DocumentBrowser({ implId, runId, onGraph, ruleMode, ruleName, onRetentionChanged }: {
  implId: string; runId: string; onGraph?: (path: string) => void
  ruleMode?: string; ruleName?: string; onRetentionChanged?: () => void
}) {
  const [search, setSearch] = useState('')
  const [inspected, setInspected] = useState('')
  const [mode, setMode] = useState('all')
  const [offset, setOffset] = useState(0)
  const data = useQuery<DocumentPage>(url('/api/documents/' + encodeURIComponent(implId), { run: runId || null, search, mode: ruleMode ?? mode, offset, limit: PAGE_SIZE }))
  const [selected, setSelected] = useState<string[]>([])
  const policyId = ruleMode?.match(/^rule:([^:]+):(?:suggested|confirmed)$/)?.[1]
  return <section className="panel results-panel">
    <h2>{ruleName ?? t("Сопоставление с шаблонами")}</h2>
    <div className="results-toolbar">
      <label className="results-field">{t("Поиск по имени или пути")}<input type="search" value={search} onChange={event => { setSearch(event.target.value); setOffset(0) }} /></label>
      {!ruleMode && <label className="results-field">{t("Показать")}<Select value={mode} onChange={event => { setMode(event.target.value); setOffset(0) }}>
        <option value="matched">{t("Совпадения и ожидающие сбора")}</option><option value="all">{t("Все документы")}</option><option value="active">{t("Действует срок хранения")}</option><option value="expired">{t("Срок хранения истёк")}</option><option value="unclassified">{t("Без шаблона")}</option><option value="blocked">{t("Удаление заблокировано")}</option>
      </Select></label>}
    </div>
    <Status {...data} empty={data.data?.items.length === 0 ? t("Документы по выбранным условиям не найдены.") : undefined} />
    {policyId && <RetentionBatchForm implId={implId} runId={runId} policyId={policyId} selected={selected}
      visiblePaths={data.data?.items.map(item => item.path) ?? []} onSelect={setSelected}
      onSaved={() => { data.refresh(); onRetentionChanged?.() }} />}

<PagedContent header={data.data && <p className="filtered-count">{t("Найдено:")} {(data.data.total ?? 0).toLocaleString(locale())}</p>} totalPages={data.data?.total != null ? Math.ceil(data.data.total / PAGE_SIZE) : undefined} index={offset / PAGE_SIZE} busy={data.loading} hasNext={data.data?.nextOffset != null}
      onBack={() => setOffset(Math.max(0, offset - PAGE_SIZE))} onNext={() => setOffset(data.data?.nextOffset ?? offset)} onPage={page => setOffset(page * PAGE_SIZE)} >
    <div className="result-list">{data.data?.items.map(item => <div key={item.path}>
      {policyId && <label><input type="checkbox" checked={selected.includes(item.path)}
        disabled={selected.length >= 100 && !selected.includes(item.path)}
        onChange={event => {
          const checked = event.target.checked
          setSelected(current => checked ? [...current, item.path] : current.filter(path => path !== item.path))
        }} />{' '}{t('Выбрать документ')} · {item.path.slice(item.path.lastIndexOf('/') + 1)}</label>}
      <details className="result-row file-list-row">
      <summary><File size={18} /><span><strong>{item.path.slice(item.path.lastIndexOf('/') + 1)}</strong><small>{item.path}</small></span>
        <span className={'result-badge' + (item.deleteBlocked ? ' attention' : '')}>{item.needsScan ? t("Требуется новый сбор") : item.deleteBlocked ? t("Удаление заблокировано") : item.templates.length ? t("Срок хранения истёк") : t("Без шаблона")}</span><ChevronRight size={16} className="file-list-chevron" />
      </summary><div className="file-list-details">
      <p>{classificationLabel(item.classification)}</p>
      {item.classification?.state === 'CONFIRMED' && <p>{t('Категория подтверждена пользователем')}</p>}
      {item.classification?.evidence.map(evidence => <p key={evidence.category}>
        {documentCategories[evidence.category]} · {classificationEvidence(evidence)}
      </p>)}
      {item.templates.map(template => <div key={template.id}><p>{template.name} · {retentionLabel(template)}
        {template.retainUntil && ' · ' + (template.policy ? template.retainUntil.slice(0, 10) : date(template.retainUntil))}
        {template.calculation && <> · {template.policy?.startEvent} {template.calculation.eventYear} · {t('Начало отсчёта')} {template.calculation.startDate}</>}</p>
        <PolicyEventEvidence evidence={template.eventEvidence} confirmedYear={template.eventYear} /></div>)}
      <div className="result-actions"><button className="button button-light" onClick={() => setInspected(item.path)}>{t("Подробнее")}</button>
      {onGraph && <button className="button button-light" type="button" onClick={() => onGraph(item.path)}>{t("Открыть связи ")}<ArrowRight size={14} /></button>}</div></div>
    </details></div>)}</div>
    </PagedContent>
    {inspected && <DocumentInfoDialog implId={implId} runId={runId} path={inspected} onClose={() => setInspected('')} onGraph={onGraph}
      onRetentionChanged={() => { data.refresh(); onRetentionChanged?.() }} />}
  </section>
}

type GraphResponse = { runId: string; items: DocumentItem[]; edges: GraphEdge[]; complete: boolean }
const noGraphItems: DocumentItem[] = []

function DependencyGraphBrowser({ implId, runId, target }: { implId: string; runId: string; target: string }) {
  const graph = useQuery<GraphResponse>(url('/api/documents/' + encodeURIComponent(implId) + '/graph', { run: runId || null }))
  const nodes = graph.data?.items ?? noGraphItems
  const [selectedPath, setSelectedPath] = useState(target)
  const [search, setSearch] = useState('')
  const [browse, setBrowse] = useState(false)
  const [offset, setOffset] = useState(0)
  const focus = nodes.find(node => node.path === selectedPath)
  const graphPanel = useRef<HTMLElement>(null)
  const error = graph.error instanceof ApiError && runUnavailableMessage(graph.error.status)
    ? new Error(t(runUnavailableMessage(graph.error.status)!)) : graph.error
  const matchingNodes = nodes.filter(item => !search.trim() || item.path.toLocaleLowerCase(locale()).includes(search.trim().toLocaleLowerCase(locale())))
  const listVisible = browse || search.trim().length > 0
  const pageSize = 15
  const visibleNodes = matchingNodes.slice(offset, offset + pageSize)

  useEffect(() => {
    setOffset(0)
  }, [search])

  useEffect(() => {
    if (!focus) return
    graphPanel.current?.scrollIntoView({ behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth', block: 'start' })
    graphPanel.current?.querySelector<HTMLElement>('h2')?.focus({ preventScroll: true })
  }, [focus?.path])

  const open = useCallback((path: string) => {
    setSelectedPath(path)
    setSearch('')
    setBrowse(false)
    setOffset(0)
  }, [])

  return <>
    <section className="panel results-panel document-search">
      <div className="panel-header"><h2>{t('Выберите документ')}</h2>
        <button type="button" className={'button ' + (browse ? 'button-dark' : 'button-light')} aria-pressed={browse}
          onClick={() => { setBrowse(value => !value); setOffset(0) }}>{browse ? t('Скрыть список') : t('Все файлы')}</button></div>
      <PagedContent showPagination={listVisible} header={<label className="results-field">{t('Имя файла или часть пути')}
        <input type="search" placeholder={t('Начните вводить имя документа')} value={search} onChange={event => { setSearch(event.target.value); setBrowse(false) }} />
      </label>} totalPages={Math.ceil(matchingNodes.length / pageSize)} index={offset / pageSize} busy={graph.loading}
        hasNext={offset + pageSize < matchingNodes.length} onBack={() => setOffset(Math.max(0, offset - pageSize))}
        onNext={() => setOffset(offset + pageSize)} onPage={page => setOffset(page * pageSize)}>
        {listVisible && <>
          <Status {...graph} error={error} empty={matchingNodes.length === 0 ? t('Документы не найдены. Попробуйте другую часть имени или пути.') : undefined} />
          <div className="document-search-results">{visibleNodes.map(item =>
            <button className="document-search-option" key={item.path} type="button" onClick={() => open(item.path)}>
              <File size={18} /><span><strong>{item.path.slice(item.path.lastIndexOf('/') + 1)}</strong><small>{item.path}</small></span><ArrowRight size={16} />
            </button>)}</div>
        </>}
      </PagedContent>
      {!listVisible && <Status {...graph} error={error} />}
    </section>
    {selectedPath && <section ref={graphPanel} className="panel results-panel graph-result-panel">
      <div className="panel-header"><h2 tabIndex={-1}>{t('Связи выбранного документа')}</h2>
        <button type="button" className="button button-light" onClick={() => setSelectedPath('')}>{t('Снять выбор')}</button></div>
      <Status {...graph} error={error} empty={graph.data && !focus ? t('Документ не найден в выбранном сборе.') : undefined} />
      {focus && graph.data && <>
        <ReferenceGraph focus={focus} edges={graph.data.edges} onOpen={open} />
      </>}
    </section>}
  </>
}

function ReferenceGraph({ focus, edges, onOpen }: { focus: DocumentItem; edges: GraphEdge[]; onOpen: (path: string) => void }) {
  const marker = 'reference-arrow-' + useId().replace(/:/g, '')
  const [offset, setOffset] = useState(0)
  const [relatedOffset, setRelatedOffset] = useState(0)
  const limit = 8
  const path = focus.path
  const allEdges = useMemo(() => uniqueGraphEdges(edges), [edges])
  const incoming = allEdges.filter(edge => edge.directed && edge.toPath === path)
  const outgoing = allEdges.filter(edge => edge.directed && edge.fromPath === path)
  const unknownLabel = t('Связь с неизвестным происхождением')
  const hasUnknown = [...incoming, ...outgoing].some(edge => edge.kind === 'REFERENCE_SOURCE_UNKNOWN')
  const related = allEdges.filter(edge => !edge.directed && (edge.fromPath === path || edge.toPath === path))
  const count = Math.max(incoming.length, outgoing.length)
  const pageCount = Math.max(1, Math.ceil(count / limit))
  const start = Math.min(offset, (pageCount - 1) * limit)
  const relatedPageCount = Math.max(1, Math.ceil(related.length / limit))
  const relatedStart = Math.min(relatedOffset, (relatedPageCount - 1) * limit)
  const visibleIncoming = incoming.slice(start, start + limit)
  const visibleOutgoing = outgoing.slice(start, start + limit)
  const visibleRelated = related.slice(relatedStart, relatedStart + limit)
  const y = (index: number, total: number) => 100 * (index + .5) / total
  const filename = (value: string) => value.slice(value.lastIndexOf('/') + 1)
  const neighbors = (links: GraphEdge[], side: 'incoming' | 'outgoing') => links.map((edge, index) => {
    const neighbor = side === 'incoming' ? edge.fromPath : edge.toPath
    const description = edge.kind === 'REFERENCE_SOURCE_UNKNOWN' ? neighbor + ' · ' + unknownLabel : neighbor
    return <button key={neighbor} type="button" title={description} aria-label={t('Открыть связи документа ') + description}
      style={{ top: y(index, links.length) + '%' }} className={'document-node document-node-' + side} onClick={() => onOpen(neighbor)}>
      <File size={15} /><span>{filename(neighbor)}</span>
      {edge.kind === 'REFERENCE_SOURCE_UNKNOWN' && <strong aria-hidden="true">?</strong>}
    </button>
  })
  return <figure className="reference-graph">
    <figcaption><span>{t('Входящие ссылки · ')}{incoming.length}</span><span>{t('Выбранный документ')}</span><span>{t('Исходящие ссылки · ')}{outgoing.length}</span></figcaption>
    <PagedContent totalPages={pageCount} busy={false} index={start / limit} hasNext={start + limit < count}
      onBack={() => setOffset(Math.max(0, start - limit))} onNext={() => setOffset(start + limit)} onPage={page => setOffset(page * limit)}>
      <div className="reference-graph-canvas" style={{ height: Math.max(190, 60 * Math.max(visibleIncoming.length, visibleOutgoing.length)) }}>
        <svg className="reference-graph-edges" viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden="true">
          <defs><marker id={marker} markerWidth="3" markerHeight="3" refX="2" refY="1.5" orient="auto"><path d="M 0 0 L 2 1.5 L 0 3" fill="none" stroke="currentColor" /></marker></defs>
          {visibleIncoming.map((edge, index) => <path key={edge.fromPath} d={`M 28 ${y(index, visibleIncoming.length)} C 33 ${y(index, visibleIncoming.length)}, 33 50, 37 50`} strokeDasharray={edge.kind === 'REFERENCE_SOURCE_UNKNOWN' ? '2 2' : undefined} markerEnd={`url(#${marker})`} />)}
          {visibleOutgoing.map((edge, index) => <path key={edge.toPath} d={`M 63 50 C 67 50, 67 ${y(index, visibleOutgoing.length)}, 72 ${y(index, visibleOutgoing.length)}`} strokeDasharray={edge.kind === 'REFERENCE_SOURCE_UNKNOWN' ? '2 2' : undefined} markerEnd={`url(#${marker})`} />)}
        </svg>
        <div className="graph-neighbors" data-label={t('Ссылаются на документ')}>{neighbors(visibleIncoming, 'incoming')}</div>
        <div className="document-node document-node-focus" title={path}><File size={18} /><strong>{filename(path)}</strong>
          {focus.deleteBlocked && <span className="result-badge attention">{t('Защищён')}</span>}</div>
        <div className="graph-neighbors" data-label={t('Документ ссылается на')}>{neighbors(visibleOutgoing, 'outgoing')}</div>
      </div>
    </PagedContent>
    {hasUnknown && <small>{t('Связи с неизвестным происхождением обозначены пунктиром и знаком «?».')}</small>}
    <p className="reference-graph-path">{path}</p>
    {focus.templates.map(rule => <div key={rule.id}><p>{rule.name} · {retentionLabel(rule)}</p>
      <PolicyEventEvidence evidence={rule.eventEvidence} confirmedYear={rule.eventYear} /></div>)}
    {!count && !related.length && <p className="empty-note">{t('В выбранном сборе прямых ссылок для этого документа не найдено.')}</p>}
    <section className="related-documents">
      <h3>{t('Косвенные связи')}</h3>
      <small>{t('Совпадения содержимого показывают общие данные, но сами по себе не доказывают зависимость или безопасность удаления.')}</small>
      {related.length === 0 && <small>{t('Совпадений по содержимому не найдено.')}</small>}
      <PagedContent totalPages={relatedPageCount} busy={false} index={relatedStart / limit} hasNext={relatedStart + limit < related.length}
        onBack={() => setRelatedOffset(Math.max(0, relatedStart - limit))} onNext={() => setRelatedOffset(relatedStart + limit)}
        onPage={page => setRelatedOffset(page * limit)}>
        <div className="related-document-list">{visibleRelated.map(edge => {
          const neighbor = edge.fromPath === path ? edge.toPath : edge.fromPath
          return <article className="related-document" key={`${edge.kind}-${edge.fromPath}-${edge.toPath}`}>
            <button type="button" className="file-list-main related-document-open" onClick={() => onOpen(neighbor)}>
              <File size={18} /><span><strong>{filename(neighbor)}</strong><small>{neighbor}</small>
              <span className="result-badge">{t(relationLabel(edge.kind as RelationKind, edge.sharedFragments))}</span>
            </span><ArrowRight size={16} /></button>
            <details className="related-document-evidence"><summary>{t('Основание связи')}</summary>
              <p>{edge.basis}</p><p>{t('Алгоритм')}: {edge.algorithm}</p>
              {edge.evidence.map((proof, index) => <small key={`${proof.kind}-${index}`}>{t(referenceProofLabel(proof.kind))}: <code>{proof.value}</code></small>)}
              {edge.kind === 'IDENTICAL_CONTENT' && <small>{t('Связь не означает, что файл нужно удалять.')}</small>}
            </details>
          </article>
        })}</div>
      </PagedContent>
    </section>
  </figure>
}

export function GraphPage({ items, implId, runId, target, onImpl, onRun }: {
  items: Connection[]; implId: string; runId: string; target: string; onImpl: (id: string) => void; onRun: (id: string) => void
}) {
  return <><Heading title={t('Граф')} tail={t('зависимостей')} />
    <section className="panel results-panel"><div className="results-toolbar">
      <ConnectionPicker items={items} value={implId} onChange={onImpl} />
      <RunPicker key={implId} implId={implId} value={runId} onChange={onRun} completedOnly latestByDefault />
    </div></section>
    {!implId && <p className="empty-note">{t("Выберите файловое или S3‑подключение, чтобы открыть граф выбранного сбора.")}</p>}
    {implId && <DependencyGraphBrowser key={JSON.stringify([implId, runId, target])} implId={implId} runId={runId} target={target} />}
  </>
}

function parseLocation(path: string): Location | null {
  const match = /^s3:\/\/([^/]+)\/(.+)$/s.exec(path)
  return match ? { bucket: match[1], key: match[2] } : null
}

const filesystemArchivePath = (implId: string) => '/api/documents/' + encodeURIComponent(implId) + '/archive'

export function ArchiveButton({ implId, path, label = t("Создать архивную копию"), primary = false, onArchived, onBusyChange, formatError }: {
  implId: string; path: string; label?: string; primary?: boolean; onArchived?: () => void; onBusyChange?: (busy: boolean) => void; formatError?: (error: unknown) => unknown
}) {
  const notify = useNotify()
  const confirm = useConfirm()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<unknown>()
  const [done, setDone] = useState(false)
  async function archiveFile() {
    setBusy(true)
    onBusyChange?.(true)
    setError(undefined)
    try {
      if (path.startsWith('file:///')) {
        if (await confirm(t("Создать архивную копию?\n") + path, t("Создать копию"))) {
          await requestJson(filesystemArchivePath(implId), { method: 'POST', body: JSON.stringify({ path }) })
          setDone(true)
          notify(t("Архивная копия создана"))
          onArchived?.()
        }
        return
      }
      const source = parseLocation(path)
      if (!source) throw new Error(t("Неизвестный формат пути документа."))
      const base = implPath(implId) + '/archive'
      const preview = await requestJson<ArchivePreview>(base + '/preview', { method: 'POST', body: JSON.stringify(source) })
      if (await confirm(t("Создать архивную копию?\n") + location(preview.source) + '\n→ ' + location(preview.destination), t("Создать копию"))) {
        await requestJson(base + '/confirm', { method: 'POST', body: JSON.stringify({ confirmed: true, preview }) })
        setDone(true)
          notify(t("Архивная копия создана"))
        onArchived?.()
      }
    } catch (failure) { setError(failure) }
    finally { setBusy(false); onBusyChange?.(false) }
  }
  return <div><button type="button" className={'button ' + (primary ? 'button-dark' : 'button-light')} disabled={busy || done} onClick={() => void archiveFile()}>
    <Archive size={14} /> {done ? t("Копия в архиве") : busy ? t("Обработка…") : label}
  </button><Status loading={false} error={formatError ? formatError(error) : error} /></div>
}

export function ArchivePage({ items, implId, onImpl }: { items: Connection[]; implId: string; onImpl: (id: string) => void }) {
  const [creating, setCreating] = useState(false)
  const [revision, setRevision] = useState(0)
  const source = items.find(item => item.id === implId)?.sourceId
  return <><Heading title={t("Архив")} tail={t("файлов")} action={<button className="button button-dark" disabled={!source || !supportsCollection(source)} onClick={() => setCreating(true)}><Plus size={16} />{t('Создать архивную копию')}</button>} />
    <section className="panel results-panel"><ConnectionPicker items={items} value={implId} onChange={onImpl} /></section>
    {!implId && <section className="panel results-panel"><p className="empty-note">{t("Выберите источник, чтобы посмотреть его архивные копии.")}</p></section>}
    {source === S3_SOURCE && <ArchiveEntries key={implId + revision} implId={implId} />}
    {source === FILE_STORAGE_SOURCE && <FilesystemArchiveEntries key={implId + revision} implId={implId} />}
    {creating && implId && <ArchiveCreateDialog key={implId} implId={implId} onClose={() => setCreating(false)} onArchived={() => { setCreating(false); setRevision(value => value + 1) }} />}
  </>
}

type FilesystemCopy = { id: string; path: string; sizeBytes: number; createdAt: string }

function FilesystemArchiveEntries({ implId }: { implId: string }) {
  const confirm = useConfirm()
  const notify = useNotify()
  const [busy, setBusy] = useState('')
  const [error, setError] = useState<unknown>()
  const [offset, setOffset] = useState(0)
  const base = filesystemArchivePath(implId)
  const [inspected, setInspected] = useState<FilesystemCopy | null>(null)
  const entries = useQuery<Page<FilesystemCopy>>(url(base, { offset, limit: PAGE_SIZE }))
  async function remove(item: FilesystemCopy) {
    if (busy) return
    setBusy(item.id); setError(undefined)
    try {
      if (!await confirm(t('Удалить только архивную копию? Исходный документ останется без изменений. Восстановить копию после удаления нельзя.') + '\n' + item.path, t('Удалить'))) return
      await requestVoid(base + '/' + encodeURIComponent(item.id), { method: 'DELETE' })
      notify(t('Архивная копия удалена. Исходный документ сохранён.'))
      if (entries.data?.items.length === 1 && offset > 0) setOffset(offset - PAGE_SIZE)
      else entries.refresh()
    } catch (failure) { setError(failure) }
    finally { setBusy('') }
  }
  return <section className="panel results-panel">

<PagedContent header={<h2>{t("Архивные копии")}</h2>} showPagination={Boolean(entries.data?.items.length)} totalPages={entries.data?.total != null ? Math.ceil(entries.data.total / PAGE_SIZE) : undefined} index={offset / PAGE_SIZE} busy={entries.loading} hasNext={entries.data?.nextOffset != null}
      onBack={() => setOffset(offset - PAGE_SIZE)} onNext={() => setOffset(entries.data?.nextOffset ?? offset)} onPage={page => setOffset(page * PAGE_SIZE)} >
    <Status {...entries} empty={entries.data?.items.length === 0 ? t("Архивных копий пока нет.") : undefined} />
    <Status loading={false} error={error} />
    <div className="result-list">{entries.data?.items.map(item => <details className="result-row file-list-row" key={item.id}><summary><File size={18} />
      <span><strong>{item.path.slice(item.path.lastIndexOf('/') + 1)}</strong><small>{item.path} · {date(item.createdAt)} · {size(item.sizeBytes)}</small></span><ChevronRight size={16} className="file-list-chevron" /></summary>
      <div className="file-list-details"><dl className="result-details"><div><dt>{t("Создан")}</dt><dd>{date(item.createdAt)}</dd></div><div><dt>{t("Размер")}</dt><dd>{size(item.sizeBytes)}</dd></div><div><dt>ID</dt><dd>{item.id}</dd></div></dl>
      <div className="result-actions archive-row-actions"><button className="button button-light" onClick={() => setInspected(item)}>{t("Подробнее")}</button><a className="button button-light" href={base + '/' + encodeURIComponent(item.id) + '/download'}>{t("Скачать")}</a><button className="button button-light" disabled={Boolean(busy) || entries.loading} onClick={() => void remove(item)}><Trash2 size={14}/>{busy === item.id ? t('Обработка…') : t('Удалить копию')}</button></div>
    </div></details>)}</div>
    </PagedContent>
    {inspected && <DocumentInfoDialog implId={implId} path={inspected.path} archive={inspected} onClose={() => setInspected(null)} />}
  </section>
}

function ArchiveEntries({ implId }: { implId: string }) {
  const [inspected, setInspected] = useState<ArchiveEntry | null>(null)
  const notify = useNotify()
  const confirm = useConfirm()
  const [state, setState] = useState('ARCHIVED')
  const [offset, setOffset] = useState(0)
  const [busy, setBusy] = useState('')
  const [error, setError] = useState<unknown>()
  const [notice, setNotice] = useState('')
  const base = implPath(implId) + '/archive'
  const entries = useQuery<Page<ArchiveEntry>>(url(base, { state, offset, limit: PAGE_SIZE }))
  async function removeCopy(item: ArchiveEntry) {
    if (busy) return
    setBusy(item.id); setError(undefined); setNotice('')
    try {
      if (!await confirm(t('Удалить только архивную копию? Исходный документ останется без изменений. Восстановить копию после удаления нельзя.') + '\n' + location(item.details.source), t('Удалить'))) return
      await requestVoid(base + '/' + encodeURIComponent(item.id) + '/copy', { method: 'DELETE' })
      notify(t('Архивная копия удалена. Исходный документ сохранён.'))
      if (entries.data?.items.length === 1 && offset > 0) setOffset(offset - PAGE_SIZE)
      else entries.refresh()
    } catch (failure) { setError(failure) }
    finally { setBusy('') }
  }
  async function change(item: ArchiveEntry, action: 'restore' | 'undo-restore' | 'delete', cascade = false) {
    setBusy(item.id); setError(undefined); setNotice('')
    try {
      const entry = base + '/' + encodeURIComponent(item.id)
      if (action === 'delete') {
        const plan = await requestJson<{ ids: string[]; paths: string[] }>(url(entry + '/delete-plan', { cascade: String(cascade) }))
        const question = cascade ? t("Удалить перечисленные файлы и их архивные копии?") : t("Удалить только этот документ и его архивную копию?")
        if (!await confirm(question + '\n' + plan.paths.join('\n'), t("Удалить"))) return
        await requestJson(url(entry, { cascade: String(cascade) }),
          { method: 'DELETE', body: JSON.stringify({ ids: plan.ids }) })
      } else {
        await requestJson(entry + '/' + action, { method: 'POST' })
      }
      setNotice(action === 'delete' ? t("Файл и архивная копия удалены.") : action === 'restore' ? t("Файл восстановлен.") : t("Восстановление отменено."))
      notify(action === 'delete' ? t("Файл и архивная копия удалены") : action === 'restore' ? t("Файл восстановлен") : t("Восстановление отменено"))
      if (entries.data?.items.length === 1 && offset > 0) setOffset(offset - PAGE_SIZE)
      else entries.refresh()
    } catch (failure) { setError(failure) }
    finally { setBusy('') }
  }
  return <section className="panel results-panel">
    <div className="panel-header"><h2>{t('Архивные копии')}</h2></div>
<PagedContent header={<label className="results-field">{t("Состояние ")}<Select value={state} onChange={event => { setState(event.target.value); setOffset(0); setNotice(''); setError(undefined) }}>
        {Object.entries(archiveLabels).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
      </Select>
    </label>} showPagination={Boolean(entries.data?.items.length)} totalPages={entries.data?.total != null ? Math.ceil(entries.data.total / PAGE_SIZE) : undefined} index={offset / PAGE_SIZE} busy={entries.loading} hasNext={entries.data?.nextOffset != null}
      onBack={() => setOffset(offset - PAGE_SIZE)} onNext={() => setOffset(entries.data?.nextOffset ?? offset)} onPage={page => setOffset(page * PAGE_SIZE)} >
    <Status {...entries} empty={entries.data?.items.length === 0 ? t("В этом состоянии файлов нет.") : undefined} />
    <Status loading={false} error={error} />
    {notice && <p className="action-feedback success-feedback" role="status">{notice}</p>}
    <div className="result-list">{entries.data?.items.map(item => <details className="result-row file-list-row" key={item.id}>
      <summary><File size={18} /><span><strong>{item.details.source.key.slice(item.details.source.key.lastIndexOf('/') + 1) || location(item.details.source)}</strong><small>{location(item.details.source)} · {date(item.createdAt)} · {size(item.details.sizeBytes)}</small></span><ChevronRight size={16} className="file-list-chevron" /></summary>
      <dl className="result-details"><div><dt>{t("Архивная копия")}</dt><dd>{location(item.details.destination)}</dd></div></dl>
      <div className="result-actions"><button className="button button-light" onClick={() => setInspected(item)}>{t("Подробнее")}</button>
        {item.state === 'ARCHIVED' && <ArchiveAction disabled={Boolean(busy)} onClick={() => void change(item, 'restore')}>{t("Восстановить")}</ArchiveAction>}
        {item.state === 'RESTORED' && <ArchiveAction disabled={Boolean(busy)} onClick={() => void change(item, 'undo-restore')}>{t("Отменить восстановление")}</ArchiveAction>}
        {['ARCHIVED', 'RESTORED'].includes(item.state) && <>
          <ArchiveAction disabled={Boolean(busy)} onClick={() => void removeCopy(item)}><Trash2 size={14}/>{t('Удалить копию')}</ArchiveAction>
          <details className="archive-danger-actions"><summary>{t('Удаление исходных документов')}</summary><div className="archive-row-actions">
            <ArchiveAction disabled={Boolean(busy)} onClick={() => void change(item, 'delete')}>{t('Удалить документ и копию')}</ArchiveAction>
            <ArchiveAction disabled={Boolean(busy)} onClick={() => void change(item, 'delete', true)}>{t("Удалить каскадно")}</ArchiveAction>
          </div></details>
        </>}
      </div>
    </details>)}</div>
    </PagedContent>
    {inspected && <DocumentInfoDialog implId={implId} path={location(inspected.details.source)} archive={{ id: inspected.id, createdAt: inspected.createdAt, sizeBytes: inspected.details.sizeBytes, state: inspected.state, destination: location(inspected.details.destination) }} onClose={() => setInspected(null)} />}
  </section>
}

function ArchiveAction({ children, disabled, onClick }: { children: ReactNode; disabled: boolean; onClick: () => void }) {
  return <button type="button" className="button button-light" disabled={disabled} onClick={onClick}>{children}</button>
}
