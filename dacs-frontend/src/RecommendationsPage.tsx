import { useEffect, useId, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { ArrowRight, RefreshCw } from 'lucide-react'
import { ApiError, requestJson } from './api'
import { ArchiveButton, ConnectionPicker, Paging, RunPicker, Status, collected, date, runLabels, url, useQuery } from './ResultsPages'
import type { Connection, Page, RunEntry, RunStatus } from './ResultsPages'
import {
  changedMessage, checkLabels, confidenceLabels, displayError, eligibilityLabels, evidenceLabels, findingLabels,
  formatBytes, formatNumber, formatScore, recommendationTypes, restrictionLabels, retentionLabels, signalLabels, statusLabels, usageLabels,
} from './recommendations'
import type {
  DecisionInput, Recommendation, RecommendationDetail, RecommendationObject, RecommendationPage,
  RecommendationStatus, SavedStatus, Sort,
} from './recommendations'

const PAGE_SIZE = 25
const statuses = Object.keys(statusLabels) as RecommendationStatus[]
const actionLabels = { APPROVED: 'Согласиться', REJECTED: 'Отклонить', POSTPONED: 'Отложить' }
const savedMessages = { APPROVED: 'Согласие с предложением сохранено', REJECTED: 'Рекомендация отклонена', POSTPONED: 'Рекомендация отложена' }

async function latestCompleted(path: string, init: RequestInit): Promise<RunEntry | null> {
  let offset = 0
  for (;;) {
    const page = await requestJson<Page<RunEntry>>(url(path, { offset, limit: 100 }), init)
    const match = page.items.find(run => run.status === 'COMPLETED')
    if (match) return match
    if (page.nextOffset == null || page.nextOffset <= offset) return null
    offset = page.nextOffset
  }
}

export function RecommendationsPage({ items, implId, runId, onImpl, onRun, onGraph }: {
  items: Connection[]; implId: string; runId: string; onImpl: (id: string) => void; onRun: (id: string) => void;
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
    <div className="page-heading-row"><div>
      <h1>Рекомендации</h1>
      <p className="page-lead">Рекомендации по управлению жизненным циклом данных</p>
    </div></div>
    <section className="panel results-panel">
      <div className="results-toolbar">
        <ConnectionPicker items={items} value={implId} onChange={onImpl} />
        <RunPicker key={implId} implId={implId} value={runId} onChange={onRun} completedOnly latestByDefault
          selectedLabel="Выбранный сбор" onRefresh={runQuery.refresh} formatError={displayError} />
      </div>
      <Status {...runQuery} loading={runQuery.loading && !run}
        error={displayError(runQuery.error, 'Не удалось получить сведения о сборе.')}
        empty={!implId ? 'Выберите подключение.' : latest.data === null ? 'У подключения пока нет завершённых сборов.' : undefined} />
      {run && <p className="results-run-state" role="status">
        {runLabels[run.status]} · файлов: {formatNumber(run.processed)}
        {run.status === 'FAILED' && ' · Сбор не завершён. Рекомендации доступны по успешным сборам.'}
      </p>}
      {runId && run?.status !== 'COMPLETED' && <button className="text-action" type="button" onClick={showLatest}>
        Показать последний завершённый сбор
      </button>}
    </section>
    {run?.status === 'COMPLETED' && <RecommendationQueue key={JSON.stringify([implId, run.requestId])}
      implId={implId} runId={run.requestId} onLatest={showLatest} onGraph={path => onGraph(path, run.requestId)} />}
  </>
}

function RecommendationQueue({ implId, runId, onLatest, onGraph }: {
  implId: string; runId: string; onLatest: () => void; onGraph: (path: string) => void
}) {
  const [status, setStatus] = useState<RecommendationStatus>('PENDING')
  const [type, setType] = useState('')
  const [sort, setSort] = useState<Sort>('SIGNIFICANCE')
  const [offset, setOffset] = useState(0)
  const [selected, setSelected] = useState('')
  const [action, setAction] = useState<SavedStatus | null>(null)
  const [saving, setSaving] = useState(false)
  const [notice, setNotice] = useState('')
  const [mutationError, setMutationError] = useState<unknown>()
  const base = collected(runId) + '/recommendations'
  const list = useQuery<RecommendationPage>(url(base, { type: type || null, status, sort, offset, limit: PAGE_SIZE }))
  const detailPath = selected ? base + '/' + encodeURIComponent(selected) : ''
  const detail = useQuery<RecommendationDetail>(detailPath)
  const detailId = useId()
  const detailPanel = useRef<HTMLElement>(null)
  const savingNow = useRef(false)
  const cards = (list.data?.items ?? []).filter(card => card.type !== 'KEEP')
  const writable = list.data?.decisionsWritable === true && !list.loading && !list.error
  const currentDetail = detail.loading || detail.error ? undefined : detail.data

  useEffect(() => {
    if (offset > 0 && !list.loading && !list.error && list.data?.items.length === 0) {
      setOffset(Math.max(0, offset - PAGE_SIZE))
    }
  }, [offset, list.loading, list.error, list.data])

  useEffect(() => {
    if (!selected) return
    detailPanel.current?.scrollIntoView({ block: 'nearest' })
    detailPanel.current?.focus({ preventScroll: true })
  }, [selected])

  function resetView() {
    setOffset(0)
    setSelected('')
    setAction(null)
    setNotice('')
    setMutationError(undefined)
  }

  function open(id: string, intent: SavedStatus | null = null) {
    if (savingNow.current) return
    setNotice('')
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
    if (!currentDetail || !writable || savingNow.current) return
    if (input.status === 'APPROVED' && currentDetail.recommendation.canApprove !== true) return
    savingNow.current = true
    setSaving(true)
    setMutationError(undefined)
    setNotice('')
    try {
      await requestJson<RecommendationDetail>(detailPath + '/decision', {
        method: 'PUT',
        body: JSON.stringify({ ...input, basisFingerprint: currentDetail.basisFingerprint }),
      })
      setAction(null)
      setNotice(savedMessages[input.status])
      reload()
    } catch (failure) {
      if (failure instanceof ApiError && failure.status === 409) {
        setAction(null)
        setMutationError(new Error(changedMessage))
        reload()
      } else {
        setMutationError(displayError(failure, 'Не удалось сохранить решение. Повторите запрос.'))
      }
    } finally {
      savingNow.current = false
      setSaving(false)
    }
  }

  if (list.data && !list.data.summary.volumeUncertainty) {
    return <section className="panel results-panel">
      <Status loading={false} error={new Error('Для этой страницы нужна обновлённая версия сервиса рекомендаций.')}
        refresh={list.refresh} />
    </section>
  }

  return <>
    {list.data?.decisionsWritable === false && <div className="action-feedback" role="status">
      <span>Выбран исторический сбор. Принимать решения можно только по последнему завершённому сбору.</span>
      <button className="text-action" type="button" onClick={onLatest}>Открыть актуальный сбор</button>
    </div>}
    {list.data && <QueueSummary data={list.data} status={status} />}
    <section className="panel results-panel recommendation-queue" aria-label="Очередь рекомендаций">
      <div className="recommendation-statuses" role="group" aria-label="Статус рекомендаций">
        {statuses.map(value => <button className={'button ' + (status === value ? 'button-dark' : 'button-light')}
          key={value} type="button" aria-pressed={status === value} disabled={saving} onClick={() => {
            if (value !== status) { setStatus(value); resetView() }
          }}>
          {statusLabels[value]} {list.data && <span>{formatNumber(list.data.byStatus[value])}</span>}
        </button>)}
      </div>
      <div className="results-toolbar recommendation-filters">
        <label className="results-field">Тип рекомендации
          <select value={type} disabled={saving} onChange={event => { setType(event.target.value); resetView() }}>
            <option value="">Все типы</option>
            {Object.entries(recommendationTypes).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
          </select>
        </label>
        <label className="results-field">Сортировка
          <select value={sort} disabled={saving} onChange={event => { setSort(event.target.value as Sort); resetView() }}>
            <option value="SIGNIFICANCE">По значимости</option>
            <option value="SAVINGS">По потенциальной экономии</option>
          </select>
        </label>
        <button className="button button-light" type="button" disabled={list.loading || saving} onClick={reload}>
          <RefreshCw size={14} /> Обновить
        </button>
      </div>
      <Status {...list} error={displayError(list.error)} empty={list.data && cards.length === 0
        ? type ? 'Нет рекомендаций выбранного типа в этой очереди.' : 'В этой очереди нет рекомендаций.'
        : undefined} />
      <div className="recommendation-list">
        {cards.map(card => <article className="recommendation-item" key={card.id}>
          <div className="recommendation-item-head">
            <div>
              <h3>{card.title}</h3>
              <p className="recommendation-muted">{findingLabel(card)} · {objectSummary(card)}</p>
            </div>
            {card.evidence === 'PRELIMINARY' && <span className="recommendation-evidence">{evidenceLabels.PRELIMINARY}</span>}
          </div>
          <p>{card.explanation}</p>
          <ExpectedBenefit card={card} compact />
          <p><strong>Следующий шаг:</strong> {card.action}</p>
          <div className="result-actions">
            <button className="button button-light" type="button" aria-expanded={card.id === selected}
              aria-controls={card.id === selected ? detailId : undefined} disabled={saving} onClick={() => open(card.id)}>
              Подробнее
            </button>
            {writable && <DecisionButtons status={card.status} busy={saving}
              approvable={card.canApprove === true} onChoose={value => open(card.id, value)} />}
          </div>
        </article>)}
      </div>
      <Paging index={offset / PAGE_SIZE} busy={list.loading || saving} hasNext={list.data?.nextOffset != null}
        onBack={() => setOffset(Math.max(0, offset - PAGE_SIZE))}
        onNext={() => { if (list.data?.nextOffset != null) setOffset(list.data.nextOffset) }} />
    </section>
    {selected && <section className="panel results-panel recommendation-detail" ref={detailPanel} id={detailId}
      tabIndex={-1} aria-label="Подробности рекомендации">
      <div className="panel-header">
        <h2>Подробности рекомендации</h2>
        <button className="button button-light" type="button" disabled={saving} onClick={() => {
          setSelected(''); setAction(null); setMutationError(undefined)
        }}>Закрыть</button>
      </div>
      {notice && <p className="action-feedback success-feedback" role="status">{notice}</p>}
      {!action && <Status loading={false} error={mutationError} />}
      <Status {...detail} error={displayError(detail.error, 'Не удалось загрузить подробности рекомендации.')} />
      {currentDetail && <DetailContent key={selected} detail={currentDetail} implId={implId} writable={writable}
        busy={saving} onGraph={onGraph} onChoose={value => { setMutationError(undefined); setAction(value) }}
        onArchived={() => { setNotice('Архивная копия создана. Исходный файл сохранён.'); reload() }} />}
      {action && detail.error != null && <button className="text-action" type="button" onClick={() => setAction(null)}>
        Отменить выбор действия
      </button>}
    </section>}
    {action && currentDetail && <DecisionDialog key={selected + action} detail={currentDetail} action={action}
      busy={saving} writable={writable} error={mutationError} onCancel={() => {
        setAction(null); setMutationError(undefined)
      }} onSave={input => void save(input)} />}
  </>
}

function QueueSummary({ data, status }: { data: RecommendationPage; status: RecommendationStatus }) {
  const summary = data.summary
  const metrics = [
    { label: 'Ожидают рассмотрения', value: formatNumber(data.byStatus.PENDING) },
    { label: summary.volumeUncertainty.potentialSavings > 0 && summary.potentialSavingsBytes != null
        ? 'Известная условная экономия' : 'Условная экономия',
      value: formatVolume(summary.potentialSavingsBytes), unknown: summary.volumeUncertainty.potentialSavings },
    { label: 'Рекомендуется к архивированию', value: formatVolume(summary.archiveBytes), unknown: summary.volumeUncertainty.archive },
    { label: 'Доступно к освобождению через DACS', value: formatVolume(summary.executableSavingsBytes),
      unknown: summary.volumeUncertainty.executableSavings, secondary: true },
  ]
  return <section className="recommendation-summary" aria-label={'Сводка очереди «' + statusLabels[status] + '»'}>
    <p className="recommendation-muted">Объёмы по всем типам в очереди «{statusLabels[status]}»</p>
    <dl className="metrics-grid results-metrics">
      {metrics.map(metric => <div className={'panel result-stat' + (metric.secondary ? ' recommendation-secondary-stat' : '')} key={metric.label}>
        <dt>{metric.label}</dt><dd>{metric.value}</dd>
        {metric.unknown != null && metric.unknown > 0 && <dd className="recommendation-estimate-note">
          Без оценки: {formatNumber(metric.unknown)} рекомендаций.
        </dd>}
      </div>)}
    </dl>
    <p className="recommendation-muted">Условная экономия учитывает рекомендации с доступной оценкой и зависит от проверок перед выполнением.</p>
  </section>
}

function DecisionButtons({ status, approvable, busy, onChoose }: {
  status: RecommendationStatus; approvable: boolean; busy: boolean; onChoose: (action: SavedStatus) => void
}) {
  return <>
    {approvable && status !== 'APPROVED' && <button className="button button-dark" type="button"
      disabled={busy} onClick={() => onChoose('APPROVED')}>Согласиться</button>}
    {status !== 'REJECTED' && <button className="button button-light" type="button"
      disabled={busy} onClick={() => onChoose('REJECTED')}>Отклонить</button>}
    <button className="button button-light" type="button" disabled={busy} onClick={() => onChoose('POSTPONED')}>
      {status === 'POSTPONED' ? 'Изменить срок отсрочки' : 'Отложить'}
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
    { label: 'Предлагается сохранить', files: detail.objects.filter(file => file.role === 'KEEP') },
    { label: 'Кандидаты на устранение избыточности', files: detail.objects.filter(file => file.role === 'REMOVAL_CANDIDATE') },
  ] : [{ label: 'Файлы', files: detail.objects }]
  return <>
    <section className="recommendation-detail-section">
      <h3>Обнаруженная проблема</h3>
      <p><strong>{findingLabel(card)}</strong> · {evidenceLabels[card.evidence]}</p>
      <p>{card.explanation}</p>
    </section>
    <section className="recommendation-detail-section">
      <h3>Ожидаемая польза</h3>
      <ExpectedBenefit card={card} />
    </section>
    <section className="recommendation-detail-section">
      <h3>Что рекомендуется сделать</h3>
      <p>{card.action}</p>
    </section>
    <section className="recommendation-detail-section">
      <h3>Связанные файлы</h3>
      <p className="recommendation-muted">{objectSummary(card)}</p>
      {groups.filter(group => group.files.length > 0).map(group => <section className="recommendation-object-group" key={group.label}>
        {card.type === 'REMOVE_DUPLICATES' && <h4>{group.label} · {formatNumber(group.files.length)}</h4>}
        <ul className="recommendation-linked-files">
          {group.files.map(file => <li key={file.path}>
            <div>
              <strong>{fileName(file.path)}</strong>
              <small>{file.path}</small>
              {file.role === 'KEEP' && <p className="recommendation-muted">{file.roleReason}</p>}
            </div>
            <span className="recommendation-muted">{formatBytes(file.sizeBytes)}</span>
            {writable && !busy && card.execution.applicable && card.type === 'ARCHIVE'
              && file.role === 'ARCHIVE_CANDIDATE' && file.eligibility === 'AVAILABLE'
              && <ArchiveButton implId={implId} path={file.path} label="Создать архивную копию"
                onArchived={onArchived} formatError={error => displayError(error, 'Не удалось создать архивную копию.')} />}
          </li>)}
        </ul>
      </section>)}
      {detail.similarities.length > 0 && <details className="recommendation-similarities">
        <summary>Пары с общими фрагментами · {formatNumber(detail.similarities.length)}</summary>
        <ul>{detail.similarities.map(pair => <li key={JSON.stringify([pair.firstPath, pair.secondPath])}>
          {pair.firstPath} ↔ {pair.secondPath}
          <strong>Совпавших фрагментов: {formatNumber(pair.sharedFragments)}</strong>
        </li>)}</ul>
      </details>}
    </section>
    <ExecutionConditions detail={detail} />
    <div className="recommendation-decision">
      <h3>Ваше решение</h3>
      <p>{decision ? savedMessages[decision.status] : 'Ожидает решения'}
        {decision && <> · {date(decision.decidedAt)}</>}
      </p>
      {decision?.postponedUntil && <p>Вернётся на рассмотрение {date(decision.postponedUntil)}.</p>}
      {decision?.comment && <p className="recommendation-comment">{decision.comment}</p>}
      {writable && <div className="result-actions">
        <DecisionButtons status={card.status} approvable={card.canApprove === true} busy={busy} onChoose={onChoose} />
      </div>}
    </div>
    <details className="recommendation-technical">
      <summary>Технические сведения</summary>
      <dl className="result-details">
        <div><dt>Обоснованность</dt><dd>{confidenceLabels[card.confidence]}</dd></div>
        <div><dt>Скор старения S</dt><dd>{cardScore(card)}</dd></div>
        <div><dt>Версия оснований решения</dt><dd>{formatNumber(detail.basisVersion)}</dd></div>
      </dl>
      {card.execution.checks.includes('GRAPH_INCOMPLETE') &&
        <p className="recommendation-muted">Проверка связей для всего сбора неполная.</p>}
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
    { title: 'Уточнить перед физической операцией', codes: execution.checks.filter(code => !covered.has(code)) },
    { title: 'Действующие запреты', codes: execution.prohibitions },
    { title: 'Технические ограничения', codes: execution.unsupported },
  ].filter(group => group.codes.length > 0)
  if (!requiredChecks.length && !groups.length) return null

  return <section className="recommendation-detail-section recommendation-conditions">
    <h3>Перед выполнением</h3>
    {requiredChecks.length > 0 && <ul>
      {requiredChecks.map(code => <li key={code}>{checkLabels[code]}</li>)}
    </ul>}
    {groups.map(group => <div key={group.title}>
      <h4>{group.title}</h4>
      <ul>{[...new Set(group.codes)].map(code => {
        const affected = targets.filter(file => file.restrictions.includes(code)
          || (code === 'RETENTION_DATE_UNVERIFIED' && file.retentionStatus !== 'ACTIVE' && file.restrictions.includes('RETENTION_ACTIVE')))
        return <li key={code}>
          {restrictionLabels[code] ?? 'Требуется уточнить ограничение'}
          {affected.length > 0 && affected.length < targets.length &&
            <DependencyPaths label={'Затронутые файлы (' + affected.length + ' из ' + targets.length + ')'}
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
    {file.role !== 'KEEP' && <p>{file.roleReason}</p>}
    <dl className="result-details">
      {file.sha256 && <div><dt>SHA-256</dt><dd><code>{file.sha256}</code></dd></div>}
      {file.versionTag && <div><dt>Метка версии</dt><dd>{file.versionTag}</dd></div>}
      {file.createdAt && <div><dt>Создан</dt><dd>{date(file.createdAt)}</dd></div>}
      {file.modifiedAt && <div><dt>Изменён</dt><dd>{date(file.modifiedAt)}</dd></div>}
      {usage.lastAuditRead && <div><dt>Последнее чтение по журналу</dt><dd>{date(usage.lastAuditRead)}</dd></div>}
      {usage.reportedLastAccess && <div>
        <dt>{file.path.startsWith('file:///')
          ? 'Время доступа по метаданным файловой системы. Источник обращения неизвестен'
          : 'Время доступа по метаданным объекта'}</dt>
        <dd>{date(usage.reportedLastAccess)}</dd>
      </div>}
      <div><dt>История использования</dt><dd>{usageLabels[usage.basis] ?? 'Достоверность истории не определена'}</dd></div>
      {usage.auditCoverageStart && <div><dt>Начало покрытия журнала</dt><dd>{date(usage.auditCoverageStart)}</dd></div>}
      {usage.auditCoverageEnd && <div><dt>Конец покрытия журнала</dt><dd>{date(usage.auditCoverageEnd)}</dd></div>}
      {usage.inactiveDays != null && <div><dt>Наблюдаемый период без чтений</dt><dd>{formatNumber(usage.inactiveDays)} дн.</dd></div>}
      <div><dt>ROT B</dt><dd>{formatNumber(file.rotScore)}</dd></div>
      <div><dt>Скор старения S</dt><dd>{formatScore(file.agingScore)}</dd></div>
      <div><dt>Политика хранения</dt><dd>{retentionLabels[file.retentionStatus]}</dd></div>
      {physical && file.eligibility && <div><dt>Физическое исполнение</dt><dd>{eligibilityLabels[file.eligibility]}</dd></div>}
    </dl>
    {file.signals.length > 0 && <ul className="result-signals" aria-label="Признаки старения">
      {file.signals.map(signal => <li key={signal.rule}>{signalLabels[signal.rule] ?? 'Дополнительный признак'} · вес {formatNumber(signal.weight)}</li>)}
    </ul>}
    {constraints && constraints.templates.length > 0 && <ul className="result-signals" aria-label="Шаблоны хранения">
      {constraints.templates.map(template => <li key={template.id}>{template.name} ·
        {template.retainUntil ? ' хранить до ' + date(template.retainUntil) : ' дата окончания хранения не определена'}
        {template.retainUntil && !template.active && ' (срок истёк)'}</li>)}
    </ul>}
    <p className="recommendation-muted">
      {linksFound ? 'Обнаружены связи.' : coverage === 'SCANNED_CONTENT' ? 'В проверенном содержимом связи не найдены.' : ''}
      {coverage === 'LIMITED' && ' Проверка связей ограничена для этого файла.'}
      {coverage === 'UNKNOWN' && ' Полнота проверки связей неизвестна.'}
    </p>
    {constraints && <>
      <DependencyPaths label="Входящие ссылки" paths={constraints.referencedBy} />
      <DependencyPaths label="Исходящие ссылки" paths={constraints.references} />
    </>}
    <button className="button button-light" type="button" onClick={() => onGraph(file.path)}>
      Открыть граф связей <ArrowRight size={14} />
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
      setValidation('Выберите дату и время в будущем.')
      return
    }
    setValidation('')
    onSave({ status: action, comment: comment.trim() || null, postponedUntil: postponed ? postponed.toISOString() : null })
  }

  return <dialog className="panel recommendation-dialog" ref={dialog} aria-labelledby={heading} onCancel={event => {
    event.preventDefault()
    if (!busy) onCancel()
  }}>
    <form onSubmit={submit}>
      <h2 id={heading}>{action === 'APPROVED' ? 'Согласиться с предложением' : actionLabels[action] + ' рекомендацию'}</h2>
      <p><strong>{detail.recommendation.title}</strong></p>
      {action === 'APPROVED' && <>
        <p>{detail.recommendation.action}.</p>
        {duplicateCounts
          ? <p>Сохраняемые экземпляры: {formatNumber(duplicateCounts.keep)}. Кандидаты на устранение: {formatNumber(duplicateCounts.remove)}.</p>
          : <p>Связанных объектов: {formatNumber(detail.recommendation.objectCount)}.</p>}
        <p className="recommendation-muted">Сохраняется согласие с предложением. Действия с файлами выполняются отдельно.</p>
      </>}
      {action === 'POSTPONED' && <label className="results-field">Дата и время повторного рассмотрения
        <input type="datetime-local" required min={nextLocalMinute()} value={until} disabled={busy}
          onChange={event => { setUntil(event.target.value); setValidation('') }} />
      </label>}
      {action !== 'APPROVED' && <label className="results-field">Комментарий (необязательно)
        <textarea value={comment} maxLength={1000} rows={3} disabled={busy} onChange={event => setComment(event.target.value)} />
      </label>}
      {!canSubmit && <p className="action-feedback" role="status">Сохранение решения сейчас недоступно. Обновите рекомендацию.</p>}
      <Status loading={false} error={validation ? new Error(validation) : error} />
      <div className="result-actions">
        <button className="button button-light" type="button" disabled={busy} onClick={onCancel}>Отмена</button>
        <button className="button button-dark" type="submit" disabled={busy || !canSubmit}>
          {busy ? 'Сохранение…' : actionLabels[action]}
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
    return range + (scoredObjects < card.objectCount ? ' · рассчитан для ' + formatNumber(scoredObjects) : '')
  }
  return formatScore(card.agingScore)
}

function formatVolume(value: number | null) {
  return value == null ? 'Не определён' : formatBytes(value)
}

function fileName(path: string) {
  return path.slice(path.lastIndexOf('/') + 1) || path
}

function findingLabel(card: Recommendation) {
  return findingLabels[card.finding] ?? (card.type === 'KEEP' ? 'Оставить без изменений' : recommendationTypes[card.type])
}

function objectSummary(card: Recommendation) {
  const kind = card.finding === 'IDENTICAL_CONTENT' ? 'Идентичных файлов: ' : 'Файлов: '
  return kind + formatNumber(card.objectCount) + ' · Общий объём: ' + formatBytes(card.totalBytes)
}

function ExpectedBenefit({ card, compact = false }: { card: Recommendation; compact?: boolean }) {
  if (card.type === 'ARCHIVE') {
    return <>
      <p>Рекомендуется к архивированию: <strong>{formatVolume(card.archiveBytes)}</strong></p>
      {!compact && <p className="recommendation-muted">Архивная копия сохраняет оригинал. Место в исходном хранилище не освобождается.</p>}
    </>
  }
  if (card.type === 'REMOVE_DUPLICATES' || card.type === 'DELETE' || card.finding === 'TEMPORARY_WITHOUT_HISTORY') {
    if (compact && card.potentialSavingsBytes == null) return null
    return <>
      <p>Условная экономия: <strong>{card.potentialSavingsBytes == null ? 'Не определена' : formatBytes(card.potentialSavingsBytes)}</strong></p>
      {!compact && <>
        {card.execution.applicable && <p className="recommendation-muted">
          Доступно к освобождению через DACS: {formatVolume(card.executableSavingsBytes)}
        </p>}
        {card.potentialSavingsBytes != null && card.potentialSavingsBytes > 0 &&
          <p className="recommendation-muted">Оценка зависит от результатов проверок перед устранением копий или файлов.</p>}
      </>}
    </>
  }
  if (compact) return null
  return <p>{card.finding === 'SHARED_TEXT_FRAGMENTS'
    ? 'Сравнение поможет определить, какие документы актуальны и что стоит сохранить.'
    : 'Проверка уточнит основания для дальнейшего решения о хранении файлов.'}</p>
}
