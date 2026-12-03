import { t } from './i18n'

export type Category = 'CONTRACT' | 'ACT' | 'QUESTIONNAIRE' | 'ORDER' | 'ACCOUNTING'
export type Classification = {
  category: Category | null
  state: 'SUGGESTED' | 'CONFIRMED' | 'UNKNOWN'
  evidence: { category: Category; filename: boolean; path?: boolean; content: boolean }[]
}

export function classificationEvidence(evidence: Classification['evidence'][number]) {
  return [evidence.filename && t('Имя файла'), evidence.path && t('Путь'), evidence.content && t('Содержимое')]
    .filter(Boolean).join(', ')
}

export const documentCategories: Record<Category, string> = {
  get CONTRACT() { return t('Договор') },
  get ACT() { return t('Акт') },
  get QUESTIONNAIRE() { return t('Анкета') },
  get ORDER() { return t('Приказ') },
  get ACCOUNTING() { return t('Учётная документация') },
}

export function classificationLabel(classification?: Classification) {
  if (!classification?.category) return t('Категория не определена')
  const state = classification.state === 'CONFIRMED' ? t('Подтверждена') : t('Предполагается')
  return documentCategories[classification.category] + ' · ' + state
}
