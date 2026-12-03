import { useEffect, useRef, useState } from 'react'
import { ArrowRight, Check, ShieldCheck } from 'lucide-react'
import { motion, useInView, useReducedMotion } from 'framer-motion'
import { Heading } from './ProductSections'

const landscape = [
  { key: 'dark', value: 53, name: 'Тёмные', short: 'Не классифицированы' },
  { key: 'rot', value: 28, name: 'ROT', short: 'Избыточные · устаревшие · тривиальные' },
  { key: 'critical', value: 19, name: 'Критические', short: 'Бизнес-критичные' },
]
const interviews = [
  ['Накопление ROT-данных', 100], ['Накопление дубликатов', 100], ['Риск решения на неверной информации', 80],
  ['Невозможно проследить связи', 80], ['Риски санкций Роскомнадзора', 60],
  ['Нет финального подтверждения удаления', 60], ['Нельзя отследить причины удаления', 60],
] as const

export function EvidenceSection() {
  const [selected, setSelected] = useState('dark')
  const sectionRef = useRef<HTMLElement>(null)
  const inView = useInView(sectionRef, { once: true, amount: .16 })
  return <section ref={sectionRef} className={`section evidence-section ${inView ? 'evidence-visible' : ''}`} id="product">
    <div className="section-shell">
      <div className="evidence-heading"><Heading label="ПОЧЕМУ ДАННЫЕ СТАРЕЮТ" title={<>Понимание начинается<br /><em>с видимости.</em></>} copy="Когда состав хранилища непрозрачен, командам сложнее отличить актуальную информацию от копий и данных, которым нужен дополнительный контекст." /><div className="evidence-number"><span>53%</span><p>данных в исследованной выборке не были классифицированы</p><small>Veritas / Vanson Bourne · Великобритания · 2020</small></div></div>
      <div className="landscape-panel">
        <div className="landscape-visual">
          <div className="landscape-title"><span>СОСТАВ ДАННЫХ В ИССЛЕДОВАНИИ</span><small>выберите сегмент</small></div>
          <div className="landscape-bar" role="group" aria-label="Состав корпоративных данных по исследованию Veritas">
            {landscape.map((item) => <button key={item.key} className={`landscape-segment segment-${item.key} ${selected === item.key ? 'segment-selected' : ''}`} style={{ width: `${item.value}%` }} onClick={() => setSelected(item.key)} aria-pressed={selected === item.key} aria-label={`${item.name}: ${item.value} процентов`}><span>{item.value}%</span><small>{item.name}</small></button>)}
          </div>
          <div className="landscape-legend">{landscape.map((item) => <div key={item.key}><i className={`legend-${item.key}`} /><span><b>{item.name}</b><small>{item.short}</small></span><strong>{item.value}%</strong></div>)}</div>
        </div>
        <div className="landscape-research"><div className="section-kicker"><span /> ДАННЫЕ И ИХ КОНТЕКСТ</div><h3>Один вопрос.<br /><em>Разные источники риска.</em></h3><div className="research-stat"><b>85%</b><span>опрошенных называют управление облачными расходами главной задачей<br /><a href="https://www.flexera.com/blog/finops/flexera-2026-state-of-the-cloud-report-the-convergence-of-cloud-and-value/" target="_blank" rel="noreferrer">Flexera · State of the Cloud 2026</a></span></div><div className="research-stat"><b>67%</b><span>не полностью доверяют данным для принятия решений<br /><a href="https://www.precisely.com/press-release/new-global-research-points-to-lack-of-data-quality-and-governance-as-major-obstacles-to-ai-readiness/" target="_blank" rel="noreferrer">Precisely / Drexel LeBow · 2024</a></span></div><div className="research-stat research-stat-muted"><b>64%</b><span>указывают качество данных как вызов Data Integrity<br /><a href="https://www.precisely.com/press-release/new-global-research-points-to-lack-of-data-quality-and-governance-as-major-obstacles-to-ai-readiness/" target="_blank" rel="noreferrer">Precisely / Drexel LeBow · 2024</a></span></div></div>
      </div>
      <div className="evidence-caveat">Показатели относятся к отдельным исследованиям, выборкам и годам; они описывают ответы респондентов, а не результаты клиентов DACS.</div>
      <div className="interview-block">
        <div className="interview-intro"><span className="section-kicker"><span /> ПРОБЛЕМНЫЕ ИНТЕРВЬЮ · N = 5</span><h3>Проблемы,<br /><em>с которыми уже сталкивается бизнес.</em></h3><p>Доля опрошенных представителей целевых B2B-компаний, которые упомянули каждую проблему. Это качественное исследование команды, не репрезентативная оценка рынка.</p><div className="interview-conclusion">Компании продолжают хранить устаревшие копии, поскольку не уверены в безопасности их удаления и не могут полностью проследить зависимости.</div></div>
        <div className="interview-bars">{interviews.map(([label, value], index) => <div className="interview-bar-row" key={label} style={{ '--bar-width': `${value}%`, '--bar-delay': `${index * 65}ms` } as React.CSSProperties}><span>{label}</span><div><i /></div><b>{value}%</b></div>)}</div>
      </div>
      <DataTransformation />
      <ModelLab />
    </div>
  </section>
}

const docs = [
  { id: 'd01', name: 'Договор_2022.pdf', group: 'A', freshness: '01', x: 27, y: 20 },
  { id: 'd02', name: 'регламент-final.docx', group: '', freshness: '02', x: 174, y: 44 },
  { id: 'd03', name: 'План_копия.xlsx', group: 'B', freshness: '03', x: 322, y: 9 },
  { id: 'd04', name: 'Отчёт_Q4.pdf', group: '', freshness: '04', x: 481, y: 41 },
  { id: 'd05', name: 'Договор_2022 (1).pdf', group: 'A', freshness: '01', x: 90, y: 143 },
  { id: 'd06', name: 'Проект_old.docx', group: '', freshness: '05', x: 242, y: 178 },
  { id: 'd07', name: 'План.xlsx', group: 'B', freshness: '03', x: 407, y: 134 },
  { id: 'd08', name: 'Политика.pdf', group: '', freshness: '06', x: 573, y: 183 },
  { id: 'd09', name: 'Архив_сверка.csv', group: '', freshness: '07', x: 32, y: 283 },
  { id: 'd10', name: 'Смета_финал.xlsx', group: '', freshness: '08', x: 196, y: 297 },
  { id: 'd11', name: 'Требования.docx', group: '', freshness: '09', x: 368, y: 278 },
  { id: 'd12', name: 'Версия 4.pdf', group: '', freshness: '10', x: 530, y: 294 },
]
const packed = docs.map((_, index) => ({ x: 18 + (index % 4) * 157, y: 13 + Math.floor(index / 4) * 96 }))

function DataTransformation() {
  const rootRef = useRef<HTMLDivElement>(null)
  const svgDocs = useRef<(SVGGElement | null)[]>([])
  const mobileDocs = useRef<(HTMLDivElement | null)[]>([])
  const linksRef = useRef<SVGGElement>(null)
  const frameRef = useRef<number | null>(null)
  const pendingProgress = useRef(0)

  useEffect(() => () => {
    if (frameRef.current !== null) cancelAnimationFrame(frameRef.current)
  }, [])

  function updateProgress(event: React.FormEvent<HTMLInputElement>) {
    pendingProgress.current = Number(event.currentTarget.value) / 100
    if (frameRef.current !== null) cancelAnimationFrame(frameRef.current)
    frameRef.current = requestAnimationFrame(() => {
      const progress = pendingProgress.current
      docs.forEach((doc, index) => {
        const target = packed[index]
        const x = doc.x + (target.x - doc.x) * progress
        const y = doc.y + (target.y - doc.y) * progress
        svgDocs.current[index]?.setAttribute('transform', `translate(${x.toFixed(2)} ${y.toFixed(2)})`)
        const scatterX = (index % 3 - 1) * 4 * (1 - progress)
        const scatterY = (index % 2 ? 3 : -3) * (1 - progress)
        const rotation = (index % 2 ? .5 : -.5) * (1 - progress)
        mobileDocs.current[index]?.style.setProperty('transform', `translate3d(${scatterX.toFixed(2)}px, ${scatterY.toFixed(2)}px, 0) rotate(${rotation.toFixed(2)}deg)`)
      })
      if (linksRef.current) linksRef.current.style.opacity = String(.8 * progress)
      rootRef.current?.style.setProperty('--progress', String(progress))
      frameRef.current = null
    })
  }

  return <div className="transformation-block" id="transformation">
    <div className="transformation-heading"><span className="section-kicker"><span /> ДЕМОНСТРАЦИЯ НА СИНТЕТИЧЕСКИХ ДАННЫХ</span><h3>От разрозненных данных<br /><em>к управляемому ресурсу.</em></h3><p>Передвиньте ползунок. DACS формирует представление и основания для анализа; сами документы остаются в источнике.</p></div>
    <div ref={rootRef} className="transformation-demo">
      <div className="transformation-canvas"><div className="canvas-topline"><span>СОСТАВ ДОКУМЕНТОВ · СИНТЕТИЧЕСКИЙ ПРИМЕР</span><span>12 ОБЪЕКТОВ</span></div><svg className="document-map" viewBox="0 0 720 380" role="img" aria-label="Синтетические документы плавно перестраиваются между несвязанным массивом и структурированным представлением">
        <g ref={linksRef} className="document-links" aria-hidden="true"><path d="M65 70 C105 90 90 160 110 190" /><path d="M360 50 C395 78 450 90 485 145" /><path d="M115 190 C160 225 220 222 260 250" /><path d="M280 246 C330 218 370 202 430 214" /></g>
        {docs.map((doc, index) => <g ref={(node) => { svgDocs.current[index] = node }} key={doc.id} data-document-id={doc.id} className={`map-document ${doc.group ? `duplicate-${doc.group}` : ''}`} transform={`translate(${doc.x} ${doc.y})`}><rect width="136" height="68" rx="8" /><path className="doc-fold" d="M119 1v15h15" /><text className="doc-index" x="10" y="18">{doc.id.toUpperCase()}</text><text className="doc-name" x="10" y="38">{doc.name}</text><text className="doc-meta" x="10" y="55">ДОСТУПНЫЕ ПРИЗНАКИ</text>{doc.group && <g className="duplicate-chip"><rect x="99" y="7" width="29" height="15" rx="7" /><text x="104" y="18">{doc.group}</text></g>}</g>)}
      </svg><div className="mobile-document-map" aria-label="Демонстрационные документы"><div className="mobile-document-grid">{docs.map((doc, index) => <div ref={(node) => { mobileDocs.current[index] = node }} key={doc.id} className={`mobile-map-document ${doc.group ? `duplicate-${doc.group}` : ''}`} data-document-id={doc.id}><small>{doc.id.toUpperCase()} · ДОСТУПНЫЕ ПРИЗНАКИ</small><b>{doc.name}</b>{doc.group && <i>Точный дубль {doc.group}</i>}</div>)}</div></div><div className="map-caption"><span><i className="status-dot status-fresh" />активность</span><span><i className="status-dot status-duplicate" />точный дубль</span><span><i className="status-dot status-review" />требует контекста</span></div></div>
      <div className="transformation-side"><span className="side-label">АНАЛИТИЧЕСКИЙ КОНТЕКСТ</span><div className="transform-state transform-before"><h4>До исследования</h4><ul><li>Актуальность неизвестна</li><li>Повторяющиеся копии не сгруппированы</li><li>Связи между документами неочевидны</li><li>Ограничения хранения и история требуют проверки</li></ul></div><div className="transform-state transform-after"><h4>Результаты для исследования</h4><ul><li>Оценка состояния по доступной истории</li><li>Группы точных совпадений SHA‑256</li><li>Обнаруженные связи и их основания</li><li>Результаты проверок и ограничения охвата</li><li>Рекомендации для решения человека</li></ul></div><div className="transform-note"><ShieldCheck size={15} /> Никакие файлы не перемещаются и не удаляются</div></div>
      <label className="transform-control"><span>Разрозненный массив</span><input type="range" min="0" max="100" defaultValue="0" onInput={updateProgress} aria-label="Переключить представление документов от массива к результатам анализа" /><span>Структурированное представление</span></label>
    </div>
  </div>
}

export function ModelLab() {
  const [usage, setUsage] = useState(.7)
  const [rot, setRot] = useState(.35)
  const [hasEvidence, setHasEvidence] = useState(true)
  const score = Math.round(100 * usage * (.6 + .4 * rot))
  const state = score < 30 ? 'Активен' : score < 60 ? 'Остывает' : 'Устарел'
  return <div className="model-lab" id="model">
    <div className="model-copy"><span className="section-kicker"><span /> АНАЛИТИЧЕСКАЯ МОДЕЛЬ</span><h3>Не просто анализ.<br /><em>Обоснованная оценка.</em></h3><p>Формула DACS соединяет сигнал использования и дополнительные признаки старения. Она помогает приоритизировать проверку, но не принимает решение об удалении.</p><div className="model-equation">S = 100 × U × (0,6 + 0,4 × B)</div><div className="model-defs"><p><b>U</b> — фактор неиспользования по доступным и проверенным событиям аудита.</p><p><b>B</b> — сумма весов применённых сигналов ROT, ограниченная единицей.</p><p><b>S</b> — итог от 0 до 100; пороги задаются конфигурацией DACS.</p></div><div className="model-thresholds"><span><i />&lt; 30 · активен</span><span><i />30–59 · остывает</span><span><i />≥ 60 · устарел</span></div></div>
    <div className="model-simulator"><div className="simulator-header"><div><span>ИНТЕРАКТИВНАЯ МОДЕЛЬ</span><small>синтетические значения</small></div><span className="simulator-badge">U × B</span></div><div className="simulator-controls"><label><span>Фактор неиспользования U <b>{usage.toFixed(2)}</b></span><input type="range" min="0" max="1" step="0.01" value={usage} onChange={(event) => setUsage(Number(event.target.value))} disabled={!hasEvidence} /></label><small>Для ориентира в конфигурации MVP: 0,10 — недавнее использование; 0,70 — затухание; 1,00 — подтверждённое отсутствие обращений в окне аудита.</small><label><span>Сигналы старения B <b>{rot.toFixed(2)}</b></span><input type="range" min="0" max="1" step="0.01" value={rot} onChange={(event) => setRot(Number(event.target.value))} disabled={!hasEvidence} /></label><small>Веса конфигурации: точный дубль 0,35; маркер имени/папки 0,15; неактивный владелец 0,20; возраст 0,10; малый размер 0,05.</small></div><label className="evidence-availability"><input type="checkbox" checked={hasEvidence} onChange={(event) => setHasEvidence(event.target.checked)} /><span>Есть достаточные сведения об использовании</span></label><div className={`score-result ${hasEvidence ? '' : 'score-unknown'}`} aria-live="polite"><div className="score-number">{hasEvidence ? score : '—'}<small>{hasEvidence ? '/ 100' : 'нет оценки'}</small></div><div><span>{hasEvidence ? 'ДЕМОНСТРАЦИОННЫЙ РЕЗУЛЬТАТ' : 'НЕДОСТАТОЧНО ДАННЫХ'}</span><b>{hasEvidence ? state : 'Нужна пригодная история аудита'}</b><small>{hasEvidence ? `Пороговая категория при текущей конфигурации: ${score < 30 ? '<30' : score < 60 ? '30–59' : '≥60'}.` : 'Без достаточного и проверенного окна аудита DACS не выводит S.'}</small></div></div><div className="score-scale"><i style={{ left: `${hasEvidence ? score : 0}%` }} /><span /></div><p className="score-caveat">Результат скоринга не разрешает удаление. Перед действием отдельно проверяются зависимости, сроки хранения и доказательства; затем требуется решение человека.</p></div>
  </div>
}

const industries = [
  { name: 'Финансовый сектор', kind: 'Банки · страхование · финтех', detail: 'Потенциальный сценарий: исследование дубликатов договоров и отчётности, категорий чувствительных документов и настроенных сроков хранения.', checks: ['Точные совпадения', 'Результаты проверки ПДн', 'Ограничения хранения'] },
  { name: 'Промышленность', kind: 'Производственные холдинги', detail: 'Потенциальный сценарий: работа с технической документацией, повторяющимися версиями, архивами и найденными связями между файлами.', checks: ['Версии и метаданные', 'Граф документных связей', 'Контекст рекомендации'] },
  { name: 'ИТ и телеком', kind: 'Операторы · облачные · ИТ-компании', detail: 'Потенциальный сценарий: обзор состава выбранных файловых и S3-хранилищ и поиск повторяющихся объектов.', checks: ['Охват подключения', 'Дубликаты по содержимому', 'Сигналы использования'] },
  { name: 'Медицина', kind: 'Медицинские центры · фармацевтика', detail: 'Потенциальный сценарий: выявление категорий чувствительных документов и проверка настроенных ограничений перед дальнейшим решением.', checks: ['Статусы проверки ПДн', 'Правила хранения', 'Ручная проверка контекста'] },
  { name: 'Транспорт и логистика', kind: 'Операторы · перевозчики', detail: 'Потенциальный сценарий: исследование договоров, отчётности, архивных копий и совпадающих документов.', checks: ['Повторяющиеся копии', 'История при наличии', 'Рекомендации для проверки'] },
]

export function ValueIndustries() {
  const [industry, setIndustry] = useState(0)
  const reduceMotion = useReducedMotion()
  const item = industries[industry]
  return <section className="section value-industries" id="positioning"><div className="section-shell"><div className="industry-explorer" id="industries"><div className="industry-intro"><span className="section-kicker"><span /> ПОТЕНЦИАЛЬНЫЕ ОТРАСЛЕВЫЕ СЦЕНАРИИ</span><h3>Один подход.<br /><em>Разный контекст данных.</em></h3><p>Это направления применения, а не истории клиентов или подтверждённые результаты внедрения.</p></div><div className="industry-workspace"><div className="industry-tabs" role="tablist" aria-label="Выбрать отраслевой сценарий">{industries.map((entry, index) => <button key={entry.name} role="tab" aria-selected={industry === index} onClick={() => setIndustry(index)}><span>0{index + 1}</span>{entry.name}<ArrowRight size={15} /></button>)}</div><div className="industry-detail" role="tabpanel" aria-live="polite"><motion.div key={item.name} initial={reduceMotion ? false : { opacity: 0, y: 7 }} animate={{ opacity: 1, y: 0 }} transition={{ duration: reduceMotion ? 0 : .22 }}><span>{item.kind}</span><h4>{item.name}</h4><p>{item.detail}</p><div>{item.checks.map((check) => <small key={check}><Check size={13} />{check}</small>)}</div></motion.div></div></div></div>
  </div></section>
}

export function SavingsCalculator() {
  const [terabytes, setTerabytes] = useState(100)
  const [cost, setCost] = useState(250)
  const [share, setShare] = useState(15)
  const now = terabytes * cost
  const optimize = terabytes * share / 100
  const monthly = optimize * cost
  const money = (value: number) => new Intl.NumberFormat('ru-RU', { style: 'currency', currency: 'RUB', maximumFractionDigits: 0 }).format(value)
  return <section className="section savings-section" id="savings"><div className="section-shell savings-shell"><div><span className="section-kicker"><span /> СЦЕНАРНОЕ ПЛАНИРОВАНИЕ</span><h2>Посчитайте<br /><em>условный сценарий.</em></h2><p>Измените свои параметры, чтобы оценить потенциальную валовую экономию при выбранной доле оптимизации.</p><div className="savings-parameters"><label>Объём хранилища<input type="number" min="0" max="1000000" value={terabytes} onChange={(event) => setTerabytes(Math.max(0, Number(event.target.value) || 0))} /><span>ТБ</span></label><label>Цена хранения<input type="number" min="0" max="1000000000" value={cost} onChange={(event) => setCost(Math.max(0, Number(event.target.value) || 0))} /><span>₽ / ТБ / мес.</span></label><label>Предполагаемая доля оптимизации<input type="range" min="0" max="80" value={share} onChange={(event) => setShare(Number(event.target.value))} /><span>{share}%</span></label></div><small className="savings-formula">Стартовые значения — пример; замените их своими данными. Формула: объём × выбранная доля × цена хранения.</small></div><div className="savings-result"><span className="section-kicker light-kicker"><span /> ВАШ СЦЕНАРИЙ</span><div className="savings-total"><small>Потенциальная валовая экономия</small><b>{money(monthly)}<i> / месяц</i></b><strong>{money(monthly * 12)} / год</strong></div><div className="savings-breakdown"><div><span>Текущие расходы</span><b>{money(now)} / мес.</b></div><div><span>Предполагаемый объём оптимизации</span><b>{numberFormat(optimize)} ТБ</b></div><div><span>Потенциальная экономия</span><b>{money(monthly)} / мес.</b></div></div><p>Это условный расчёт. Не учтены внедрение, архивирование, восстановление, миграция и другие расходы. Калькулятор не рекомендует удалять объём указанного размера.</p></div></div></section>
}
function numberFormat(value: number) { return new Intl.NumberFormat('ru-RU', { maximumFractionDigits: 1 }).format(value) }
