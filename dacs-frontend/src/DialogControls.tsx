import { useEffect, useRef, useState } from 'react'
import { Check, Copy, X } from 'lucide-react'
import { t } from './i18n'
import { useNotify } from './Notifications'

export function DialogClose({ onClose, disabled = false }: { onClose: () => void; disabled?: boolean }) {
  return <button type="button" className="icon-button dialog-close" aria-label={t('Закрыть')} title={t('Закрыть')} disabled={disabled} onClick={onClose}><X size={18} /></button>
}

export function CopyCode({ value, label, success }: { value: string; label: string; success: string }) {
  const notify = useNotify()
  const [copied, setCopied] = useState(false)
  const timer = useRef<ReturnType<typeof setTimeout>>(undefined)
  useEffect(() => () => clearTimeout(timer.current), [])
  async function copy() {
    try {
      await navigator.clipboard.writeText(value)
      setCopied(true)
      clearTimeout(timer.current)
      timer.current = setTimeout(() => setCopied(false), 1800)
      notify(success)
    } catch {
      notify(t('Не удалось скопировать. Выделите текст и скопируйте вручную.'), 'error')
    }
  }
  return <div className="config-code"><pre className="detail-config"><code>{value}</code></pre><button type="button" className="icon-button" aria-label={copied ? t('Скопировано') : label} title={copied ? t('Скопировано') : label} onClick={() => void copy()}>{copied ? <Check size={16} /> : <Copy size={16} />}</button></div>
}
