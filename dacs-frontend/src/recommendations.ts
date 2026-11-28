import { ApiError } from './api'
import type { Page } from './ResultsPages'

export const recommendationTypes = {
  REMOVE_DUPLICATES: 'Точные дубликаты',
  ARCHIVE: 'Архивирование',
  DELETE: 'Кандидаты на устранение',
  REVIEW_SIMILAR_FILES: 'Похожие документы',
  REVIEW_REQUIRED: 'Требуется проверка',
}
export const statusLabels = {
  PENDING: 'Ожидают решения',
  APPROVED: 'Принятые предложения',
  REJECTED: 'Отклонённые',
  POSTPONED: 'Отложенные',
}
export const eligibilityLabels = {
  AVAILABLE: 'Доступно по результатам анализа',
  NEEDS_REVIEW: 'Требуется проверка',
  BLOCKED: 'Заблокировано',
  UNSUPPORTED: 'Не поддерживается источником',
}
export const confidenceLabels = { HIGH: 'высокая', MEDIUM: 'средняя', LOW: 'низкая' }
export const retentionLabels = {
  UNKNOWN: 'Применимая политика не определена',
  NEEDS_SCAN: 'Требуется повторный сбор',
  ACTIVE: 'Действует срок хранения',
  EXPIRED: 'Срок хранения истёк',
}
export const restrictionLabels: Record<string, string> = {
  RETENTION_ACTIVE: 'Действует срок хранения',
  DEPENDENCY: 'Удаление затрагивает связанные документы',
  GRAPH_INCOMPLETE: 'Сведения о зависимостях неполные',
  RECENT_AUDIT_READ: 'Журнал подтверждает недавнее чтение',
  RECENT_FILESYSTEM_ACCESS_HINT: 'Время доступа по метаданным файловой системы. Источник обращения неизвестен',
  RETENTION_UNKNOWN: 'Не определена применимая политика хранения',
  RESCAN_REQUIRED: 'Нужен новый сбор для проверки шаблонов',
  HISTORICAL_RUN: 'Выбран исторический сбор',
  ARCHIVE_RECORD_REQUIRED: 'Нет записи архивной копии этого объекта',
  SOURCE_VERSION_UNVERIFIED: 'Недостаточно сведений о версии исходного объекта',
  VERSIONED_SOURCE: 'Хранилище может сохранять предыдущие версии объекта',
  ARCHIVE_DESTINATION_REQUIRED: 'Не настроен отдельный архивный бакет',
  SOURCE_SCOPE_CHANGED: 'Объект за пределами текущих настроек подключения',
  RETENTION_DATE_UNVERIFIED: 'Дата окончания срока хранения не подтверждена',
  ARCHIVE_COPY_LIMIT: 'Размер превышает предел операции копирования',
  SOURCE_DELETE_UNSUPPORTED: 'Удаление через DACS для этого источника недоступно',
  SOURCE_ARCHIVE_UNSUPPORTED: 'Создание архивной копии недоступно для источника',
}
export const findingLabels = {
  IDENTICAL_CONTENT: 'Идентичное содержимое',
  AUDITED_INACTIVITY: 'Длительное отсутствие чтений по журналу',
  EMPTY_TEMPORARY_FILE: 'Пустой временный файл',
  SMALL_OLD_TEMPORARY_FILE: 'Небольшой временный файл с давней датой изменения',
  SHARED_TEXT_FRAGMENTS: 'Общие фрагменты документов',
  OLD_MODIFICATION: 'Давняя дата изменения',
  OLD_WITH_ROT: 'Давнее изменение и дополнительные признаки устаревания',
  TEMPORARY_WITHOUT_HISTORY: 'Признаки временного назначения',
  RESCAN: 'Сроки хранения требуют уточнения',
  AUDIT_COVERAGE: 'Неполная история обращений',
  COOLING_USAGE: 'Снижение актуальности по истории чтений и метаданным',
}
export const evidenceLabels = { CONFIRMED: 'Подтверждённая находка', PRELIMINARY: 'Предварительные признаки' }
export const checkLabels = {
  VERIFY_RETENTION: 'Проверить сроки хранения',
  VERIFY_DEPENDENCIES: 'Проверить зависимости',
  VERIFY_USAGE: 'Уточнить, используются ли файлы',
  RESCAN_DOCUMENTS: 'Выполнить новый сбор для проверки шаблонов',
}
export const usageLabels: Record<string, string> = {
  RECENT_READ: 'Журнал подтверждает недавнее чтение',
  NO_READS_OVER_UNUSED_WINDOW: 'Подтверждённый период без чтений превышает порог устаревания',
  NO_READS_OVER_COOLING_WINDOW: 'Подтверждённый период без чтений указывает на снижение активности',
  AUDIT_LOG_NOT_PROVIDED: 'Журнал обращений не предоставлен',
  AUDIT_COVERAGE_NOT_DECLARED: 'Период покрытия журнала не указан',
  AUDIT_LOG_UNAVAILABLE: 'Журнал обращений недоступен для чтения',
  AUDIT_EVENTS_INVALID: 'Журнал содержит некорректные события',
  AUDIT_QUALITY_INCOMPLETE: 'Журнал обращений разобран не полностью',
  AUDIT_QUALITY_INVALID: 'Журнал обращений содержит некорректные записи',
  AUDIT_COVERAGE_INVALID: 'Период покрытия журнала некорректен',
  AUDIT_COVERAGE_STALE: 'Период покрытия журнала слишком старый',
  AUDIT_READ_COUNT_MISSING: 'В журнале не указан счётчик чтений',
  AUDIT_READ_OUTSIDE_COVERAGE: 'Время последнего чтения не входит в период аудита',
  AUDIT_READ_STATISTICS_INCONSISTENT: 'Счётчик и время чтений в аудите не согласуются',
  NO_APPLICABLE_USAGE_RULE: 'Для подтверждённого периода правило использования не определено',
  AUDIT_QUALITY_NOT_PROVIDED: 'Качество журнала не указано',
  RECENT_AUDIT_READ: 'Журнал подтверждает недавнее чтение',
  AUDIT_INACTIVITY: 'Период без чтений подтверждён журналом',
  NO_AUDIT: 'Журнал обращений отсутствует',
  UNVERIFIED_AUDIT_COVERAGE: 'Покрытие журнала не подтверждено',
  UNCLASSIFIED_AUDIT_WINDOW: 'Для наблюдаемого периода оценка использования не определена',
}
export const signalLabels: Record<string, string> = {
  NEWER_EXACT_DUPLICATE: 'Есть более свежий точный дубликат',
  NAME_MARKER: 'Маркер в имени',
  FOLDER_MARKER: 'Маркер папки',
  INACTIVE_OWNER: 'Неактивный владелец',
  OLD_MODIFICATION: 'Давнее изменение',
  SMALL_FILE: 'Малый размер',
}

export type RecommendationType = keyof typeof recommendationTypes | 'KEEP'
export type RecommendationStatus = keyof typeof statusLabels
export type SavedStatus = Exclude<RecommendationStatus, 'PENDING'>
export type Eligibility = keyof typeof eligibilityLabels
export type Sort = 'SIGNIFICANCE' | 'SAVINGS'

export type Recommendation = {
  id: string
  type: RecommendationType
  title: string
  explanation: string
  action: string
  objectCount: number
  totalBytes: number | null
  potentialSavingsBytes: number | null
  executableSavingsBytes: number | null
  archiveBytes: number | null
  agingScore: number | null
  scoreRange: { min: number; max: number; scoredObjects: number } | null
  confidence: keyof typeof confidenceLabels
  eligibility: Eligibility
  status: RecommendationStatus
  finding: keyof typeof findingLabels
  evidence: keyof typeof evidenceLabels
  requiredChecks: (keyof typeof checkLabels)[]
  execution: { applicable: boolean; prohibitions: string[]; checks: string[]; unsupported: string[] }
  canApprove: boolean
}

export type RecommendationPage = Page<Recommendation> & {
  summary: {
    potentialSavingsBytes: number | null
    executableSavingsBytes: number | null
    archiveBytes: number | null
    volumeUncertainty: { potentialSavings: number; executableSavings: number; archive: number }
  }
  byStatus: Record<RecommendationStatus, number>
  decisionsWritable: boolean
}

export type RecommendationObject = {
  path: string
  sizeBytes: number | null
  sha256: string | null
  versionTag: string | null
  createdAt: string | null
  modifiedAt: string | null
  agingScore: number | null
  rotScore: number
  usage: {
    basis: string
    lastAuditRead: string | null
    auditCoverageStart: string | null
    auditCoverageEnd: string | null
    inactiveDays: number | null
    reportedLastAccess: string | null
  }
  signals: { rule: string; weight: number }[]
  retentionStatus: keyof typeof retentionLabels
  constraints: {
    templates: { id: string; name: string; retainUntil: string | null; active: boolean }[]
    protectedByRetentionOrDependency: boolean
    graphComplete: boolean
    references: string[]
    referencedBy: string[]
  } | null
  role: 'KEEP' | 'REMOVAL_CANDIDATE' | 'ARCHIVE_CANDIDATE' | 'REVIEW'
  roleReason: string
  eligibility: Eligibility | null
  restrictions: string[]
  archiveId: string | null
  dependencyAnalysis: { linksFound: boolean; coverage: 'SCANNED_CONTENT' | 'LIMITED' | 'UNKNOWN' }
}

export type RecommendationDetail = {
  recommendation: Recommendation
  objects: RecommendationObject[]
  similarities: { firstPath: string; secondPath: string; sharedFragments: number }[]
  basisFingerprint: string
  basisVersion: number
  decision: { status: SavedStatus; comment: string | null; decidedAt: string; postponedUntil: string | null } | null
}

export type DecisionInput = { status: SavedStatus; comment: string | null; postponedUntil: string | null }

export const changedMessage = 'Рекомендация изменилась. Необходимо обновить данные и повторно проверить основания.'

export function displayError(error: unknown, fallback = 'Сервис рекомендаций недоступен. Повторите запрос.') {
  if (error == null) return undefined
  if (error instanceof ApiError) {
    if (error.kind === 'auth') return new ApiError('Для просмотра рекомендаций войдите в DACS.', 'auth')
    if (error.kind === 'network') return new ApiError('Не удалось связаться с DACS. Проверьте соединение и повторите запрос.', 'network')
    if (error.status === 403) return new Error('У вас нет доступа к выбранному сбору или действию.')
    if (error.status === 404) return new Error('Запись больше недоступна. Обновите список или выберите другой сбор.')
    if (error.status === 409) return new Error(changedMessage)
  }
  return new Error(fallback)
}

export const formatNumber = (value: number) => new Intl.NumberFormat('ru', { maximumFractionDigits: 2 }).format(value)
export const formatScore = (value: number | null) => value == null ? 'Не определён' : formatNumber(value)

export function formatBytes(bytes: number | null) {
  if (bytes == null) return 'Не указан'
  const units = ['Б', 'КБ', 'МБ', 'ГБ', 'ТБ', 'ПБ']
  const unit = bytes < 1000 ? 0 : Math.min(Math.floor(Math.log10(bytes) / 3), units.length - 1)
  return formatNumber(bytes / 1000 ** unit) + ' ' + units[unit]
}
