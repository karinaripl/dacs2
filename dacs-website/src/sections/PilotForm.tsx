import { useState } from 'react'
import { ArrowUpRight, Check, Mail, Send } from 'lucide-react'
import { config } from '../config'

type Fields = { name: string; company: string; email: string; comment: string }
const empty: Fields = { name: '', company: '', email: '', comment: '' }

export function PilotForm() {
  const [fields, setFields] = useState(empty)
  const [error, setError] = useState('')
  const [status, setStatus] = useState('')
  const [loading, setLoading] = useState(false)
  const [consent, setConsent] = useState(false)

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault(); setError(''); setStatus('')
    if (!fields.name.trim() || !fields.company.trim() || !fields.comment.trim()) { setError('Заполните имя, компанию и комментарий.'); return }
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(fields.email)) { setError('Введите корректный рабочий email.'); return }
    if (!consent) { setError('Подтвердите согласие на обработку данных для ответа на заявку.'); return }
    if (!config.requestEndpoint) { setError('Отправка пока не настроена: endpoint заявки не указан. Форма проверена, но данные никуда не отправлены.'); return }
    setLoading(true)
    try {
      const response = await fetch(config.requestEndpoint, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(fields) })
      if (!response.ok) throw new Error('Сервис заявок вернул ошибку.')
      setStatus('Заявка отправлена. Спасибо — команда свяжется с вами.'); setFields(empty); setConsent(false)
    } catch { setError('Не удалось отправить заявку. Проверьте endpoint или попробуйте позже.') }
    finally { setLoading(false) }
  }

  return <section className="section pilot-section" id="pilot"><div className="section-shell pilot-shell">
    <div className="pilot-copy"><div className="section-kicker"><span /> СОВМЕСТНОЕ ИССЛЕДОВАНИЕ</div><h2>Обсудить<br /><em>пилотное внедрение.</em></h2><p>Последовательно согласуем задачу, источник и рамки анализа, затем вместе оценим наблюдения и обратную связь.</p><div className="pilot-steps"><span><i>01</i> Обсудить задачу заказчика</span><span><i>02</i> Выбрать согласованный источник</span><span><i>03</i> Развернуть пилотный контур</span><span><i>04</i> Провести анализ данных</span><span><i>05</i> Оценить результаты</span><span><i>06</i> Собрать обратную связь</span></div><div className="pilot-stage"><span className="stage-dot" /> DACS находится на стадии пилотного развития</div></div>
    <form className="pilot-form" onSubmit={submit} noValidate><div className="form-header"><div><span className="section-kicker"><span /> СВЯЗЬ</span><h3>Обсудить пилотное внедрение</h3></div><span className="form-icon"><Mail size={18} /></span></div>
      <div className="form-grid"><label>Имя<input value={fields.name} onChange={e => setFields({ ...fields, name: e.target.value })} autoComplete="name" placeholder="Ваше имя" required /></label><label>Компания<input value={fields.company} onChange={e => setFields({ ...fields, company: e.target.value })} autoComplete="organization" placeholder="Название компании" required /></label><label className="field-full">Рабочий email<input value={fields.email} onChange={e => setFields({ ...fields, email: e.target.value })} type="email" autoComplete="email" placeholder="name@company.ru" required /></label><label className="field-full">Что хотите исследовать?<textarea value={fields.comment} onChange={e => setFields({ ...fields, comment: e.target.value })} rows={3} placeholder="Кратко опишите задачу и тип источника" required /></label></div>
      <label className="consent"><input type="checkbox" checked={consent} onChange={e => setConsent(e.target.checked)} /><span>Согласен(на) на передачу этих данных для обработки запроса.</span></label>
      <button className="button button-dark form-submit" type="submit" disabled={loading}>{loading ? 'Отправляем…' : <>Отправить запрос <Send size={15} /></>}</button>
      {!config.requestEndpoint && <p className="form-availability">Форма пока не подключена к обработчику заявок. Отправка станет доступна после настройки endpoint.</p>}
      {error && <p className="form-message form-error" role="alert">{error}</p>}{status && <p className="form-message form-success" role="status"><Check size={15} /> {status}</p>}
      {config.contactEmail && <a className="contact-link" href={`mailto:${config.contactEmail}`}>Написать на {config.contactEmail} <ArrowUpRight size={13} /></a>}
    </form>
  </div></section>
}
