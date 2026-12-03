import { t } from './i18n'

export type PiiFinding = {
  categories?: string[]
  confirmedCategories?: string[] | null
  reviewCategories?: string[] | null
  scanComplete?: boolean | null
}

export function piiStatusLabel(status?: string | null) {
  return ({
    DETECTED: t('Обнаружены'), REVIEW_REQUIRED: t('Требуют проверки'),
    NOT_DETECTED: t('Совпадений не найдено'), PARTIAL: t('Проверены частично'),
    UNSUPPORTED: t('Формат не поддерживается'), ERROR: t('Ошибка проверки'),
    NOT_SCANNED: t('Проверка не проводилась'),
  } as Record<string, string>)[status ?? 'NOT_SCANNED'] ?? status
}

function categoriesText(categories: string[]) {
  const labels: Record<string, string> = {
    EMAIL: t('Электронная почта'), PHONE_RU: t('Телефон'), PASSPORT_RU: t('Паспорт'),
    INN_12: t('ИНН'), SNILS: t('СНИЛС'),
  }
  return categories.map(category => labels[category] ?? category).join(', ')
}

export function PiiCategoryFindings({ categories, confirmedCategories, reviewCategories, scanComplete }: PiiFinding) {
  return <>
    {confirmedCategories?.length ? <p>{t('Обнаружены')} · {categoriesText(confirmedCategories)}</p> : null}
    {reviewCategories?.length ? <p>{t('Требуют проверки')} · {categoriesText(reviewCategories)}</p> : null}
    {confirmedCategories == null && reviewCategories == null && categories?.length ? <p>{categoriesText(categories)}</p> : null}
    {scanComplete === false && Boolean(categories?.length) && <p>{t('Проверена часть содержимого')}</p>}
  </>
}
