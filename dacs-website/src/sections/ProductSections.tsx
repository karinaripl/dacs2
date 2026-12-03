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
  const flowVisible = useInView(flowRef, { once: true, amount: .35 })
  return <section className="hero section-shell" id="top">
    <div className="hero-copy">
      <div className="hero-eyebrow"><span className="hero-pulse" /> СИСТЕМА КОНТРОЛЯ СТАРЕНИЯ КОРПОРАТИВНЫХ ДАННЫХ</div>
      <div className="hero-intro"><div><h1>Корпоративные данные <em>под контролем.</em></h1></div><div className="hero-summary"><p><strong>Понимайте, какие данные действительно нужны бизнесу.</strong> DACS исследует корпоративные хранилища, оценивает актуальность документов, выявляет дубликаты и зависимости, учитывает доступные ограничения и объясняет рекомендации для решений о жизненном цикле данных.</p><div className="hero-actions"><a className="button button-dark" href="#capabilities">Посмотреть демонстрацию <ArrowRight size={17} /></a><a className="button button-quiet" href="#pilot">Запросить пилот <ArrowDown size={16} /></a></div></div></div>
    </div>
    <Reveal className="hero-art" delay={.1}><ProductPreview /><div ref={flowRef} className={`hero-data-flow ${flowVisible ? 'flow-visible' : ''}`} aria-label="Последовательность обработки в DACS"><div className="flow-track"><svg viewBox="0 0 1000 100" preserveAspectRatio="none" aria-hidden="true"><path className="flow-line" d="M104 50 H896" /><path className="flow-progress" d="M104 50 H896" /></svg></div><div className="flow-stages"><span><b>01</b><strong>Файловая система</strong><small>и S3 / MinIO</small></span><span><b>02</b><strong>Сбор</strong><small>документов и метаданных</small></span><span><b>03</b><strong>Анализ</strong><small>доступных сигналов</small></span><span><b>04</b><strong>Результаты</strong><small>основания и рекомендации</small></span></div></div></Reveal>
    <div className="hero-index"><span>01</span><i /> Интерфейс DACS · синтетический демонстрационный сбор</div>
  </section>
}

export function Capabilities() {
  return <>
    <section className="section capabilities-intro" id="capabilities"><div className="section-shell"><div className="capability-intro-inner"><Heading label="РАБОЧЕЕ ПРОСТРАНСТВО DACS" title={<>Изучайте документы<br /><em>в их реальном контексте.</em></>} copy="Девять разделов интерфейса опираются на выбранный источник и завершённый сбор. Все значения ниже — синтетические." /><p className="tour-outside-note"><span /> Интерактивная демонстрация · локальные данные · без подключения к хранилищу</p></div><Reveal className="tour-reveal"><ProductTour /></Reveal></div></section>
  </>
}
