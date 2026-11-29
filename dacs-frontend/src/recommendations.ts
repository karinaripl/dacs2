import { t, locale } from './i18n'
import { ApiError } from './api'
import type { Page } from './ResultsPages'

export const recommendationTypes = {
  get REMOVE_DUPLICATES() { return t("Точные дубликаты") },
  get ARCHIVE() { return t("Архивирование") },
  get DELETE() { return t("Кандидаты на устранение") },
  get REVIEW_SIMILAR_FILES() { return t("Похожие документы") },
  get REVIEW_REQUIRED() { return t("Требуется проверка") },
}
export const statusLabels = {
  get PENDING() { return t("Ожидают решения") },
  get APPROVED() { return t("Принятые предложения") },
  get REJECTED() { return t("Отклонённые") },
  get POSTPONED() { return t("Отложенные") },
}
export const eligibilityLabels = {
  get AVAILABLE() { return t("Доступно по результатам анализа") },
  get NEEDS_REVIEW() { return t("Требуется проверка") },
  get BLOCKED() { return t("Заблокировано") },
  get UNSUPPORTED() { return t("Не поддерживается источником") },
}
export const confidenceLabels = { get HIGH() { return t("высокая") }, get MEDIUM() { return t("средняя") }, get LOW() { return t("низкая") } }
export const retentionLabels = {
  get UNKNOWN() { return t("Применимая политика не определена") },
  get NEEDS_SCAN() { return t("Требуется повторный сбор") },
  get ACTIVE() { return t("Действует срок хранения") },
  get EXPIRED() { return t("Срок хранения истёк") },
}
export const restrictionLabels: Record<string, string> = {
  get RETENTION_ACTIVE() { return t("Действует срок хранения") },
  get DEPENDENCY() { return t("Удаление затрагивает связанные документы") },
  get GRAPH_INCOMPLETE() { return t("Сведения о зависимостях неполные") },
  get RECENT_AUDIT_READ() { return t("Журнал подтверждает недавнее чтение") },
  get SYNTHETIC_AUDIT() { return t("Демонстрационный журнал не допускает исполнение рекомендации") },
  get RECENT_FILESYSTEM_ACCESS_HINT() { return t("Время доступа по метаданным файловой системы. Источник обращения неизвестен") },
  get RETENTION_UNKNOWN() { return t("Не определена применимая политика хранения") },
  get RESCAN_REQUIRED() { return t("Нужен новый сбор для проверки шаблонов") },
  get HISTORICAL_RUN() { return t("Выбран исторический сбор") },
  get ARCHIVE_RECORD_REQUIRED() { return t("Нет записи архивной копии этого объекта") },
  get SOURCE_VERSION_UNVERIFIED() { return t("Недостаточно сведений о версии исходного объекта") },
  get VERSIONED_SOURCE() { return t("Хранилище может сохранять предыдущие версии объекта") },
  get ARCHIVE_DESTINATION_REQUIRED() { return t("Не настроен отдельный архивный бакет") },
  get SOURCE_SCOPE_CHANGED() { return t("Объект за пределами текущих настроек подключения") },
  get RETENTION_DATE_UNVERIFIED() { return t("Дата окончания срока хранения не подтверждена") },
  get ARCHIVE_COPY_LIMIT() { return t("Размер превышает предел операции копирования") },
  get SOURCE_DELETE_UNSUPPORTED() { return t("Удаление через DACS для этого источника недоступно") },
  get SOURCE_ARCHIVE_UNSUPPORTED() { return t("Создание архивной копии недоступно для источника") },
}
export const findingLabels = {
  get IDENTICAL_CONTENT() { return t("Идентичное содержимое") },
  get AUDITED_INACTIVITY() { return t("Длительное отсутствие чтений по журналу") },
  get EMPTY_TEMPORARY_FILE() { return t("Пустой временный файл") },
  get SMALL_OLD_TEMPORARY_FILE() { return t("Небольшой временный файл с давней датой изменения") },
  get SHARED_TEXT_FRAGMENTS() { return t("Общие фрагменты документов") },
  get OLD_MODIFICATION() { return t("Давняя дата изменения") },
  get OLD_WITH_ROT() { return t("Давнее изменение и дополнительные признаки устаревания") },
  get TEMPORARY_WITHOUT_HISTORY() { return t("Признаки временного назначения") },
  get RESCAN() { return t("Сроки хранения требуют уточнения") },
  get AUDIT_COVERAGE() { return t("Неполная история обращений") },
  get COOLING_USAGE() { return t("Снижение актуальности по истории чтений и метаданным") },
}
export const evidenceLabels = { get CONFIRMED() { return t("Подтверждённая находка") }, get PRELIMINARY() { return t("Предварительные признаки") } }
export const checkLabels = {
  get VERIFY_RETENTION() { return t("Проверить сроки хранения") },
  get VERIFY_DEPENDENCIES() { return t("Проверить зависимости") },
  get VERIFY_USAGE() { return t("Уточнить, используются ли файлы") },
  get RESCAN_DOCUMENTS() { return t("Выполнить новый сбор для проверки шаблонов") },
}
export const usageLabels: Record<string, string> = {
  get AUDIT_PARTIAL_HISTORY() { return t("Источник предоставил только часть истории обращений") },
  get AUDIT_SYNTHETIC_NOT_ENABLED() { return t("Демонстрационный журнал не включён для подключения") },
  get AUDIT_SYNTHETIC_NOT_VALIDATED() { return t("Не удалось проверить демонстрационный журнал") },
  get RECENT_READ() { return t("Журнал подтверждает недавнее чтение") },
  get NO_READS_OVER_UNUSED_WINDOW() { return t("Подтверждённый период без чтений превышает порог устаревания") },
  get NO_READS_OVER_COOLING_WINDOW() { return t("Подтверждённый период без чтений указывает на снижение активности") },
  get AUDIT_LOG_NOT_PROVIDED() { return t("Журнал обращений не предоставлен") },
  get AUDIT_COVERAGE_NOT_DECLARED() { return t("Период покрытия журнала не указан") },
  get AUDIT_LOG_UNAVAILABLE() { return t("Журнал обращений недоступен для чтения") },
  get AUDIT_EVENTS_INVALID() { return t("Журнал содержит некорректные события") },
  get AUDIT_QUALITY_INCOMPLETE() { return t("Журнал обращений разобран не полностью") },
  get AUDIT_QUALITY_INVALID() { return t("Журнал обращений содержит некорректные записи") },
  get AUDIT_COVERAGE_INVALID() { return t("Период покрытия журнала некорректен") },
  get AUDIT_COVERAGE_STALE() { return t("Период покрытия журнала слишком старый") },
  get AUDIT_READ_COUNT_MISSING() { return t("В журнале не указан счётчик чтений") },
  get AUDIT_READ_OUTSIDE_COVERAGE() { return t("Время последнего чтения не входит в период аудита") },
  get AUDIT_READ_STATISTICS_INCONSISTENT() { return t("Счётчик и время чтений в аудите не согласуются") },
  get NO_APPLICABLE_USAGE_RULE() { return t("Для подтверждённого периода правило использования не определено") },
  get AUDIT_QUALITY_NOT_PROVIDED() { return t("Качество журнала не указано") },
  get RECENT_AUDIT_READ() { return t("Журнал подтверждает недавнее чтение") },
  get AUDIT_INACTIVITY() { return t("Период без чтений подтверждён журналом") },
  get NO_AUDIT() { return t("Журнал обращений отсутствует") },
  get UNVERIFIED_AUDIT_COVERAGE() { return t("Покрытие журнала не подтверждено") },
  get UNCLASSIFIED_AUDIT_WINDOW() { return t("Для наблюдаемого периода оценка использования не определена") },
}
export const signalLabels: Record<string, string> = {
  get NEWER_EXACT_DUPLICATE() { return t("Есть более свежий точный дубликат") },
  get NAME_MARKER() { return t("Маркер в имени") },
  get FOLDER_MARKER() { return t("Маркер папки") },
  get INACTIVE_OWNER() { return t("Неактивный владелец") },
  get OLD_MODIFICATION() { return t("Давнее изменение") },
  get SMALL_FILE() { return t("Малый размер") },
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
  filePreviews?: Record<string, { path: string; sizeBytes: number | null; modifiedAt: string | null; role: string }[]>
  summary: {
    total: number
    byType: Record<string, number>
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

export const changedMessage = () => t("Рекомендация изменилась. Необходимо обновить данные и повторно проверить основания.")

export function displayError(error: unknown, fallback = t("Сервис рекомендаций недоступен. Повторите запрос.")) {
  if (error == null) return undefined
  if (error instanceof ApiError) {
    if (error.kind === 'auth') return new ApiError(t("Для просмотра рекомендаций войдите в DACS."), 'auth')
    if (error.kind === 'network') return new ApiError(t("Не удалось связаться с DACS. Проверьте соединение и повторите запрос."), 'network')
    if (error.status === 403) return new Error(t("У вас нет доступа к выбранному сбору или действию."))
    if (error.status === 404) return new Error(t("Запись больше недоступна. Обновите список или выберите другой сбор."))
    if (error.status === 409) return new Error(error.message || changedMessage())
  }
  return new Error(fallback)
}

export const formatNumber = (value: number) => new Intl.NumberFormat(locale(), { maximumFractionDigits: 2 }).format(value)
export const formatScore = (value: number | null) => value == null ? t("Не определён") : formatNumber(value)

export function formatBytes(bytes: number | null) {
  if (bytes == null) return t("Не указан")
  const units = [t("Б"), t("КБ"), t("МБ"), t("ГБ"), t("ТБ"), t("ПБ")]
  const unit = bytes < 1000 ? 0 : Math.min(Math.floor(Math.log10(bytes) / 3), units.length - 1)
  return formatNumber(bytes / 1000 ** unit) + ' ' + units[unit]
}
