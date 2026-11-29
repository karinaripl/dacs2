import { useEffect, useId, useLayoutEffect, useRef, useState } from 'react'
import { createPortal } from 'react-dom'

type Hint = { control: HTMLElement; text: string }

// Delegation also covers controls rendered later, inside dialogs and popovers.
export function ActionTooltip() {
  const id = useId()
  const tooltip = useRef<HTMLDivElement>(null)
  const [hint, setHint] = useState<Hint | null>(null)
  useEffect(() => {
    let timer: ReturnType<typeof setTimeout> | undefined
    let control: HTMLElement | null = null
    let restoreTitle: (() => void) | undefined
    function hide() {
      clearTimeout(timer)
      control = null
      restoreTitle?.(); restoreTitle = undefined
      setHint(null)
    }
    function find(target: EventTarget | null) {
      if (!(target instanceof Element)) return null
      const element = target.closest<HTMLElement>('button, a[href], [role="button"]')
      if (!element || element.matches('.sidebar-scrim, .chat-history-backdrop')) return null
      const text = element.dataset.tooltip || element.getAttribute('aria-label') || element.getAttribute('title')
      return text?.trim() ? { control: element, text: text.trim() } : null
    }
    function show(next: Hint | null) {
      if ((next?.control ?? null) === control) return
      hide()
      if (!next) return
      control = next.control
      // Prevent a second, browser-native tooltip appearing over the same action.
      const title = control.getAttribute('title')
      if (title) {
        control.removeAttribute('title')
        restoreTitle = () => { if (!next.control.hasAttribute('title')) next.control.setAttribute('title', title) }
      }
      timer = setTimeout(() => {
        if (next.control.isConnected && !next.control.closest('[inert], [hidden]')) setHint(next)
      }, 240)
    }
    function over(event: PointerEvent) { if (event.pointerType !== 'touch') show(find(event.target)) }
    function out(event: PointerEvent) { if ((find(event.relatedTarget)?.control ?? null) !== control) hide() }
    function focus(event: FocusEvent) {
      const next = find(event.target)
      if (next?.control.matches(':focus-visible')) show(next)
    }
    function key(event: KeyboardEvent) { if (event.key === 'Escape' || event.key === 'Tab') hide() }
    document.addEventListener('pointerover', over, true)
    document.addEventListener('pointermove', over, true)
    document.addEventListener('pointerout', out, true)
    document.addEventListener('focusin', focus, true)
    document.addEventListener('focusout', hide, true)
    document.addEventListener('pointerdown', hide, true)
    document.addEventListener('click', hide, true)
    document.addEventListener('keydown', key, true)
    document.addEventListener('scroll', hide, true)
    window.addEventListener('resize', hide)
    window.addEventListener('popstate', hide)
    window.addEventListener('blur', hide)
    return () => {
      clearTimeout(timer); restoreTitle?.()
      document.removeEventListener('pointerover', over, true)
      document.removeEventListener('pointermove', over, true)
      document.removeEventListener('pointerout', out, true)
      document.removeEventListener('focusin', focus, true)
      document.removeEventListener('focusout', hide, true)
      document.removeEventListener('pointerdown', hide, true)
      document.removeEventListener('click', hide, true)
      document.removeEventListener('keydown', key, true)
      document.removeEventListener('scroll', hide, true)
      window.removeEventListener('resize', hide)
      window.removeEventListener('popstate', hide)
      window.removeEventListener('blur', hide)
    }
  }, [])
  useLayoutEffect(() => {
    const element = tooltip.current
    if (!element || !hint) return
    const bounds = hint.control.getBoundingClientRect()
    const width = element.offsetWidth, height = element.offsetHeight
    element.style.left = Math.max(8, Math.min(bounds.left + (bounds.width - width) / 2, window.innerWidth - width - 8)) + 'px'
    element.style.top = Math.max(8, bounds.bottom + height + 16 <= window.innerHeight ? bounds.bottom + 8 : bounds.top - height - 8) + 'px'
    const description = hint.control.getAttribute('aria-describedby')?.split(/\s+/).filter(Boolean) ?? []
    hint.control.setAttribute('aria-describedby', [...description, id].join(' '))
    const removal = new MutationObserver(() => { if (!hint.control.isConnected) setHint(null) })
    removal.observe(document.body, { childList: true, subtree: true })
    return () => {
      removal.disconnect()
      const remaining = hint.control.getAttribute('aria-describedby')?.split(/\s+/).filter(value => value && value !== id) ?? []
      if (remaining.length) hint.control.setAttribute('aria-describedby', remaining.join(' '))
      else hint.control.removeAttribute('aria-describedby')
    }
  }, [hint, id])
  return hint ? createPortal(<div ref={tooltip} id={id} className="action-tooltip" role="tooltip">{hint.text}</div>,
    hint.control.closest('dialog, [popover]') ?? document.body) : null
}
