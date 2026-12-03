import { DialogClose, CopyCode } from './DialogControls'
import { useEffect, useRef, useState } from 'react'
import { ArrowRight, File } from 'lucide-react'
import { t, locale } from './i18n'
import { PageHeading } from './PageHeading'
import { ArchiveButton, ConnectionPicker, RunPicker, DocumentBrowser, PagedContent, Status, date, url, useQuery } from './ResultsPages'
import type { Connection, DocumentItem, DocumentPage } from './ResultsPages'
import { systemText } from './systemText'
import { formatBytes, statusLabels, recommendationTypes } from './recommendations'
import { requestVoid } from './api'
import { PolicyCalculation, PolicyDetails, PolicyEventEvidence, retentionLabel } from './retention'
import type { RetentionPolicy } from './retention'
import { PiiCategoryFindings, piiStatusLabel } from './pii'
import { classificationEvidence, classificationLabel, documentCategories } from './documentCategory'
import type { Category, Classification } from './documentCategory'

type Info = { runId: string; scannedAt: string; metadata: Record<string, unknown>; document: DocumentItem; graphComplete: boolean; recommendations?: { id: string; type: string; title: string; status: string; explanation: string }[] }
export function DocumentInfoDialog({ implId, runId, path, archive, onClose, onGraph, onRetentionChanged }: {
  implId: string; runId?: string; path: string; archive?: { id: string; sizeBytes: number; createdAt: string; state?: string; destination?: string }; onClose: () => void; onGraph?: (path: string) => void; onRetentionChanged?: () => void
}) {
  const dialog = useRef<HTMLDialogElement>(null)
  const info = useQuery<Info>(url('/api/documents/' + encodeURIComponent(implId) + '/info', { path, run: runId ?? null }))
  useEffect(() => { dialog.current?.showModal(); dialog.current?.querySelector<HTMLElement>('h2')?.focus(); return () => dialog.current?.close() }, [])
  const data = info.data
  const metadata = data?.metadata ?? {}
  const pii = metadata.pii as { status?: string; categories?: string[]; confirmed_categories?: string[]; review_categories?: string[]; scan_complete?: boolean } | undefined
  const fields: [string, unknown][] = [[t('Путь'),path],[t('Размер'),formatBytes(typeof metadata.sizeBytes === 'number' ? metadata.sizeBytes : archive?.sizeBytes ?? null)],
    [t('Создан'),metadata.creationTime ? date(String(metadata.creationTime)) : null],[t('Изменён'),metadata.modificationTime ? date(String(metadata.modificationTime)) : null],[t('Последнее обращение'),metadata.lastAccessTime ? date(String(metadata.lastAccessTime)) : null],['SHA-256',metadata.sha256],[t('Формат'),metadata.extension],[t('Сбор'),data?.runId],[t('Дата сканирования'),data?.scannedAt ? date(data.scannedAt) : null]]
  return <dialog ref={dialog} className="create-dialog document-info-dialog" aria-labelledby="document-info-title" onCancel={onClose}>
    <div className="dialog-header"><h2 id="document-info-title" tabIndex={-1}>{path.slice(path.lastIndexOf('/')+1)}</h2><DialogClose onClose={onClose} /></div>
    <Status {...info} />
    {archive && <div className="document-info-section"><h3>{t('Архивная копия')}</h3><p>{date(archive.createdAt)} · {formatBytes(archive.sizeBytes)} · {archive.id}</p>{archive.state && <p>{t('Состояние')}: {({ ARCHIVED:t('В архиве'), RESTORED:t('Восстановлены'), PENDING:t('Ожидают завершения'), DELETED:t('Удалены') }[archive.state] ?? archive.state)}</p>}{archive.destination && <p>{archive.destination}</p>}{info.error != null && <p className="form-help">{t('Сведения исходного сбора недоступны. Информация об архивной копии сохранена.')}</p>}</div>}
    {(data || archive) && <dl className="template-detail-grid">{fields.map(([label,value])=><div key={label}><dt>{label}</dt><dd>{value == null ? t('Не указан') : String(value)}</dd></div>)}</dl>}
    {data && <>
      <CategoryDetails implId={implId} runId={data.runId} path={path} classification={data.document.classification}
        editable={!archive && typeof metadata.sha256 === 'string' && /^[a-f0-9]{64}$/i.test(metadata.sha256)}
        onSaved={() => { info.refresh(); onRetentionChanged?.() }} />
      <section className="document-info-section"><h3>{t('Ограничения и сроки хранения')}</h3><p>{data.document.needsScan ? t('Требуется новый сбор') : data.document.deleteBlocked ? t('Удаление заблокировано') : t('Известных запретов по срокам и связям не найдено')}</p><p className="form-help">{t('Отсутствие запрета не является разрешением на удаление. Неустановленные сроки хранения требуют проверки.')}</p>
        {data.document.templates.map(rule => <div className="info-rule" key={rule.id}>
          <strong>{rule.name}</strong><span>{retentionLabel(rule)}{rule.retainUntil && ' · ' + t('хранить до') + ' ' + (rule.policy ? rule.retainUntil.slice(0, 10) : date(rule.retainUntil))}</span>
          {rule.policy && <><PolicyCalculation rule={rule} /><PolicyDetails policy={rule.policy} /></>}
        </div>)}
        {!data.document.templates.length && <p>{t('Уточните назначение документа и применимую политику хранения.')}</p>}
        {!archive && (typeof metadata.sha256 === 'string' && /^[a-f0-9]{64}$/i.test(metadata.sha256)
          ? <RetentionConfirmation implId={implId} runId={data.runId} path={path} rules={data.document.templates}
              onSaved={() => { info.refresh(); onRetentionChanged?.() }} />
          : <p>{t('Для подтверждения политики нужен сбор с SHA-256 документа.')}</p>)}
      </section>
      <section className="document-info-section"><h3>{t('Персональные данные')}</h3><p>{piiStatusLabel(pii?.status)}</p>
        <PiiCategoryFindings categories={pii?.categories} confirmedCategories={pii?.confirmed_categories}
          reviewCategories={pii?.review_categories} scanComplete={pii?.scan_complete} /></section>
      <section className="document-info-section"><h3>{t('Связанные файлы')}</h3><p>{t('Входящие ссылки')}: {data.document.referencedBy.length} · {t('Исходящие ссылки')}: {data.document.references.length}</p>{!data.graphComplete && <p className="form-help">{t('Сведения о зависимостях неполные')}</p>}{[...new Set([...data.document.references,...data.document.referencedBy])].map(link=><p key={link}>{link}</p>)}</section>
      {data.document.related.length > 0 && <section className="document-info-section"><h3>{t('Похожие документы')}</h3>{data.document.related.map(link=><div className="info-rule" key={link.path}><strong>{link.path}</strong><span>{link.kind === 'IDENTICAL_CONTENT' ? t('Точная копия') : (link.kind === 'SHARED_IDENTIFIERS' ? t('Общих идентификаторов') : t('Общих фрагментов')) + ' · ' + link.sharedFragments}</span></div>)}</section>}
      <section className="document-info-section"><h3>{t('Рекомендации')}</h3>{data.recommendations?.length ? data.recommendations.map(card=><div className="info-rule" key={card.id}><strong>{systemText(card.title)}</strong><span>{recommendationTypes[card.type as keyof typeof recommendationTypes] ?? card.type} · {statusLabels[card.status as keyof typeof statusLabels] ?? card.status}</span><p>{systemText(card.explanation)}</p></div>) : <p>{t('Рекомендаций для документа нет')}</p>}</section>
      <details className="document-info-section"><summary>{t('Все метаданные документа')}</summary><CopyCode value={JSON.stringify(metadata,null,2)} label={t("Скопировать метаданные")} success={t("Метаданные скопированы")} /></details>
    </>}
    <div className="dialog-actions">{data && !archive && !data.document.needsScan && !data.document.templates.some(rule => rule.active || rule.policy) && <ArchiveButton key={path} implId={implId} path={path} />}{onGraph && data && <button className="button button-light" onClick={()=>{onClose();onGraph(path)}}>{t('Открыть связи')}<ArrowRight size={14}/></button>}<button className="button button-dark" onClick={onClose}>{t('Закрыть')}</button></div>
  </dialog>
}

function CategoryDetails({ implId, runId, path, classification, editable, onSaved }: {
  implId: string; runId: string; path: string; classification?: Classification; editable: boolean; onSaved: () => void
}) {
  const [picked, setPicked] = useState<Category | ''>()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<unknown>()
  const category = picked ?? classification?.category ?? ''
  async function save() {
    if (!category || busy) return
    setBusy(true)
    setError(undefined)
    try {
      await requestVoid('/api/documents/' + encodeURIComponent(implId) + '/category', {
        method: 'PUT', body: JSON.stringify({ runId, path, category }),
      })
      setPicked(undefined)
      onSaved()
    } catch (failure) { setError(failure) }
    finally { setBusy(false) }
  }
  return <section className="document-info-section">
    <h3>{t('Назначение документа')}</h3>
    <p>{classificationLabel(classification)}</p>
    {classification?.state === 'CONFIRMED' && <p>{t('Категория подтверждена пользователем')}</p>}
    {classification?.evidence.map(evidence => <p key={evidence.category}>
      {documentCategories[evidence.category]} · {classificationEvidence(evidence)}
    </p>)}
    {editable && <form className="info-rule" onSubmit={event => { event.preventDefault(); void save() }}>
      <label className="results-field">{t('Категория документа')}<select value={category} disabled={busy} onChange={event => setPicked(event.target.value as Category | '')}>
        <option value="">{t('Выберите категорию документа')}</option>
        {Object.entries(documentCategories).map(([id, label]) => <option value={id} key={id}>{label}</option>)}
      </select></label>
      <button className="button button-light" disabled={busy || !category}>{t('Подтвердить категорию')}</button>
      <Status loading={false} error={error} />
    </form>}
  </section>
}

function RetentionConfirmation({ implId, runId, path, rules, onSaved }: {
  implId: string; runId: string; path: string; rules: DocumentItem['templates']; onSaved: () => void
}) {
  const catalog = useQuery<RetentionPolicy[]>('/api/documents/retention-catalog')
  const [selected, setSelected] = useState<string>()
  const [year, setYear] = useState<string>()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<unknown>()
  const policyId = selected ?? rules.find(rule => rule.policyState === 'SUGGESTED' || rule.policyState === 'EVENT_YEAR_REQUIRED')?.id
    ?? rules.find(rule => rule.policy)?.id ?? ''
  const existing = rules.find(rule => rule.id === policyId)
  const yearValue = year ?? String(existing?.eventYear ?? existing?.eventEvidence?.preview?.eventYear ?? '')
  const policy = catalog.data?.find(item => item.id === policyId)
  async function save() {
    if (!policy) return
    setBusy(true)
    setError(undefined)
    try {
      await requestVoid('/api/documents/' + encodeURIComponent(implId) + '/retention-confirmation', {
        method: 'PUT', body: JSON.stringify({ runId, path, policyId, eventYear: yearValue ? Number(yearValue) : null }),
        headers: { 'Content-Type': 'application/json' },
      })
      setSelected(undefined)
      setYear(undefined)
      onSaved()
    } catch (failure) { setError(failure) }
    finally { setBusy(false) }
  }
  return <details>
    <summary>{t('Выбрать нормативную политику')}</summary>
    <Status {...catalog} />
    <form className="info-rule" onSubmit={event => { event.preventDefault(); void save() }}>
      <label className="results-field">{t('Назначение документа')}<select value={policyId} disabled={busy || catalog.loading}
        onChange={event => {
          setSelected(event.target.value)
          setYear(undefined)
        }}>
        <option value="">{t('Выберите категорию документа')}</option>
        {catalog.data?.map(item => <option key={item.id} value={item.id}>{item.category}</option>)}
      </select></label>
      {policy && <>
        <PolicyDetails policy={policy} />
        <PolicyEventEvidence evidence={existing?.eventEvidence} confirmedYear={existing?.eventYear} />
        <label className="results-field">{policy.startEvent}<input type="number" min={1} max={new Date().getFullYear()} required={existing?.eventYear != null}
          value={yearValue} disabled={busy}
          onChange={event => setYear(event.target.value)} /></label>
        {existing?.eventYear == null && <span>{t('Если год неизвестен, оставьте поле пустым.')}</span>}
        <button className="button button-dark" disabled={busy}>{existing?.eventYear != null ? t('Сохранить год события') : t('Подтвердить применимость')}</button>
      </>}
      <Status loading={false} error={error} />
    </form>
  </details>
}
export function DocumentWorkspace({ mode, items, implId, runId, onImpl, onRun, onGraph, onCatalog }: {
  mode: 'search'|'retention'; items: Connection[]; implId: string; runId: string; onImpl: (id: string)=>void; onRun: (id: string)=>void; onGraph: (path: string)=>void; onCatalog?: () => void
}) {
  const [search,setSearch]=useState('')
  const [query,setQuery]=useState('')
  const [offset,setOffset]=useState(0)
  const [inspected,setInspected]=useState('')
  useEffect(()=>{setOffset(0);const timer=setTimeout(()=>setQuery(search.trim()),250);return()=>clearTimeout(timer)},[search])
  useEffect(()=>{setOffset(0);setInspected('')},[implId,runId])
  const results=useQuery<DocumentPage>(mode==='search'&&implId&&runId?url('/api/documents/'+encodeURIComponent(implId),{run:runId,search:query,mode:'all',offset,limit:20}):'')
  return <><PageHeading accentLastWord title={mode==='search'?t('Поиск документов'):t('Сроки хранения')} description={mode==='search'?t('Найдите документ по имени или пути и проверьте его данные, ограничения и связи.'):t('Проверяйте сроки хранения, действующие правила и ограничения всех документов выбранного сбора.')}
    action={mode === 'retention' && onCatalog && <button className="button button-light" onClick={onCatalog}>{t('Каталог нормативных политик')}<ArrowRight size={14} /></button>} />
    <section className="panel results-panel"><div className="results-toolbar"><ConnectionPicker items={items} value={implId} onChange={onImpl}/><RunPicker key={implId} implId={implId} value={runId} onChange={onRun} completedOnly latestByDefault/></div>{!implId&&<p className="empty-note">{t('Выберите источник данных. Откроется его последний завершённый сбор.')}</p>}</section>
    {implId&&runId&&(mode==='retention'?<DocumentBrowser key={implId+runId} implId={implId} runId={runId} onGraph={onGraph}/>:<section className="panel results-panel"><label className="results-field document-search-field">{t('Поиск по имени или пути')}<input type="search" value={search} onChange={event=>setSearch(event.target.value)} placeholder={t('Начните вводить имя документа')}/></label><Status {...results} empty={results.data?.items.length===0?t('Документы по выбранным условиям не найдены.'):undefined}/><PagedContent header={results.data&&<p className="filtered-count">{t('Найдено:')} {(results.data.total??0).toLocaleString(locale())}</p>} index={offset/20} busy={results.loading} totalPages={Math.ceil((results.data?.total??0)/20)} hasNext={results.data?.nextOffset!=null} onBack={()=>setOffset(Math.max(0,offset-20))} onNext={()=>setOffset(results.data?.nextOffset??offset)} onPage={page=>setOffset(page*20)}><div className="document-search-results">{results.data?.items.map(item=><button type="button" className="document-search-option" key={item.path} onClick={()=>setInspected(item.path)}><File size={18}/><span><strong>{item.path.slice(item.path.lastIndexOf('/')+1)}</strong><small>{item.path}</small><small>{item.needsScan?t('Требуется новый сбор'):item.deleteBlocked?t('Удаление заблокировано'):item.templates.length?t('Срок хранения истёк'):t('Без шаблона')}</small></span><ArrowRight size={16}/></button>)}</div></PagedContent></section>)}
    {inspected&&<DocumentInfoDialog implId={implId} runId={runId} path={inspected} onClose={()=>setInspected('')} onGraph={onGraph} onRetentionChanged={results.refresh}/>}</>
}
