import { useEffect, useId, useMemo, useRef, useState } from 'react'
import { Archive, ArrowRight, Bell, Check, ChevronDown, ChevronRight, Clock3, Database, Eye, FileSearch, GitBranch, HardDrive, LayoutDashboard, Pencil, Play, RefreshCw, Search, ShieldCheck, SlidersHorizontal, Trash2 } from 'lucide-react'
import { motion, useInView, useReducedMotion } from 'framer-motion'
import { files } from '../data/demo'

const pages = [
  { id: 'overview', name: 'Обзор', icon: LayoutDashboard },
  { id: 'sources', name: 'Источники данных', icon: Database },
  { id: 'pii', name: 'Персональные данные', icon: ShieldCheck },
  { id: 'retention', name: 'Сроки хранения', icon: Clock3 },
  { id: 'search', name: 'Поиск документов', icon: Search },
  { id: 'templates', name: 'Шаблоны документов', icon: FileSearch },
  { id: 'dependencies', name: 'Граф зависимостей', icon: GitBranch },
  { id: 'recommendations', name: 'Рекомендации', icon: FileSearch },
  { id: 'archive', name: 'Архив', icon: Archive },
] as const
const demoRecommendations = [
  { id: '01', title: 'Сверить точные копии политики', detail: 'REMOVE_DUPLICATES · совпадает SHA‑256 · 2 файла', type: 'Точные дубликаты' },
  { id: '02', title: 'Проверить срок хранения документа', detail: 'RETENTION · требуется подтверждение владельца', type: 'Архивирование' },
]
export type PageId = typeof pages[number]['id']

function Select({ label, children, value, onChange }: { label: string; children: React.ReactNode; value?: string; onChange?: (value: string) => void }) {
  return <label className="tour-control"><span>{label}</span><select value={value} onChange={(event) => onChange?.(event.target.value)}>{children}</select><ChevronDown size={14} /></label>
}
function PageTitle({ title, description, action }: { title: string; description?: string; action?: string }) {
  return <div className="tour-page-title"><div><h3>{title}</h3>{description && <p>{description}</p>}</div>{action && <button className="tour-primary"><span>＋</span>{action}</button>}</div>
}
function Panel({ title, children, extra }: { title: string; children: React.ReactNode; extra?: React.ReactNode }) {
  return <section className="tour-panel"><header><h4>{title}</h4>{extra}</header>{children}</section>
}
function FileLabel({ name, path, kind = 'PDF' }: { name: string; path: string; kind?: string }) {
  return <span className="tour-file"><i>{kind}</i><span><b>{name}</b><small>{path}</small></span></span>
}
function Badge({ children, tone = '' }: { children: React.ReactNode; tone?: string }) { return <span className={`tour-badge ${tone}`}>{children}</span> }

export function ProductTour({ initialPage = 'overview' }: { initialPage?: PageId }) {
  const frameRef = useRef<HTMLDivElement>(null)
  const navId = useId()
  const activeInView = useInView(frameRef, { once: true, amount: .12 })
  const reduceMotion = useReducedMotion()
  const [page, setPage] = useState<PageId>(initialPage)
  const [search, setSearch] = useState('')
  const [selectedFile, setSelectedFile] = useState('')
  const [graphNode, setGraphNode] = useState('contract')
  const [hoverNode, setHoverNode] = useState('')
  const [filter, setFilter] = useState('Все')
  const [archiveState, setArchiveState] = useState('Архивные')
  const [recommendationState, setRecommendationState] = useState('Ожидают рассмотрения')
  const [recommendationType, setRecommendationType] = useState('Все типы')
  const [retentionMode, setRetentionMode] = useState('Все документы')
  const [graphFilterOpen, setGraphFilterOpen] = useState(false)
  const [graphFilters, setGraphFilters] = useState({ identical: true, reference: true, shared: true })
  useEffect(() => { setPage(initialPage); setSelectedFile('') }, [initialPage])
  const active = pages.find((item) => item.id === page)!
  const docs = useMemo(() => files.filter((file) => `${file.name} ${file.path}`.toLocaleLowerCase().includes(search.toLocaleLowerCase())), [search])
  const retentionDocs = docs.filter((file) => retentionMode === 'Все документы'
    || retentionMode === 'Совпадения и ожидающие сбора' && [files[0], files[1]].includes(file)
    || retentionMode === 'Действует срок хранения' && file === files[0]
    || retentionMode === 'Срок хранения истёк' && file === files[1]
    || retentionMode === 'Без шаблона' && file === files[4]
    || retentionMode === 'Удаление заблокировано' && file === files[2])
  const graphNodes = [
    { id: 'policy', title: files[0].name, x: 18, y: 27 },
    { id: 'copy', title: files[1].name, x: 78, y: 27 },
    { id: 'contract', title: files[2].name, x: 50, y: 51 },
    { id: 'spec', title: files[4].name, x: 18, y: 76 },
    { id: 'budget', title: files[3].name, x: 78, y: 76 },
  ]
  const chosenNode = graphNodes.find((node) => node.id === graphNode)!
  const visibleRecommendations = demoRecommendations.filter((item) => (recommendationState === 'Все' || recommendationState === 'Ожидают рассмотрения') && (recommendationType === 'Все типы' || recommendationType === item.type))
  const highlightedNode = hoverNode || graphNode
  const linked = highlightedNode === 'policy' || highlightedNode === 'copy' ? ['policy', 'copy'] : highlightedNode === 'contract' ? ['contract', 'spec', 'budget'] : ['contract', highlightedNode]
  const showIdentical = graphFilters.identical && linked.includes('policy') && linked.includes('copy')
  const showReference = graphFilters.reference && linked.includes('spec') && linked.includes('contract')
  const showShared = graphFilters.shared && linked.includes('contract') && linked.includes('budget')

  return <div ref={frameRef} className={`tour-frame ${activeInView ? 'tour-active' : ''}`} aria-label="Интерактивная демонстрация интерфейса DACS">
    <div className="tour-windowbar"><img className="tour-mark-image" src="/assets/dacs-logo.png" alt="" /><b>DACS</b><span className="tour-divider">/</span><span>Рабочее пространство</span><Badge tone="soft">демо-данные</Badge><button aria-label="Уведомления"><Bell size={16} /><i /></button></div>
    <div className="tour-app">
      <aside className="tour-sidebar">
        <div className="tour-workspace"><span>N</span><div><b>Рабочее пространство</b><small>Демо-организация</small></div><ChevronDown size={14} /></div>
        <small className="tour-nav-caption">РАБОЧЕЕ ПРОСТРАНСТВО</small>
        <nav aria-label="Разделы DACS">{pages.map(({ id, name, icon: Icon }) => <button key={id} className={page === id ? 'selected' : ''} aria-current={page === id ? 'page' : undefined} onClick={() => { setPage(id); setSelectedFile('') }}>{page === id && <motion.i className="tour-nav-indicator" layoutId={`tour-nav-indicator-${navId}`} transition={reduceMotion ? { duration: 0 } : { type: 'spring', stiffness: 420, damping: 34 }} />}<Icon size={16} strokeWidth={1.8} /><span>{name}</span></button>)}</nav>
        <div className="tour-sidebar-bottom"><small>ИСТОЧНИКИ</small><span><HardDrive size={14} /> Файловое хранилище</span><span><Database size={14} /> S3 / MinIO</span></div>
      </aside>
      <main className="tour-main" key={page}>
        <div className="tour-breadcrumb"><span>Рабочее пространство</span><ChevronRight size={13} /><b>{active.name}</b></div>
        {page === 'overview' && <><PageTitle title="Контроль старения данных" description="Состояние источников и последние завершённые сборы." /><div className="tour-metrics"><div><small>Подключения</small><b>2</b><span>источника в примере</span></div><div><small>Файлы в последнем сборе</small><b>5</b><span>синтетический набор</span></div><div><small>Внимание по ПДн</small><b>1</b><span>сигнал для проверки</span></div><div><small>Ожидают решения</small><b>2</b><span>рекомендации</span></div></div><div className="tour-columns"><Panel title="Последние сборы" extra={<button className="tour-link" onClick={() => setPage('sources')}>Источники данных <ArrowRight size={14} /></button>}><div className="tour-list-row"><span className="tour-source-icon">▤</span><span><b>Корпоративное файловое хранилище</b><small>Сбор завершён · 3 файла в примере</small></span><Badge tone="success">Завершён</Badge></div><div className="tour-list-row"><span className="tour-source-icon">S3</span><span><b>Архивный бакет</b><small>Сбор завершён · 2 файла в примере</small></span><Badge tone="success">Завершён</Badge></div></Panel><Panel title="Сигналы для проверки"><div className="tour-signal"><span>2</span><div><b>Одинаковое содержимое</b><small>Точная пара по SHA‑256</small></div></div><div className="tour-signal"><span>1</span><div><b>Найдена категория ПДн</b><small>Значения не показаны в сводке</small></div></div></Panel></div></>}
        {page === 'sources' && <><PageTitle title="Источники данных" description="Подключения и история сбора метаданных." action="Добавить подключение" /><Panel title="Подключения" extra={<button className="tour-icon-btn" aria-label="Обновить"><RefreshCw size={15} /></button>}><div className="tour-table-wrap"><table className="tour-table"><thead><tr><th>Название</th><th>Тип</th><th>Действия</th></tr></thead><tbody><tr><td><b>Корпоративные документы</b><small>/data/corporate/</small></td><td>Файловая система</td><td><div className="tour-source-actions"><button className="tour-primary"><Play size={13} />Сканировать</button><button className="tour-icon-btn" aria-label="Открыть детали"><Eye size={14} /></button><button className="tour-icon-btn" aria-label="Редактировать"><Pencil size={14} /></button><button className="tour-icon-btn" aria-label="Удалить подключение"><Trash2 size={14} /></button></div></td></tr><tr><td><b>Архивный бакет</b><small>s3://dacs-demo/archive</small></td><td>S3 / MinIO</td><td><div className="tour-source-actions"><button className="tour-primary"><Play size={13} />Сканировать</button><button className="tour-icon-btn" aria-label="Открыть детали"><Eye size={14} /></button><button className="tour-icon-btn" aria-label="Редактировать"><Pencil size={14} /></button><button className="tour-icon-btn" aria-label="Удалить подключение"><Trash2 size={14} /></button></div></td></tr></tbody></table></div><div className="tour-table-foot"><span>Демо-представление списка подключений</span><button className="tour-outline" onClick={() => setPage('overview')}>Обзор результатов</button></div></Panel></>}
        {page === 'pii' && <><PageTitle title="Персональные данные" description="Результаты проверки файлов выбранного завершённого сбора." /><div className="tour-toolbar"><Select label="Источник"><option>Корпоративные документы</option><option>Архивный бакет</option></Select><Select label="Завершённый сбор"><option>Последний · 02.12.2026</option></Select></div><div className="tour-pii-metrics"><div><span>С находками</span><b>1</b></div><div><span>Проверены частично</span><b>0</b></div><div><span>Не удалось проверить</span><b>0</b></div></div><Panel title="Проверка персональных данных" extra={<Select label="Результат проверки" value={filter} onChange={setFilter}><option>Все</option><option>Обнаружены</option><option>Требуют проверки</option><option>Совпадений не найдено</option></Select>}>{filter === 'Все' || filter === 'Требуют проверки' || filter === 'Обнаружены' ? <details className="tour-detail-row" open={selectedFile === 'pii'} onToggle={(e) => setSelectedFile(e.currentTarget.open ? 'pii' : '')}><summary><FileLabel name="Сводный бюджет Q4.xlsx" path="/Финансы/Планирование/" kind="XLSX" /><Badge tone="warning">Требуют проверки</Badge><ChevronDown size={15} /></summary><div className="tour-detail-content"><b>Категории персональных данных</b><span>ИНН · проверена часть содержимого</span><p>Исходные значения не раскрываются в списке. Проверьте документ и контекст обнаружения.</p><button className="tour-outline" onClick={() => setPage('dependencies')}>Открыть связи <ArrowRight size={14} /></button></div></details> : <div className="tour-empty">По выбранному фильтру файлов нет.</div>}{filter === 'Все' || filter === 'Совпадений не найдено' ? <div className="tour-list-row"><FileLabel name="Политика хранения v3.pdf" path="/Корпоративные/Политики/" /><Badge>Совпадений не найдено</Badge></div> : null}</Panel></>}
        {page === 'retention' && <><PageTitle title="Сроки хранения" description="Проверяйте действующие правила и ограничения документов выбранного сбора." /><div className="tour-toolbar"><Select label="Источник"><option>Корпоративные документы</option></Select><Select label="Завершённый сбор"><option>Последний · 02.12.2026</option></Select></div><Panel title="Сопоставление с шаблонами"><div className="tour-toolbar tour-toolbar-inline"><label className="tour-search"><Search size={16} /><input placeholder="Поиск по имени или пути" value={search} onChange={(e) => setSearch(e.target.value)} /></label><Select label="Показать" value={retentionMode} onChange={setRetentionMode}><option>Все документы</option><option>Совпадения и ожидающие сбора</option><option>Действует срок хранения</option><option>Срок хранения истёк</option><option>Без шаблона</option><option>Удаление заблокировано</option></Select></div><div className="tour-result-count">Найдено: {retentionDocs.length}</div>{retentionDocs.slice(0, 3).map((file) => <details className="tour-detail-row" key={file.name} open={selectedFile === file.name} onToggle={(e) => setSelectedFile(e.currentTarget.open ? file.name : '')}><summary><FileLabel name={file.name} path={file.path} kind={file.kind} /><Badge tone={file === files[2] ? 'warning' : 'success'}>{file === files[0] ? 'Действует срок хранения' : file === files[1] ? 'Срок хранения истёк' : 'Удаление заблокировано'}</Badge><ChevronDown size={15} /></summary><div className="tour-detail-content"><b>{file === files[0] ? 'Политика хранения' : file === files[1] ? 'Правило срока хранения' : 'Удаление ограничено связью с защищённым документом'}</b><span>{file === files[0] ? '365 дней с последнего изменения · хранить до 02.12.2027' : 'Уточните применимый срок и владельца документа.'}</span><p>Отсутствие известного запрета не является разрешением на удаление.</p><button className="tour-outline" onClick={() => setPage('templates')}>Настроить сроки хранения <ArrowRight size={14} /></button></div></details>)}{retentionDocs.length === 0 && <div className="tour-empty">Документы по выбранным условиям не найдены.</div>}</Panel></>}
        {page === 'search' && <><PageTitle title="Поиск документов" description="Найдите документ по имени или пути и проверьте его данные, ограничения и связи." /><div className="tour-toolbar"><Select label="Источник"><option>Корпоративные документы</option></Select><Select label="Завершённый сбор"><option>Последний · 02.12.2026</option></Select></div><Panel title="Документы в сборе"><label className="tour-search tour-search-wide"><Search size={17} /><input placeholder="Начните вводить имя документа" value={search} onChange={(e) => setSearch(e.target.value)} /><kbd>⌘ K</kbd></label><div className="tour-result-count">Найдено: {docs.length}</div>{docs.map((file) => <button className={`tour-search-result ${selectedFile === file.name ? 'active' : ''}`} key={file.name} onClick={() => setSelectedFile(selectedFile === file.name ? '' : file.name)}><FileLabel name={file.name} path={file.path} kind={file.kind} /><span>{file.state}</span><ChevronRight size={16} /></button>)}{selectedFile && <div className="tour-inline-detail"><b>{selectedFile}</b><span>Путь, метаданные, ограничения хранения и связанные файлы доступны в карточке документа.</span><button className="tour-outline" onClick={() => setPage('dependencies')}>Открыть связи</button></div>}</Panel></>}
        {page === 'templates' && <><PageTitle title="Шаблоны документов" description="Условия сопоставления и срок хранения для подходящих документов." action="Добавить шаблон" /><Panel title="Настроенные шаблоны" extra={<Badge>{['Политики и регламенты', 'Договоры проектов'].filter((name) => name.toLocaleLowerCase().includes(search.toLocaleLowerCase())).length}</Badge>}><label className="tour-search tour-search-wide"><Search size={16} /><input placeholder="Название или условие шаблона" value={search} onChange={(e) => setSearch(e.target.value)} /></label>{[['Политики и регламенты', '365 дней', '/Корпоративные/Политики/', 'Политика'], ['Договоры проектов', '5 лет', '/Проекты/', 'договор']].filter((values) => values.join(' ').toLocaleLowerCase().includes(search.toLocaleLowerCase())).map(([name, retention, path, match]) => <div className="tour-template" key={name}><div><FileSearch size={18} /><span><b>{name}</b><small>{retention} с последнего изменения</small></span></div><span><small>Фрагмент пути</small><b>{path}</b></span><span><small>Фрагмент имени</small><b>{match}</b></span><button className="tour-outline">Изменить</button></div>)}{!['Политики и регламенты', 'Договоры проектов'].some((name) => name.toLocaleLowerCase().includes(search.toLocaleLowerCase())) && <div className="tour-empty">Шаблоны не найдены.</div>}<p className="tour-help">Все заполненные условия должны совпасть. Срок отсчитывается от даты последнего изменения файла.</p></Panel></>}
        {page === 'dependencies' && <>
          <PageTitle title="Граф зависимостей" description="Связи из выбранного завершённого сбора и основания для каждой связи." />
          <div className="tour-toolbar"><Select label="Источник"><option>Корпоративные документы</option></Select><Select label="Завершённый сбор"><option>Последний · 02.12.2026</option></Select><button className="tour-outline" aria-expanded={graphFilterOpen} onClick={() => setGraphFilterOpen((open) => !open)}><SlidersHorizontal size={14} /> Типы связей</button></div>
          {graphFilterOpen && <div className="tour-filter-popover" role="group" aria-label="Типы связей">{([{ id: 'identical', title: 'Точное совпадение' }, { id: 'reference', title: 'Ссылка в документе' }, { id: 'shared', title: 'Общие признаки' }] as const).map(({ id, title }) => <label key={id}><input type="checkbox" checked={graphFilters[id]} onChange={(event) => setGraphFilters((current) => ({ ...current, [id]: event.target.checked }))} />{title}</label>)}</div>}
          <div className="tour-graph-layout"><div className="tour-graph" onMouseLeave={() => setHoverNode('')}>
            <svg viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden="true"><path className={`${showIdentical ? 'lit' : 'hidden'} identical`} d="M18 27 C38 12 58 12 78 27"/><path className={`${showReference ? 'lit' : 'hidden'} reference`} d="M18 76 C31 65 38 57 50 51"/><path className={`${showShared ? 'lit' : 'hidden'} shared`} d="M50 51 C63 57 68 65 78 76"/></svg>
            {graphNodes.map((node, i) => <button key={node.id} className={`tour-graph-node ${node.id === graphNode ? 'chosen' : ''} ${node.id === hoverNode ? 'hovered' : ''} ${linked.includes(node.id) ? 'related' : ''} ${hoverNode && !linked.includes(node.id) ? 'dim' : ''}`} style={{ left: `${node.x}%`, top: `${node.y}%`, animationDelay: `${i * 110}ms` }} onMouseEnter={() => setHoverNode(node.id)} onFocus={() => setHoverNode(node.id)} onClick={() => setGraphNode(node.id)}><i /><span>{node.title}</span></button>)}
          </div><aside className="tour-inspector"><small>ВЫБРАННЫЙ ДОКУМЕНТ</small><b>{chosenNode.title}</b><span>Путь: {files[graphNode === 'policy' ? 0 : graphNode === 'copy' ? 1 : graphNode === 'contract' ? 2 : graphNode === 'budget' ? 3 : 4].path}</span><hr /><small>ОСНОВАНИЕ СВЯЗИ</small><b>{graphNode === 'policy' || graphNode === 'copy' ? 'IDENTICAL_CONTENT' : graphNode === 'spec' ? 'DOCUMENT_REFERENCE' : 'SHARED_FRAGMENTS'}</b><span>{graphNode === 'policy' || graphNode === 'copy' ? 'Совпадает SHA‑256: точное совпадение содержимого.' : graphNode === 'spec' ? 'Явная ссылка из документа.' : 'Общие фрагменты содержимого; не точный дубликат.'}</span><div className="tour-legend"><span><i className="exact" /> Точное совпадение</span><span><i className="ref" /> Ссылка в документе</span><span><i className="shared" /> Общие фрагменты</span></div></aside></div>
          <p className="tour-help"><Check size={14} /> Тип связи отражает найденное основание. Потенциальное сходство не означает точное совпадение.</p>
        </>}
        {page === 'recommendations' && <>
          <PageTitle title="Рекомендации" description="Очередь предложений для проверки и решения пользователя." />
          <div className="tour-pii-metrics"><div><span>Ожидают рассмотрения</span><b>2</b></div><div><span>Возможная экономия объёма</span><b>Не оценена</b></div><div><span>Доступно к освобождению через DACS</span><b>Не подтверждено</b></div></div>
          <Panel title="Очередь рекомендаций" extra={<Select label="Статус" value={recommendationState} onChange={setRecommendationState}><option>Ожидают рассмотрения</option><option>Все</option><option>Приняты</option><option>Отклонены</option></Select>}>
            <div className="tour-toolbar tour-toolbar-inline"><Select label="Тип рекомендации" value={recommendationType} onChange={setRecommendationType}><option>Все типы</option><option>Точные дубликаты</option><option>Архивирование</option></Select><Select label="Сортировка"><option>Сначала приоритетные</option><option>По дате</option></Select><button className="tour-outline"><RefreshCw size={14} /> Обновить</button></div>
            {visibleRecommendations.map(({ id, title, detail }) => <details className="tour-rec-detail" key={id}><summary className="tour-recommendation"><span className="tour-rec-number">{id}</span><div><b>{title}</b><small>{detail}</small></div><Badge tone="warning">Ожидает рассмотрения</Badge><span className="tour-outline">Подробнее</span></summary><p>Основание показано для проверки. Изучите затронутые документы и ограничения перед пользовательским решением.</p></details>)}
            {visibleRecommendations.length === 0 && <div className="tour-empty">В демонстрационной очереди нет рекомендаций по выбранным условиям.</div>}
            <p className="tour-help">Решение сохраняется отдельно. Файловые операции выполняются отдельно.</p>
          </Panel>
        </>}
        {page === 'archive' && <><PageTitle title="Архив файлов" description="Архивные копии выбранного источника." /><div className="tour-toolbar"><Select label="Источник"><option>Архивный бакет</option><option>Корпоративные документы</option></Select></div><Panel title="Архивные копии" extra={<Select label="Состояние" value={archiveState} onChange={setArchiveState}><option>Архивные</option><option>Восстановленные</option><option>Все</option></Select>}><div className="tour-archive-state"><button className={archiveState === 'Архивные' ? 'active' : ''} onClick={() => setArchiveState('Архивные')}>Архивные <span>2</span></button><button className={archiveState === 'Восстановленные' ? 'active' : ''} onClick={() => setArchiveState('Восстановленные')}>Восстановленные <span>1</span></button></div>{(archiveState === 'Архивные' ? [files[1], files[4]] : [files[0]]).map((file) => <div className="tour-list-row" key={file.name}><FileLabel name={file.name} path={`/Архив${file.path}`} kind={file.kind} /><Badge>{archiveState === 'Архивные' ? 'ARCHIVED' : 'RESTORED'}</Badge><button className="tour-outline">Подробнее</button><button className="tour-icon-btn" aria-label="Открыть меню действий"><ChevronDown size={15} /></button></div>)}<p className="tour-help"><Archive size={14} /> Демонстрация показывает список. Архивация и удаление здесь не выполняются.</p></Panel></>}
      </main>
    </div>
  </div>
}
