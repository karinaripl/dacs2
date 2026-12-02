import type { ReactNode } from 'react'
import { useState } from 'react'
import { Archive, ArrowUpRight, Check, ChevronRight, CircleHelp, Clock3, Database, FileSearch, GitBranch, LayoutDashboard, Search, ShieldAlert, ShieldCheck } from 'lucide-react'
import { motion, AnimatePresence, useReducedMotion } from 'framer-motion'
import { demoSummary, files, folderTree, relationEdges, relationNodes } from '../data/demo'

export function GraphView({ compact = false }: { compact?: boolean }) {
  const [selected, setSelected] = useState('contract')
  const current = relationNodes.find(node => node.id === selected)!
  return <div className={`graph-view ${compact ? 'graph-compact' : ''}`}>
    <div className="graph-canvas">
      <svg className="graph-lines" viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden="true"><defs><marker id="graph-arrow" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="4" markerHeight="4" orient="auto-start-reverse"><path d="M 0 0 L 10 5 L 0 10 z" /></marker></defs>
        {relationEdges.map(edge => {
          const from = relationNodes.find(node => node.id === edge.from)!
          const to = relationNodes.find(node => node.id === edge.to)!
          const bend = (from.x + to.x) / 2
          return <path key={`${edge.from}-${edge.to}-${edge.kind}`} className={`edge edge-${edge.kind.toLowerCase()}`} d={`M ${from.x} ${from.y} C ${bend} ${from.y}, ${bend} ${to.y}, ${to.x} ${to.y}`} markerEnd={edge.kind === 'DOCUMENT_REFERENCE' ? 'url(#graph-arrow)' : undefined} />
        })}
      </svg>
      {relationNodes.map(node => <button key={node.id} className={`graph-node node-${node.tone} ${selected === node.id ? 'node-selected' : ''}`} style={{ left: `${node.x}%`, top: `${node.y}%` }} onClick={() => setSelected(node.id)} aria-pressed={selected === node.id} title={`Выбрать: ${node.label}`}><span className="graph-node-dot" /><span>{node.label}</span></button>)}
    </div>
    {!compact && <div className="graph-inspector"><div><small>ВЫБРАННЫЙ ДОКУМЕНТ</small><strong>{current.label}</strong></div><div className="graph-legend"><span><i className="legend-reference" /> Ссылка в документе</span><span><i className="legend-content" /> Одинаковое содержимое</span><span><i className="legend-evidence" /> Общие признаки</span></div><span className="graph-node-count">5 документов · 3 связи</span></div>}
  </div>
}

function Chart() {
  const values = [{ label: 'Дубликаты', count: demoSummary.exactDuplicateFiles }, { label: 'Связи', count: 2 }, { label: 'Проверить', count: demoSummary.personalDataReview }]
  return <div className="mini-chart" aria-label="Синтетическое распределение пяти демонстрационных документов"><div className="chart-lines"><i /><i /><i /></div><div className="chart-bars">{values.map(({ label, count }, i) => <div className="chart-column" key={label}><span style={{ height: `${count * 40}%` }} className={i === 2 ? 'chart-bar-highlight' : ''} /><small>{count}</small></div>)}</div><div className="chart-axis">{values.map(item => <span key={item.label}>{item.label}</span>)}</div></div>
}

export function ProductPreview() {
  const sidebarItems = [
    { label: 'Обзор', icon: LayoutDashboard, active: true },
    { label: 'Источники данных', icon: Database },
    { label: 'Персональные данные', icon: ShieldCheck },
    { label: 'Сроки хранения', icon: Clock3 },
    { label: 'Поиск документов', icon: Search },
    { label: 'Шаблоны документов', icon: FileSearch },
    { label: 'Граф зависимостей', icon: GitBranch },
    { label: 'Рекомендации', icon: FileSearch },
    { label: 'Архив', icon: Archive },
  ]
  return <div className="product-window">
    <div className="window-top"><div className="window-dots"><i /><i /><i /></div><span className="window-title">DACS <b>/</b> Рабочее пространство</span><span className="window-state"><i /> Демонстрационные данные</span></div>
    <div className="window-body">
      <aside className="window-sidebar"><div className="window-brand-mini"><img src="/assets/dacs-logo.png" alt="" /><b>DACS</b></div><small className="window-nav-label">РАБОЧЕЕ ПРОСТРАНСТВО</small>{sidebarItems.map(({ label, icon: Icon, active }) => <span className={active ? 'side-active' : ''} key={label}><Icon size={14} />{label}</span>)}</aside>
      <div className="window-main"><div className="window-heading"><div><small>РАБОЧЕЕ ПРОСТРАНСТВО <span>·</span> ПОСЛЕДНИЕ РЕЗУЛЬТАТЫ</small><h3>Контроль старения данных</h3></div><span className="window-filter">Последние завершённые сборы</span></div>
        <div className="window-metrics"><div><span>Подключения</span><strong>2</strong><small>источники в примере</small></div><div><span>Файлы в последнем сборе</span><strong>{demoSummary.documents}</strong><small>демонстрационный набор</small></div><div><span>Внимание по ПДн</span><strong><i className="metric-dot green" />{demoSummary.personalDataReview}</strong><small>сигнал для проверки</small></div><div><span>Ожидают решения</span><strong>{demoSummary.pendingRecommendations}</strong><small>без автоудаления</small></div></div>
        <div className="window-content-grid"><div className="window-panel scans-panel"><div className="window-panel-heading"><span><b>Последние сборы</b><small>Синтетические данные для демонстрации</small></span><span className="panel-link">Открыть историю <ArrowUpRight size={12} /></span></div><div className="scan-row"><span className="scan-source-icon">▤</span><span className="scan-info"><b>Демонстрационное файловое хранилище</b><small>Завершённый сбор · 3 файла в примере</small></span><span className="scan-status"><i /> Завершён</span><ChevronRight size={15} /></div><div className="scan-row"><span className="scan-source-icon s3-icon">S3</span><span className="scan-info"><b>Демонстрационный S3 / MinIO</b><small>Завершённый сбор · 2 файла в примере</small></span><span className="scan-status"><i /> Завершён</span><ChevronRight size={15} /></div><div className="connected-sources"><span>ПОДКЛЮЧЁННЫЕ ИСТОЧНИКИ</span><span>Файловое хранилище</span><span>S3 / MinIO</span></div></div><div className="window-panel overview-chart-panel"><div className="window-panel-heading"><span><b>Документы в примере</b><small>Демо-сводка · не данные клиента</small></span><FileSearch size={16} /></div><Chart /><div className="chart-note"><i /> Требуют внимания <b>·</b> на основании демонстрационных сигналов</div></div></div>
        <div className="window-footnote"><CircleHelp size={13} /> Пример отражает структуру интерфейса DACS; все значения синтетические.</div>
      </div>
    </div>
  </div>
}

function FeatureChrome({ children, label }: { children: ReactNode; label: string }) {
  return <div className="feature-window"><div className="feature-window-top"><span className="feature-window-brand"><i /> DACS</span><span className="feature-breadcrumb">Рабочее пространство <b>/</b> {label}</span><span className="demo-chip">DEMO</span></div>{children}</div>
}

export function FeatureVisual({ mode }: { mode: string }) {
  const reduceMotion = useReducedMotion()
  const duplicate = mode === 'duplicates'
  const sensitive = mode === 'sensitive'
  const graph = mode === 'graph'
  const freshness = mode === 'freshness'
  const recommendation = mode === 'recommendations'
  const [first, second] = [files[0], files[1]]

  return <FeatureChrome label={duplicate ? 'Рекомендации / дубликаты' : sensitive ? 'Персональные данные' : graph ? 'Граф зависимостей' : freshness ? 'Результаты анализа' : recommendation ? 'Рекомендации' : 'Обзор'}>
    <AnimatePresence mode="wait"><motion.div key={mode} className="feature-window-body" initial={reduceMotion ? false : { opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0, y: -7 }} transition={{ duration: reduceMotion ? 0 : .22 }}>
      {graph ? <><div className="feature-page-heading"><div><small>ЗАВИСИМОСТИ ДОКУМЕНТОВ</small><h3>Граф</h3><p>Связи из выбранного завершённого сбора</p></div><span className="demo-select">Демонстрационный сбор <ChevronRight size={13} /></span></div><GraphView /><div className="graph-note"><CircleHelp size={15} /> Связь показывает основание анализа и сама по себе не означает, что файл нужно удалять.</div></>
        : duplicate ? <><div className="feature-page-heading"><div><small>РЕКОМЕНДАЦИЯ · REMOVE_DUPLICATES</small><h3>Точный дубликат</h3><p>Пользователь проверяет пару, роли файлов и условия выполнения.</p></div><span className="status-pill pending">Ожидает рассмотрения</span></div><div className="duplicate-pair"><div className="duplicate-file"><span className="document-glyph pdf">PDF</span><span><small>ПРЕДЛАГАЕТСЯ СОХРАНИТЬ</small><b>{first.name}</b><i>{first.path}</i></span><span className="file-role keep">Сохранить</span></div><div className="duplicate-symbol">=</div><div className="duplicate-file"><span className="document-glyph pdf">PDF</span><span><small>КАНДИДАТ НА УСТРАНЕНИЕ ИЗБЫТОЧНОСТИ</small><b>{second.name}</b><i>{second.path}</i></span><span className="file-role candidate">Кандидат</span></div></div><div className="duplicate-evidence"><span><small>SHA‑256</small><b>8f31…a92c · совпадает</b></span><span><small>РАЗМЕР</small><b>2,4 МБ · одинаковый</b></span><span><small>ИСТОРИЯ И РАСПОЛОЖЕНИЕ</small><b>Различаются · нужна проверка</b></span></div><div className="feature-caution"><ShieldAlert size={16} /><span><b>Совпадение содержимого — только одно основание.</b> Отдельно проверьте владельца, историю обращений и ограничения хранения перед решением.</span></div></>
        : freshness ? <><div className="feature-page-heading"><div><small>РЕЗУЛЬТАТЫ СБОРА · ПРИМЕР</small><h3>Актуальность и использование</h3><p>Оценки Core вместе с фактами и доступностью аудита.</p></div><span className="demo-select">2 документа <ChevronRight size={13} /></span></div><div className="freshness-table"><div className="freshness-header"><span>ДОКУМЕНТ</span><span>U · ИСПОЛЬЗОВАНИЕ</span><span>B · ИЗБЫТОЧНОСТЬ</span><span>S · СТАРЕНИЕ</span></div><div className="freshness-doc"><span><i className="document-glyph pdf">PDF</i><span><b>{files[0].name}</b><small>{files[0].path}</small></span></span><strong>0,82</strong><strong>0,40</strong><strong>62,3</strong></div><div className="freshness-doc muted-row"><span><i className="document-glyph doc">PDF</i><span><b>{files[1].name}</b><small>{files[1].path}</small></span></span><strong>—</strong><strong>0,40</strong><strong>—</strong></div></div><div className="freshness-explainer"><div><small>U</small><span>Подтверждённое использование по журналу доступных событий.</span></div><div><small>B</small><span>Сводный вес применённых сигналов избыточности, ограниченный единицей.</span></div><div><small>S</small><span>Рассчитывается Core по U и B; не является самостоятельным решением.</span></div></div><div className="feature-caution"><CircleHelp size={16} /><span>Нет журнала или полного покрытия — U и S остаются неизвестными. Отсутствие событий не доказывает отсутствие использования.</span></div></>
        : sensitive ? <><div className="feature-page-heading"><div><small>РЕЗУЛЬТАТЫ ПРОВЕРКИ ПДН</small><h3>Персональные данные</h3><p>Категории находок и состояние проверки без показа исходных значений.</p></div><span className="status-pill reviewed">Демо-проверка</span></div><div className="pii-summary"><div><small>Проверено в примере</small><strong>5</strong><span>документов</span></div><div><small>Найдены категории</small><strong>1</strong><span>документ на проверку</span></div><div><small>Не проверено</small><strong>0</strong><span>в этой выборке</span></div></div><div className="pii-result-row"><span className="document-glyph text">TXT</span><span><b>Демонстрационный документ HR</b><small>/HR/pii-demo.txt</small></span><span className="category-chip">EMAIL</span><span className="status-pill pending">Требует проверки</span><ChevronRight size={16} /></div><div className="feature-caution"><ShieldAlert size={16} /><span>В рабочем интерфейсе DACS сводка показывает категории; исходные найденные значения в ней не раскрываются.</span></div></>
        : recommendation ? <><div className="feature-page-heading"><div><small>ОЧЕРЕДЬ РЕШЕНИЙ · PENDING</small><h3>Рекомендации</h3><p>Основание, ожидаемая польза и решение пользователя.</p></div><span className="demo-select">Последний завершённый сбор <ChevronRight size={13} /></span></div><div className="recommendation-overview"><div><small>Ожидают рассмотрения</small><strong>{demoSummary.pendingRecommendations}</strong></div><div><small>Условная экономия</small><strong>Не оценена</strong><span>недостаточно подтверждённых данных</span></div><div><small>Доступно к выполнению через DACS</small><strong>Требует проверки</strong><span>по условиям конкретного источника</span></div></div><div className="recommendation-row"><span className="recommendation-index">01</span><span className="recommendation-copy"><b>Сверить точные копии политики</b><small>Совпадение SHA‑256 · 2 связанных файла</small></span><span className="status-pill pending">Ожидает решения</span><span className="recommendation-evidence">Доказательства · пример</span></div><div className="recommendation-row"><span className="recommendation-index">02</span><span className="recommendation-copy"><b>Проверить срок хранения документа</b><small>Сигналы актуальности · нужна проверка владельца</small></span><span className="status-pill needs-review">Проверить</span><span className="recommendation-evidence">Основание · пример</span></div><div className="recommendation-rule"><Check size={15} /> Одобрение рекомендации сохраняет решение пользователя; автоудаление не выполняется.</div></>
        : <><div className="feature-page-heading"><div><small>ОБЗОР ИСТОЧНИКОВ</small><h3>Состав демонстрационного сбора</h3><p>Структура каталога и число файлов в примере.</p></div><span className="demo-select">Все источники <ChevronRight size={13} /></span></div><div className="storage-browser"><aside>{folderTree.map(folder => <div key={folder.label} className={folder.depth ? 'folder-child' : ''}><span>{folder.depth ? '↳' : '▱'}</span><b>{folder.label}</b><small>{folder.count}</small></div>)}</aside><div className="storage-documents">{files.slice(0, 4).map(file => <div key={file.name}><i className="document-glyph">{file.kind}</i><span><b>{file.name}</b><small>{file.path} · {file.size}</small></span><ChevronRight size={15} /></div>)}</div></div></>}
    </motion.div></AnimatePresence>
  </FeatureChrome>
}

export function DocumentTable() {
  return <div className="document-table"><div className="table-heading"><span>ДЕМОНСТРАЦИОННЫЕ ДОКУМЕНТЫ</span><span>{demoSummary.documents} файла</span></div>{files.map(file => <div className="document-row" key={file.name}><span className="document-glyph">{file.kind}</span><span className="doc-name"><b>{file.name}</b><small>{file.path}</small></span><span className="doc-state">{file.state}</span><span className="doc-size">{file.size}</span><ChevronRight size={14} /></div>)}</div>
}
