import { useEffect, useRef, useState } from 'react'
import { Check, File } from 'lucide-react'
import { t, locale } from './i18n'
import { DialogClose } from './DialogControls'
import { ArchiveButton, date, latestCompleted, PagedContent, Status, url, useQuery } from './ResultsPages'
import type { DocumentItem, DocumentPage, RunEntry } from './ResultsPages'

export function ArchiveCreateDialog({ implId, onClose, onArchived }: {
  implId: string; onClose: () => void; onArchived: () => void
}) {
  const dialog = useRef<HTMLDialogElement>(null)
  const searchField = useRef<HTMLInputElement>(null)
  const [search, setSearch] = useState('')
  const [query, setQuery] = useState('')
  const [offset, setOffset] = useState(0)
  const [selected, setSelected] = useState<DocumentItem | null>(null)
  const [working, setWorking] = useState(false)
  const latest = useQuery<RunEntry | null>('/api/collect/' + encodeURIComponent(implId) + '/runs', latestCompleted)
  const documents = useQuery<DocumentPage>(latest.data ? url('/api/documents/' + encodeURIComponent(implId), {
    run: latest.data.requestId, search: query, mode: 'all', offset, limit: 15,
  }) : '')
  useEffect(() => {
    const element = dialog.current
    element?.showModal()
    element?.querySelector<HTMLElement>('h2')?.focus()
    return () => element?.close()
  }, [])
  useEffect(() => { if (latest.data) searchField.current?.focus() }, [latest.data])
  useEffect(() => {
    const timer = setTimeout(() => { setQuery(search.trim()); setOffset(0) }, 250)
    return () => clearTimeout(timer)
  }, [search])
  const blocked = selected?.needsScan || selected?.templates.some(rule => rule.active)
  return <dialog ref={dialog} className="create-dialog archive-create-dialog" aria-labelledby="archive-create-title" onCancel={event => { event.preventDefault(); if (!working) onClose() }}>
    <div className="dialog-header"><h2 id="archive-create-title" tabIndex={-1}>{t('Создать архивную копию')}</h2><DialogClose disabled={working} onClose={onClose} /></div>
    <p className="form-help">{t('Выберите документ из последнего завершённого сбора. Исходный файл останется на месте.')}</p>
    <Status {...latest} empty={latest.data === null ? t('Нет завершённых сборов. Запустите сканирование источника и повторите попытку.') : undefined} />
    {latest.data && <>
      <p className="form-help">{t('Дата сканирования')}: {date(latest.data.finishedAt ?? latest.data.createdAt)}</p>
      <label className="results-field archive-document-search">{t('Поиск по имени или пути')}
        <input ref={searchField} disabled={working} type="search" value={search} onChange={event => setSearch(event.target.value)} placeholder={t('Начните вводить имя документа')} />
      </label>
      <PagedContent header={<p className="filtered-count" role="status">{t('Найдено:')} {(documents.data?.total ?? 0).toLocaleString(locale())}</p>}
        showPagination={Boolean(documents.data?.items.length)} index={offset / 15} busy={documents.loading || working} totalPages={Math.ceil((documents.data?.total ?? 0) / 15)}
        hasNext={documents.data?.nextOffset != null} onBack={() => setOffset(Math.max(0, offset - 15))}
        onNext={() => setOffset(documents.data?.nextOffset ?? offset)} onPage={page => setOffset(page * 15)}>
        <Status {...documents} empty={documents.data?.items.length === 0 ? t('Документы по выбранным условиям не найдены.') : undefined} />
        <div className="document-search-results archive-document-options" role="group" aria-label={t('Выберите документ')}>
          {documents.data?.items.map(item => <button className={'document-search-option' + (selected?.path === item.path ? ' selected' : '')} type="button" key={item.path}
            aria-pressed={selected?.path === item.path} onClick={() => setSelected(item)}>
            <File size={18} /><span><strong>{item.path.slice(item.path.lastIndexOf('/') + 1)}</strong><small>{item.path}</small>
              {(item.needsScan || item.templates.some(rule => rule.active)) && <small>{item.needsScan ? t('Требуется новый сбор') : t('Действует срок хранения')}</small>}
            </span>{selected?.path === item.path && <Check size={18} />}
          </button>)}
        </div>
      </PagedContent>
    </>}
    {selected && <div className="archive-selection" role="status"><strong>{t('Выбран документ')}: {selected.path.slice(selected.path.lastIndexOf('/') + 1)}</strong><small>{selected.path}</small>
      {blocked && <p className="form-help">{t('Архивирование недоступно: документ ожидает проверки или защищён действующим сроком хранения.')}</p>}
    </div>}
    <div className="dialog-actions"><button className="button button-light" disabled={working} onClick={onClose}>{t('Отмена')}</button>
      {selected && !blocked ? <ArchiveButton primary key={selected.path} implId={implId} path={selected.path} onArchived={onArchived} onBusyChange={setWorking} />
        : <button className="button button-dark" disabled>{t('Создать архивную копию')}</button>}
    </div>
  </dialog>
}
