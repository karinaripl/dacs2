import { Children, isValidElement, useEffect, useId, useLayoutEffect, useRef, useState } from 'react'
import type { ReactNode, SelectHTMLAttributes } from 'react'
import { t } from './i18n'
import { Check, ChevronDown } from 'lucide-react'

type Option = { value: string; label: string; disabled: boolean }
function plain(node: ReactNode): string {
  if (node == null || typeof node === 'boolean') return ''
  if (typeof node === 'string' || typeof node === 'number') return String(node)
  if (isValidElement<{ children?: ReactNode }>(node)) return plain(node.props.children)
  return Children.toArray(node).map(plain).join('')
}
function flatten(children: ReactNode): Option[] {
  return Children.toArray(children).flatMap(child => {
    if (!isValidElement<{ value?: string | number; children?: ReactNode; disabled?: boolean }>(child)) return []
    return child.type === 'option' ? [{ value: String(child.props.value ?? plain(child.props.children)), label: plain(child.props.children), disabled: !!child.props.disabled }] : flatten(child.props.children)
  })
}
export function Select(props: SelectHTMLAttributes<HTMLSelectElement>) {
  const native = useRef<HTMLSelectElement>(null)
  const trigger = useRef<HTMLButtonElement>(null)
  const popup = useRef<HTMLDivElement>(null)
  const id = useId()
  const [open, setOpen] = useState(false)
  const [invalid, setInvalid] = useState(false)
  const [active, setActive] = useState(0)
  const [label, setLabel] = useState('')
  const options = flatten(props.children)
  const optionsKey = options.map(option => option.value + ':' + option.label + ':' + option.disabled).join('\n')
  const value = String(props.value ?? props.defaultValue ?? options[0]?.value ?? '')
  const selected = options.find(option => option.value === value)
  const typeAhead = useRef('')
  const typeTime = useRef(0)
  useEffect(() => {
    const fieldLabel = native.current?.closest('label')
    setLabel(props['aria-label'] ?? (fieldLabel ? [...fieldLabel.childNodes].filter(node => node.nodeType === Node.TEXT_NODE).map(node => node.textContent).join('').trim() || fieldLabel.querySelector('.sr-only')?.textContent || '' : ''))
  }, [props['aria-label'], props.children])
  function close() { setOpen(false); trigger.current?.focus({ preventScroll: true }) }
  function choose(index: number) {
    const option = options[index]
    if (!option || option.disabled || !native.current || native.current.matches(':disabled')) return
    setInvalid(false)
    native.current.value = option.value
    native.current.dispatchEvent(new Event('change', { bubbles: true }))
    close()
  }
  function show() {
    if (props.disabled || native.current?.matches(':disabled')) return
    setActive(Math.max(0, options.findIndex(option => option.value === value && !option.disabled))); setOpen(true)
  }
  useLayoutEffect(() => {
    if (!open || !popup.current || !trigger.current) return
    const panel = popup.current
    panel.showPopover()
    const position = () => {
      const rect = trigger.current!.getBoundingClientRect()
      const below = innerHeight - rect.bottom - 12
      const above = rect.top - 12
      const height = Math.min(320, Math.max(below, above))
      panel.style.width = Math.min(Math.max(rect.width, 180), innerWidth - 24) + 'px'
      panel.style.maxHeight = Math.max(80, height) + 'px'
      panel.style.left = Math.max(12, Math.min(rect.left, innerWidth - parseFloat(panel.style.width) - 12)) + 'px'
      panel.style.top = below >= Math.min(240, panel.scrollHeight) || below >= above ? rect.bottom + 6 + 'px' : Math.max(12, rect.top - Math.min(height, panel.scrollHeight) - 6) + 'px'
    }
    position()
    const outside = (event: PointerEvent) => { if (!panel.contains(event.target as Node) && !trigger.current?.contains(event.target as Node)) setOpen(false) }
    const parentDialog = native.current?.closest('dialog')
    const dialogClosed = () => setOpen(false)
    parentDialog?.addEventListener('close', dialogClosed)
    const scroll = (event: Event) => { if (!panel.contains(event.target as Node)) setOpen(false) }
    document.addEventListener('pointerdown', outside); window.addEventListener('resize', position); document.addEventListener('scroll', scroll, true)
    return () => { parentDialog?.removeEventListener('close', dialogClosed); if (panel.matches(':popover-open')) panel.hidePopover(); document.removeEventListener('pointerdown', outside); window.removeEventListener('resize', position); document.removeEventListener('scroll', scroll, true) }
  }, [open, optionsKey])
  useEffect(() => { if (open) popup.current?.querySelector<HTMLElement>(`[data-index="${active}"]`)?.scrollIntoView({ block: 'nearest' }) }, [active, open])
  function keydown(event: React.KeyboardEvent) {
    if (event.key === 'Tab') { setOpen(false); return }
    if (event.key === 'Escape' && open) { event.preventDefault(); event.stopPropagation(); close(); return }
    if (['ArrowDown', 'ArrowUp', 'Home', 'End'].includes(event.key)) {
      event.preventDefault()
      if (!open) { show(); return }
      let index = event.key === 'Home' ? 0 : event.key === 'End' ? options.length - 1 : active + (event.key === 'ArrowDown' ? 1 : -1)
      index = Math.max(0, Math.min(options.length - 1, index))
      const direction = event.key === 'ArrowUp' || event.key === 'End' ? -1 : 1
      while (options[index]?.disabled && index >= 0 && index < options.length) index += direction
      if (options[index]) setActive(index)
    } else if (event.key === 'Enter' || event.key === ' ') {
      event.preventDefault(); if (open) choose(active); else show()
    } else if (event.key.length === 1 && !event.ctrlKey && !event.metaKey) {
      typeAhead.current = Date.now() - typeTime.current > 700 ? event.key : typeAhead.current + event.key; typeTime.current = Date.now()
      const index = options.findIndex(option => !option.disabled && option.label.toLocaleLowerCase().startsWith(typeAhead.current.toLocaleLowerCase()))
      if (!open) show()
      if (index >= 0) setActive(index)
    }
  }
  return <span className="custom-select">
    <select {...props} ref={native} className="native-select" style={{ display: 'none' }} tabIndex={-1} aria-hidden="true" onFocus={() => trigger.current?.focus()} onInvalid={event => { event.preventDefault(); setInvalid(true); trigger.current?.focus() }}>{props.children}</select>
    <button ref={trigger} type="button" className="custom-select-trigger" role="combobox" aria-label={label || selected?.label} aria-expanded={open} aria-controls={id} aria-haspopup="listbox" aria-activedescendant={open ? `${id}-${active}` : undefined} aria-required={props.required} aria-invalid={invalid} disabled={props.disabled} onKeyDown={keydown} onClick={event => { event.preventDefault(); event.stopPropagation(); if (open) close(); else show() }}><span>{selected?.label ?? ''}</span><ChevronDown size={16} /></button>
    {invalid && <span className="custom-select-error" role="alert">{t("Выберите значение")}</span>}
    <div ref={popup} id={id} popover="manual" role="listbox" aria-label={label} className="select-options">
      {options.map((option, index) => <div key={option.value + index} id={`${id}-${index}`} role="option" aria-selected={option.value === value} aria-disabled={option.disabled} data-index={index} className={'select-option' + (index === active ? ' active' : '')} onPointerMove={() => !option.disabled && setActive(index)} onPointerDown={event => event.preventDefault()} onClick={event => { event.preventDefault(); event.stopPropagation(); choose(index) }}><span>{option.label}</span>{option.value === value && <Check size={16} />}</div>)}
    </div>
  </span>
}
