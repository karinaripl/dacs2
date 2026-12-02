import type { ReactNode } from 'react'
import { ArrowDown, ArrowRight, ArrowUpRight } from 'lucide-react'
import { FeatureVisual, ProductPreview } from '../components/Visualizations'
import { Reveal } from '../components/Reveal'
import { features } from '../data/demo'

export function Heading({ label, title, copy, light = false }: { label: string; title: ReactNode; copy?: string; light?: boolean }) {
  return <div className={`section-heading ${light ? 'heading-light' : ''}`}><div className="section-kicker"><span /> {label}</div><h2>{title}</h2>{copy && <p>{copy}</p>}</div>
}

export function Hero() {
  return <section className="hero section-shell" id="top">
    <div className="hero-copy">
      <div className="hero-eyebrow"><span className="hero-pulse" /> ИНТЕЛЛЕКТУАЛЬНАЯ АНАЛИТИКА КОРПОРАТИВНЫХ ДАННЫХ</div>
      <div className="hero-intro"><div><h1>Корпоративные данные <em>под контролем.</em></h1></div><div className="hero-summary"><p>DACS исследует корпоративные хранилища, определяет ценность и актуальность документов, выявляет дубликаты и зависимости и помогает принимать обоснованные решения об управлении данными.</p><div className="hero-actions"><a className="button button-dark" href="#agent">Посмотреть демонстрацию <ArrowRight size={17} /></a><a className="button button-quiet" href="#capabilities">Возможности DACS <ArrowDown size={16} /></a></div></div></div>
    </div>
    <Reveal className="hero-art" delay={.1}><ProductPreview /></Reveal>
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
    <section className="section capabilities-intro" id="capabilities"><div className="section-shell capability-intro-inner"><Heading label="ВОЗМОЖНОСТИ ПЛАТФОРМЫ" title={<>Изучайте документы<br /><em>в их реальном контексте.</em></>} copy="Каждый результат связан с источником, доказательствами и известными ограничениями анализа." /><div className="capability-index">{features.map((feature, index) => <a key={feature.id} href={`#${feature.id}`}><span>0{index + 1}</span>{feature.title}<ArrowDown size={14} /></a>)}</div></div></section>
    {features.map((feature, index) => <section key={feature.id} id={feature.id} className={`section feature-section ${index % 2 ? 'feature-section-alt' : ''}`}><div className="section-shell"><div className={`feature-story ${index % 2 ? 'feature-reverse' : ''}`}><div className="feature-story-copy"><div className="section-kicker"><span /> {feature.eyebrow}</div><span className="feature-index">0{index + 1} <i /> DACS ANALYTICS</span><h2>{feature.title}</h2><p>{feature.body}</p><a className="feature-text-link" href={feature.id === 'recommendations' ? '#agent' : '#how'}>{feature.id === 'recommendations' ? 'Исследовать вывод с агентом' : 'Как формируется результат'} <ArrowUpRight size={16} /></a></div><div className="feature-story-visual"><FeatureVisual mode={feature.view} /></div></div></div></section>)}
  </>
}
