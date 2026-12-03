import { useState } from 'react'
import { requestJson } from './api'
import { t } from './i18n'
import { PolicyEventEvidence } from './retention'
import type { EventEvidence, RetentionPolicy } from './retention'

type RowStatus = 'READY' | 'READY_WITHOUT_YEAR' | 'MISSING' | 'CONFLICT' | 'PRESERVED'
type Preview = {
  policy: RetentionPolicy
  rows: { path: string; year: number | null; minimumUntil: string | null; status: RowStatus; evidence?: EventEvidence }[]
  ready: number
  token: string
}

export function RetentionBatchForm({ implId, runId, policyId, selected, visiblePaths, onSelect, onSaved }: {
  implId: string; runId: string; policyId: string; selected: string[]; visiblePaths: string[]
  onSelect: (paths: string[]) => void; onSaved: () => void
}) {
  const [commonYear, setCommonYear] = useState('')
  const [confirmMissing, setConfirmMissing] = useState(false)
  const [preview, setPreview] = useState<{ key: string; value: Preview }>()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [updated, setUpdated] = useState<number>()
  const request = { runId, policyId, paths: selected, commonYear: commonYear ? Number(commonYear) : null, confirmMissing }
  const key = JSON.stringify(request)
  const current = preview?.key === key ? preview.value : undefined
  const base = '/api/documents/' + encodeURIComponent(implId) + '/retention-batch/'
  const labels = {
    READY: t('Готово к подтверждению'), MISSING: t('Требуется год события'),
    READY_WITHOUT_YEAR: t('Подтвердится только применимость. Срок останется неизвестным.'),
    CONFLICT: t('Конфликт. Уточните год в карточке документа.'),
    PRESERVED: t('Ранее подтверждено. Значение сохранено.'),
  }

  async function submit(confirm: boolean) {
    setBusy(true)
    setError('')
    setUpdated(undefined)
    try {
      const options = { method: 'POST', body: JSON.stringify({ ...request, token: confirm ? current?.token : undefined }) }
      if (confirm) {
        const result = await requestJson<{ updated: number }>(base + 'confirm', options)
        setUpdated(result.updated)
        setPreview(undefined)
        onSelect([])
        onSaved()
      } else {
        setPreview({ key, value: await requestJson<Preview>(base + 'preview', options) })
      }
    } catch (failure) {
      setPreview(undefined)
      setError(failure instanceof Error ? failure.message : String(failure))
    } finally { setBusy(false) }
  }

  return <section className="info-rule">
    <h3>{t('Массовое подтверждение политики')}</h3>
    <div className="result-actions">
      <button type="button" className="button button-light" disabled={busy || !visiblePaths.length}
        onClick={() => onSelect([...new Set([...selected, ...visiblePaths])].slice(0, 100))}>{t('Выбрать документы на странице')}</button>
      <button type="button" className="button button-light" disabled={busy || !selected.length}
        onClick={() => onSelect([])}>{t('Снять выбор')}</button>
      <span>{t('Выбрано документов')} {selected.length} / 100</span>
    </div>
    <form className="result-actions" onSubmit={event => { event.preventDefault(); void submit(false) }}>
      <label className="results-field">{t('Общий год группы')}<input type="number" value={commonYear}
        min={1} max={new Date().getFullYear()} disabled={busy} onChange={event => setCommonYear(event.target.value)} />
      </label>
      <label><input type="checkbox" checked={confirmMissing} disabled={busy || Boolean(commonYear)}
        onChange={event => setConfirmMissing(event.target.checked)} />{' '}{t('Подтвердить применимость для документов без года')}</label>
      <button type="submit" className="button button-light" disabled={busy || !selected.length}>{t('Предпросмотр подтверждения')}</button>
    </form>
    <p>{t('Если общий год не задан, используются индивидуально предложенные годы.')}</p>
    {current && <div className="info-rule">
      <strong>{current.policy.category} · {t('Выбрано документов')} {current.rows.length} · {t('Готово к подтверждению')} {current.ready}</strong>
      <span>{current.policy.startEvent}</span>
      <ul>{current.rows.map(row => <li key={row.path}>
        <span>{row.path} · {labels[row.status]}{row.year != null && ' · ' + row.year}
          {row.minimumUntil && ' → ' + row.minimumUntil}</span>
        <PolicyEventEvidence evidence={row.evidence} confirmedYear={row.status === 'PRESERVED' ? row.year : null} />
      </li>)}</ul>
      <button type="button" className="button button-dark" disabled={busy || !current.ready}
        onClick={() => void submit(true)}>{t('Подтвердить готовые документы')}</button>
    </div>}
    {updated != null && <p role="status">{t('Подтверждено документов')} {updated}</p>}
    {error && <p role="alert">{error}</p>}
  </section>
}
