import { t } from './i18n'
import { createContext, useCallback, useContext, useEffect, useRef, useState } from 'react'
import { useLocation } from 'react-router-dom'
import type { ReactNode } from 'react'
import { Check, AlertCircle, Info, X } from 'lucide-react'

type Tone = 'success' | 'error' | 'info' | 'warning'
type Notify = (message: string, tone?: Tone) => void
type Notification = { id: number; message: string; tone: Tone }
const Context = createContext<Notify | null>(null)

export function useNotify(): Notify {
  const notify = useContext(Context)
  if (!notify) throw new Error('Notification provider is missing')
  return notify
}

export function NotificationProvider({ children }: { children: ReactNode }) {
  const location = useLocation()
  const section = location.pathname + ':' + (new URLSearchParams(location.search).get('view') ?? 'overview')
  const scope = useRef({ section, epoch: 0 })
  if (scope.current.section !== section) scope.current = { section, epoch: scope.current.epoch + 1 }
  const epoch = scope.current.epoch
  const [items, setItems] = useState<Notification[]>([])
  const sequence = useRef(0)
  const timers = useRef(new Map<number, ReturnType<typeof setTimeout>>())
  const viewport = useRef<HTMLDivElement>(null)
  const dismiss = useCallback((id: number) => {
    clearTimeout(timers.current.get(id))
    timers.current.delete(id)
    setItems(current => current.filter(item => item.id !== id))
  }, [])
  const notify = useCallback<Notify>((message, tone = 'success') => {
    if (scope.current.epoch !== epoch) return
    const id = ++sequence.current
    setItems(current => [...current.slice(-2), { id, message, tone }])
    timers.current.set(id, setTimeout(() => dismiss(id), tone === 'error' || tone === 'warning' ? 4500 : 2600))
  }, [dismiss, epoch])
  useEffect(() => {
    const element = viewport.current
    if (!element || typeof element.showPopover !== 'function') return
    if (items.length) { if (!element.matches(':popover-open')) element.showPopover?.() }
    else if (element.matches(':popover-open')) element.hidePopover?.()
  }, [items])
  useEffect(() => {
    timers.current.forEach(clearTimeout); timers.current.clear(); setItems([])
  }, [section])
  useEffect(() => () => { timers.current.forEach(clearTimeout) }, [])
  return <Context.Provider value={notify}>
    {children}
    <div className="notification-viewport" popover="manual" ref={viewport} aria-label={t("Уведомления")}>
      {items.map(item => <div className={'notification notification-' + item.tone} key={item.id}
        role={item.tone === 'error' ? 'alert' : 'status'}>
        {item.tone === 'success' ? <Check size={19} /> : item.tone === 'info' ? <Info size={19} /> : <AlertCircle size={19} />}
        <span>{item.message}</span>
        <button aria-label={t("Закрыть уведомление")} onClick={() => dismiss(item.id)}><X size={16} /></button>
      </div>)}
    </div>
  </Context.Provider>
}
