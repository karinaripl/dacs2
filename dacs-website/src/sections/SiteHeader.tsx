import { useState } from 'react'
import { ArrowRight, ArrowUpRight, Menu, X } from 'lucide-react'
import { Brand } from '../components/Brand'
import { config } from '../config'

const navItems = [['#product', 'Продукт'], ['#capabilities', 'Возможности'], ['#how', 'Как это работает'], ['#agent', 'AI-агент'], ['#security', 'Безопасность']]

export function Header({ onLogin }: { onLogin: () => void }) {
  const [open, setOpen] = useState(false)
  return <header className="site-header"><div className="header-inner"><Brand /><nav className={open ? 'main-links nav-open' : 'main-links'} aria-label="Основная навигация">{navItems.map(([href, label]) => <a key={href} href={href} onClick={() => setOpen(false)}>{label}</a>)}</nav><div className="header-actions"><a className="header-demo" href="#pilot">Запросить демонстрацию <ArrowUpRight size={14} /></a>{config.appUrl ? <a className="header-login" href={config.appUrl}>Войти в систему <ArrowRight size={14} /></a> : <button className="header-login" onClick={onLogin}>Войти в систему <ArrowRight size={14} /></button>}<button className="mobile-toggle" onClick={() => setOpen(!open)} aria-label={open ? 'Закрыть меню' : 'Открыть меню'} aria-expanded={open}>{open ? <X size={20} /> : <Menu size={20} />}</button></div></div></header>
}
