import { DialogClose, CopyCode } from './DialogControls'
import { useEffect, useRef, useState } from 'react'
import { ArrowRight, File } from 'lucide-react'
import { t, locale } from './i18n'
import { PageHeading } from './PageHeading'
import { ArchiveButton, ConnectionPicker, RunPicker, DocumentBrowser, PagedContent, Status, date, url, useQuery } from './ResultsPages'
import type { Connection, DocumentItem, DocumentPage } from './ResultsPages'
import { systemText } from './systemText'
import { formatBytes, statusLabels, recommendationTypes } from './recommendations'

type Info = { runId: string; scannedAt: string; metadata: Record<string, unknown>; document: DocumentItem; graphComplete: boolean; recommendations?: { id: string; type: string; title: string; status: string; explanation: string }[] }
export function DocumentInfoDialog({ implId, runId, path, archive, onClose, onGraph }: {
  implId: string; runId?: string; path: string; archive?: { id: string; sizeBytes: number; createdAt: string; state?: string; destination?: string }; onClose: () => void; onGraph?: (path: string) => void
}) {
  const dialog = useRef<HTMLDialogElement>(null)
  const info = useQuery<Info>(url('/api/documents/' + encodeURIComponent(implId) + '/info', { path, run: runId ?? null }))
  useEffect(() => { dialog.current?.showModal(); dialog.current?.querySelector<HTMLElement>('h2')?.focus(); return () => dialog.current?.close() }, [])
  const data = info.data
  const metadata = data?.metadata ?? {}
  const pii = metadata.pii as { status?: string; categories?: string[] } | undefined
  const fields: [string, unknown][] = [[t('Путь'),path],[t('Размер'),formatBytes(typeof metadata.sizeBytes === 'number' ? metadata.sizeBytes : archive?.sizeBytes ?? null)],
    [t('Создан'),metadata.creationTime ? date(String(metadata.creationTime)) : null],[t('Изменён'),metadata.modificationTime ? date(String(metadata.modificationTime)) : null],[t('Последнее обращение'),metadata.lastAccessTime ? date(String(metadata.lastAccessTime)) : null],['SHA-256',metadata.sha256],[t('Формат'),metadata.extension],[t('Сбор'),data?.runId],[t('Дата сканирования'),data?.scannedAt ? date(data.scannedAt) : null]]
  return <dialog ref={dialog} className="create-dialog document-info-dialog" aria-labelledby="document-info-title" onCancel={onClose}>
    <div className="dialog-header"><h2 id="document-info-title" tabIndex={-1}>{path.slice(path.lastIndexOf('/')+1)}</h2><DialogClose onClose={onClose} /></div>
    <Status {...info} />
    {archive && <div className="document-info-section"><h3>{t('Архивная копия')}</h3><p>{date(archive.createdAt)} · {formatBytes(archive.sizeBytes)} · {archive.id}</p>{archive.state && <p>{t('Состояние')}: {({ ARCHIVED:t('В архиве'), RESTORED:t('Восстановлены'), PENDING:t('Ожидают завершения'), DELETED:t('Удалены') }[archive.state] ?? archive.state)}</p>}{archive.destination && <p>{archive.destination}</p>}{info.error != null && <p className="form-help">{t('Сведения исходного сбора недоступны. Информация об архивной копии сохранена.')}</p>}</div>}
    {(data || archive) && <dl className="template-detail-grid">{fields.map(([label,value])=><div key={label}><dt>{label}</dt><dd>{value == null ? t('Не указан') : String(value)}</dd></div>)}</dl>}
    {data && <>
      <section className="document-info-section"><h3>{t('Ограничения и сроки хранения')}</h3><p>{data.document.needsScan ? t('Требуется новый сбор') : data.document.deleteBlocked ? t('Удаление заблокировано') : t('Известных запретов по срокам и связям не найдено')}</p><p className="form-help">{t('Отсутствие запрета не является разрешением на удаление. Неустановленные сроки хранения требуют проверки.')}</p>
        {data.document.templates.length ? data.document.templates.map(rule=><div className="info-rule" key={rule.id}><strong>{rule.name}</strong><span>{rule.retainUntil ? t('хранить до')+' '+date(rule.retainUntil) : t('дата окончания хранения не определена')} · {rule.active ? t('Действует срок хранения') : t('Срок хранения истёк')}</span></div>) : <p>{t('Без шаблона')}</p>}
      </section>
      <section className="document-info-section"><h3>{t('Персональные данные')}</h3><p>{pii?.status ? ({ DETECTED:t('Обнаружены'), REVIEW_REQUIRED:t('Требуют проверки'), NOT_DETECTED:t('Совпадений не найдено'), PARTIAL:t('Проверены частично'), UNSUPPORTED:t('Формат не поддерживается'), ERROR:t('Ошибка проверки'), NOT_SCANNED:t('Проверка не проводилась') }[pii.status] ?? pii.status) : t('Проверка не проводилась')}</p>{pii?.categories && <p>{pii.categories.map(category => ({ EMAIL:t('Электронная почта'),PHONE_RU:t('Телефон'),PASSPORT_RU:t('Паспорт'),INN_12:t('ИНН'),SNILS:t('СНИЛС') }[category] ?? category)).join(', ')}</p>}</section>
      <section className="document-info-section"><h3>{t('Связанные файлы')}</h3><p>{t('Входящие ссылки')}: {data.document.referencedBy.length} · {t('Исходящие ссылки')}: {data.document.references.length}</p>{!data.graphComplete && <p className="form-help">{t('Сведения о зависимостях неполные')}</p>}{[...new Set([...data.document.references,...data.document.referencedBy])].map(link=><p key={link}>{link}</p>)}</section>
      {data.document.related.length > 0 && <section className="document-info-section"><h3>{t('Похожие документы')}</h3>{data.document.related.map(link=><div className="info-rule" key={link.path}><strong>{link.path}</strong><span>{link.kind === 'IDENTICAL_CONTENT' ? t('Точная копия') : (link.kind === 'SHARED_IDENTIFIERS' ? t('Общих идентификаторов') : t('Общих фрагментов')) + ' · ' + link.sharedFragments}</span></div>)}</section>}
      <section className="document-info-section"><h3>{t('Рекомендации')}</h3>{data.recommendations?.length ? data.recommendations.map(card=><div className="info-rule" key={card.id}><strong>{systemText(card.title)}</strong><span>{recommendationTypes[card.type as keyof typeof recommendationTypes] ?? card.type} · {statusLabels[card.status as keyof typeof statusLabels] ?? card.status}</span><p>{systemText(card.explanation)}</p></div>) : <p>{t('Рекомендаций для документа нет')}</p>}</section>
      <details className="document-info-section"><summary>{t('Все метаданные документа')}</summary><CopyCode value={JSON.stringify(metadata,null,2)} label={t("Скопировать метаданные")} success={t("Метаданные скопированы")} /></details>
    </>}
    <div className="dialog-actions">{data && !archive && !data.document.needsScan && !data.document.templates.some(rule => rule.active) && <ArchiveButton key={path} implId={implId} path={path} />}{onGraph && data && <button className="button button-light" onClick={()=>{onClose();onGraph(path)}}>{t('Открыть связи')}<ArrowRight size={14}/></button>}<button className="button button-dark" onClick={onClose}>{t('Закрыть')}</button></div>
  </dialog>
}
export function DocumentWorkspace({ mode, items, implId, runId, onImpl, onRun, onGraph }: {
  mode: 'search'|'retention'; items: Connection[]; implId: string; runId: string; onImpl: (id: string)=>void; onRun: (id: string)=>void; onGraph: (path: string)=>void
}) {
  const [search,setSearch]=useState('')
  const [query,setQuery]=useState('')
  const [offset,setOffset]=useState(0)
  const [inspected,setInspected]=useState('')
  useEffect(()=>{setOffset(0);const timer=setTimeout(()=>setQuery(search.trim()),250);return()=>clearTimeout(timer)},[search])
  useEffect(()=>{setOffset(0);setInspected('')},[implId,runId])
  const results=useQuery<DocumentPage>(mode==='search'&&implId&&runId?url('/api/documents/'+encodeURIComponent(implId),{run:runId,search:query,mode:'all',offset,limit:20}):'')
  return <><PageHeading accentLastWord title={mode==='search'?t('Поиск документов'):t('Сроки хранения')} description={mode==='search'?t('Найдите документ по имени или пути и проверьте его данные, ограничения и связи.'):t('Проверяйте сроки хранения, действующие правила и ограничения всех документов выбранного сбора.')} />
    <section className="panel results-panel"><div className="results-toolbar"><ConnectionPicker items={items} value={implId} onChange={onImpl}/><RunPicker key={implId} implId={implId} value={runId} onChange={onRun} completedOnly latestByDefault/></div>{!implId&&<p className="empty-note">{t('Выберите источник данных. Откроется его последний завершённый сбор.')}</p>}</section>
    {implId&&runId&&(mode==='retention'?<DocumentBrowser key={implId+runId} implId={implId} runId={runId} onGraph={onGraph}/>:<section className="panel results-panel"><label className="results-field document-search-field">{t('Поиск по имени или пути')}<input type="search" value={search} onChange={event=>setSearch(event.target.value)} placeholder={t('Начните вводить имя документа')}/></label><Status {...results} empty={results.data?.items.length===0?t('Документы по выбранным условиям не найдены.'):undefined}/><PagedContent header={results.data&&<p className="filtered-count">{t('Найдено:')} {(results.data.total??0).toLocaleString(locale())}</p>} index={offset/20} busy={results.loading} totalPages={Math.ceil((results.data?.total??0)/20)} hasNext={results.data?.nextOffset!=null} onBack={()=>setOffset(Math.max(0,offset-20))} onNext={()=>setOffset(results.data?.nextOffset??offset)} onPage={page=>setOffset(page*20)}><div className="document-search-results">{results.data?.items.map(item=><button type="button" className="document-search-option" key={item.path} onClick={()=>setInspected(item.path)}><File size={18}/><span><strong>{item.path.slice(item.path.lastIndexOf('/')+1)}</strong><small>{item.path}</small><small>{item.needsScan?t('Требуется новый сбор'):item.deleteBlocked?t('Удаление заблокировано'):item.templates.length?t('Срок хранения истёк'):t('Без шаблона')}</small></span><ArrowRight size={16}/></button>)}</div></PagedContent></section>)}
    {inspected&&<DocumentInfoDialog implId={implId} runId={runId} path={inspected} onClose={()=>setInspected('')} onGraph={onGraph}/>}</>
}
