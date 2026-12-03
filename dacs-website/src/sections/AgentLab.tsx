import { useState } from 'react'
import { ArrowRight, Check, ChevronDown, CircleHelp, FileSearch, GitBranch, ShieldAlert, Sparkles } from 'lucide-react'
import { agentScenarios } from '../data/demo'

export function AgentLab() {
  const [scenarioIndex, setScenarioIndex] = useState(0)
  const [evidenceOpen, setEvidenceOpen] = useState(true)
  const scenario = agentScenarios[scenarioIndex]

  return <section className="section agent-section" id="agent">
    <div className="section-shell">
      <div className="section-kicker light-kicker"><span /> DACS RESEARCH</div>
      <div className="agent-heading"><div><h2>Исследуйте данные,<br /><em>не теряя оснований</em></h2><p>Задайте вопрос о документах, связях или рекомендации и сразу посмотрите, на каких данных может строиться ответ.</p></div><div className="agent-disclaimer"><Sparkles size={16} /><span><b>Интерактивная демонстрация</b><small>Сценарные ответы подготовлены заранее. Реальный LLM и корпоративные данные не подключены.</small></span></div></div>
      <div className="agent-workspace">
        <aside className="scenario-rail"><div className="scenario-rail-label">ПРИМЕРЫ ВОПРОСОВ</div>{agentScenarios.map((item, index) => <button key={item.question} className={index === scenarioIndex ? 'scenario-active' : ''} onClick={() => setScenarioIndex(index)} aria-pressed={index === scenarioIndex}><span className="scenario-index">0{index + 1}</span><span>{item.question}</span><ArrowRight size={14} /></button>)}<div className="scenario-note"><CircleHelp size={15} /> Каждый ответ основан на синтетическом наборе документов и событий.</div></aside>
        <div className="research-panel">
          <div className="research-top"><span><span className="research-orb"><Sparkles size={14} /></span><b>Исследователь DACS</b><small>СИНТЕТИЧЕСКИЙ НАБОР</small></span><span className="research-top-status">Ответ сценария</span></div>
          <div className="research-thread" aria-live="polite" key={scenarioIndex}>
            <div className="user-message"><span>ВОПРОС</span><p>{scenario.question}</p></div>
            <article className="research-answer">
              <div className="answer-title"><Sparkles size={15} /><h3>{scenario.title}</h3></div>
              <p className="answer-summary">{scenario.summary}</p>
              <div className="answer-cards"><div className="answer-facts"><div className="answer-card-label"><FileSearch size={14} /> ОСНОВАНИЯ</div>{scenario.evidence.map((fact) => <div className="fact-line" key={fact}><Check size={13} /><span>{fact}</span></div>)}</div><div className="answer-limits"><div className="answer-card-label"><ShieldAlert size={14} /> ОГРАНИЧЕНИЯ</div><p>{scenario.limits}</p></div></div>
              <div className="next-actions"><b>{scenarioIndex === 4 ? 'Рекомендация сценария' : 'Что проверить дальше'}</b>{scenario.suggestions.map((suggestion) => <span key={suggestion}><ArrowRight size={13} /> {suggestion}</span>)}</div>
              {scenarioIndex === 4 && <div className="agent-recommendation"><span>РЕКОМЕНДАЦИЯ В СЦЕНАРИИ · НЕ РЕЗУЛЬТАТ РЕАЛЬНОГО ЗАПРОСА</span><p>Пока не выбирать копию для удаления. Сначала подтвердить полноту журнала обращений, сверить зависимости и применимые сроки хранения. Если оснований недостаточно — оставить вопрос на ручную проверку.</p></div>}
              <button className="evidence-toggle" onClick={() => setEvidenceOpen((open) => !open)} aria-expanded={evidenceOpen}><GitBranch size={14} /> Связанные материалы <ChevronDown size={14} className={evidenceOpen ? 'chevron-up' : ''} /></button>
              {evidenceOpen && <div className="evidence-list">{scenario.evidence.slice(0, 3).map((item, index) => <div key={item}><span className="evidence-number">0{index + 1}</span><span>{item}</span><span className="evidence-demo-tag">демо</span></div>)}</div>}
            </article>
          </div>
          <div className="agent-bottom-note">Ответ показывается сразу при выборе вопроса. Это демонстрационный сценарий; он не исследует реальные данные.</div>
        </div>
      </div>
    </div>
  </section>
}
