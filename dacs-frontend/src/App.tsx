import { DialogClose, CopyCode } from './DialogControls'
import { Select } from './Select'
import { t, locale } from './i18n'
import { useCallback, useEffect, useRef, useState } from 'react'
import type { FormEvent, ReactNode } from 'react'
import { NotificationProvider, useNotify } from './Notifications'
import { ConfirmationProvider, useConfirm } from './ConfirmDialog'
import { usePreferences, SettingsButton } from './Preferences'
import { PageHeading } from './PageHeading'
import { AgentMessage } from './AgentMessage'
import { Link, Route, Routes, useSearchParams } from 'react-router-dom'
import { ApiError, KEYCLOAK_LOGIN_URL, requestJson, requestVoid, streamChat } from './api'
import { ArchivePage, collected, ConnectionPicker, GraphPage, latestCompleted, ResultsPage, RunPicker, PagedContent, TemplatesPage, url, useQuery, Status, FILE_STORAGE_SOURCE, S3_SOURCE, supportsCollection } from './ResultsPages'
import { DocumentWorkspace } from './DocumentWorkspace'
import { RecommendationsPage } from './RecommendationsPage'
import type { Connection, RunStatus } from './ResultsPages'
import {
  AlertCircle,
  UserRound,
  Bot,
  Clock,
  Search,
  Archive,
  ArrowRight,
  ArrowUp,
  Square,
  LoaderCircle,
  ArrowUpRight,
  Check,
  Database,
  Copy,
  Eye,
  FileSearch,
  GitBranch,
  HardDrive,
  LayoutDashboard,
  LockKeyhole,
  LogIn,
  Menu,
  MessageSquare,
  Pencil,
  Play,
  Plus,
  RefreshCw,
  ShieldCheck,
  Trash2,
  X,
} from 'lucide-react'

type Section = 'overview' | 'sources' | 'chats' | 'pii' | 'retention' | 'search' | 'templates' | 'dependencies' | 'recommendations' | 'archive'
type SourceRecord = { id: string; name: string }
type ImplState = 'NOT_RUN' | 'FIRST_RUN_DONE' | string
type ImplRecord = { id: string; name: string; config: string; state: ImplState; sourceId: string }
type ApiPage<T> = { items: T[]; totalElements: number | null; totalPages: number }
type CursorPage<T> = { items: T[]; nextCursor: string | null; hasMore: boolean }
type ChatRecord = { requestId?: string; implementationId?: string; id: string; title: string; createdAt: string; updatedAt: string }
type MessageRecord = { id: string; chatId: string; role: 'USER' | 'AGENT' | string; content: string; edited: boolean; createdAt: string; updatedAt: string }
type DataState = {
  sources: SourceRecord[]
  implementations: ImplRecord[]
  sourcesTotal: number
  implementationsTotal: number
  loading: boolean
  error: string
  errorKind: 'auth' | 'network' | 'server' | ''
}

type ErrorKind = DataState['errorKind']

function errorKindOf(error: unknown): ErrorKind {
  return error instanceof ApiError ? error.kind : 'server'
}

const navigation: { id: Section; label: string; icon: typeof LayoutDashboard }[] = [
  { id: 'overview', get label() { return t("Обзор") }, icon: LayoutDashboard },
  { id: 'sources', get label() { return t("Источники данных") }, icon: Database },
  { id: 'chats', get label() { return t("Диалоги") }, icon: MessageSquare },
  { id: 'pii', get label() { return t("Персональные данные") }, icon: ShieldCheck },
  { id: 'retention', get label() { return t("Сроки хранения") }, icon: Clock },
  { id: 'search', get label() { return t("Поиск документов") }, icon: Search },
  { id: 'templates', get label() { return t("Шаблоны документов") }, icon: FileSearch },
  { id: 'dependencies', get label() { return t("Граф зависимостей") }, icon: GitBranch },
  { id: 'recommendations', get label() { return t("Рекомендации") }, icon: FileSearch },
  { id: 'archive', get label() { return t("Архив") }, icon: Archive },
]

function normalizePage<T>(payload: unknown): ApiPage<T> {
  if (Array.isArray(payload)) return { items: payload as T[], totalElements: payload.length, totalPages: 1 }
  if (!payload || typeof payload !== 'object') throw new Error(t("Неожиданная структура ответа API."))
  const object = payload as Record<string, unknown>
  const rows = Array.isArray(object.content) ? object.content : Array.isArray(object.items) ? object.items : null
  if (!rows) throw new Error(t("В ответе API не найден список content/items."))
  return {
    items: rows as T[],
    totalElements: typeof object.totalElements === 'number' ? object.totalElements : rows.length,
    totalPages: typeof object.totalPages === 'number' ? object.totalPages : 1,
  }
}

async function loadAllPages<T>(path: string): Promise<ApiPage<T>> {
  const separator = path.includes('?') ? '&' : '?'
  const first = normalizePage<T>(await requestJson<unknown>(`${path}${separator}page=0`))
  if (first.totalPages <= 1) return first
  const remaining = await Promise.all(
    Array.from({ length: first.totalPages - 1 }, (_, index) =>
      requestJson<unknown>(`${path}${separator}page=${index + 1}`).then(normalizePage<T>),
    ),
  )
  const items = [...first.items, ...remaining.flatMap((page) => page.items)]
  return { items, totalElements: first.totalElements ?? items.length, totalPages: first.totalPages }
}

async function loadSourceData() {
  const [sourcesPage, implPage] = await Promise.all([
    loadAllPages<SourceRecord>('/api/sources'),
    loadAllPages<ImplRecord>('/api/impls'),
  ])
  return {
    sources: sourcesPage.items,
    implementations: implPage.items,
    sourcesTotal: sourcesPage.totalElements ?? sourcesPage.items.length,
    implementationsTotal: implPage.totalElements ?? implPage.items.length,
  }
}

function useSourceData() {
  const [state, setState] = useState<DataState>({
    sources: [], implementations: [], sourcesTotal: 0, implementationsTotal: 0, loading: true, error: '', errorKind: '',
  })

  const refresh = useCallback(async () => {
    setState((current) => ({ ...current, loading: true, error: '', errorKind: '' }))
    try {
      const data = await loadSourceData()
      setState({ ...data, loading: false, error: '', errorKind: '' })
    } catch (error) {
      const apiError = error instanceof ApiError
        ? error
        : new ApiError(error instanceof Error ? error.message : t("Не удалось прочитать ответ API."), 'server')
      setState((current) => ({ ...current, loading: false, error: apiError.message, errorKind: apiError.kind }))
    }
  }, [])

  useEffect(() => { void refresh() }, [refresh])
  return { ...state, refresh }
}

function Brand() {
  return <Link className="brand" to="/" aria-label={t("DACS — главная")}><img className="brand-logo" src="/assets/dacs-logo.png" alt="" /><span className="brand-word">DACS</span></Link>
}

function IconButton({ label, children, onClick, disabled = false, expanded, controls }: { label: string; children: ReactNode; onClick?: () => void; disabled?: boolean; expanded?: boolean; controls?: string }) {
  return <span className="icon-action">
    <button className="icon-button" type="button" aria-label={label} aria-expanded={expanded} aria-controls={controls} onClick={onClick} disabled={disabled}>{children}</button>
  </span>
}

function Sidebar({ active, onChange, mobileOpen, onClose, signedIn }: {
  active: Section
  onChange: (section: Section) => void
  mobileOpen: boolean
  onClose: () => void
  signedIn: boolean
}) {
  const [compact, setCompact] = useState(() => window.matchMedia('(max-width: 760px)').matches)
  const closeButton = useRef<HTMLButtonElement>(null)
  useEffect(() => {
    const media = window.matchMedia('(max-width: 760px)')
    const update = () => setCompact(media.matches)
    media.addEventListener('change', update)
    return () => media.removeEventListener('change', update)
  }, [])
  useEffect(() => {
    if (mobileOpen && compact) closeButton.current?.focus()
  }, [mobileOpen, compact])
  return (
    <>
      {mobileOpen && <button className="sidebar-scrim" aria-label={t("Закрыть меню")} onClick={onClose} />}
      <aside id="main-sidebar" inert={compact && !mobileOpen} onKeyDown={event => {
        if (!compact || !mobileOpen) return
        if (event.key === 'Escape') onClose()
        if (event.key === 'Tab') {
          const controls = [...event.currentTarget.querySelectorAll<HTMLElement>('button:not(:disabled), a[href]')]
          const first = controls[0]
          const last = controls[controls.length - 1]
          if (event.shiftKey && document.activeElement === first) { event.preventDefault(); last?.focus() }
          if (!event.shiftKey && document.activeElement === last) { event.preventDefault(); first?.focus() }
        }
      }} className={`sidebar ${mobileOpen ? 'sidebar-open' : ''}`}>
        <div className="sidebar-head"><Brand /><button className="icon-button" ref={closeButton} aria-label={t("Закрыть меню")} onClick={onClose}><X size={18} /></button></div>
        <div className="sidebar-label">{t("РАБОЧЕЕ ПРОСТРАНСТВО")}</div>
        <nav className="main-nav" aria-label={t("Основная навигация")}>
          {navigation.map(({ id, label, icon: Icon }) => (
            <button key={id} aria-current={active === id ? 'page' : undefined} className={`nav-item ${active === id ? 'active' : ''}`} onClick={() => { onChange(id); onClose() }} type="button">
              <Icon size={17} strokeWidth={1.8} /><span>{label}</span>
            </button>
          ))}
        </nav>
        {!signedIn && <div className="sidebar-bottom">
          <Link className="nav-item" to="/login"><LogIn size={17} /><span>{t("Войти")}</span></Link>
        </div>}
      </aside>
    </>
  )
}

function StatCard({ label, value, hint, icon: Icon }: { label: string; value: string; hint: string; icon: typeof Database }) {
  return <article className="metric-card"><div className="metric-top"><span>{label}</span><span className="metric-icon lime"><Icon size={17} /></span></div><div className="metric-value metric-value-compact">{value}</div><div className="metric-foot"><span className="metric-hint">{hint}</span></div></article>
}

function ApiNotice({ kind, message, onRetry }: { kind: ErrorKind; message: string; onRetry: () => void }) {
  return (
    <div className={`api-notice ${kind || 'server'}`} role="status">
      <AlertCircle size={19} />
      <div><strong>{kind === 'auth' ? t("Требуется авторизация") : kind === 'network' ? t("API недоступно") : t("Не удалось получить данные")}</strong><p>{message}</p>{kind === 'auth' && <a className="api-login-link" href={KEYCLOAK_LOGIN_URL}><LogIn size={14} /> {t(" Открыть вход через Keycloak")}</a>}</div>
      <button className="button button-light" type="button" onClick={onRetry}><RefreshCw size={14} /> {t(" Повторить")}</button>
    </div>
  )
}

function EmptyPanel({ icon: Icon, title, description, action }: { icon: typeof Database; title: string; description: string; action?: ReactNode }) {
  return <div className="empty-panel"><div className="empty-icon"><Icon size={22} /></div><h3>{title}</h3><p>{description}</p>{action}</div>
}

type OverviewRun = { implementation: ImplRecord; run: RunStatus & { createdAt: string }; pii?: { byStatus: Record<string, number>; notChecked: number }; recommendations?: { summary: { total: number; potentialSavingsBytes: number | null; executableSavingsBytes: number | null } } }

function Overview({ data, onNavigate, onOpenPii, onOpenRecommendations, onDiscuss }: {
  onDiscuss: (implId: string, runId: string) => void
  data: ReturnType<typeof useSourceData>; onNavigate: (section: Section) => void
  onOpenPii: (implId: string, runId: string) => void; onOpenRecommendations: (implId: string, runId: string) => void
}) {
  const connections = data.implementations.filter(item => supportsCollection(item.sourceId))
  const [runs, setRuns] = useState<OverviewRun[]>([])
  const [runsLoading, setRunsLoading] = useState(false)
  const [runsError, setRunsError] = useState('')
  const [historyIncomplete, setHistoryIncomplete] = useState(false)
  const connectionKey = connections.map(item => item.id).sort().join('|')
  useEffect(() => {
    if (!connectionKey || data.loading || data.error) { setRuns([]); setHistoryIncomplete(false); setRunsError(''); setRunsLoading(false); return }
    const controller = new AbortController()
    const signal = controller.signal
    setRunsLoading(true); setRunsError('')
    const current = connections.slice()
    void Promise.allSettled(current.map(async implementation => {
      const run = await latestCompleted(`/api/collect/${encodeURIComponent(implementation.id)}/runs`, { signal })
      if (!run) return null
      return { implementation, run }
    })).then(async outcomes => {
      if (signal.aborted) return
      const successful = outcomes.flatMap(outcome => outcome.status === 'fulfilled' && outcome.value ? [outcome.value] : [])
      const failed = outcomes.filter(outcome => outcome.status === 'rejected').length
      const uniqueScopes = new Map<string, typeof successful[number]>()
      for (const entry of successful.sort((a, b) => b.run.createdAt.localeCompare(a.run.createdAt))) {
        const config = readConfig(entry.implementation.config)
        const scope = entry.implementation.sourceId === FILE_STORAGE_SOURCE
          ? String(config.directory ?? '.').replace(/\\/g, '/').replace(/\/$/, '')
          : JSON.stringify([config.endpoint, config.bucket, config.prefix ?? ''])
        const key = entry.implementation.sourceId + ':' + scope
        if (!uniqueScopes.has(key)) uniqueScopes.set(key, entry)
      }
      const latest = [...uniqueScopes.values()].slice(0, 10)
      const rows = await Promise.all(latest.map(async entry => {
        const base = collected(entry.run.requestId)
        const [pii, recommendations] = await Promise.allSettled([
          requestJson<NonNullable<OverviewRun['pii']>>(base + '/pii/summary', { signal }),
          requestJson<NonNullable<OverviewRun['recommendations']>>(url(base + '/recommendations', { status: 'PENDING', limit: 1 }), { signal }),
        ])
        return {
          ...entry,
          pii: pii.status === 'fulfilled' ? pii.value : undefined,
          recommendations: recommendations.status === 'fulfilled' ? recommendations.value : undefined,
        }
      }))
      if (signal.aborted) return
      setHistoryIncomplete(failed > 0)
      setRuns(rows)
      const missingSummaries = rows.filter(entry => !entry.pii || !entry.recommendations).length
      const notices = [
        failed ? (t("История недоступна для ") + (failed) + t(" источников")) : '',
        missingSummaries ? (t("сводки не загрузились для ") + (missingSummaries) + t(" сборов")) : '',
        successful.length > 10 ? t("показаны 10 самых свежих завершённых сборов") : '',
      ].filter(Boolean)
      if (notices.length) setRunsError(notices.join('; ') + '.')
    }).catch(error => { if (!signal.aborted) setRunsError(error instanceof Error ? error.message : t("Не удалось загрузить историю сборов.")) })
      .finally(() => { if (!signal.aborted) setRunsLoading(false) })
    return () => controller.abort()
  }, [connectionKey, data.loading, data.error])
  const limitedRuns = runs.slice(0, 10)
  const totalFiles = limitedRuns.reduce((sum, item) => sum + item.run.processed, 0)
  const piiFindings = limitedRuns.reduce((sum, item) => sum + (item.pii?.byStatus.DETECTED ?? 0) + (item.pii?.byStatus.REVIEW_REQUIRED ?? 0) + (item.pii?.byStatus.PARTIAL ?? 0), 0)
  const piiNotChecked = limitedRuns.reduce((sum, item) => sum + (item.pii?.notChecked ?? 0), 0)
  const pending = limitedRuns.reduce((sum, item) => sum + (item.recommendations?.summary.total ?? 0), 0)
  const missingPii = limitedRuns.some(item => !item.pii)
  function metric(value: number, incomplete = false) {
    if (data.loading || runsLoading) return '…'
    if (historyIncomplete || incomplete) return '—'
    return value.toLocaleString(locale())
  }
  return <>
    <PageHeading eyebrow={t("РАБОЧЕЕ ПРОСТРАНСТВО")} title={<>{t("Контроль старения ")}<span>{t("данных")}</span></>}
      description={t("Сбор и проверка файлов из S3 и файловой системы.")}
      action={<button className="button button-dark" type="button" onClick={() => onNavigate('sources')}>{t("Открыть источники ")}<ArrowRight size={15} /></button>} />
    {data.error && <ApiNotice kind={data.errorKind} message={data.error} onRetry={() => void data.refresh()} />}
    {!data.error && <section className="metrics-grid overview-metrics" aria-label={t("Состояние системы")}>
      <StatCard label={t("Подключения")} value={data.loading ? '…' : String(connections.length)} hint={t("Источники данных")} icon={Database} />
      <StatCard label={t("Файлы в последних сборах")} value={metric(totalFiles)} hint={t("Последние сборы · без повторов каталогов")} icon={HardDrive} />
      <StatCard label={t("Внимание по ПДн")} value={metric(piiFindings, missingPii)} hint={runsLoading || data.loading || missingPii || historyIncomplete ? t("Найдены или требуют проверки") : ((piiNotChecked.toLocaleString(locale())) + t(" файлов не проверены"))} icon={ShieldCheck} />
      <StatCard label={t("Ожидают решения")} value={metric(pending, limitedRuns.some(item => !item.recommendations))} hint={t("Рекомендации, без автоудаления")} icon={FileSearch} />
    </section>}
    {runsError && <p className="overview-note" role="status">{runsError}</p>}
    <section className="panel overview-sources-panel">
      <div className="panel-header"><h2>{t("Последние сборы")}</h2>
        <IconButton label={t("Обновить источники")} onClick={() => void data.refresh()}><RefreshCw size={16} /></IconButton>
      </div>
      {data.loading || runsLoading ? <p className="loading-row">{t("Загрузка истории…")}</p> : limitedRuns.length > 0
        ? <div className="overview-run-list">{limitedRuns.map(item => <article className="overview-run-row" key={item.run.requestId}>
          <div className="overview-run-main"><Database size={16} /><div><strong>{item.implementation.name}</strong><span>{new Date(item.run.createdAt).toLocaleString(locale())} · {item.run.processed.toLocaleString(locale())} {t(" файлов")}</span></div></div>
          <div className="overview-run-actions"><button className="button button-light discuss-agent" type="button" onClick={() => onDiscuss(item.implementation.id, item.run.requestId)}><MessageSquare size={15} /> {t(" Обсудить результаты")}</button><button className="text-action" type="button" onClick={() => onOpenPii(item.implementation.id, item.run.requestId)}>{t("ПДн: ")}{item.pii ? (item.pii.byStatus.DETECTED ?? 0) + (item.pii.byStatus.REVIEW_REQUIRED ?? 0) + (item.pii.byStatus.PARTIAL ?? 0) : '—'}</button><button className="text-action" type="button" onClick={() => onOpenRecommendations(item.implementation.id, item.run.requestId)}>{t("Рекомендации: ")}{item.recommendations?.summary.total ?? '—'}</button></div>
        </article>)}</div>
        : !data.error && <div className="overview-empty"><p>{historyIncomplete ? t("Не удалось загрузить историю сборов.") : t("Завершённых сборов пока нет.")}</p><button className="button button-dark" type="button" onClick={() => onNavigate('sources')}>{t("Настроить источник или запустить сбор ")}<ArrowRight size={15} /></button></div>}
    </section>
    <section className="panel overview-sources-panel"><div className="panel-header"><h2>{t("Подключённые источники")}</h2></div>{connections.length > 0
      ? <div className="source-chip-list">{connections.map(item => <span className="source-chip" key={item.id}><Database size={14} />{item.name}</span>)}</div>
      : !data.error && <p className="empty-note">{t("Добавьте подключение, чтобы начать сбор.")}</p>}</section>
  </>
}

type S3Fields = {
  endpoint: string; bucket: string; accessKey: string; secretKey: string; region: string;
  prefix: string; sessionToken: string; archiveBucket: string; auditBucket: string; auditKey: string;
  coverageStart: string; coverageEnd: string; syntheticJournalSha256: string;
}

function configObject(value: unknown): Record<string, unknown> {
  return value && typeof value === 'object' && !Array.isArray(value) ? value as Record<string, unknown> : {}
}

function readConfig(value?: string): Record<string, unknown> {
  try { return configObject(JSON.parse(value ?? '{}')) } catch { return {} }
}

function configText(config: Record<string, unknown>, key: string): string {
  const value = config[key]
  return typeof value === 'string' ? value : ''
}

function localDateTime(value: string): string {
  const date = new Date(value)
  if (!Number.isFinite(date.getTime())) return ''
  return new Date(date.getTime() - date.getTimezoneOffset() * 60000).toISOString().slice(0, 23)
}

function s3Fields(config: Record<string, unknown>): S3Fields {
  const audit = configObject(config.auditLog)
  return {
    endpoint: configText(config, 'endpoint'), bucket: configText(config, 'bucket'),
    accessKey: configText(config, 'accessKey'), secretKey: configText(config, 'secretKey'),
    region: configText(config, 'region'), prefix: configText(config, 'prefix'),
    sessionToken: configText(config, 'sessionToken'), archiveBucket: configText(config, 'archiveBucket'),
    auditBucket: configText(audit, 'bucket'), auditKey: configText(audit, 'key'),
    coverageStart: localDateTime(configText(audit, 'coverageStart')),
    coverageEnd: localDateTime(configText(audit, 'coverageEnd')),
    syntheticJournalSha256: configText(audit, 'syntheticJournalSha256'),
  }
}

function serializeS3(fields: S3Fields, existing: Record<string, unknown>): string {
  let endpoint: URL
  try { endpoint = new URL(fields.endpoint.trim()) }
  catch { throw new Error(t("Укажите полный адрес S3, включая http:// или https://.")) }
  if (!['http:', 'https:'].includes(endpoint.protocol) || endpoint.username || endpoint.password
      || endpoint.search || endpoint.hash) {
    throw new Error(t("Укажите адрес S3 по HTTP(S) без учётных данных и параметров."))
  }
  const { bucket, accessKey, secretKey, archiveBucket, auditBucket, auditKey, coverageStart, coverageEnd } = fields
  if (!bucket.trim() || !accessKey.trim() || !secretKey.trim()) {
    throw new Error(t("Заполните бакет, ключ доступа и секретный ключ."))
  }
  if (archiveBucket.trim() && archiveBucket.trim() === bucket.trim()) {
    throw new Error(t("Выберите отдельный бакет для архивных копий."))
  }
  const config: Record<string, unknown> = {
    ...existing, endpoint: fields.endpoint.trim(), bucket: bucket.trim(), accessKey, secretKey,
  }
  for (const key of ['region', 'prefix', 'sessionToken', 'archiveBucket'] as const) {
    const value = key === 'prefix' ? fields[key] : fields[key].trim()
    if (value) config[key] = value
    else delete config[key]
  }
  const syntheticJournalSha256 = fields.syntheticJournalSha256.trim().toLowerCase()
  if (auditBucket || auditKey || coverageStart || coverageEnd || syntheticJournalSha256) {
    if (!auditBucket.trim() || !auditKey.trim()) throw new Error(t("Укажите бакет и ключ файла журнала."))
    if (Boolean(coverageStart) !== Boolean(coverageEnd)) throw new Error(t("Укажите обе даты покрытия журнала."))
    if (coverageStart && new Date(coverageStart) >= new Date(coverageEnd)) {
      throw new Error(t("Начало покрытия журнала должно быть раньше окончания."))
    }
    const audit = { ...configObject(existing.auditLog), bucket: auditBucket.trim(), key: auditKey } as Record<string, unknown>
    if (syntheticJournalSha256) {
      if (!/^[0-9a-f]{64}$/.test(syntheticJournalSha256)) {
        throw new Error(t("SHA-256 журнала должен содержать 64 шестнадцатеричных символа."))
      }
      if (!coverageStart || !coverageEnd || audit.partial === true) {
        throw new Error(t("Для демонстрационного режима укажите обе даты и используйте полный журнал."))
      }
      audit.syntheticJournalSha256 = syntheticJournalSha256
    } else {
      delete audit.syntheticJournalSha256
    }
    for (const key of ['coverageStart', 'coverageEnd'] as const) {
      if (fields[key]) {
        const previous = configText(audit, key)
        audit[key] = localDateTime(previous) === fields[key] ? previous : new Date(fields[key]).toISOString()
      } else delete audit[key]
    }
    config.auditLog = audit
  } else delete config.auditLog
  return JSON.stringify(config)
}

function ImplDialog({ sources, existing, onClose, onSaved }: { sources: SourceRecord[]; existing?: ImplRecord; onClose: () => void; onSaved: () => void }) {
  const confirm = useConfirm()
  const editing = Boolean(existing)
  const [name, setName] = useState(existing?.name ?? '')
  const dialogRef = useRef<HTMLDialogElement>(null)
  useEffect(() => {
    const dialog = dialogRef.current
    dialog?.showModal()
    dialog?.querySelector<HTMLInputElement>('input:not([type=hidden])')?.focus()
    return () => dialog?.close()
  }, [])

  const [sourceId, setSourceId] = useState(existing?.sourceId ?? '')
  const [original] = useState(() => readConfig(existing?.config))
  const [fields, setFields] = useState(() => s3Fields(original))
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')
  const isS3 = sourceId === S3_SOURCE
  const isFileStorage = sourceId === FILE_STORAGE_SOURCE
  const [directory, setDirectory] = useState(typeof original.directory === 'string' ? original.directory : '')
  const [directories, setDirectories] = useState<string[]>([])
  useEffect(() => {
    const controller = new AbortController()
    requestJson<string[]>('/api/documents/directories', { signal: controller.signal })
      .then(values => { if (!controller.signal.aborted) setDirectories(values) })
      .catch(() => {})
    return () => controller.abort()
  }, [])


  const changed = name !== (existing?.name ?? '') || sourceId !== (existing?.sourceId ?? '')
    || directory !== (typeof original.directory === 'string' ? original.directory : '')
    || JSON.stringify(fields) !== JSON.stringify(s3Fields(original))
  async function requestClose() {
    if (saving) return
    if (!changed || await confirm(t("В форме есть несохранённые изменения. Закрыть её?"), t("Закрыть без сохранения"))) onClose()
  }

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (saving) return
    setError('')
    if (!name.trim()) { setError(t("Укажите название подключения.")); return }
    if (!editing && !supportsCollection(sourceId)) { setError(t("Выберите источник с поддерживаемым подключением.")); return }
    setSaving(true)
    try {
      if (isFileStorage && !directory.trim()) throw new Error(t("Укажите каталог."))
      const config = isS3 ? serializeS3(fields, original)
        : isFileStorage ? JSON.stringify({ directory: directory.trim() }) : existing?.config
      if (existing) {
        await requestJson<ImplRecord>('/api/impls/' + existing.id, {
          method: 'PUT', body: JSON.stringify({ name: name.trim(), config, state: existing.state }),
        })
      } else {
        await requestJson<ImplRecord>('/api/impls', {
          method: 'POST', body: JSON.stringify({ name: name.trim(), config, sourceId, state: 'NOT_RUN' }),
        })
      }
      onSaved()
      onClose()
    } catch (err) {
      setError(err instanceof ApiError && err.status === 409
        ? t("Подключение с таким названием уже существует. Укажите другое название.")
        : err instanceof Error ? err.message : t("Не удалось сохранить подключение."))
    } finally { setSaving(false) }
  }

  function field(key: keyof S3Fields, label: string, options: { type?: string; placeholder?: string; required?: boolean } = {}) {
    return <label className="impl-field">
      <span>{label}</span>
      <input name={key} type={options.type ?? 'text'} value={fields[key]} placeholder={options.placeholder}
        required={options.required} step={options.type === 'datetime-local' ? '0.001' : undefined}
        autoComplete={options.type === 'password' ? 'new-password' : 'off'}
        onChange={event => setFields(current => ({ ...current, [key]: event.target.value }))} />
    </label>
  }

  return (
    <dialog ref={dialogRef} className="create-dialog" aria-labelledby="impl-dialog-title"
      onCancel={event => { event.preventDefault(); void requestClose() }}>
        <div className="dialog-header">
          <h2 id="impl-dialog-title">{editing ? t("Редактировать подключение") : t("Добавить подключение")}</h2>
          <DialogClose onClose={() => void requestClose()} disabled={saving} />
        </div>
        <form className="impl-form" onSubmit={submit}>
          <label className="impl-field">{t("Название ")}<input autoFocus value={name} onChange={event => setName(event.target.value)} maxLength={100} placeholder={t("Например, Документы S3")} required />
          </label>
          <label className="impl-field">{t("Тип источника ")}<Select value={sourceId} onChange={event => setSourceId(event.target.value)} disabled={editing || saving} required>
              <option value="">{t("Выберите тип источника")}</option>
              {editing && !sources.some(source => source.id === sourceId) && <option value={sourceId}>{t("Неизвестный тип")}</option>}
              {sources.map(source => <option key={source.id} value={source.id} disabled={!editing && !supportsCollection(source.id)}>
                {source.id === FILE_STORAGE_SOURCE ? t("Файловая система") : source.name}{!editing && !supportsCollection(source.id) ? t(" — пока недоступен") : ''}
              </option>)}
            </Select>
          </label>
          {isS3 && <>
            <div className="impl-field-grid">
              {field('endpoint', t("Адрес S3"), { type: 'url', placeholder: 'http://minio:9000', required: true })}
              {field('bucket', t("Имя бакета"), { placeholder: 'documents', required: true })}
              {field('accessKey', t("Ключ доступа"), { required: true })}
              {field('secretKey', t("Секретный ключ"), { type: 'password', required: true })}
            </div>
            <details className="impl-options">
              <summary>{t("Дополнительные параметры")}</summary>
              <div className="impl-field-grid">
                {field('region', t("Регион"), { placeholder: 'us-east-1' })}
                {field('prefix', t("Префикс объектов"), { placeholder: 'reports/' })}
                {field('archiveBucket', t("Архивный бакет"))}
                {field('sessionToken', t("Токен временной сессии"), { type: 'password' })}
              </div>
            </details>
            <details className="impl-options">
              <summary>{t("Журнал обращений")}</summary>
              <div className="impl-field-grid">
                {field('auditBucket', t("Бакет журнала"))}
                {field('auditKey', t("Ключ файла журнала"), { placeholder: 'audit/minio.jsonl' })}
                {field('coverageStart', t("Начало покрытия"), { type: 'datetime-local' })}
                {field('coverageEnd', t("Конец покрытия"), { type: 'datetime-local' })}
                {field('syntheticJournalSha256', t("Демонстрационный режим — SHA-256 журнала"))}
              </div>
              <p className="form-help">{t("Даты указываются в местном времени. Заполняйте их, если журнал покрывает весь интервал.")}</p>
              <p className="form-help">{t("Укажите SHA-256 полного синтетического журнала из доверенного набора. Пустое поле выключает демонстрационный режим.")}</p>
            </details>
          </>}
          {isFileStorage && <label className="impl-field">{t("Каталог ")}<div className="directory-picker"><input value={directory} onChange={event => setDirectory(event.target.value)} placeholder="DACS_Demo_10000/data" required />
              <Select aria-label={t("Выбрать каталог")} value="" onChange={event => { if (event.target.value) setDirectory(event.target.value) }}><option value="">{t("Выбрать каталог")}</option>{directories.map(path => <option key={path} value={path}>{path}</option>)}</Select></div>
            <span className="form-help">{t("Выберите папку набора из списка. Каждый набор подключается отдельно. Точка сканирует весь доступный каталог вместе со всеми наборами.")}</span>
          </label>}
          {editing && !supportsCollection(sourceId) && <p className="form-help">{t("Для этого типа подключения можно изменить название.")}</p>}
          {error && <div className="auth-feedback error-feedback" role="alert">{error}</div>}
          <div className="dialog-actions">
            <button className="button button-light" type="button" onClick={() => void requestClose()} disabled={saving}>{t("Отмена")}</button>
            <button className="button button-dark" type="submit" disabled={saving || (!editing && !supportsCollection(sourceId))}>
              {saving ? t("Сохранение…") : editing ? t("Сохранить изменения") : t("Создать подключение")} <ArrowRight size={15} />
            </button>
          </div>
        </form>
    </dialog>
  )
}

function ImplDetailsDialog({ implementation, sourceName, onClose }: { implementation: ImplRecord; sourceName: string; onClose: () => void }) {
  const dialogRef = useRef<HTMLDialogElement>(null)
  useEffect(() => {
    const dialog = dialogRef.current
    dialog?.showModal()
    dialog?.querySelector<HTMLElement>('h2')?.focus()
    return () => dialog?.close()
  }, [])
  const [historyOffset, setHistoryOffset] = useState(0)
  const history = useQuery<{ items: (RunStatus & { createdAt: string })[]; total: number; nextOffset: number | null }>('/api/collect/' + implementation.id + '/runs?limit=10&offset=' + historyOffset)
  const latestQuery = useQuery<{ items: (RunStatus & { createdAt: string })[] }>('/api/collect/' + implementation.id + '/runs?limit=1')
  const latest = latestQuery.data?.items[0]
  useEffect(() => {
    if (!latest || !['QUEUED', 'RUNNING'].includes(latest.status)) return
    const timer = window.setInterval(() => { history.refresh(); latestQuery.refresh() }, 2000)
    return () => window.clearInterval(timer)
  }, [latest?.status, history.refresh, latestQuery.refresh])
  let prettyConfig = implementation.config
  try { prettyConfig = JSON.stringify(JSON.parse(implementation.config), (key, value) => /secret|password|sessionToken|accessKey/i.test(key) ? '••••••' : value, 2) } catch { /* keep the exact returned value */ }
  return (
    <dialog ref={dialogRef} className="create-dialog details-dialog" aria-labelledby="impl-details-title" onCancel={onClose}>
        <div className="dialog-header"><div><h2 tabIndex={-1} id="impl-details-title">{implementation.name}</h2></div><DialogClose onClose={onClose} /></div>
        <div className="detail-meta"><div><small>{t("Тип источника")}</small><strong>{sourceName}</strong></div><div><small>{t("Состояние")}</small><strong>{latestQuery.loading && !latest ? t("Загрузка состояния…") : latestQuery.error ? t("Состояние недоступно") : latest ? { get QUEUED() { return t("В очереди") }, get RUNNING() { return t("Идёт сканирование") }, get COMPLETED() { return t("Сканирование завершено (100%)") }, get FAILED() { return t("Ошибка сканирования") } }[latest.status] : t("Сканирование ещё не запускалось")}</strong></div><div><small>ID</small><strong className="detail-id">{implementation.id}</strong></div></div>
        {latest && <p className="form-help">{t("Обработано файлов: ")}{latest.processed.toLocaleString(locale())} {t(" · Начало: ")}{new Date(latest.createdAt).toLocaleString(locale())}{latest.finishedAt && <> {t(" · Окончание: ")}{new Date(latest.finishedAt).toLocaleString(locale())}</>}</p>}
        <Status loading={false} error={history.error ?? latestQuery.error} refresh={() => { history.refresh(); latestQuery.refresh() }} />
        <section className="connection-run-history">
          {history.data?.items.length === 0 && <p className="form-help">{t("Сборов пока нет")}</p>}
          <PagedContent header={<h3>{t("История сборов ")}{history.data ? `(${history.data.total})` : ''}</h3>} index={historyOffset / 10} busy={history.loading} totalPages={Math.ceil((history.data?.total ?? 0) / 10)} hasNext={history.data?.nextOffset != null} onPage={page => setHistoryOffset(page * 10)} onBack={() => setHistoryOffset(Math.max(0, historyOffset - 10))} onNext={() => setHistoryOffset(history.data?.nextOffset ?? historyOffset)}>
          <ul>{history.data?.items.map(run => <li key={run.requestId}><div><strong>{({ get QUEUED() { return t("В очереди") }, get RUNNING() { return t("Идёт сканирование") }, get COMPLETED() { return t("Сканирование завершено (100%)") }, get FAILED() { return t("Ошибка сканирования") } })[run.status]}</strong><small>{t("Начало: ")}{new Date(run.createdAt).toLocaleString(locale())}{run.finishedAt && <> {t(" · Окончание: ")}{new Date(run.finishedAt).toLocaleString(locale())}</>}</small></div><span>{run.processed.toLocaleString(locale())} {t(" файлов")}</span></li>)}</ul>
          </PagedContent>
        </section>
        <label className="detail-config-label">{t("Конфигурация JSON")}</label>
        <CopyCode value={prettyConfig} label={t("Скопировать конфигурацию")} success={t("Конфигурация скопирована")} />
        <div className="dialog-actions"><button className="button button-dark" type="button" onClick={onClose}>{t("Закрыть")}</button></div>
    </dialog>
  )
}

function SourcesPage({ data, onStarted, onRemoved }: {
  data: ReturnType<typeof useSourceData>; onStarted: (implId: string, runId: string) => void; onRemoved: (id: string) => void
}) {
  const confirm = useConfirm()
  const notify = useNotify()
  const [dialogOpen, setDialogOpen] = useState(false)
  const [editing, setEditing] = useState<ImplRecord>()
  const [details, setDetails] = useState<ImplRecord>()
  const [actionId, setActionId] = useState('')
  const [actionError, setActionError] = useState('')
  const [scans, setScans] = useState<Record<string, RunStatus>>(() => {
    try { return JSON.parse(sessionStorage.getItem('dacs-active-scans') ?? '{}') } catch { return {} }
  })
  useEffect(() => { sessionStorage.setItem('dacs-active-scans', JSON.stringify(scans)) }, [scans])
  useEffect(() => {
    const controller = new AbortController()
    Object.entries(scans).filter(([, run]) => run.status === 'COMPLETED' && !run.finishedAt).forEach(([id, run]) => {
      requestJson<RunStatus>('/api/collect/runs/' + run.requestId, { signal: controller.signal }).then(updated => {
        if (!controller.signal.aborted) setScans(current => current[id]?.requestId === run.requestId ? { ...current, [id]: updated } : current)
      }).catch(() => { /* A removed collection does not interrupt other scans. */ })
    })
    return () => controller.abort()
  }, [])
  const runningKey = Object.entries(scans).filter(([, run]) => run.status === 'RUNNING' || run.status === 'QUEUED')
    .map(([id, run]) => id + ':' + run.requestId).sort().join('|')
  useEffect(() => {
    if (!runningKey) return
    const controller = new AbortController()
    let checking = false
    async function update() {
      if (checking) return
      checking = true
      try {
        const results = await Promise.all(runningKey.split('|').map(async pair => {
          const [id, requestId] = pair.split(':')
          const run = await requestJson<RunStatus>('/api/collect/runs/' + requestId, { signal: controller.signal })
          return { id, run }
        }))
        if (controller.signal.aborted) return
        setActionError(current => current.startsWith(t("Не удалось обновить ход сканирования")) ? '' : current)
        setScans(current => ({ ...current, ...Object.fromEntries(results.map(item => [item.id, item.run])) }))
        for (const item of results) {
          if (item.run.status === 'COMPLETED') notify(t("Сканирование завершено: ") + (data.implementations.find(source => source.id === item.id)?.name ?? t("источник")))
          if (item.run.status === 'FAILED') notify(t("Сканирование не удалось завершить. Проверьте подключение к источнику."), 'error')
        }
        if (results.some(item => item.run.status === 'COMPLETED' || item.run.status === 'FAILED')) void data.refresh()
      } catch {
        if (!controller.signal.aborted) setActionError(t("Не удалось обновить ход сканирования. Повторная проверка выполняется автоматически."))
      } finally { checking = false }
    }
    void update()
    const timer = window.setInterval(() => void update(), 2000)
    return () => { controller.abort(); window.clearInterval(timer) }
  }, [runningKey, data.refresh, notify])
  const sources = data.sources.filter(source => supportsCollection(source.id))
  const sourceName = new Map(data.sources.map(source => [source.id, source.id === FILE_STORAGE_SOURCE ? t("Файловая система") : source.name]))

  async function perform(item: ImplRecord, action: () => Promise<void>) {
    setActionId(item.id)
    setActionError('')
    try { await action() }
    catch (error) { setActionError(error instanceof Error ? error.message : t("Не удалось выполнить действие.")) }
    finally { setActionId('') }
  }

  return <>
    <PageHeading eyebrow={t("ХРАНИЛИЩА")} title={locale() === 'en-US' ? <>Data <span>sources</span></> : <>{t("Источники ")}<span>{t("данных")}</span></>}
      description={t("Подключите бакет S3 или каталог файловой системы и запустите сбор метаданных.")}
      action={<button className="button button-dark" type="button" onClick={() => setDialogOpen(true)} disabled={!sources.length}>
        <Plus size={16} /> {t(" Добавить подключение ")}</button>} />
    {data.error && <ApiNotice kind={data.errorKind} message={data.error} onRetry={() => void data.refresh()} />}
    {actionError && <p className="action-feedback error-feedback" role="alert">{actionError}</p>}
    {Object.entries(scans).filter(([id]) => data.implementations.some(item => item.id === id)).map(([id, run]) =>
      <section className="panel scan-progress" key={run.requestId} aria-live="polite">
        <div><h2>{data.implementations.find(item => item.id === id)?.name}</h2>
          <p>{run.status === 'QUEUED' ? t("Сканирование поставлено в очередь") : run.status === 'RUNNING' ? t("Идёт сканирование") : run.status === 'COMPLETED' ? t("Сканирование завершено (100%)") : t("Сканирование не завершилось")}</p>
          <span>{t("Обработано файлов: ")}{run.processed.toLocaleString(locale())}</span>
          {run.finishedAt && <small className="scan-finished-at">{t("Окончание: ")}{new Date(run.finishedAt).toLocaleString(locale())}</small>}
          {run.status === 'FAILED' && <p role="alert">{t("Не удалось прочитать источник. Проверьте доступ и настройки подключения, затем повторите сканирование.")}</p>}
        </div>
        {['QUEUED', 'RUNNING'].includes(run.status) ? <div className="scan-bar">
          <div><span>{run.total == null ? t("Подсчёт файлов") : t("Сканирование")}</span><strong>{run.total ? Math.min(99, Math.floor(run.processed * 100 / run.total)) : 0}%</strong></div>
          <progress max={100} value={run.total ? Math.min(99, run.processed * 100 / run.total) : 0} aria-label={t("Ход сканирования")} />
          {run.total != null && <small>{run.processed} {t(" из ")}{run.total} {t(" файлов")}</small>}
        </div> :
          <div className="result-actions">{run.status === 'COMPLETED' && <button className="button button-dark" onClick={() => onStarted(id, run.requestId)}>{t("Посмотреть результаты")}</button>}
          <button className="button button-light" onClick={() => setScans(current => Object.fromEntries(Object.entries(current).filter(([key]) => key !== id)))}>{t("Скрыть")}</button></div>}
      </section>)}
    <section className="panel implementations-panel">
      <div className="panel-header"><h2>{t("Подключения")}</h2><IconButton label={t("Обновить подключения")} onClick={() => void data.refresh()}><RefreshCw size={16} /></IconButton></div>
      {data.loading ? <div className="loading-row">{t("Загрузка…")}</div> : data.implementations.length ? <div className="impl-table-wrap">
        <table className="impl-table">
          <thead><tr><th>{t("Название")}</th><th>{t("Тип")}</th><th>{t("Действия")}</th></tr></thead>
          <tbody>{data.implementations.map(item => <tr key={item.id}>
            <td data-label={t("Название")}><strong>{item.name}</strong></td><td data-label={t("Источник")}>{sourceName.get(item.sourceId) ?? '—'}</td>
            <td data-label={t("Действия")}><div className="impl-row-actions">
              {supportsCollection(item.sourceId) && <button className="button button-dark" type="button" disabled={Boolean(actionId) || ['QUEUED', 'RUNNING'].includes(scans[item.id]?.status)} onClick={() => void perform(item, async () => {
                const run = await requestJson<RunStatus>('/api/collect/' + item.id + '/run', { method: 'POST' })
                setScans(current => ({ ...current, [item.id]: run }))
                notify(t("Сканирование запущено. Ход обработки показан на этой странице."), 'info')
              })}><Play size={15} /> {t(" Сканировать")}</button>}
              <IconButton label={t("Открыть детали")} onClick={() => setDetails(item)}><Eye size={15} /></IconButton>
              <IconButton label={t("Редактировать")} onClick={() => { setEditing(item); setDialogOpen(true) }}><Pencil size={15} /></IconButton>
              <IconButton label={t("Удалить подключение")} disabled={Boolean(actionId)} onClick={async () => {
                if (await confirm(t("Удалить подключение «") + item.name + '»?', t("Удалить"))) void perform(item, async () => {
                  await requestVoid('/api/impls/' + item.id, { method: 'DELETE' })
                  notify(t("Подключение удалено"))
                  onRemoved(item.id)
                  await data.refresh()
                })
              }}><Trash2 size={15} /></IconButton>
            </div></td>
          </tr>)}</tbody>
        </table>
      </div> : !data.error && <EmptyPanel icon={HardDrive} title={t("Подключений пока нет")} description={t("Добавьте подключение к бакету или каталогу.")} />}
    </section>
    {dialogOpen && <ImplDialog sources={data.sources} existing={editing}
      onClose={() => { setDialogOpen(false); setEditing(undefined) }} onSaved={() => { notify(editing ? t("Подключение обновлено") : t("Подключение добавлено")); void data.refresh() }} />}
    {details && <ImplDetailsDialog implementation={details} sourceName={sourceName.get(details.sourceId) ?? '—'} onClose={() => setDetails(undefined)} />}
  </>
}

function formatDate(value: string) {
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return new Intl.DateTimeFormat(locale(), { day: '2-digit', month: 'short', hour: '2-digit', minute: '2-digit' }).format(date)
}

function ChatsPage({ items, initialAttachment, onOpenPii, onOpenRecommendations }: {
  initialAttachment: { impl: string; run: string } | null
  items: Connection[]; onOpenPii: (implId: string, runId: string) => void;
  onOpenRecommendations: (implId: string, runId: string) => void
}) {
  const confirm = useConfirm()
  const notify = useNotify()
  const [attachmentImpl, setAttachmentImpl] = useState(initialAttachment?.impl ?? '')
  const [attachmentRun, setAttachmentRun] = useState(initialAttachment?.run ?? '')
  const availability = useQuery<RunStatus>(attachmentRun ? collected(attachmentRun) : '')
  useEffect(() => {
    if (!attachmentRun) return
    const refresh = () => availability.refresh()
    window.addEventListener('focus', refresh)
    const timer = setInterval(refresh, 15000)
    return () => { clearInterval(timer); window.removeEventListener('focus', refresh) }
  }, [attachmentRun, availability.refresh])
  const [contextOpen, setContextOpen] = useState(false)
  const [contextDraft, setContextDraft] = useState({ impl: '', run: '' })
  const contextDialog = useRef<HTMLDialogElement>(null)
  function openContext() {
    setContextDraft({ impl: attachmentImpl, run: attachmentRun })
    setContextOpen(true)
  }
  useEffect(() => {
    const dialog = contextDialog.current
    if (!contextOpen || !dialog) return
    dialog.showModal()
    const target = dialog.querySelector<HTMLElement>('[role="combobox"]:not(:disabled)') ?? dialog.querySelector<HTMLElement>('h2')
    target?.focus()
    return () => { dialog.close(); composerField.current?.focus({ preventScroll: true }) }
  }, [contextOpen])

  const [chats, setChats] = useState<ChatRecord[]>([])
  const [chatCursor, setChatCursor] = useState<string | null>(null)
  const [hasMoreChats, setHasMoreChats] = useState(false)
  const [chatListLoading, setChatListLoading] = useState(true)
  const [openingChat, setOpeningChat] = useState(false)
  const [selectedChat, setSelectedChat] = useState<ChatRecord | null>(null)
  const scopeUnavailable = !openingChat && Boolean((selectedChat && (!attachmentRun || !attachmentImpl)) || attachmentRun && (availability.error || (availability.data && availability.data.status !== 'COMPLETED')))
  const scopeChecking = openingChat || Boolean((selectedChat && (!attachmentRun || !attachmentImpl)) || attachmentRun && availability.loading && !availability.data)

  const [messages, setMessages] = useState<MessageRecord[]>([])
  const [messageCursor, setMessageCursor] = useState<string | null>(null)
  const [hasMoreMessages, setHasMoreMessages] = useState(false)
  const [messagesLoading, setMessagesLoading] = useState(false)
  const messageLoad = useRef(0)
  const [composer, setComposer] = useState('')
  const composerField = useRef<HTMLTextAreaElement>(null)
  useEffect(() => {
    const field = composerField.current
    if (field) { field.style.height = 'auto'; field.style.height = Math.min(field.scrollHeight || 56, 160) + 'px' }
  }, [composer])
  type Job = { controller: AbortController; prompt: string; reply: string; phase: string; impl: string; run: string; editId?: string; sentAt: string }
  const [jobs, setJobs] = useState<Record<string, Job>>({})
  const jobsRef = useRef<Record<string, Job>>({})
  const [stopped, setStopped] = useState<Record<string, Job>>({})
  const [recoveries, setRecoveries] = useState<Record<string, Job>>({})
  const recoveriesRef = useRef<Record<string, Job>>({})
  const [viewKey, setViewKey] = useState(() => crypto.randomUUID() as string)
  const viewRef = useRef(viewKey)
  const savedDrafts = useRef<Record<string, string>>({})
  const composerValue = useRef(composer)
  composerValue.current = composer
  function changeView(key: string) {
    savedDrafts.current[viewRef.current] = composerValue.current
    viewRef.current = key; setViewKey(key)
    setComposer(savedDrafts.current[key] ?? '')
    setAttachmentError(false); setError(''); setEditingId(null)
  }
  function updateJob(key: string, job: Job | null) {
    const next = { ...jobsRef.current }
    if (job) next[key] = job; else delete next[key]
    jobsRef.current = next; setJobs(next)
  }
  function getJob(key: string): Job | undefined { return jobsRef.current[key] }
  function finishJob(key: string, controller: AbortController) {
    if (jobsRef.current[key]?.controller === controller) updateJob(key, null)
  }
  useEffect(() => {
    if (scopeUnavailable) { jobsRef.current[viewRef.current]?.controller.abort(); updateJob(viewRef.current, null) }
  }, [scopeUnavailable])
  const draft = jobs[viewKey] ?? null
  const sending = Boolean(draft)
  const [attachmentError, setAttachmentError] = useState(false)
  useEffect(() => { if (attachmentRun) setAttachmentError(false) }, [attachmentRun])
  const [compactHistory, setCompactHistory] = useState(() => window.matchMedia('(max-width: 1100px)').matches)
  const [historyOpen, setHistoryOpen] = useState(() => !window.matchMedia('(max-width: 1100px)').matches)
  const transcript = useRef<HTMLDivElement>(null)
  const historyControl = useRef<HTMLSpanElement>(null)
  const historyPanel = useRef<HTMLElement>(null)
  useEffect(() => {
    const media = window.matchMedia('(max-width: 1100px)')
    const resize = () => {
      setCompactHistory(media.matches)
      setHistoryOpen(false)
    }
    media.addEventListener('change', resize)
    return () => media.removeEventListener('change', resize)
  }, [])
  useEffect(() => {
    const panel = historyPanel.current
    if (!historyOpen || !compactHistory || !panel) return
    panel.querySelector<HTMLElement>('.chat-list-select, .chat-history-close')?.focus({ preventScroll: true })
    return () => {
      if (panel.contains(document.activeElement) || document.activeElement === document.body) {
        historyControl.current?.querySelector('button')?.focus({ preventScroll: true })
      }
    }
  }, [historyOpen, compactHistory])
  const followLatest = useRef(true)
  const [awayFromBottom, setAwayFromBottom] = useState(false)
  useEffect(() => () => { Object.values(jobsRef.current).forEach(job => job.controller.abort()) }, [])
  useEffect(() => {
    const panel = transcript.current
    if (draft && panel && followLatest.current) panel.scrollTop = panel.scrollHeight
  }, [draft])
  const [editingId, setEditingId] = useState<string | null>(null)
  const [editContent, setEditContent] = useState('')
  const [error, setError] = useState('')
  const [errorKind, setErrorKind] = useState<ErrorKind>('')
  const [renaming, setRenaming] = useState<ChatRecord | null>(null)
  const [renameValue, setRenameValue] = useState('')
  const [renameBusy, setRenameBusy] = useState(false)
  const renameDialog = useRef<HTMLDialogElement>(null)
  useEffect(() => { if (renaming) { renameDialog.current?.showModal(); renameDialog.current?.querySelector('input')?.select() } }, [renaming])

  const loadChats = useCallback(async (cursor?: string | null, append = false) => {
    setChatListLoading(true)
    setError('')
    setErrorKind('')
    try {
      const params = new URLSearchParams({ limit: '20' })
      if (cursor) params.set('cursor', cursor)
      const page = await requestJson<CursorPage<ChatRecord>>(`/api/chats?${params.toString()}`)
      setChats((current) => append ? [...current, ...page.items] : page.items)
      setChatCursor(page.nextCursor)
      setHasMoreChats(page.hasMore)
    } catch (err) {
      setErrorKind(errorKindOf(err))
      setError(err instanceof Error ? err.message : t("Не удалось загрузить диалоги."))
    } finally { setChatListLoading(false) }
  }, [])

  const loadMessages = useCallback(async (chatId: string, cursor?: string | null, append = false) => {
    const version = ++messageLoad.current
    setMessagesLoading(true)
    setError('')
    setErrorKind('')
    try {
      const params = new URLSearchParams({ limit: '40' })
      if (cursor) params.set('cursor', cursor)
      const page = await requestJson<CursorPage<MessageRecord>>(`/api/chats/${chatId}/messages?${params.toString()}`)
      if (version !== messageLoad.current) return
      const panel = transcript.current
      const previousHeight = panel?.scrollHeight ?? 0
      const previousTop = panel?.scrollTop ?? 0
      setMessages((current) => append ? [...page.items, ...current] : page.items)
      requestAnimationFrame(() => {
        if (version !== messageLoad.current || !panel) return
        panel.scrollTop = append ? previousTop + panel.scrollHeight - previousHeight : panel.scrollHeight
        followLatest.current = !append
        setAwayFromBottom(append)
      })
      setMessageCursor(page.nextCursor)
      setHasMoreMessages(page.hasMore)
    } catch (err) {
      if (version !== messageLoad.current) return
      setErrorKind(errorKindOf(err))
      setError(err instanceof Error ? err.message : t("Не удалось загрузить сообщения."))
    } finally { if (version === messageLoad.current) setMessagesLoading(false) }
  }, [])

  useEffect(() => { void loadChats() }, [loadChats])

  const openChat = async (chat: ChatRecord) => {
    setOpeningChat(true)
    const selection = ++messageLoad.current
    changeView(chat.id)
    followLatest.current = true
    setSelectedChat(chat)
    const job = jobsRef.current[chat.id]
    setAttachmentImpl(job?.impl ?? chat.implementationId ?? '')
    setAttachmentRun(job?.run ?? chat.requestId ?? '')
    setMessages([])
    setMessagesLoading(false)
    setEditingId(null)
    try {
      const detail = await requestJson<ChatRecord>(`/api/chats/${chat.id}`)
      if (selection !== messageLoad.current) return
      setSelectedChat(detail)
      setAttachmentRun(detail.requestId ?? '')
      setAttachmentImpl(detail.implementationId ?? '')
      setOpeningChat(false)
    } catch (err) {
      if (selection !== messageLoad.current) return
      setErrorKind(errorKindOf(err))
      setOpeningChat(false)
      setError(err instanceof Error ? err.message : t("Не удалось открыть диалог."))
      return
    }
    await loadMessages(chat.id)
  }

  const startNewChat = () => {
    setOpeningChat(false)
    messageLoad.current++
    setMessagesLoading(false)
    setSelectedChat(null)
    setMessages([])
    setMessageCursor(null)
    setHasMoreMessages(false)
    setEditingId(null)
    changeView(crypto.randomUUID())
    followLatest.current = true
    setAttachmentRun('')
    setAttachmentImpl('')
    notify(t("Новый диалог готов. Отправьте первое сообщение, чтобы сохранить его."), 'info')
  }

  useEffect(() => {
    if (!initialAttachment) return
    startNewChat()
    setAttachmentImpl(initialAttachment.impl); setAttachmentRun(initialAttachment.run)
  }, [initialAttachment])

  async function generate(content: string, editId?: string) {
    const key = viewRef.current
    if (getJob(key) || scopeUnavailable || scopeChecking) return
    const chat = selectedChat
    const controller = new AbortController()
    const job: Job = { controller, prompt: content, reply: '', phase: 'CHECKING', impl: attachmentImpl, run: attachmentRun, editId, sentAt: new Date().toISOString() }
    setStopped(current => { const next = { ...current }; delete next[key]; return next })
    updateJob(key, job)
    delete recoveriesRef.current[key]; setRecoveries({ ...recoveriesRef.current })
    savedDrafts.current[key] = ''
    setComposer(''); setEditingId(null); setError('')
    followLatest.current = true
    try {
      const run = await requestJson<RunStatus>(collected(job.run), { signal: controller.signal })
      if (run.status !== 'COMPLETED') throw new ApiError(t("Выберите завершённый сбор."), 'server', 409)
      if (controller.signal.aborted) return
      const pending = getJob(key)
      if (!pending || pending.controller !== controller) return
      updateJob(key, { ...pending, phase: 'ANALYZING' })
      const endpoint = chat ? `/api/chats/${chat.id}/messages/${editId ? editId + '/' : ''}stream` : '/api/chats/stream'
      const chatId = await streamChat(endpoint, { content, requestId: job.run || undefined }, update => {
        const current = jobsRef.current[key]
        if (!current || current.controller !== controller || controller.signal.aborted) return
        if (update.type === 'phase') updateJob(key, { ...current, phase: update.text })
        if (update.type === 'delta') updateJob(key, { ...current, reply: current.reply + update.text })
      }, controller.signal)
      const detail = await requestJson<ChatRecord>(`/api/chats/${chatId}`, { signal: controller.signal })
      if (viewRef.current === key) {
        viewRef.current = chatId; setViewKey(chatId)
        setSelectedChat(detail)
        setAttachmentRun(detail.requestId ?? ''); setAttachmentImpl(detail.implementationId ?? '')
        await loadMessages(chatId)
      } else notify(t("Ответ готов: ") + detail.title, 'info')
      await loadChats()
    } catch (err) {
      if (!controller.signal.aborted) {
        if (viewRef.current === key) {
          if (getJob(key)?.phase === 'CHECKING') availability.refresh()
          if (!editId) setComposer(content)
          else { setEditingId(editId); setEditContent(content) }
          setErrorKind(errorKindOf(err))
          setError(err instanceof Error ? err.message : t("Не удалось получить ответ. Попробуйте ещё раз."))
        } else {
          if (!editId) savedDrafts.current[key] = content
          if (!chat) { recoveriesRef.current[key] = job; setRecoveries({ ...recoveriesRef.current }) }
          notify(t("Не удалось получить ответ в другом диалоге. Вопрос сохранён."), 'error')
        }
      }
    } finally { finishJob(key, controller) }
  }

  const submitMessage = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    const content = composer.trim()
    if (!content || sending) return
    if (!attachmentRun) { setAttachmentError(true); openContext(); return }
    await generate(content)
  }
  function stopGeneration() {
    const key = viewRef.current
    const job = jobsRef.current[key]
    if (!job) return
    job.controller.abort()
    setStopped(current => ({ ...current, [key]: job }))
    if (job.editId) { setEditingId(job.editId); setEditContent(job.prompt) }
    else { setComposer(''); savedDrafts.current[key] = '' }
    updateJob(key, null)
    notify(t("Запрос остановлен. Его можно возобновить."), 'info')
  }
  function openPending(key: string) {
    const job = jobsRef.current[key] ?? recoveriesRef.current[key] ?? stopped[key]
    if (!job) return
    messageLoad.current++; changeView(key)
    setSelectedChat(null); setMessages([]); setHasMoreMessages(false); setMessagesLoading(false)
    setAttachmentImpl(job.impl); setAttachmentRun(job.run)
    followLatest.current = true
    if (window.matchMedia('(max-width: 760px)').matches) setHistoryOpen(false)
  }
  async function renameChat(event: FormEvent) {
    event.preventDefault()
    if (!renaming || !renameValue.trim()) return
    setRenameBusy(true)
    try {
      const updated = await requestJson<ChatRecord>(`/api/chats/${renaming.id}`, { method: 'PATCH', body: JSON.stringify({ title: renameValue.trim() }) })
      setChats(current => current.map(chat => chat.id === updated.id ? updated : chat))
      setSelectedChat(current => current?.id === updated.id ? updated : current)
      renameDialog.current?.close(); setRenaming(null); notify(t("Диалог переименован"))
    } catch (failure) { notify(failure instanceof Error ? failure.message : t("Не удалось изменить название"), 'error') }
    finally { setRenameBusy(false) }
  }

  const deleteChat = async (chat: ChatRecord) => {
    if (!await confirm((t("Удалить диалог «") + (chat.title) + t("» и все его сообщения?")), t("Удалить"))) return
    setError('')
    try {
      jobsRef.current[chat.id]?.controller.abort(); updateJob(chat.id, null)
      await requestVoid(`/api/chats/${chat.id}`, { method: 'DELETE' })
      if (selectedChat?.id === chat.id) startNewChat()
      await loadChats()
      notify(t("Диалог удалён"))
    } catch (err) {
      setErrorKind(errorKindOf(err))
      setError(err instanceof Error ? err.message : t("Не удалось удалить диалог."))
    }
  }

  const beginEdit = (message: MessageRecord) => {
    setEditingId(message.id)
    setEditContent(message.content)
    setError('')
  }

  const saveEdit = async (message: MessageRecord) => {
    if (!editContent.trim() || !selectedChat || sending) return
    await generate(editContent.trim(), message.id)
  }
  const interrupted = stopped[viewKey]
  async function copyMessage(content: string) {
    try { await navigator.clipboard.writeText(content); notify(t("Сообщение скопировано")) }
    catch { notify(t("Не удалось скопировать сообщение"), 'error') }
  }
  const visibleMessages = draft?.editId ? messages.slice(0, messages.findIndex(message => message.id === draft.editId)) : messages

  return (
    <>
      <PageHeading title={t("Диалоги")} description={t("Анализируйте файлы и обсуждайте решения с агентом по выбранному сбору.")} action={
        <div className="chat-workspace-actions">
          {attachmentRun && <>
            <button className="button button-light" type="button" aria-label={t("Персональные данные")} title={t("Персональные данные")} disabled={scopeUnavailable || scopeChecking} onClick={() => onOpenPii(attachmentImpl, attachmentRun)}>
              <ShieldCheck size={16} /><span>{t(" Персональные данные ")}</span></button>
            <button className="button button-light" type="button" aria-label={t("Рекомендации")} title={t("Рекомендации")} disabled={scopeUnavailable || scopeChecking} onClick={() => onOpenRecommendations(attachmentImpl, attachmentRun)}>
              <FileSearch size={16} /><span>{t(" Рекомендации ")}</span></button>
          </>}
          <button className="button button-dark" type="button" aria-label={t("Новый диалог")} title={t("Новый диалог")} onClick={startNewChat}><Plus size={16} /><span>{t(" Новый диалог")}</span></button>
        </div>} />
      {error && <ApiNotice kind={errorKind} message={error} onRetry={() => selectedChat ? void loadMessages(selectedChat.id) : void loadChats()} />}
      {scopeUnavailable && <div className="unavailable-chat" role="alert"><AlertCircle size={20} /><div><strong>{t("Сбор недоступен")}</strong><p>{t("Источник или сбор удалён либо доступ к нему утрачен. Агент и переходы к результатам отключены.")}</p></div>{selectedChat && <button className="button button-light" onClick={() => void deleteChat(selectedChat)}><Trash2 size={16} />{t("Удалить диалог")}</button>}<button className="button button-light" onClick={availability.refresh}>{t("Проверить снова")}</button></div>}
      <section className={'chats-layout' + (historyOpen ? '' : ' chat-history-hidden')}>
        <button className="chat-history-backdrop" type="button" aria-hidden={!historyOpen || !compactHistory} tabIndex={-1} disabled={!historyOpen || !compactHistory} aria-label={t("Закрыть историю диалогов")} onClick={() => setHistoryOpen(false)} />
        <div className="chat-history-shell" aria-hidden={!historyOpen} inert={!historyOpen}><aside ref={historyPanel} className="panel chats-list-panel" id="chat-history" role={compactHistory ? 'dialog' : undefined} aria-modal={compactHistory && historyOpen ? true : undefined} aria-labelledby="chat-history-title" onKeyDown={event => {
          if (event.key === 'Escape') { event.stopPropagation(); setHistoryOpen(false) }
          if (event.key === 'Tab' && compactHistory && historyOpen) {
            const controls = [...event.currentTarget.querySelectorAll<HTMLElement>('button:not(:disabled), a[href], input:not(:disabled)')].filter(element => element.getClientRects().length > 0)
            const first = controls[0], last = controls[controls.length - 1]
            if (event.shiftKey && document.activeElement === first) { event.preventDefault(); last?.focus() }
            if (!event.shiftKey && document.activeElement === last) { event.preventDefault(); first?.focus() }
          }
        }}>
          <div className="panel-header"><div><h2 id="chat-history-title">{t("Ваши диалоги")}</h2></div><div className="chat-history-header-actions"><IconButton label={t("Обновить диалоги")} onClick={() => void loadChats()}><RefreshCw size={15} /></IconButton><button type="button" className="icon-button chat-history-close" aria-label={t("Закрыть историю диалогов")} onClick={() => setHistoryOpen(false)}><X size={16} /></button></div></div>
          {Object.entries({ ...recoveries, ...stopped, ...jobs }).filter(([key]) => !chats.some(chat => chat.id === key)).map(([key, job]) => <div className={'chat-list-item pending-chat' + (key === viewKey ? ' selected' : '')} key={key}><button className="chat-list-select" onClick={() => openPending(key)}><LoaderCircle className={jobs[key] ? 'spin' : ''} size={16} /><span><strong>{job.prompt}</strong><small>{jobs[key] ? t("Агент работает…") : stopped[key] ? t("Запрос остановлен") : t("Вопрос сохранён")}</small></span></button></div>)}
          {chatListLoading && chats.length === 0 ? <div className="loading-row">{t("Загрузка диалогов…")}</div> : chats.length ? <div className="chat-list">{chats.map((chat) => <div className={`chat-list-item ${selectedChat?.id === chat.id ? 'selected' : ''}`} key={chat.id}><button type="button" className="chat-list-select" title={chat.title} onClick={() => { if (window.matchMedia('(max-width: 1100px)').matches) setHistoryOpen(false); void openChat(chat) }}><MessageSquare className={jobs[chat.id] ? 'agent-active-icon' : ''} size={15} /><span><strong>{chat.title || t("Новый диалог")}</strong></span></button><div className="chat-history-meta"><time>{formatDate(chat.updatedAt)}</time><div className="chat-history-item-actions"><IconButton label={t("Переименовать диалог")} onClick={() => { setRenaming(chat); setRenameValue(chat.title) }}><Pencil size={14} /></IconButton><IconButton label={t("Удалить диалог")} onClick={() => void deleteChat(chat)}><Trash2 size={14} /></IconButton></div></div></div>)}</div> : <EmptyPanel icon={MessageSquare} title={t("Диалогов пока нет")} description={t("Начните новый диалог, чтобы он появился в истории.")} />}
          {hasMoreChats && <button className="button button-light load-more-button" type="button" disabled={chatListLoading} onClick={() => void loadChats(chatCursor, true)}>{chatListLoading ? t("Загрузка…") : t("Загрузить ещё диалоги")}</button>}
        </aside></div>
        <section className="panel chat-thread-panel" inert={compactHistory && historyOpen}>
          <div className="chat-thread-heading"><div><span ref={historyControl} className="chat-history-toggle"><IconButton label={t("История")} expanded={historyOpen} controls="chat-history" onClick={() => setHistoryOpen(value => !value)}><MessageSquare size={18} /></IconButton></span><h2 title={selectedChat?.title}>{selectedChat?.title || t("Новый диалог")}</h2></div>{selectedChat && <IconButton label={t("Переименовать диалог")} onClick={() => { setRenaming(selectedChat); setRenameValue(selectedChat.title) }}><Pencil size={15} /></IconButton>}</div>
          <div className="chat-message-list" role="log" aria-label={t("Сообщения диалога")} aria-live={sending ? 'off' : 'polite'} ref={transcript} onScroll={event => {
            const panel = event.currentTarget
            followLatest.current = panel.scrollHeight - panel.scrollTop - panel.clientHeight < 90
            setAwayFromBottom(!followLatest.current)
          }}><div className="chat-transcript-content">
            {messagesLoading && messages.length === 0 ? <div className="loading-row">{t("Загрузка сообщений…")}</div> : visibleMessages.length || draft || interrupted ? <>
              {hasMoreMessages && <button className="button button-light load-more-button" type="button" disabled={messagesLoading} onClick={() => selectedChat && void loadMessages(selectedChat.id, messageCursor, true)}>{messagesLoading ? t("Загрузка…") : t("Загрузить ещё сообщения")}</button>}
              {visibleMessages.map((message) => <article className={`stored-message ${message.role === 'AGENT' ? 'agent-message' : 'user-message'}`} key={message.id}>
                <div className="stored-message-top"><span className="message-author">{message.role === 'AGENT' ? <Bot size={15} /> : <UserRound size={15} />}{message.role === 'AGENT' ? 'DACS Agent' : t("Вы")}{message.edited ? t(" · изменено") : ''}</span><time>{formatDate(message.createdAt)}</time>{editingId !== message.id && <div className="stored-message-actions"><IconButton label={t("Скопировать сообщение")} onClick={() => void copyMessage(message.content)}><Copy size={15} /></IconButton>{message.role === 'USER' && !sending && <IconButton label={t("Изменить сообщение")} onClick={() => beginEdit(message)}><Pencil size={15} /></IconButton>}</div>}</div>
                {editingId === message.id ? <div className="message-edit-form"><textarea autoFocus value={editContent} onChange={(event) => setEditContent(event.target.value)} rows={3} /><div><button className="button button-light" type="button" onClick={() => setEditingId(null)}>{t("Отмена")}</button><button className="button button-dark" type="button" disabled={!editContent.trim() || sending} onClick={() => void saveEdit(message)}>{t("Отправить заново")}</button></div><small>{t("Агент ответит на изменённый вопрос. Последующая переписка будет заменена после успешного ответа.")}</small></div> : message.role === 'AGENT' ? <AgentMessage content={message.content} /> : <p>{message.content}</p>}

              </article>)}
            </> : <div className="chat-empty-state"><div className="empty-icon"><MessageSquare size={22} /></div><h3>{selectedChat ? t("Сообщений пока нет") : t("Чем помочь?")}</h3><p>{t("Прикрепите завершённый сбор и задайте вопрос по его файлам. Агент объяснит выводы анализа; решение об операции остаётся за вами.")}</p>
              {!selectedChat && <div className="chat-starter-prompts" aria-label={t("Примеры вопросов")}>
                {[
                  t("Подведи итоги сбора и предложи, с чего начать оптимизацию."),
                  t("Какие файлы содержат персональные данные и ограничены сроком хранения?"),
                  t("Найди самые крупные группы дубликатов и оцени возможную экономию."),
                  t("Какие старые временные файлы стоит проверить в первую очередь?"),
                  t("Какие документы связаны между собой и требуют сохранения?"),
                  t("Какие файлы можно рассмотреть для удаления и что нужно проверить?"),
                ].map(prompt => <button key={prompt} type="button" disabled={sending} onClick={() => setComposer(prompt)}>{prompt}</button>)}
              </div>}
            </div>}
            {draft && <>
              <article className="stored-message user-message">
                <div className="stored-message-top"><span className="message-author"><UserRound size={15} />{t("Вы")}</span><time dateTime={draft.sentAt}>{formatDate(draft.sentAt)}</time><div className="stored-message-actions"><IconButton label={t("Скопировать сообщение")} onClick={() => void copyMessage(draft.prompt)}><Copy size={15} /></IconButton></div></div><p>{draft.prompt}</p>
              </article>
              <article className="stored-message agent-message" aria-busy="true">
                <div className="stored-message-top"><span className="message-author"><Bot size={15} />DACS Agent</span></div>
                {draft.reply && <AgentMessage content={draft.reply} />}
                <p className="agent-working" role="status"><LoaderCircle className="agent-spinner spin" size={17} aria-hidden="true" />{draft.phase === 'CHECKING' ? t("Проверяем доступность сбора…") : draft.reply ? t("Агент работает…") : draft.phase === 'ANALYZING' ? t("Агент анализирует выбранный сбор…") : t("Агент готовит ответ…")}</p>
              </article>
            </>}
            {interrupted && !draft && <div className="interrupted-turn">
              <article className="stored-message user-message"><div className="stored-message-top"><span className="message-author"><UserRound size={15} />{t("Вы")}</span><time>{formatDate(interrupted.sentAt)}</time><div className="stored-message-actions"><IconButton label={t("Скопировать сообщение")} onClick={() => void copyMessage(interrupted.prompt)}><Copy size={15} /></IconButton></div></div><p>{interrupted.prompt}</p></article>
              {interrupted.reply && <article className="stored-message agent-message"><div className="stored-message-top"><span className="message-author"><Bot size={15} />DACS Agent</span><div className="stored-message-actions"><IconButton label={t("Скопировать сообщение")} onClick={() => void copyMessage(interrupted.reply)}><Copy size={15} /></IconButton></div></div><AgentMessage content={interrupted.reply} /></article>}
              <div className="request-stopped" role="status"><span>{t("Запрос остановлен")}</span><button className="button button-light" onClick={() => void generate(interrupted.prompt, interrupted.editId)}>{t("Возобновить")}</button></div>
            </div>}

          </div></div>
          {awayFromBottom && <button type="button" className="chat-jump-latest" aria-label={t("К последним сообщениям")} onClick={() => { const panel = transcript.current; if (panel) panel.scrollTo({ top: panel.scrollHeight, behavior: 'smooth' }); followLatest.current = true; setAwayFromBottom(false) }}><ArrowUp size={17} /></button>}
          {attachmentError && <div className="action-feedback error-feedback" role="alert">{t("Выберите источник и завершённый сбор перед отправкой вопроса.")}</div>}
          <form className="chat-composer" onSubmit={submitMessage}>
            <textarea ref={composerField} aria-label={t("Сообщение")} onInput={event => { const field = event.currentTarget; field.style.height = 'auto'; field.style.height = Math.min(field.scrollHeight, 160) + 'px' }} value={composer} onChange={event => setComposer(event.target.value)} rows={1} disabled={sending || scopeUnavailable || openingChat}
              placeholder={attachmentRun ? t("Спросите о файлах и рекомендациях…") : t("Задайте вопрос и добавьте сбор…")} onKeyDown={event => {
                if (event.key === 'Enter' && !event.shiftKey && !event.nativeEvent.isComposing) {
                  event.preventDefault()
                  if (!sending && composer.trim()) event.currentTarget.form?.requestSubmit()
                }
              }} />
            <div className="chat-composer-footer">
              <button type="button" className="composer-context-trigger" onClick={openContext} disabled={sending || scopeUnavailable}
                title={attachmentRun ? t("Посмотреть выбранный источник и сбор") : t("Выбрать источник и сбор")}>
                {attachmentRun ? <Database size={16} /> : <Plus size={18} />}
                <span>{attachmentRun ? items.find(item => item.id === attachmentImpl)?.name ?? t("Сбор выбран") : t("Добавить сбор")}</span>
                {attachmentRun && <Check size={15} />}
              </button>
              <span className="composer-keyboard-hint">{t("Enter — отправить · Shift+Enter — новая строка")}</span>
              {sending ? <button className="button button-dark chat-send chat-stop" title={t("Остановить ответ")} type="button" aria-label={t("Остановить ответ")} onClick={stopGeneration}><Square size={15} fill="currentColor" /></button>
                : <button className="button button-dark chat-send" title={t("Отправить сообщение")} type="submit" aria-label={t("Отправить сообщение")} disabled={!composer.trim() || scopeUnavailable || scopeChecking}><ArrowUp size={21} strokeWidth={2.5} /></button>}
            </div>
          </form>
          <dialog ref={contextDialog} className="create-dialog chat-context-dialog" aria-labelledby="context-dialog-title"
            onCancel={event => { event.preventDefault(); setContextOpen(false) }}>
            <div className="dialog-header"><h2 tabIndex={-1} id="context-dialog-title">{t("Сбор для анализа")}</h2>
              <DialogClose onClose={() => setContextOpen(false)} />
            </div>
            <p className="form-help">{selectedChat?.requestId ? t("Этот сбор закреплён за диалогом. Для другого сбора создайте новый диалог.") : t("Выберите источник и завершённое сканирование. Агент будет отвечать по его результатам.")}</p>
            <fieldset disabled={Boolean(selectedChat?.requestId)} className="chat-context-fields">
              <ConnectionPicker items={items} value={contextDraft.impl} onChange={id => setContextDraft({ impl: id, run: '' })} />
              <RunPicker key={contextDraft.impl} implId={contextDraft.impl} value={contextDraft.run}
                onChange={run => setContextDraft(current => ({ ...current, run }))} completedOnly inlineRefresh={false} />
            </fieldset>
            <div className="dialog-actions">
              {!selectedChat?.requestId && attachmentRun && <button className="button button-light" onClick={() => {
                setAttachmentImpl(''); setAttachmentRun(''); setContextOpen(false)
              }}>{t("Убрать сбор")}</button>}
              <button className="button button-light" onClick={() => setContextOpen(false)}>{t("Отмена")}</button>
              <button className="button button-dark" disabled={!contextDraft.run} onClick={() => {
                setAttachmentImpl(contextDraft.impl); setAttachmentRun(contextDraft.run); setContextOpen(false)
                composerField.current?.focus()
              }}>{selectedChat?.requestId ? t("Готово") : t("Выбрать сбор")}</button>
            </div>
          </dialog>
        </section>
      </section>
      <dialog ref={renameDialog} className="create-dialog rename-chat-dialog" aria-labelledby="rename-chat-title" onCancel={() => setRenaming(null)}>
        <form onSubmit={renameChat}><div className="dialog-header"><h2 id="rename-chat-title">{t("Название диалога")}</h2><DialogClose onClose={() => { renameDialog.current?.close(); setRenaming(null) }} disabled={renameBusy} /></div>
        <label className="results-field">{t("Название")}<input value={renameValue} onChange={event => setRenameValue(event.target.value)} maxLength={255} required /></label>
        <div className="dialog-actions"><button className="button button-light" type="button" onClick={() => { renameDialog.current?.close(); setRenaming(null) }}>{t("Отмена")}</button><button className="button button-dark" disabled={renameBusy || !renameValue.trim()}>{t("Сохранить")}</button></div></form>
      </dialog>
    </>
  )
}

function HomePage() {
  const [chatAttachment, setChatAttachment] = useState<{ impl: string; run: string } | null>(null)
  const [params, setParams] = useSearchParams()
  const locationParams = useRef(params)
  locationParams.current = params
  const requestedSection = params.get('view')
  const active: Section = navigation.find(item => item.id === requestedSection)?.id ?? 'overview'
  const implId = params.get('source') ?? ''
  const runId = params.get('run') ?? ''
  const graphTarget = params.get('document') ?? ''
  function updateLocation(values: Record<string, string>, replace = true) {
    const next = new URLSearchParams(locationParams.current)
    for (const [key, value] of Object.entries(values)) {
      if (value) next.set(key, value)
      else next.delete(key)
    }
    locationParams.current = next
    setParams(next, { replace })
  }
  function setActive(section: Section) { if (section !== active) updateLocation({ view: section, document: '' }, false) }
  function setRunId(id: string) { updateLocation({ run: id, document: '' }) }
  const pageRef = useRef<HTMLDivElement>(null)
  useEffect(() => {
    window.scrollTo({ top: 0, behavior: 'instant' })
    pageRef.current?.focus({ preventScroll: true })
  }, [active])
  const [mobileOpen, setMobileOpen] = useState(false)
  useEffect(() => {
    const media = window.matchMedia('(min-width: 761px)')
    const close = () => { if (media.matches) setMobileOpen(false) }
    media.addEventListener('change', close)
    return () => media.removeEventListener('change', close)
  }, [])
  const data = useSourceData()
  const activeLabel = navigation.find(item => item.id === active)?.label

  function selectImpl(id: string) { updateLocation({ source: id, run: '', document: '' }) }
  function discussRun(impl: string, run: string) {
    setChatAttachment({ impl, run })
    setActive('chats')
  }
  function openGraph(path: string) {
    updateLocation({ view: 'dependencies', document: path }, false)
  }
  function openRun(id: string, requestId: string) {
    updateLocation({ view: 'recommendations', source: id, run: requestId, document: '' }, false)
  }

  return <div className="app-shell">
    <Sidebar active={active} onChange={setActive} mobileOpen={mobileOpen} onClose={() => { setMobileOpen(false); if (mobileOpen) document.querySelector<HTMLButtonElement>('.mobile-menu')?.focus() }} signedIn={!data.loading && !data.error} />
    <main className={'workspace' + (active === 'chats' ? ' workspace-chat' : '')} inert={mobileOpen}>
      <header className="topbar">
        <div className="topbar-left"><button className="mobile-menu" aria-controls="main-sidebar" aria-expanded={mobileOpen} onClick={() => setMobileOpen(true)} aria-label={t("Открыть меню")}><Menu size={19} /></button>
          <Link className="breadcrumb" to="/">DACS</Link><span className="breadcrumb-separator">/</span><strong>{activeLabel}</strong></div>
        <div className="topbar-actions">{data.errorKind === 'auth' && <Link className="topbar-login" to="/login">{t("Войти ")}<ArrowUpRight size={13} /></Link>}<SettingsButton /></div>
      </header>
      <div className="workspace-content workspace-content-wide"><div className="main-column" ref={pageRef} tabIndex={-1}>
        {['pii', 'retention', 'search', 'recommendations', 'dependencies', 'archive'].includes(active) && data.error &&
          <ApiNotice kind={data.errorKind} message={data.error} onRetry={() => void data.refresh()} />}
        {active === 'overview' && <Overview data={data} onNavigate={setActive}
          onDiscuss={discussRun}
          onOpenPii={(id, selectedRun) => { updateLocation({ view: 'pii', source: id, run: selectedRun, document: '' }, false) }} onOpenRecommendations={openRun} />}
        {active === 'sources' && <SourcesPage data={data} onStarted={openRun} onRemoved={id => { if (id === implId) selectImpl('') }} />}
        <section className="chat-workspace-section" hidden={active !== 'chats'} aria-label={t("Диалог с агентом")}>
        <ChatsPage items={data.implementations} initialAttachment={chatAttachment}
          onOpenPii={(selectedImpl, selectedRun) => { updateLocation({ view: 'pii', source: selectedImpl, run: selectedRun, document: '' }, false) }}
          onOpenRecommendations={openRun} /></section>
        {(active === 'retention' || active === 'search') && <DocumentWorkspace mode={active} items={data.implementations} implId={implId} runId={runId} onImpl={selectImpl} onRun={setRunId} onGraph={openGraph} onCatalog={() => setActive('templates')} />}
        {active === 'templates' && <TemplatesPage items={data.implementations} implId={implId} runId={runId}
          onImpl={selectImpl} onRun={setRunId} onGraph={openGraph} />}
        {active === 'pii' && <ResultsPage items={data.implementations}
          implId={implId} runId={runId} onImpl={selectImpl} onRun={setRunId} onGraph={openGraph} onTemplates={() => setActive('retention')} />}
        {active === 'recommendations' && <RecommendationsPage onDiscuss={discussRun} items={data.implementations}
          implId={implId} runId={runId} onImpl={selectImpl} onRun={setRunId} onGraph={(path, selectedRun) => {
            updateLocation({ view: 'dependencies', run: selectedRun, document: path }, false)
          }} />}
        {active === 'dependencies' && <GraphPage items={data.implementations} implId={implId} runId={runId} target={graphTarget} onImpl={selectImpl} onRun={setRunId} />}
        {active === 'archive' && <ArchivePage items={data.implementations} implId={implId} onImpl={selectImpl} />}
        <footer className="workspace-footer"><span>© DACS</span></footer>
      </div></div>
    </main>
  </div>
}

function AuthArtwork({ mode }: { mode: 'login' | 'register' }) {
  return (
    <section className="auth-artwork">
      <div className="art-topline"><span className="art-index">DACS / DATA INTELLIGENCE</span><span className="art-coordinate">DATA LIFECYCLE MANAGEMENT</span></div>
      <div className="art-content"><div className="art-tag"><span /> {t(" КОНТРОЛЬ ЖИЗНЕННОГО ЦИКЛА ДАННЫХ")}</div><h1>{mode === 'login' ? <>{t("Данные под")}<br /><em>{t("контролем")}</em></> : <>{t("Начните")}<br />{t("с ")}<em>{t("порядка")}</em></>}</h1><p>{t("Единое пространство для управления корпоративными источниками и жизненным циклом данных.")}</p>
        <div className="art-visual" aria-hidden="true"><div className="orbit orbit-one" /><div className="orbit orbit-two" /><div className="orbit orbit-three" /><div className="orbit-core"><Database size={34} strokeWidth={1.25} /></div><span className="orbit-node node-a"><HardDrive size={16} /></span><span className="orbit-node node-b"><GitBranch size={16} /></span><span className="orbit-node node-c"><ShieldCheck size={16} /></span><span className="orbit-node node-d"><Archive size={16} /></span></div>
      </div>
      <div className="art-bottom"><span>INTELLIGENCE FOR DATA GOVERNANCE</span><span>01 — 03</span></div>
    </section>
  )
}

function AuthLayout({ children, mode }: { children: ReactNode; mode: 'login' | 'register' }) {
  return (
    <main className="auth-page"><AuthArtwork mode={mode} /><section className="auth-side"><header className="auth-header"><Brand /><Link to="/" className="auth-back"><ArrowUpRight size={15} /> {t(" На главную")}</Link></header><div className="auth-card-wrap"><div className="auth-eyebrow"><span /> SECURE ACCESS / DACS</div><h2>{mode === 'login' ? t("Вход в систему") : t("Создать аккаунт")}</h2><p className="auth-subtitle">{mode === 'login' ? t("Доступ к рабочему пространству DACS.") : t("Создание учётной записи через защищённую страницу Keycloak.")}</p>{children}<div className="auth-security"><LockKeyhole size={13} /> {t(" Авторизация выполняется на Gateway через Keycloak")}</div></div><footer className="auth-footer"><span>© DACS</span><span>{t("Корпоративная система управления данными")}</span></footer></section></main>
  )
}

function LoginPage() {
  return (
    <AuthLayout mode="login">
      <div className="auth-form">
        <p className="auth-instructions">{t("После входа через Keycloak откроется главная страница DACS.")}</p>
        <a className="auth-submit auth-submit-link" href={KEYCLOAK_LOGIN_URL}>{t("Войти через Keycloak ")}<ArrowRight size={16} /></a>
        <div className="auth-switch">{t("Ещё нет аккаунта? ")}<Link to="/register">{t("Создать аккаунт")}</Link></div>
      </div>
    </AuthLayout>
  )
}

function RegisterPage() {
  return (
    <AuthLayout mode="register">
      <div className="auth-form">
        <p className="auth-instructions">{t("Регистрация учётной записи выполняется на стороне Keycloak. Откройте страницу входа — на ней будет доступна ссылка «Регистрация», если администратор включил самостоятельное создание аккаунтов для realm DACS.")}</p>
        <a className="auth-submit auth-submit-link" href={KEYCLOAK_LOGIN_URL}>{t("Открыть страницу регистрации ")}<ArrowRight size={16} /></a>
        <div className="auth-feedback" role="note">{t("На странице Keycloak выберите «Регистрация», заполните данные и завершите создание аккаунта. После этого можно войти в DACS.")}</div>
        <div className="auth-switch">{t("Уже есть аккаунт? ")}<Link to="/login">{t("Войти")}</Link></div>
      </div>
    </AuthLayout>
  )
}

export default function App() {
  usePreferences()
  return <NotificationProvider><ConfirmationProvider><Routes><Route path="/" element={<HomePage />} /><Route path="/login" element={<LoginPage />} /><Route path="/register" element={<RegisterPage />} /><Route path="*" element={<HomePage />} /></Routes></ConfirmationProvider></NotificationProvider>
}
