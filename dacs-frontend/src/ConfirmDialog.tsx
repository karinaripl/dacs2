import { DialogClose } from './DialogControls'
import { t } from './i18n'
import { createContext, useCallback, useContext, useEffect, useRef, useState } from 'react'
import type { ReactNode } from 'react'

type Confirm = (message: string, action?: string) => Promise<boolean>
const Context = createContext<Confirm | null>(null)

export function useConfirm(): Confirm {
  const confirm = useContext(Context)
  if (!confirm) throw new Error('Confirmation provider is missing')
  return confirm
}

export function ConfirmationProvider({ children }: { children: ReactNode }) {
  const [pending, setPending] = useState<{ message: string; action: string } | null>(null)
  const resolve = useRef<((value: boolean) => void) | null>(null)
  const dialog = useRef<HTMLDialogElement>(null)
  const confirm = useCallback<Confirm>((message, action = t("Подтвердить")) => {
    resolve.current?.(false)
    return new Promise<boolean>(done => {
      resolve.current = done
      setPending({ message, action })
    })
  }, [])
  function finish(value: boolean) {
    resolve.current?.(value)
    resolve.current = null
    dialog.current?.close()
    setPending(null)
  }
  useEffect(() => {
    if (pending) dialog.current?.showModal()
  }, [pending])
  useEffect(() => () => { resolve.current?.(false) }, [])
  return <Context.Provider value={confirm}>
    {children}
    {pending && <dialog ref={dialog} className="create-dialog confirm-dialog" aria-labelledby="confirm-title"
      onCancel={event => { event.preventDefault(); finish(false) }}>
      <div className="dialog-header"><h2 id="confirm-title">{pending.action === t("Удалить") ? t("Подтвердите удаление") : t("Подтвердите действие")}</h2><DialogClose onClose={() => finish(false)} /></div>
      <p className="confirm-message">{pending.message}</p>
      <div className="dialog-actions">
        <button className="button button-light" autoFocus onClick={() => finish(false)}>{t("Отмена")}</button>
        <button className={'button ' + (pending.action === t("Удалить") ? 'button-danger' : 'button-dark')}
          onClick={() => finish(true)}>{pending.action}</button>
      </div>
    </dialog>}
  </Context.Provider>
}
