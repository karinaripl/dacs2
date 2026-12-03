import { useEffect, useRef, useState } from 'react'
import { ArrowDownRight, ArrowRight, Check, ChevronRight, CircleHelp, Database, GitBranch, Layers3, LockKeyhole, ShieldCheck, Sparkles } from 'lucide-react'
import { motion, useInView, useReducedMotion } from 'framer-motion'
import { Heading } from './ProductSections'

const landscape = [
  { key: 'dark', value: 53, name: 'Тёмные', short: 'Не классифицированы', text: 'Данные без классификации или метки. Их ценность неизвестна до исследования; это не означает, что их можно считать бесполезными или удалять.' },
  { key: 'rot', value: 28, name: 'ROT', short: 'Избыточные · устаревшие · тривиальные', text: 'Категория Veritas для redundant, obsolete, trivial. Это сигнал к проверке и управлению жизненным циклом, а не автоматическое основание для удаления.' },
  { key: 'critical', value: 19, name: 'Критические', short: 'Бизнес-критичные', text: 'Доля, отнесённая респондентами к бизнес-критичным данным. Классификация зависит от контекста организации и не подменяет оценку конкретного хранилища.' },
]
const interviews = [
  ['Накопление ROT-данных', 100], ['Накопление дубликатов', 100], ['Риск решения на неверной информации', 80],
  ['Невозможно проследить связи', 80], ['Риски санкций Роскомнадзора', 60],
  ['Нет финального подтверждения удаления', 60], ['Нельзя отследить причины удаления', 60],
] as const

export function EvidenceSection() {
  const [selected, setSelected] = useState('dark')
  const reduceMotion = useReducedMotion()
  const sectionRef = useRef<HTMLElement>(null)
  const inView = useInView(sectionRef, { once: true, amount: .16 })
  const category = landscape.find((item) => item.key === selected) ?? landscape[0]
  return <section ref={sectionRef} className={`section evidence-section ${inView ? 'evidence-visible' : ''}`} id="product">
    <div className="section-shell">
      <div className="evidence-heading"><Heading label="ПОЧЕМУ ДАННЫЕ СТАРЕЮТ" title={<>Понимание начинается<br /><em>с видимости.</em></>} copy="Когда состав хранилища непрозрачен, командам сложнее отличить актуальную информацию от копий и данных, которым нужен дополнительный контекст." /><div className="evidence-number"><span>53%</span><p>данных в исследованной выборке не были классифицированы</p><small>Veritas / Vanson Bourne · Великобритания · 2020</small></div></div>
      <div className="landscape-panel">
        <div className="landscape-visual">
          <div className="landscape-title"><span>СОСТАВ ДАННЫХ В ИССЛЕДОВАНИИ</span><small>выберите сегмент</small></div>
          <div className="landscape-bar" role="group" aria-label="Состав корпоративных данных по исследованию Veritas">
            {landscape.map((item) => <button key={item.key} className={`landscape-segment segment-${item.key} ${selected === item.key ? 'segment-selected' : ''}`} style={{ width: `${item.value}%` }} onClick={() => setSelected(item.key)} aria-pressed={selected === item.key} aria-label={`${item.name}: ${item.value} процентов`}><span>{item.value}%</span><small>{item.name}</small></button>)}
          </div>
          <div className="landscape-legend">{landscape.map((item) => <button key={item.key} onClick={() => setSelected(item.key)} aria-pressed={selected === item.key}><i className={`legend-${item.key}`} /><span><b>{item.name}</b><small>{item.short}</small></span><strong>{item.value}%</strong></button>)}</div>
          <div className="landscape-explainer" aria-live="polite"><div><span className={`legend-dot legend-${category.key}`} /><b>{category.name}</b></div><p>{category.text}</p></div>
        </div>
        <div className="landscape-research"><div className="section-kicker"><span /> ДАННЫЕ И ИХ КОНТЕКСТ</div><h3>Один вопрос.<br /><em>Разные источники риска.</em></h3><div className="research-stat"><b>85%</b><span>опрошенных называют управление облачными расходами главной задачей<br /><small>Flexera · State of the Cloud 2026</small></span></div><div className="research-stat"><b>67%</b><span>не полностью доверяют данным для принятия решений<br /><small>Precisely / Drexel LeBow · исследование 2024</small></span></div><div className="research-stat research-stat-muted"><b>64%</b><span>указывают качество данных как вызов Data Integrity<br /><small>Precisely / Drexel LeBow · исследование 2024</small></span></div><div className="research-links"><a href="https://www.veritas.com/content/dam/www/en_us/documents/at-a-glance/AG_uk_databerg_report.pdf" target="_blank" rel="noreferrer">Veritas / Vanson Bourne <ArrowDownRight size={14} /></a><a href="https://www.flexera.com/blog/finops/flexera-2026-state-of-the-cloud-report-the-convergence-of-cloud-and-value/" target="_blank" rel="noreferrer">Flexera <ArrowDownRight size={14} /></a><a href="https://www.precisely.com/press-release/new-global-research-points-to-lack-of-data-quality-and-governance-as-major-obstacles-to-ai-readiness/" target="_blank" rel="noreferrer">Precisely / Drexel LeBow <ArrowDownRight size={14} /></a></div></div>
      </div>
      <div className="evidence-caveat">Показатели относятся к отдельным исследованиям, выборкам и годам; они описывают ответы респондентов, а не результаты клиентов DACS.</div>
      <div className="interview-block">
        <div className="interview-intro"><span className="section-kicker"><span /> ПРОБЛЕМНЫЕ ИНТЕРВЬЮ · N = 5</span><h3>Проблемы,<br /><em>с которыми уже сталкивается бизнес.</em></h3><p>Доля опрошенных представителей целевых B2B-компаний, которые упомянули каждую проблему. Это качественное исследование команды, не репрезентативная оценка рынка.</p><div className="interview-conclusion">Компании продолжают хранить устаревшие копии, поскольку не уверены в безопасности их удаления и не могут полностью проследить зависимости.</div></div>
        <div className="interview-bars">{interviews.map(([label, value], index) => <div className="interview-bar-row" key={label} style={{ '--bar-width': `${value}%`, '--bar-delay': `${index * 65}ms` } as React.CSSProperties}><span>{label}</span><div><i /></div><b>{value}%</b></div>)}</div>
      </div>
      <DataTransformation reduceMotion={!!reduceMotion} />
    </div>
  </section>
}

const docs = [
  { name: 'Договор_2022.pdf', group: 'A', freshness: '01', x: 27, y: 20 }, { name: 'регламент-final.docx', group: '', freshness: '02', x: 174, y: 44 },
  { name: 'План_копия.xlsx', group: 'B', freshness: '03', x: 322, y: 9 }, { name: 'Отчёт_Q4.pdf', group: '', freshness: '04', x: 481, y: 41 },
  { name: 'Договор_2022 (1).pdf', group: 'A', freshness: '01', x: 90, y: 143 }, { name: 'Проект_old.docx', group: '', freshness: '05', x: 242, y: 178 },
  { name: 'План.xlsx', group: 'B', freshness: '03', x: 407, y: 134 }, { name: 'Политика.pdf', group: '', freshness: '06', x: 573, y: 183 },
  { name: 'Архив_сверка.csv', group: '', freshness: '07', x: 32, y: 283 }, { name: 'Смета_финал.xlsx', group: '', freshness: '08', x: 196, y: 297 },
  { name: 'Требования.docx', group: '', freshness: '09', x: 368, y: 278 }, { name: 'Версия 4.pdf', group: '', freshness: '10', x: 530, y: 294 },
]
const packed = docs.map((_, index) => ({ x: 18 + (index % 4) * 157, y: 13 + Math.floor(index / 4) * 96 }))

function DataTransformation({ reduceMotion }: { reduceMotion: boolean }) {
  const [progress, setProgress] = useState(0)
  const mix = progress / 100
  const analysed = progress >= 50
  return <div className="transformation-block" id="transformation">
    <div className="transformation-heading"><span className="section-kicker"><span /> ДЕМОНСТРАЦИЯ НА СИНТЕТИЧЕСКИХ ДАННЫХ</span><h3>От разрозненных данных<br /><em>к управляемому ресурсу.</em></h3><p>Переместите переключатель. DACS формирует представление и основания для анализа; сами документы остаются в источнике.</p></div>
    <div className={`transformation-demo ${analysed ? 'is-analysed' : ''}`}>
      <div className="transformation-canvas"><div className="canvas-topline"><span>{analysed ? 'СТРУКТУРИРОВАННЫЕ НАБЛЮДЕНИЯ' : 'НЕСВЯЗАННЫЙ МАССИВ'}</span><span>ПРИМЕР · 12 ДОКУМЕНТОВ</span></div><svg className="document-map" viewBox="0 0 720 380" role="img" aria-label={analysed ? 'Демонстрационные документы организованы по состоянию и совпадениям' : 'Разрозненный набор демонстрационных документов'}>
        <g className="document-links" style={{ opacity: .8 * mix }} aria-hidden="true"><path d="M65 70 C105 90 90 160 110 190" /><path d="M360 50 C395 78 450 90 485 145" /><path d="M115 190 C160 225 220 222 260 250" /><path d="M280 246 C330 218 370 202 430 214" /></g>
        {docs.map((doc, index) => { const arranged = packed[index]; const x = doc.x + (arranged.x - doc.x) * mix; const y = doc.y + (arranged.y - doc.y) * mix; return <motion.g key={doc.name} className={`map-document ${doc.group ? `duplicate-${doc.group}` : ''}`} initial={false} animate={{ x, y, opacity: 1 }} transition={{ duration: reduceMotion ? 0 : .32, ease: [.22, 1, .36, 1] }}><rect width="136" height="68" rx="8" /><path className="doc-fold" d="M119 1v15h15" /><text className="doc-index" x="10" y="18">D{String(index + 1).padStart(2, '0')}</text><text className="doc-name" x="10" y="38">{doc.name}</text><text className="doc-meta" x="10" y="55">{analysed ? `СОСТОЯНИЕ · ${doc.freshness}` : 'СТАТУС · НЕИЗВЕСТЕН'}</text>{analysed && doc.group && <g className="duplicate-chip"><rect x="99" y="7" width="29" height="15" rx="7" /><text x="104" y="18">{doc.group}</text></g>}</motion.g> })}
      </svg><div className="mobile-document-map" aria-label="Демонстрационные документы"><div className="mobile-document-grid">{docs.map((doc, index) => <motion.div key={doc.name} className={`mobile-map-document ${doc.group ? `duplicate-${doc.group}` : ''}`} initial={false} animate={{ x: reduceMotion ? 0 : (index % 3 - 1) * 4 * (1 - mix), y: reduceMotion ? 0 : (index % 2 ? 3 : -3) * (1 - mix), rotate: reduceMotion ? 0 : (index % 2 ? .5 : -.5) * (1 - mix) }} transition={{ duration: reduceMotion ? 0 : .28 }}><small>D{String(index + 1).padStart(2, '0')} · {analysed ? `СОСТОЯНИЕ ${doc.freshness}` : 'СТАТУС НЕИЗВЕСТЕН'}</small><b>{doc.name}</b>{analysed && doc.group && <i>Точный дубль {doc.group}</i>}</motion.div>)}</div></div><div className="map-caption"><span><i className="status-dot status-fresh" />активность</span><span><i className="status-dot status-duplicate" />точный дубль</span><span><i className="status-dot status-review" />требует контекста</span></div></div>
      <div className="transformation-side"><span className="side-label">{analysed ? 'ПОСЛЕ АНАЛИЗА' : 'ДО АНАЛИЗА'}</span><h4>{analysed ? 'Результаты для исследования' : 'Контекст ещё предстоит собрать'}</h4><ul>{(analysed ? ['Оценка состояния по доступной истории', 'Группы точных совпадений SHA‑256', 'Связи и основания их обнаружения', 'Проверки и ограничения охвата', 'Рекомендации для решения человека'] : ['Актуальность неизвестна', 'Повторяющиеся копии не сгруппированы', 'Связи между документами неочевидны', 'Ограничения хранения не собраны', 'История использования требует проверки']).map((item) => <li key={item}><span>{analysed ? <Check size={13} /> : <CircleHelp size={13} />}</span>{item}</li>)}</ul><div className="transform-note"><ShieldCheck size={15} /> Никакие файлы не перемещаются и не удаляются</div></div>
      <label className="transform-control"><span>Разрозненный массив</span><input type="range" min="0" max="100" value={progress} onChange={(event) => setProgress(Number(event.target.value))} aria-label="Переключить представление документов от массива к результатам анализа" /><span>Результаты анализа</span><output>{analysed ? 'Показать результаты' : 'Показать массив'}</output></label>
    </div>
  </div>
}

const workStages = [
  { title: 'Источники данных', detail: 'Подключите файловую систему или S3-совместимое хранилище, включая MinIO. Эти источники подтверждены текущей реализацией.', output: 'Источник с заданным охватом', icon: Database },
  { title: 'Сбор метаданных', detail: 'Сборщик формирует список объектов и доступные метаданные. Для поддерживаемых источников могут учитываться версии и доступная история обращений.', output: 'Снимок состава и признаков', icon: Layers3 },
  { title: 'Политики хранения', detail: 'Документы сопоставляются с настроенными шаблонами и ограничениями. Неполное или ожидающее проверки правило остаётся ограничением анализа.', output: 'Контекст срока и правил', icon: LockKeyhole },
  { title: 'Анализ и скоринг', detail: 'DACS сопоставляет историю использования с доступными сигналами ROT, точными дублями и документными связями. Не каждый сигнал доступен для каждого источника.', output: 'Оценка, трасса и ограничения', icon: Sparkles },
  { title: 'Рекомендации', detail: 'Результат может указывать на сохранение, дополнительную проверку, архивирование или рассмотрение удаления. Скоринг сам не является разрешением на действие.', output: 'Объяснимый вариант для оценки', icon: GitBranch },
  { title: 'Решение и отчёты', detail: 'Ответственный пользователь проверяет основание, ограничения и подтверждает решение. Доступные операции зависят от источника и сценария.', output: 'Решение остаётся за человеком', icon: Check },
]

export function ModelLab() {
  const [usage, setUsage] = useState(.7)
  const [rot, setRot] = useState(.35)
  const [hasEvidence, setHasEvidence] = useState(true)
  const score = Math.round(100 * usage * (.6 + .4 * rot))
  const state = score < 30 ? 'Активен' : score < 60 ? 'Остывает' : 'Устарел'
  return <div className="model-lab" id="model">
    <div className="model-copy"><span className="section-kicker"><span /> АНАЛИТИЧЕСКАЯ МОДЕЛЬ</span><h3>Не просто анализ.<br /><em>Обоснованная оценка.</em></h3><p>Формула DACS соединяет сигнал использования и дополнительные признаки старения. Она помогает приоритизировать проверку, но не принимает решение об удалении.</p><div className="model-equation">S = 100 × U × (0,6 + 0,4 × B)</div><div className="model-defs"><p><b>U</b> — коэффициент использования, рассчитанный по доступным и проверенным событиям аудита.</p><p><b>B</b> — сумма весов применённых сигналов ROT, ограниченная единицей.</p><p><b>S</b> — итог от 0 до 100; пороги задаются конфигурацией DACS.</p></div><div className="model-thresholds"><span><i />&lt; 30 · активен</span><span><i />30–59 · остывает</span><span><i />≥ 60 · устарел</span></div></div>
    <div className="model-simulator"><div className="simulator-header"><div><span>ИНТЕРАКТИВНАЯ МОДЕЛЬ</span><small>синтетические значения</small></div><span className="simulator-badge">U × B</span></div><div className="simulator-controls"><label><span>Фактор использования U <b>{usage.toFixed(2)}</b></span><input type="range" min="0" max="1" step="0.01" value={usage} onChange={(event) => setUsage(Number(event.target.value))} disabled={!hasEvidence} /></label><small>Для ориентира в конфигурации MVP: 0,10 — недавнее использование; 0,70 — затухание; 1,00 — подтверждённое отсутствие обращений в окне аудита.</small><label><span>Сигналы старения B <b>{rot.toFixed(2)}</b></span><input type="range" min="0" max="1" step="0.01" value={rot} onChange={(event) => setRot(Number(event.target.value))} disabled={!hasEvidence} /></label><small>Веса конфигурации: точный дубль 0,35; маркер имени/папки 0,15; неактивный владелец 0,20; возраст 0,10; малый размер 0,05.</small></div><label className="evidence-availability"><input type="checkbox" checked={hasEvidence} onChange={(event) => setHasEvidence(event.target.checked)} /><span>Есть достаточные сведения об использовании</span></label><div className={`score-result ${hasEvidence ? '' : 'score-unknown'}`} aria-live="polite"><div className="score-number">{hasEvidence ? score : '—'}<small>{hasEvidence ? '/ 100' : 'нет оценки'}</small></div><div><span>{hasEvidence ? 'ДЕМОНСТРАЦИОННЫЙ РЕЗУЛЬТАТ' : 'НЕДОСТАТОЧНО ДАННЫХ'}</span><b>{hasEvidence ? state : 'Нужна пригодная история аудита'}</b><small>{hasEvidence ? `Пороговая категория при текущей конфигурации: ${score < 30 ? '<30' : score < 60 ? '30–59' : '≥60'}.` : 'Без достаточного и проверенного окна аудита DACS не выводит S.'}</small></div></div><div className="score-scale"><i style={{ left: `${hasEvidence ? score : 0}%` }} /><span /></div><p className="score-caveat">Результат скоринга не разрешает удаление. Перед действием отдельно проверяются зависимости, сроки хранения и доказательства; затем требуется решение человека.</p></div>
  </div>
}

export function WorkflowStory() {
  const [active, setActive] = useState(0)
  const reduceMotion = useReducedMotion()
  const workflowRef = useRef<HTMLDivElement>(null)
  const [stageRefs] = useState(() => workStages.map(() => ({ current: null as HTMLElement | null })))
  const SelectedIcon = workStages[active].icon
  useEffect(() => {
    const root = workflowRef.current
    if (!root || typeof IntersectionObserver === 'undefined') return
    const observer = new IntersectionObserver((entries) => {
      const visible = entries.filter((entry) => entry.isIntersecting).sort((a, b) => b.intersectionRatio - a.intersectionRatio)[0]
      if (visible) setActive(Number((visible.target as HTMLElement).dataset.stageIndex))
    }, { rootMargin: '-34% 0px -38% 0px', threshold: [0, .15, .35, .6] })
    root.querySelectorAll<HTMLElement>('[data-stage-index]').forEach((node) => observer.observe(node))
    return () => observer.disconnect()
  }, [])
  return <section className="section workflow-story" id="how"><div className="section-shell"><Heading label="ПРОЗРАЧНЫЙ ПРОЦЕСС" title={<>От источника<br /><em>к решению с контекстом.</em></>} copy="Сквозной путь показывает, какие сведения получает DACS и где заканчивается автоматический анализ." /><div className="workflow-story-layout" ref={workflowRef}><div className="workflow-stage-list">{workStages.map((stage, index) => <article data-stage-index={index} key={stage.title} ref={(node) => { stageRefs[index].current = node }} className={`workflow-story-stage ${active === index ? 'stage-active' : ''}`} onMouseEnter={() => setActive(index)} onFocus={() => setActive(index)}><button onClick={() => setActive(index)} aria-pressed={active === index}><span>0{index + 1}</span><h3>{stage.title}</h3><ChevronRight size={17} /></button><p>{stage.detail}</p></article>)}</div><div className="workflow-sticky" aria-live="polite"><div className="workflow-sticky-head"><span>ПУТЬ ДАННЫХ · 0{active + 1} / 06</span><span>БЕЗ БЛОКИРОВКИ ПРОКРУТКИ</span></div><div className="workflow-diagram"><div className="workflow-doc-icon"><SelectedIcon size={28} /><b>Документ</b><small>синтетический пример</small></div><svg viewBox="0 0 300 52" aria-hidden="true"><path d="M4 26 H292" /><path className="workflow-progress-line" style={{ strokeDashoffset: `${292 - active * 58}` }} d="M4 26 H292" /></svg><div className="workflow-stage-output"><span>РЕЗУЛЬТАТ ЭТАПА</span><strong>{workStages[active].output}</strong><small>{workStages[active].detail}</small></div></div><div className="workflow-stepper" aria-label="Этапы процесса">{workStages.map((stage, index) => <button aria-label={`Этап ${index + 1}: ${stage.title}`} aria-current={index === active ? 'step' : undefined} onClick={() => { setActive(index); stageRefs[index].current?.scrollIntoView({ behavior: reduceMotion ? 'auto' : 'smooth', block: 'center' }) }} key={stage.title}><span>{index + 1}</span></button>)}</div><div className="workflow-integration-note"><Check size={15} /><span><b>Подтверждено в текущей реализации:</b> файловая система, S3/MinIO. DB, DWH, Data Lake, JDBC и SMB в подключаемые источники не включены.</span></div></div></div><ModelLab /></div></section>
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
  return <section className="section value-industries" id="positioning"><div className="section-shell"><div className="value-intro"><Heading label="ЦЕННОСТЬ DACS" title={<>Понимайте, какие данные<br /><em>действительно нужны бизнесу.</em></>} copy="Не один сигнал, а контекст для решения: состояние документа, связи, правила хранения и доказательства." /><span className="value-aside">Аналитика · жизненный цикл · объяснимое исследование</span></div><div className="value-bento"><article className="bento-primary"><span>01 · ОСНОВАНИЯ</span><h3>Рекомендация,<br />которую можно проверить.</h3><p>Автоматизация анализа помогает связать совпадения, историю, сроки хранения и ограничения. Экономический эффект оценивается по собственным параметрам.</p><div className="bento-proof"><Check size={17} /> Доказательства и границы анализа видимы</div></article><article className="bento-dependencies"><span>02 · СВЯЗИ</span><GitBranch size={21} /><h3>Зависимости документа.</h3><p>Проверяйте найденные связи, прежде чем оценивать возможные последствия решения.</p></article><article className="bento-human"><span>03 · КОНТРОЛЬ ЧЕЛОВЕКА</span><div className="human-line"><i /><i /><i /></div><h3>Решение остаётся у владельца.</h3><p>Скоринг не удаляет файлы и не заменяет согласование.</p></article><article className="bento-lifecycle"><span>04 · ЖИЗНЕННЫЙ ЦИКЛ</span><div><b>01</b><i /><b>02</b><i /><b>03</b><i /><b>04</b></div><h3>Оценка актуальности.</h3><p>Централизованный обзор документов для приоритизации управления их жизненным циклом.</p></article><article className="bento-secondary"><span>ВОЗМОЖНЫЕ НАПРАВЛЕНИЯ ЦЕННОСТИ</span><p><b>Обоснованные расходы</b><b>Проверка ПДн</b><b>Архивирование</b><b>Сохранение</b><b>Ручное решение</b></p><small>Проверка ПДн помогает найти документы для сверки с правилами. Снижение риска и экономия не гарантируются.</small></article></div>
    <div className="industry-explorer" id="industries"><div className="industry-intro"><span className="section-kicker"><span /> ПОТЕНЦИАЛЬНЫЕ ОТРАСЛЕВЫЕ СЦЕНАРИИ</span><h3>Один подход.<br /><em>Разный контекст данных.</em></h3><p>Это направления применения, а не истории клиентов или подтверждённые результаты внедрения.</p></div><div className="industry-workspace"><div className="industry-tabs" role="tablist" aria-label="Выбрать отраслевой сценарий">{industries.map((entry, index) => <button key={entry.name} role="tab" aria-selected={industry === index} onClick={() => setIndustry(index)}><span>0{index + 1}</span>{entry.name}<ArrowRight size={15} /></button>)}</div><div className="industry-detail" role="tabpanel" aria-live="polite"><motion.div key={item.name} initial={reduceMotion ? false : { opacity: 0, y: 7 }} animate={{ opacity: 1, y: 0 }} transition={{ duration: reduceMotion ? 0 : .22 }}><span>{item.kind}</span><h4>{item.name}</h4><p>{item.detail}</p><div>{item.checks.map((check) => <small key={check}><Check size={13} />{check}</small>)}</div></motion.div></div></div></div>
  </div></section>
}

const architecture = [
  { key: 'ui', name: 'Пользовательский интерфейс', group: 'Представление', text: 'Web-клиент для разделов источников, документов, графа и рекомендаций.' },
  { key: 'gateway', name: 'API Gateway', group: 'Доступ', text: 'Gateway и Core используют OAuth2/JWT, Keycloak как issuer в конфигурации среды.' },
  { key: 'core', name: 'Аналитическое ядро', group: 'Обработка', text: 'Spring Boot Core управляет источниками, сбором, скорингом, зависимостями и рекомендациями.' },
  { key: 'agents', name: 'Агенты-сборщики', group: 'Сбор', text: 'Отдельный сервис Agents содержит сборщики файловой системы и S3-совместимого хранилища.' },
  { key: 'postgres', name: 'PostgreSQL', group: 'Хранение', text: 'Реляционное хранилище состояния и результатов; конфигурация использует PostgreSQL.' },
  { key: 'kafka', name: 'Kafka', group: 'События', text: 'Брокер передаёт события между Core и Agents.' },
  { key: 'model', name: 'Языковая модель', group: 'Исследование', text: 'Ollama подключена конфигурацией Core; модель и доступность зависят от среды развёртывания.' },
  { key: 'keycloak', name: 'Keycloak', group: 'Идентификация', text: 'Провайдер OAuth2/OIDC и конфигурация realm DACS для аутентификации.' },
]

export function ArchitecturePositioning() {
  const [selected, setSelected] = useState('core')
  const active = architecture.find((item) => item.key === selected) ?? architecture[2]
  return <section className="section architecture-section" id="architecture"><div className="section-shell"><div className="architecture-heading"><Heading light label="ТЕХНОЛОГИЧЕСКАЯ ОСНОВА" title={<>Система в контуре<br /><em>с понятными границами.</em></>} copy="Схема собрана по текущей конфигурации репозитория. Состав production-развёртывания зависит от конкретного контура." /></div><div className="architecture-layout"><div className="architecture-visual"><svg viewBox="0 0 760 490" role="group" aria-label="Интерактивная схема архитектуры DACS"><g className="arch-connectors"><path d="M360 56 V126 M360 126 H145 V204 M360 126 H380 V204 M360 126 H615 V204 M145 264 V331 M380 264 V331 M615 264 V331 M145 391 H380 M380 391 H615" /></g><g className="arch-nodes">{[
    { key: 'ui', x: 285, y: 20, w: 150, label: 'Интерфейс', sub: 'React · Web' }, { key: 'gateway', x: 65, y: 204, w: 160, label: 'API Gateway', sub: 'OAuth2 / JWT' },
    { key: 'core', x: 300, y: 204, w: 160, label: 'Core', sub: 'Аналитика DACS' }, { key: 'keycloak', x: 535, y: 204, w: 160, label: 'Keycloak', sub: 'OIDC · realm DACS' },
    { key: 'agents', x: 65, y: 331, w: 160, label: 'Agents', sub: 'Файловая система · S3' }, { key: 'postgres', x: 300, y: 331, w: 160, label: 'PostgreSQL', sub: 'Состояние и результаты' },
    { key: 'kafka', x: 535, y: 331, w: 160, label: 'Kafka', sub: 'События' }, { key: 'model', x: 300, y: 422, w: 160, label: 'Ollama', sub: 'Языковая модель' },
  ].map((node) => <g key={node.key} className={`arch-node ${selected === node.key ? 'arch-node-selected' : ''}`} role="button" tabIndex={0} aria-pressed={selected === node.key} onClick={() => setSelected(node.key)} onKeyDown={(event) => { if (event.key === 'Enter' || event.key === ' ') { event.preventDefault(); setSelected(node.key) } }}><rect x={node.x} y={node.y} width={node.w} height="60" rx="11" /><text x={node.x + 14} y={node.y + 25}>{node.label}</text><text className="arch-sub" x={node.x + 14} y={node.y + 44}>{node.sub}</text></g>)}</g></svg><div className="architecture-detail" aria-live="polite"><span>{active.group}</span><b>{active.name}</b><p>{active.text}</p></div></div><div className="architecture-principles"><span className="section-kicker light-kicker"><span /> ЭКСПЛУАТАЦИЯ И ДОСТУП</span><div><LockKeyhole /><b>Развёртывание</b><p>Локальный запуск предусмотрен репозиторием. Обработка в контуре заказчика возможна при соответствующем развёртывании и настройке.</p></div><div><ShieldCheck /><b>Разграничение доступа</b><p>В конфигурации используются OAuth2/OIDC и Keycloak. Права и сценарии должны быть настроены для конкретной среды.</p></div><div><Check /><b>Подтверждение действий</b><p>Архивные/изменяющие операции доступны как отдельные действия, а не как следствие одного значения скоринга.</p></div><small>Схема описывает репозиторий и конфигурации разработки/интеграции; не является сертификатом безопасности или заключением о соответствии законодательству.</small></div></div>
    <div className="positioning-band"><div><span className="section-kicker light-kicker"><span /> ФОКУС DACS</span><h3>Рядом со смежными системами —<br /><em>в задаче жизненного цикла.</em></h3></div><div className="positioning-map"><div><span>Каталогизация данных</span><i /></div><div><span>Информационная безопасность</span><i /></div><div className="positioning-focus"><span>DACS · старение и жизненный цикл</span><b>Оценка старения</b><b>Зависимости</b><b>Объяснение рекомендаций</b><b>Решение человека</b></div><div><span>Управление хранилищами</span><i /></div></div><p>Категории показывают смежные направления рынка, а не сравнение функций конкретных поставщиков.</p></div>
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
