import { DialogClose } from './DialogControls'
import { Select } from './Select'
import { createContext, useContext, useEffect, useRef, useState } from 'react'
import type { ReactNode } from 'react'
import { Settings } from 'lucide-react'
import { version } from '../package.json'
import { t } from './i18n'

type Preferences = { theme: 'light' | 'dark' | 'system'; language: 'ru' | 'en' }
const Context = createContext<{ value: Preferences; update: (patch: Partial<Preferences>) => void } | null>(null)
function read(): Preferences {
  try {
    const saved = JSON.parse(localStorage.getItem('dacs-preferences') ?? '{}')
    return { theme: ['light', 'dark', 'system'].includes(saved.theme) ? saved.theme : 'system', language: saved.language === 'en' ? 'en' : 'ru' }
  } catch { return { theme: 'system', language: 'ru' } }
}
export function PreferencesProvider({ children }: { children: ReactNode }) {
  const [value, setValue] = useState<Preferences>(read)
  document.documentElement.lang = value.language
  const update = (patch: Partial<Preferences>) => setValue(current => {
    const next = { ...current, ...patch }
    try { localStorage.setItem('dacs-preferences', JSON.stringify(next)) } catch { /* Preferences remain available for this session. */ }
    document.documentElement.lang = next.language
    return next
  })
  useEffect(() => {
    const media = matchMedia('(prefers-color-scheme: dark)')
    function apply() { document.documentElement.dataset.theme = value.theme === 'system' ? media.matches ? 'dark' : 'light' : value.theme }
    apply(); media.addEventListener('change', apply)
    document.documentElement.lang = value.language
    return () => media.removeEventListener('change', apply)
  }, [value])
  return <Context.Provider value={{ value, update }}>{children}</Context.Provider>
}
export function usePreferences() { return useContext(Context)! }
export function SettingsButton() {
  const { value, update } = usePreferences()
  const [open, setOpen] = useState(false)
  const dialog = useRef<HTMLDialogElement>(null)
  useEffect(() => { if (open) { dialog.current?.showModal(); dialog.current?.querySelector<HTMLElement>('h2')?.focus() } }, [open])
  return <><button className="icon-button settings-trigger" type="button" title={t('Настройки')} aria-label={t('Настройки')} onClick={() => setOpen(true)}><Settings size={20} /></button>
    {open && <dialog ref={dialog} className="create-dialog settings-dialog" aria-labelledby="settings-title" onCancel={() => setOpen(false)}>
      <div className="dialog-header"><h2 id="settings-title" tabIndex={-1}>{t('Настройки')}</h2><DialogClose onClose={() => setOpen(false)} /></div>
      <div className="settings-fields"><label className="results-field">{t('Тема')}<Select value={value.theme} onChange={event => update({ theme: event.target.value as Preferences['theme'] })}><option value="system">{t('Системная')}</option><option value="light">{t('Светлая')}</option><option value="dark">{t('Тёмная')}</option></Select></label>
      <label className="results-field">{t('Язык')}<Select value={value.language} onChange={event => update({ language: event.target.value as Preferences['language'] })}><option value="ru">Русский</option><option value="en">English</option></Select></label></div>
      <p className="settings-version">{t('Версия системы')} <strong>{version}</strong></p>
      <div className="dialog-actions"><button className="button button-dark" onClick={() => setOpen(false)}>{t('Готово')}</button></div>
    </dialog>}
  </>
}
