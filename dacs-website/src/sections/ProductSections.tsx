import type { ReactNode } from 'react'
import { ArrowDown, ArrowRight } from 'lucide-react'
import { ProductTour } from '../components/ProductTour'
import { Reveal } from '../components/Reveal'

export function Heading({ label, title, copy, light = false }: { label: string; title: ReactNode; copy?: string; light?: boolean }) {
  return <Reveal className="section-heading-reveal"><div className={`section-heading ${light ? 'heading-light' : ''}`}><div className="section-kicker"><span /> {label}</div><h2>{title}</h2>{copy && <p>{copy}</p>}</div></Reveal>
}

export function Hero() {
  return <section className="hero section-shell" id="top">
    <div className="hero-copy">
      <div className="hero-eyebrow"><span className="hero-pulse" /> СИСТЕМА КОНТРОЛЯ СТАРЕНИЯ КОРПОРАТИВНЫХ ДАННЫХ</div>
      <div className="hero-intro"><div><h1>Корпоративные данные <em>под контролем.</em></h1></div><div className="hero-summary"><p><strong>Понимайте, какие данные действительно нужны бизнесу.</strong> DACS исследует корпоративные хранилища, оценивает актуальность документов, выявляет дубликаты и зависимости, учитывает доступные ограничения и объясняет рекомендации для решений о жизненном цикле данных.</p><div className="hero-actions"><a className="button button-dark" href="#hero-demo">Посмотреть демонстрацию <ArrowRight size={17} /></a><a className="button button-quiet" href="#pilot">Запросить пилот <ArrowDown size={16} /></a></div></div></div>
    </div>
    <div id="hero-demo" className="hero-product-demo"><div className="hero-demo-caption"><span /> Интерактивный интерфейс DACS · синтетический демонстрационный сбор · без подключения к хранилищу</div><ProductTour initialPage="overview" /></div>
  </section>
}
