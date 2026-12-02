import { ArrowUpRight, Check, LockKeyhole, ScanSearch, ShieldCheck } from 'lucide-react'
import { Brand } from '../components/Brand'
import { config } from '../config'
import { Heading } from './ProductSections'

export function UseCases() {
  const roles = [
    ['01', 'IT-директорам', 'Понять структуру хранилищ и увидеть области для предметного разговора об управлении данными.'],
    ['02', 'Системным администраторам', 'Разобраться в источниках, метаданных, истории и связях между документами.'],
    ['03', 'Управлению данными', 'Сопоставить актуальность, избыточность и контекст хранения.'],
    ['04', 'Информационной безопасности', 'Выделять чувствительные данные и проверять доказательства находок.'],
    ['05', 'Руководителям подразделений', 'Понимать, какие документы требуют внимания команды и почему.'],
  ]
  return <section className="section roles-section"><div className="section-shell roles-shell"><div><Heading label="ДЛЯ КОМАНД, ОТВЕЧАЮЩИХ ЗА ДАННЫЕ" title={<>Одна аналитика.<br /><em>Разные решения.</em></>} copy="DACS помогает ролям говорить об одном хранилище на понятном им языке." /><div className="roles-footnote"><span><Check size={14} /></span> Подходит организациям со сложным составом корпоративных хранилищ</div></div><div className="role-list">{roles.map(([number, role, text]) => <article key={number}><span>{number}</span><div><h3>{role}</h3><p>{text}</p></div><ArrowUpRight size={16} /></article>)}</div></div></section>
}

export function SourcesSecurity() {
  return <section className="section security-section" id="security"><div className="section-shell security-shell"><div className="security-copy"><div className="section-kicker"><span /> КОНТРОЛЬ И ДОКАЗАТЕЛЬНОСТЬ</div><h2>Контекст важнее<br /><em>быстрого вывода.</em></h2><p>Анализ показывает основания и ограничения. Действия над документами требуют проверки и решения со стороны ответственного человека.</p><div className="security-points"><div><ShieldCheck size={17} /><span><b>Контроль действий</b><small>DACS не удаляет документы автономно.</small></span></div><div><ScanSearch size={17} /><span><b>Ограничения видимы</b><small>Неполный журнал не означает отсутствие использования.</small></span></div><div><LockKeyhole size={17} /><span><b>Без неподтверждённых заявлений</b><small>Не заявляем сертификаты и соответствие без оснований.</small></span></div></div></div><div className="source-card"><div className="source-card-head"><span>ИСТОЧНИКИ ДАННЫХ</span><span className="source-status"><i /> подтверждено кодом</span></div><div className="source-row"><span className="source-symbol">▤</span><span><b>Файловое хранилище</b><small>Сбор структуры и метаданных файлов</small></span><Check size={16} /></div><div className="source-row"><span className="source-symbol s3-symbol">S3</span><span><b>S3 / MinIO</b><small>Объекты, версии и доступная история аудита</small></span><Check size={16} /></div><div className="source-future"><span>Исследуются далее</span><i>Другие корпоративные источники — по мере развития продукта</i></div><div className="source-security"><span><LockKeyhole size={15} /> Развёртывание и языковая модель</span><p>Поддержка локального развёртывания и локальной модели зависит от конфигурации конкретной среды. Публичная демонстрация с ними не связана.</p></div></div></div></section>
}

export function Footer() {
  return <footer className="site-footer"><div className="section-shell footer-inner"><div className="footer-brand"><Brand inverse /><p>От разрозненных корпоративных данных —<br />к пониманию их ценности.</p><small>Продукт на стадии пилотного развития</small></div><div className="footer-nav"><span>РАЗДЕЛЫ</span><a href="#product">Продукт</a><a href="#capabilities">Возможности</a><a href="#how">Как это работает</a><a href="#agent">AI-агент</a></div><div className="footer-nav"><span>ССЫЛКИ</span><a href="https://github.com/karinaripl/dacs2" target="_blank" rel="noreferrer">GitHub <ArrowUpRight size={13} /></a>{config.contactEmail ? <a href={`mailto:${config.contactEmail}`}>{config.contactEmail}</a> : <small>Контакт не настроен</small>}</div><div className="footer-bottom"><span>© DACS · Продукт развивается в пилотном формате</span><a href="#top">Наверх <ArrowUpRight size={13} /></a></div></div></footer>
}
