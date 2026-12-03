import { locale, t } from './i18n'

export type RetentionPolicy = {
  id: string
  category: string
  legalBasis: string
  sourceUrl: string
  minimumYears: number
  startEvent: string
  applicability: string
  verifiedOn: string
}

export type RetentionMatch = {
  id: string
  name: string
  retainUntil: string | null
  active: boolean
  policy?: RetentionPolicy | null
  policyState?: 'SUGGESTED' | 'EVENT_YEAR_REQUIRED' | 'ACTIVE' | 'MINIMUM_EXPIRED' | null
  eventYear?: number | null
  categoryPending?: boolean
  calculation?: { eventYear: number; source: string; startDate: string; minimumUntil: string; minimumYears: number } | null
  eventEvidence?: EventEvidence | null
}

export type EventEvidence = {
  status: 'MISSING' | 'PROPOSED' | 'CONFLICT'
  contentYears: number[]
  filenameYears: number[]
  preview?: RetentionMatch['calculation']
}

export function PolicyEventEvidence({ evidence, confirmedYear }: { evidence?: EventEvidence | null; confirmedYear?: number | null }) {
  if (!evidence || evidence.contentYears.length === 0 && evidence.filenameYears.length === 0) return null
  return <div className="info-rule">
    {evidence.status === 'CONFLICT' && <strong>{t('Противоречивые годы. Требуется отдельная проверка.')}</strong>}
    {evidence.contentYears.length > 0 && <span>{t('Годы из обозначения события в содержимом')} · {evidence.contentYears.join(', ')}</span>}
    {evidence.filenameYears.length > 0 && <span>{t('Дополнительный признак из имени файла')} · {evidence.filenameYears.join(', ')}</span>}
    {evidence.preview && confirmedYear !== evidence.preview.eventYear && <span>{t('Предложенный год')} {evidence.preview.eventYear} · {t('Предварительный расчёт')}
      {' '}{evidence.preview.startDate} → {evidence.preview.minimumUntil} · {t('Требуется подтверждение')}</span>}
  </div>
}

export function retentionLabel(rule: RetentionMatch) {
  if (rule.categoryPending) return t('Подтвердите категорию для расчёта срока')
  switch (rule.policyState) {
    case 'SUGGESTED': return t('Уточните назначение и применимость')
    case 'EVENT_YEAR_REQUIRED': return t('Укажите год события')
    case 'ACTIVE': return t('Действует нормативный минимум')
    case 'MINIMUM_EXPIRED': return t('Минимальный срок истёк. Проверьте остальные ограничения.')
    default: return rule.retainUntil
      ? rule.active ? t('Действует срок хранения') : t('Срок хранения истёк')
      : t('дата окончания хранения не определена')
  }
}

export function PolicyDetails({ policy }: { policy: RetentionPolicy }) {
  return <div className="info-rule">
    <span>{policy.legalBasis} · {t('Минимум, лет')} {policy.minimumYears}</span>
    <span>{t('Событие для отсчёта')} · {policy.startEvent}</span>
    <span>{policy.applicability}</span>
    <span>{t('Источник проверен')} {policy.verifiedOn} · <a href={policy.sourceUrl} target="_blank" rel="noreferrer">{t('Официальный источник')}</a></span>
  </div>
}

export function PolicyCalculation({ rule }: { rule: RetentionMatch }) {
  const c = rule.calculation
  if (!rule.policy) return null
  const calendar = new Intl.DateTimeFormat(locale(), { day: '2-digit', month: '2-digit', year: 'numeric', timeZone: 'UTC' })
  return <div className="info-rule">
    {c ? <>
      <span>{rule.policy.startEvent} · <strong>{c.eventYear}</strong> · {t('Введён пользователем при подтверждении политики')}</span>
      <span>{t('Начало отсчёта')} · <strong>{calendar.format(new Date(c.startDate))}</strong></span>
      <span>{t('Граница нормативного минимума')} · <strong>{calendar.format(new Date(c.minimumUntil))}</strong></span>
      <span>{t('К началу года, следующего за годом события, прибавляются полные календарные годы')} ({c.minimumYears}).</span>
    </> : <span>{t('Срок невозможно рассчитать без подтверждённого года события.')}</span>}
    <span>{c && rule.active ? t('Удаление ограничено действующим нормативным минимумом.')
      : t('Перед удалением требуется проверка срока и применимости политики.')}</span>
    <PolicyEventEvidence evidence={rule.eventEvidence} confirmedYear={rule.eventYear} />
  </div>
}
