import type { ReactNode } from 'react'
import { ArrowDown, ArrowRight } from 'lucide-react'
import { ProductPreview } from '../components/Visualizations'
import { ProductTour } from '../components/ProductTour'
import { Reveal } from '../components/Reveal'
import { useInView } from 'framer-motion'
import { useRef } from 'react'

export function Heading({ label, title, copy, light = false }: { label: string; title: ReactNode; copy?: string; light?: boolean }) {
  return <Reveal className="section-heading-reveal"><div className={`section-heading ${light ? 'heading-light' : ''}`}><div className="section-kicker"><span /> {label}</div><h2>{title}</h2>{copy && <p>{copy}</p>}</div></Reveal>
}

export function Hero() {
  const flowRef = useRef<HTMLDivElement>(null)
  const flowVisible = useInView(flowRef, { amount: .35 })
  return <section className="hero section-shell" id="top">
    <div className="hero-copy">
      <div className="hero-eyebrow"><span className="hero-pulse" /> ИНТЕЛЛЕКТУАЛЬНАЯ АНАЛИТИКА КОРПОРАТИВНЫХ ДАННЫХ</div>
      <div className="hero-intro"><div><h1>Корпоративные данные <em>под контролем.</em></h1></div><div className="hero-summary"><p>DACS исследует корпоративные хранилища, определяет ценность и актуальность документов, выявляет дубликаты и зависимости и помогает принимать обоснованные решения об управлении данными.</p><div className="hero-actions"><a className="button button-dark" href="#agent">Посмотреть демонстрацию <ArrowRight size={17} /></a><a className="button button-quiet" href="#capabilities">Возможности DACS <ArrowDown size={16} /></a></div></div></div>
    </div>
    <Reveal className="hero-art" delay={.1}><ProductPreview /><div ref={flowRef} className={`hero-data-flow ${flowVisible ? 'flow-visible' : ''}`} aria-label="Схема обработки данных в демонстрации DACS"><div className="flow-track"><svg viewBox="0 0 1000 100" preserveAspectRatio="none" aria-hidden="true"><path d="M104 50 H896" /></svg><i className="flow-particle p1" /><i className="flow-particle p2" /><i className="flow-particle p3" /></div><div className="flow-stages"><span><b>01</b><strong>Файловая система</strong><small>и S3 / MinIO</small></span><span><b>02</b><strong>Сбор</strong><small>документов и метаданных</small></span><span><b>03</b><strong>Анализ</strong><small>доступных сигналов</small></span><span><b>04</b><strong>Результаты</strong><small>основания и рекомендации</small></span></div></div></Reveal>
    <div className="hero-index"><span>01</span><i /> Интерфейс DACS · синтетический демонстрационный сбор</div>
  </section>
}

export function ProblemSection() {
  const pains = ['Объём хранилища растёт, а понимание его состава — нет.', 'Устаревшие документы остаются рядом с актуальными версиями.', 'Копии и связи усложняют оценку каждого файла.', 'Без истории и контекста легко сделать поспешный вывод.']
  return <section className="section problem-section" id="product"><div className="section-shell problem-shell">
    <div className="problem-intro"><div><div className="section-kicker"><span /> ДАННЫЕ В КОНТЕКСТЕ</div><h2>Хранить всё —<br /><em>не значит понимать.</em></h2></div><p>Объекты, события аудита и связи между файлами дают командам основу для решения. DACS связывает эти сведения в одном аналитическом пространстве.</p></div>
    <div className="transition-visual"><div className="chaos-field" aria-label="Разрозненные документы, переходящие в структурированную картину"><div className="chaos-label"><i /> НЕСВЯЗАННЫЕ СИГНАЛЫ</div><div className="scatter-docs">{Array.from({ length: 19 }, (_, i) => <span key={i} style={{ left: `${(i * 47 + 13) % 100}%`, top: `${(i * 31 + 9) % 83}%` }}>{i % 3 === 0 ? '▤' : i % 3 === 1 ? '▧' : '▥'}</span>)}</div></div><div className="transition-arrow"><ArrowRight size={23} /></div><div className="ordered-data"><div className="chaos-label"><i /> СТРУКТУРА И ОСНОВАНИЯ</div><div className="ordered-lines"><span /><span /><span /><span /></div><div className="ordered-nodes"><i /><i /><i /><i /></div><small>документ <b>·</b> событие <b>·</b> связь</small></div></div>
    <div className="pains-list">{pains.map((pain, i) => <div key={pain}><span>0{i + 1}</span><p>{pain}</p></div>)}</div>
  </div></section>
}

export function Capabilities() {
  return <>
    <section className="section capabilities-intro" id="capabilities"><div className="section-shell"><div className="capability-intro-inner"><Heading label="РАБОЧЕЕ ПРОСТРАНСТВО DACS" title={<>Изучайте документы<br /><em>в их реальном контексте.</em></>} copy="Девять разделов интерфейса опираются на выбранный источник и завершённый сбор. Все значения ниже — синтетические." /><p className="tour-outside-note"><span /> Интерактивная демонстрация · локальные данные · без подключения к хранилищу</p></div><Reveal className="tour-reveal"><ProductTour /></Reveal></div></section>
  </>
}
