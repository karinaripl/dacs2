import { locale } from './i18n'
// Only generated recommendation text is translated here; file names, comments and chat content remain intact.
const phrases: [string, string][] = [
  ['Подтверждено длительное отсутствие чтений', 'A long period without reads is confirmed'],
  ['Содержимое совпадает с сохраняемым экземпляром по SHA-256', 'SHA-256 matches the retained copy'],
  ['Проверить избыточные копии ', 'Review redundant copies of '],
  ['Проверить точные дубликаты', 'Review exact duplicates'],
  ['Дата последнего изменения всех копий:', 'Last modification of all copies:'],
  ['Подтверждённая история обращений отсутствует.', 'No verified access history is available.'],
  ['Данных недостаточно для оценки использования.', 'Insufficient data to assess usage.'],
  ['По известным обязательствам требуется сохранить все экземпляры.', 'Known obligations require all copies to be retained.'],
  ['Сохранить все экземпляры и проверить, сохраняются ли обязательства по раздельному хранению', 'Retain all copies and verify separate retention obligations'],
  ['Проверить назначение и условия хранения копий, выбрать сохраняемые экземпляры и рассмотреть устранение избыточности', 'Review copy purpose and retention rules, choose copies to retain and consider removing redundancy'],
  ['Подтверждён действующий срок хранения', 'An active retention period is confirmed'],
  ['Сохранение требуется из-за обнаруженной зависимости', 'Retention is required by a detected dependency'],
  ['Наиболее позднее чтение, зафиксированное в журнале:', 'Most recent logged read:'],
  ['Более свежая дата изменения среди копий с одинаковыми сведениями об использовании:', 'Latest modification among copies with equivalent usage evidence:'],
  ['Копии равноценны по доступным данным. Выбор сохраняемого экземпляра предварительный', 'Available evidence gives the copies equal priority. The retained copy is provisional'],
  ['Нулевой размер подтверждён SHA-256 пустого файла', 'Zero size confirmed by the empty file SHA-256'],
  ['Малый размер, давнее изменение и временное назначение по метаданным', 'Small size, old modification and temporary purpose indicated by metadata'],
  ['Проверить временный файл перед устранением', 'Review temporary file before removal'],
  ['Файл пуст и находится во временной папке.', 'The file is empty and in a temporary folder.'],
  ['У временного файла малый размер и давняя дата изменения.', 'The temporary file is small and was modified long ago.'],
  ['Уточнить назначение файла и рассмотреть устранение, если проверки допускают это', 'Verify the file purpose and consider removal if the checks allow it'],
  ['Создать архивную копию', 'Create an archive copy'],
  ['Оригиналы сохраняются в источнике.', 'Originals are retained in the source.'],
  ['Проверить условия хранения и создать архивную копию там, где это допустимо', 'Review retention rules and create archive copies where permitted'],
  ['Есть совпадающие текстовые фрагменты', 'Matching text fragments detected'],
  ['Сравнить похожие документы', 'Compare similar documents'],
  ['Сравнить содержимое, назначение и актуальность документов', 'Compare document content, purpose and relevance'],
  ['Обновить сведения о сроках хранения', 'Update retention information'],
  ['Применимость шаблонов ещё не проверена.', 'Template applicability has not been checked yet.'],
  ['Запустить новый сбор с текущими шаблонами', 'Run a new scan with the current templates'],
  ['Уточнить покрытие аудита', 'Verify audit coverage'],
  ['Журнал не подтверждает пригодный период наблюдения.', 'The log does not confirm a usable observation period.'],
  ['Проверить полноту и даты покрытия журнала', 'Verify log completeness and coverage dates'],
  ['Проверить остывающие файлы', 'Review files with declining usage'],
  ['Аудит подтверждает период без чтений, а метаданные содержат признаки ROT.', 'The audit confirms a period without reads and metadata contains ROT indicators.'],
  ['Проверить назначение файлов и актуальность их хранения', 'Review file purpose and whether retention is still needed'],
  ['Проверить актуальность давно не изменявшихся файлов', 'Review the relevance of files not modified recently'],
  ['Даты изменения превышают настроенный порог давности. Достоверная история использования отсутствует или недостаточна.', 'Modification dates exceed the aging threshold. Reliable usage history is missing or insufficient.'],
  ['Уточнить у владельца назначение и актуальность файлов', 'Ask the owner to confirm file purpose and relevance'],
  ['Проверить старые файлы и рассмотреть архивную копию', 'Review old files and consider archive copies'],
  ['Кроме давней даты изменения найдены дополнительные признаки ROT. Истории недостаточно для вывода об использовании.', 'Old modification dates and additional ROT indicators were detected. Usage history is insufficient.'],
  ['Проверить назначение и сроки хранения, затем рассмотреть архивную копию', 'Verify purpose and retention periods, then consider archive copies'],
  ['Проверить необходимость хранения временных файлов', 'Review whether temporary files need to be retained'],
  ['Признаки временного назначения сочетаются с давней датой изменения или малым размером. Использование не установлено.', 'Temporary purpose indicators accompany old modification dates or small size. Usage is unverified.'],
  ['Проверить назначение и пригодность к устранению после проверки сроков хранения и связей', 'Verify purpose and removal eligibility after checking retention and dependencies'],
]
export function systemText(text: string) {
  if (locale() !== 'en-US') return text
  let result = text
    .replace(/У (\d+) файлов совпадает SHA-256\./g, '$1 files share the same SHA-256.')
    .replace(/Сохранить экземпляров: (\d+)/g, 'Copies to retain: $1')
    .replace(/Журнал подтверждает (\d+) дней без чтений\./g, 'The log confirms $1 days without reads.')
    .replace(/Для (\d+) файлов в (.+?) подтверждено отсутствие чтений не менее (\d+) дней\./g, '$1 files in $2 have no logged reads for at least $3 days.')
    .replace(/В (\d+) документах найдено (\d+) пар с совпадающими текстовыми фрагментами\./g, '$2 pairs of matching text fragments were found across $1 documents.')
    .replace(/^Файлов(?: в (.*?))?: (\d+)\./, (_, folder, count) => `${count} files${folder ? ' in ' + folder : ''}.`)
  for (const [ru, en] of phrases) result = result.split(ru).join(en)
  return result
}
