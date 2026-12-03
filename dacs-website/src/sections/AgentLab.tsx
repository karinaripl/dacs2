import { useEffect, useRef, useState } from 'react'
import { ArrowRight, Check, ChevronDown, CircleHelp, FileSearch, GitBranch, MessageCircle, Play, Send, ShieldAlert, Sparkles } from 'lucide-react'
import { AnimatePresence, motion, useInView, useReducedMotion } from 'framer-motion'
import { agentScenarios } from '../data/demo'

export function AgentLab() {
  const reduceMotion = useReducedMotion()
  const sectionRef = useRef<HTMLElement>(null)
  const isVisible = useInView(sectionRef, { once: true, amount: .2 })
  const [scenarioIndex, setScenarioIndex] = useState(5)
  const [replayKey, setReplayKey] = useState(0)
  const [sequenceStep, setSequenceStep] = useState(0)
  const [evidenceOpen, setEvidenceOpen] = useState(true)
  const [history, setHistory] = useState<string[]>([])
  const [question, setQuestion] = useState('')
  const [sent, setSent] = useState(false)
  const scenario = agentScenarios[scenarioIndex]

  useEffect(() => {
    if (!isVisible) return
    if (reduceMotion) { setSequenceStep(5); return }
    setSequenceStep(0)
    const timers = [1, 2, 3, 4, 5].map((step) => window.setTimeout(() => setSequenceStep(step), step * 650))
    return () => timers.forEach(window.clearTimeout)
  }, [isVisible, scenarioIndex, replayKey, reduceMotion])

  function choose(index: number) { setScenarioIndex(index); setHistory([]); setSent(false); setReplayKey((key) => key + 1) }
  function ask(value: string) {
    const trimmed = value.trim()
    if (!trimmed) return
    setHistory((items) => [...items, trimmed])
    setQuestion('')
    setSent(true)
  }

  return <section ref={sectionRef} className="section agent-section" id="agent">
    <div className="section-shell">
      <div className="section-kicker light-kicker"><span /> DACS RESEARCH</div>
      <div className="agent-heading"><div><h2>Исследуйте данные,<br /><em>не теряя оснований</em></h2><p>Попросите объяснить вывод, сравнить документы или показать, чего не хватает для решения.</p></div><div className="agent-disclaimer"><Sparkles size={16} /><span><b>Демонстрационный сценарий</b><small>Ответы подготовлены заранее. Реальная модель и корпоративные данные не подключены.</small></span></div></div>
      <div className="agent-workspace">
        <aside className="scenario-rail"><div className="scenario-rail-label">ВЫБЕРИТЕ ВОПРОС</div>{agentScenarios.map((item, index) => <button key={item.question} className={index === scenarioIndex ? 'scenario-active' : ''} onClick={() => choose(index)}><span className="scenario-index">0{index + 1}</span><span>{item.question}</span><ArrowRight size={14} /></button>)}<div className="scenario-note"><CircleHelp size={15} /> Каждый ответ привязан к демонстрационному набору данных.</div></aside>
        <div className="research-panel">
          <div className="research-top"><span><span className="research-orb"><Sparkles size={14} /></span><b>Исследователь</b><small>НАБОР DACS · ДЕМО</small></span><button className="reset-chat" onClick={() => { setHistory([]); setSent(false); setReplayKey((key) => key + 1) }}><Play size={13} /> Повторить сценарий</button></div>
          <div className="research-thread" aria-live="polite">
            {sequenceStep >= 1 && <motion.div className="user-message sequence-in" initial={reduceMotion ? false : { opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }}><span>Вы</span><p>{scenario.question}</p></motion.div>}
            <div className="research-status" data-stage={sequenceStep}><span className="status-check"><Check size={12} /></span> <span>{sequenceStep >= 2 ? 'Получены сведения о документах' : 'Ожидание демонстрационного сценария'}</span><i /> <span>{sequenceStep >= 3 ? 'Сверены доступные доказательства' : 'Анализ оснований'}</span><i /> <span>{sequenceStep >= 4 ? 'Подготовлено объяснение' : 'Подготовка ответа'}</span></div>
            <AnimatePresence mode="wait">{sequenceStep >= 4 && <motion.div key={scenarioIndex} className={`research-answer sequence-answer ${sequenceStep >= 5 ? 'sequence-complete' : ''}`} initial={reduceMotion ? false : { opacity: 0, y: 7 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0 }} transition={{ duration: reduceMotion ? 0 : .28 }}>
              <div className="answer-title"><Sparkles size={15} /><h3>{scenario.title}</h3></div><p className="answer-summary">{scenario.summary}</p>
              <div className="answer-cards"><div className="answer-facts"><div className="answer-card-label"><FileSearch size={14} /> ОСНОВАНИЯ</div>{scenario.evidence.map((fact) => <div className="fact-line" key={fact}><Check size={13} /><span>{fact}</span></div>)}</div><div className="answer-limits"><div className="answer-card-label"><ShieldAlert size={14} /> ОГРАНИЧЕНИЯ</div><p>{scenario.limits}</p></div></div>
              <div className="next-actions"><b>Что проверить дальше</b>{scenario.suggestions.map((suggestion) => <span key={suggestion}><ArrowRight size={13} /> {suggestion}</span>)}</div>
              {scenarioIndex === 5 && <div className="agent-recommendation"><span>РЕКОМЕНДАЦИЯ В СЦЕНАРИИ · НЕ РЕЗУЛЬТАТ РЕАЛЬНОГО ЗАПРОСА</span><p>Пока не выбирать копию для удаления. Сначала подтвердить полноту журнала обращений, сверить зависимости и применимые сроки хранения. Если оснований недостаточно — оставить вопрос на ручную проверку.</p></div>}
              <button className="evidence-toggle" onClick={() => setEvidenceOpen((open) => !open)} aria-expanded={evidenceOpen}><GitBranch size={14} /> Связанные материалы <ChevronDown size={14} className={evidenceOpen ? 'chevron-up' : ''} /></button>
              {evidenceOpen && <div className="evidence-list">{scenario.evidence.slice(0, 3).map((item, index) => <div key={item}><span className="evidence-number">0{index + 1}</span><span>{item}</span><span className="evidence-demo-tag">демо</span></div>)}</div>}
            </motion.div>}</AnimatePresence>
            {history.map((item, index) => <div className="followup" key={`${item}-${index}`}><div className="user-message"><span>Вы · уточнение</span><p>{item}</p></div><div className="followup-answer"><MessageCircle size={14} /><span>В этом примере могу подтвердить только перечисленные факты. Для ответа потребуется проверить владельца документа и правила хранения; отсутствие данных не подтверждает, что использование отсутствует.</span></div></div>)}
            {sent && <small className="demo-response-label">Уточнение обработано по фиксированному демонстрационному сценарию.</small>}
          </div>
          <form className="agent-input" onSubmit={(event) => { event.preventDefault(); ask(question) }}><label className="sr-only" htmlFor="agent-question">Задать уточняющий вопрос</label><input id="agent-question" value={question} onChange={(event) => setQuestion(event.target.value)} placeholder="Задайте уточняющий вопрос…" /><button type="submit" disabled={!question.trim()} aria-label="Отправить вопрос"><Send size={16} /></button></form>
          <div className="agent-bottom-note">Ответы в этом блоке заранее подготовлены и не генерируются AI-моделью.</div>
        </div>
      </div>
    </div>
  </section>
}
