import { useState } from 'react'
import { ArrowRight, X } from 'lucide-react'
import { AgentLab } from './sections/AgentLab'
import { PilotForm } from './sections/PilotForm'
import { Header } from './sections/SiteHeader'
import { Hero, Capabilities } from './sections/ProductSections'
import { EvidenceSection, ValueIndustries, ArchitecturePositioning, SavingsCalculator } from './sections/StorySections'
import { Workflow } from './sections/ProcessSection'
import { UseCases, SourcesSecurity, Footer } from './sections/AudienceSections'

export default function App() {
  const [loginOpen, setLoginOpen] = useState(false)
  return <><Header onLogin={() => setLoginOpen(true)} /><main><Hero /><EvidenceSection /><Capabilities /><Workflow /><AgentLab /><ValueIndustries /><UseCases /><ArchitecturePositioning /><SourcesSecurity /><SavingsCalculator /><PilotForm /></main><Footer />{loginOpen && <div className="dialog-backdrop" role="presentation" onClick={() => setLoginOpen(false)}><div className="login-dialog" role="dialog" aria-modal="true" aria-labelledby="login-title" onClick={(event) => event.stopPropagation()}><button className="dialog-close" onClick={() => setLoginOpen(false)} aria-label="Закрыть"><X size={17} /></button><div className="login-mark">D</div><div className="section-kicker"><span /> ДОСТУП К ПРИЛОЖЕНИЮ</div><h2 id="login-title">Адрес приложения не настроен</h2><p>Укажите адрес рабочего приложения в <code>VITE_DACS_APP_URL</code>, чтобы включить вход из продуктового сайта.</p><a className="button button-dark" href="#pilot" onClick={() => setLoginOpen(false)}>Запросить демонстрацию <ArrowRight size={15} /></a></div></div>}</>
}
