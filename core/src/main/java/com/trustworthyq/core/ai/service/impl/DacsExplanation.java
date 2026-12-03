package com.trustworthyq.core.ai.service.impl;

import com.trustworthyq.core.chat.dto.MessageResponse;
import com.trustworthyq.core.chat.enums.MessageRole;
import com.trustworthyq.core.collection.scoring.AgingRules;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Determines the scope of a question before topic words can select a Core data query. */
final class DacsExplanation {
    private static final Pattern DATA_REQUEST = Pattern.compile(
            "(?:какие|каких|сколько)\\s+(?:\\S+\\s+){0,3}(?:файл|документ|дубликат|объект|шаблон|кандидат|места|байт|карточ)[а-яё]*\\b"
                    + "|(?:этот|этого|этому|этим|конкретный)\\s+(?:файл|документ)[а-яё]*"
                    + "|(?:в|по) (?:мо[её]м|этом|выбранном|последнем) (?:сбор|источник|хранилищ)"
                    + "|(?:почему|отчего).*(?:нет|отсутствуют|не найден[оы]).*(?:кандидат|рекомендац|карточ)"
                    + "|(?:до|в|за) [12][0-9]{3}\\b", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern EXPLANATION = Pattern.compile(
            "\\b(?:почему|отчего|зачем|когда|как|каким образом|что означает|что значит|что произойд[её]т|что происходит|что изменится|что будет|в ч[её]м разница|чем отлич|чем различ|откуда|объясни|поясни|разъясни|принцип|алгоритм|формула)\\w*"
                    + "|какие (?:ограничения|возможности|сведения|данные)|что (?:именно )?(?:ты|ассистент) (?:можешь|может|умеешь|умеет)",
            Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern FOLLOW_UP = Pattern.compile(
            "^(?:а\\s+)?(?:почему|зачем|как именно|что (?:это значит|тогда)|и что)[?!.\\s]*$"
                    + "|^(?:а если|а что если|а в таком случае|а в этом случае|а тогда|а это)\\b",
            Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern CATALOG_REQUEST = Pattern.compile(
            "(?:какие|каков|перечисл|список|состав|что входит|покажи|какими).*"
                    + "(?:каталог|норматив|закон|федеральн)|каталог.*(?:хранен|политик|норматив)",
            Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern DOCUMENT_SET = Pattern.compile(
            "(?:какие|каких|каким|сколько)\\s+(?:\\S+\\s+){0,3}(?:файл|документ|объект)[а-яё]*\\b",
            Pattern.UNICODE_CHARACTER_CLASS);

    private DacsExplanation() {}

    enum Purpose { CATALOG, POLICY_MATCHES, COLLECTION_RESULTS, DOCUMENT, MECHANISM, ALGORITHM, RESTRICTION,
        SETTINGS, COMPOUND, FOLLOW_UP, OTHER }

    record Question(Purpose purpose, String current, String context, List<Fact> hints) {
        boolean explanatory() {
            return switch (purpose) {
                case MECHANISM, ALGORITHM, RESTRICTION, SETTINGS, FOLLOW_UP -> true;
                case COMPOUND -> !hints.isEmpty() && !DATA_REQUEST.matcher(current).find()
                        && ResearchPlanner.documentReferences(current).isEmpty();
                default -> false;
            };
        }

        String selectionPrompt() {
            return "Максимум тем: " + Math.max(1, hints.size())
                    + "\nПредыдущий вопрос (если есть): " + context + "\nТекущий вопрос: " + current;
        }

        List<Fact> select(String output) {
            if (output == null) return fallback();
            var tokens = output.strip().split("[,\\s]+");
            if (tokens.length > 3) return fallback();
            var suggested = Arrays.stream(tokens)
                    .flatMap(token -> Arrays.stream(Fact.values()).filter(fact -> fact.name().equals(token)))
                    .distinct().toList();
            if (suggested.size() != tokens.length) return fallback();
            if (hints.isEmpty()) return suggested.subList(0, 1);
            var relevant = suggested.stream().filter(hints::contains).toList();
            return relevant.containsAll(hints) ? relevant : hints;
        }

        List<Fact> fallback() {
            return purpose == Purpose.FOLLOW_UP && hints.isEmpty() ? facts(context.toLowerCase(Locale.ROOT)) : hints;
        }
    }

    static Question assess(String prompt, List<MessageResponse> history) {
        String current = prompt == null ? "" : prompt.strip();
        String text = current.toLowerCase(Locale.ROOT);
        if (!ResearchPlanner.documentReferences(current).isEmpty()) return question(Purpose.DOCUMENT, current);
        if (DOCUMENT_SET.matcher(text).find() && contains(text, "соответству", "подпада", "применя", "применим",
                "сопостав", "попада", "подход")) {
            if (ResearchPlanner.retentionTopic(text) || contains(text, " им ", "этим правил")
                    && latestUserQuestion(history).map(DacsExplanation::catalogRequest).orElse(false)) {
                return question(Purpose.POLICY_MATCHES, current);
            }
        }
        if (catalogRequest(current)) return question(Purpose.CATALOG, current);
        // Explicit subject and question shape take precedence over a conversational continuation.
        var hints = facts(text);
        if (DATA_REQUEST.matcher(text).find() || contains(text, "какие ещё документы", "какие именно файлы",
                "с чего начать оптимизацию", "как начать оптимизац")
                || ResearchPlanner.refersToDocument(text) && contains(text, "связ", "ссыл", "зависим", "граф")) {
            return question(text.contains(" и ") ? Purpose.COMPOUND : Purpose.COLLECTION_RESULTS, current);
        }
        if (hints.isEmpty() && (FOLLOW_UP.matcher(text).find() || ResearchPlanner.followsUp(text))) {
            String previous = history.reversed().stream()
                    .filter(turn -> turn.role() == MessageRole.USER && turn.content() != null)
                    .map(MessageResponse::content)
                    .filter(value -> !FOLLOW_UP.matcher(value.toLowerCase(Locale.ROOT)).find()
                            && !ResearchPlanner.followsUp(value.toLowerCase(Locale.ROOT)))
                    .findFirst().orElse("");
            if (!previous.isEmpty()) {
                var previousQuestion = assess(previous, List.of());
                if (previousQuestion.explanatory() && !contains(text, "его ", "этот файл", "этот документ")) {
                    return new Question(Purpose.FOLLOW_UP, current, previous, List.of());
                }
                return question(Purpose.OTHER, current);
            }
        }
        // A topic alone is insufficient to displace an existing data request.
        if (!EXPLANATION.matcher(text).find() && (hints.isEmpty() || !text.endsWith("?"))) {
            return question(Purpose.OTHER, current);
        }
        if (hints.isEmpty() && !contains(text, "система", "dacs", "ассистент", "принцип", "алгоритм", "как работает")) {
            return question(Purpose.OTHER, current);
        }
        Purpose purpose = hints.size() > 1 ? Purpose.COMPOUND
                : hints.contains(Fact.TEMPLATE_CHANGE) ? Purpose.SETTINGS
                : hints.contains(Fact.MINIMUM) || hints.contains(Fact.UNKNOWN_TERM) ? Purpose.RESTRICTION
                : hints.stream().anyMatch(fact -> switch (fact) {
                    case AGING, TIMESTAMPS, DELETE_ALGORITHM, SAVINGS, LINKS -> true;
                    default -> false;
                }) ? Purpose.ALGORITHM : Purpose.MECHANISM;
        return new Question(purpose, current, "", hints);
    }

    static java.util.Optional<String> latestUserQuestion(List<MessageResponse> history) {
        return history.reversed().stream().filter(turn -> turn.role() == MessageRole.USER)
                .map(MessageResponse::content).filter(java.util.Objects::nonNull).findFirst();
    }

    private static boolean catalogRequest(String prompt) {
        String text = prompt.toLowerCase(Locale.ROOT);
        return !DOCUMENT_SET.matcher(text).find() && !contains(text, "моего сбора", "моих файлов", "моим документ",
                "применены", "сработал", "истеч", "истёк") && CATALOG_REQUEST.matcher(text).find();
    }

    private static Question question(Purpose purpose, String current) {
        return new Question(purpose, current, "", List.of());
    }

    private static List<Fact> facts(String text) {
        return Arrays.stream(Fact.values()).filter(fact -> fact.matches(text)).toList();
    }

    private static boolean contains(String text, String... fragments) {
        return Arrays.stream(fragments).anyMatch(text::contains);
    }

    enum Fact {
        MINIMUM("истеч", "истек", "истёк", "прошл", "законч", "миновал", "минимум") {
            @Override boolean matches(String t) {
                return super.matches(t) && contains(t, "миним", "норматив", "пять лет", "срок хран");
            }
        },
        AGING("устарел", "старен", "порог", "obsolete", "формул", "rot"),
        TIMESTAMPS("дата измен", "дату измен", "отметка о правк", "время измен", "mtime", "последнего использования", "последнее чтение"),
        DUPLICATES("одинаков", "дубликат", "sha-256", "хэш", "хеш") {
            @Override boolean matches(String t) {
                return super.matches(t) && contains(t, "рекомендац", "решени", "разн", "одинаков", "хеш", "хэш");
            }
        },
        ARCHIVE("архив", "архивац") {
            @Override boolean matches(String t) {
                return super.matches(t) && contains(t, "отлич", "разниц", "различ", "что будет", "как работает", "как устроен");
            }
        },
        TEMPLATE_CHANGE("шаблон", "правил") {
            @Override boolean matches(String t) {
                return super.matches(t) && contains(t, "меня", "измен", "смен", "отредакт", "помен", "услови");
            }
        },
        UNKNOWN_TERM("срок хран", "дату хран", "нормативн") {
            @Override boolean matches(String t) {
                return super.matches(t) && contains(t, "не может определ", "не удаёт", "не удает", "неизвест", "не рассчит",
                        "нет даты", "нет года", "без года", "если не указ", "не вычисл", "не определ");
            }
        },
        LINKS("связан", "зависим", "ребро", "рёбра", "граф", "ссылк") {
            @Override boolean matches(String t) {
                return super.matches(t) && contains(t, "откуда", "как ", "что считается", "доказ", "детект", "строит");
            }
        },
        FILESYSTEM("файловой систем", "файловую систем", "локальных файлов", "файлового ист", "atime") {
            @Override boolean matches(String t) {
                return super.matches(t) && contains(t, "огранич", "аудит", "истори", "провер", "atime", "не знает");
            }
        },
        DELETE_ALGORITHM("кандидат", "delete", "отбира", "отбор", "устранен", "удален", "удалён", "предварительн", "результат") {
            @Override boolean matches(String t) {
                return super.matches(t) && contains(t, "как ", "алгоритм", "критери", "по каким признакам",
                        "формиру", "определя", "отбира", "различ", "отлич")
                        && (contains(t, "удал", "delete", "устран") && contains(t, "кандидат", "отбира", "отбор", "рекомендац", "критери")
                        || contains(t, "фс", "файлов", "s3") && contains(t, "предварительн", "s3") && contains(t, "фс", "файлов"));
            }
        },
        SAVINGS("экономи", "высвобожд", "освобод") {
            @Override boolean matches(String t) {
                return super.matches(t) && contains(t, "как ", "расч[её]т", "формул", "почему различ", "по каким");
            }
        },
        CAPABILITIES("ии-ассистент", "ты можешь", "ты умеешь", "ты способен", "твои возможности", "умеет dacs", "может dacs"),
        UNAVAILABLE("недоступ", "не видишь", "нет доступа", "не можешь узнать", "чего ты не зна");

        private final String[] cues;

        Fact(String... cues) { this.cues = cues; }

        boolean matches(String text) { return contains(text, cues); }

        String explain(AgingRules rules) {
            return switch (this) {
                case MINIMUM -> "Истечение нормативного минимума означает, что нижняя граница хранения пройдена. "
                        + "DACS оставляет документ под проверкой: могут действовать другие правила хранения или быть неясной применимость другой политики. "
                        + "Допуск к физическому удалению проверяется отдельно. Core учитывает доказательность аудита, зависимости и предусмотренные для операции проверки архива и версии объекта. "
                        + "Аналитическая рекомендация сама по себе операции не разрешает.";
                case AGING -> "Core вычисляет S = 100 × U × (0,6 + 0,4 × B). U отражает свидетельства чтения и период неактивности по журналу. "
                        + "B — взвешенная сумма признаков избыточности, устаревания и малой полезности, например дубликатов, возраста и маркеров временных файлов. "
                        + "При неизвестном U оценка S неизвестна. "
                        + (rules == null ? "" : "Пороги перехода к статусам «Остывает» и «Устарел» — "
                                + rules.coolingScore() + " и " + rules.obsoleteScore() + " соответственно. ")
                        + "Статус «Устарел» сам по себе не разрешает удаление.";
                case TIMESTAMPS -> "Дата изменения показывает, когда файл изменили. Чтение обычно её не меняет, а изменение не доказывает предшествующее чтение. "
                        + "Для оценки использования DACS опирается на подтверждённые события чтения и границы покрытия журнала. "
                        + "Метка доступа файловой системы может быть подсказкой. Без достоверной истории U и S остаются неизвестными.";
                case DUPLICATES -> "Совпадение SHA-256 подтверждает бинарную идентичность. У каждого экземпляра могут различаться путь, подтверждённые чтения, входящие ссылки и ограничения хранения. "
                        + "Поэтому даже в одной группе для сохранения и устранения рассматриваются разные экземпляры, а ограничения исполнения проверяются отдельно.";
                case ARCHIVE -> "Архивирование в DACS создаёт проверяемую архивную копию и оставляет оригинал на месте. "
                        + "Удаление устраняет исходный объект и требует отдельного допуска и подтверждения. Карточка ARCHIVE или DELETE описывает предложение к рассмотрению.";
                case TEMPLATE_CHANGE -> "При изменении пользовательского шаблона Core заново сопоставляет доступные метаданные документов с условиями по категории, имени и пути. "
                        + "Новое условие по содержимому требует нового сбора для проверки. Сопоставленный срок может изменить ограничения рекомендации, "
                        + "но более строгая нормативная защита продолжает действовать. Изменение шаблона не запускает операции над файлами.";
                case UNKNOWN_TERM -> "Для расчёта нужен подходящий шаблон или подтверждённая нормативная политика и необходимые исходные данные. "
                        + "Для нормативной политики с началом отсчёта от бизнес-события нужен его год. DACS указывает, что требуется уточнение, если дата отсутствует, "
                        + "и не подставляет дату изменения. Обнаружение категории персональных данных не устанавливает срок хранения.";
                case LINKS -> "Явная связь появляется, когда Core разрешает извлечённую ссылку во входном документе до конкретной цели в сборе. "
                        + "Каждое ребро имеет направление от источника ссылки к цели. Точные дубликаты и сходство текста учитываются отдельно. "
                        + "Неразрешённые ссылки и неполное извлечение ограничивают выводы о зависимостях.";
                case FILESYSTEM -> "В файловом сборе доступны метаданные, точные копии, извлечённые ссылки и проверка поддерживаемых форматов. "
                        + "Без достоверного журнала U и S остаются неизвестными. Временный или избыточный файл может попасть в предварительную ручную проверку. "
                        + "DACS не исполняет физическое удаление из файловой системы.";
                case DELETE_ALGORITHM -> "Сначала Core выделяет группы точных дубликатов по SHA-256. Для остальных файлов карточка DELETE требует статуса «Устарел» "
                        + "и длительного отсутствия чтений по журналу с достаточным покрытием. "
                        + (rules == null ? "" : "На этом стенде порог старения — " + rules.obsoleteScore()
                                + ", окно неактивности — не менее " + rules.unusedDays() + " дней. ")
                        + "Файл должен иметь расширение .tmp или .temp и находиться в папке tmp или temp. Для пустого файла требуется SHA-256 пустого содержимого. "
                        + "Для непустого нужны оба признака: малый размер и давняя дата изменения."
                        + (rules == null ? "" : " Малый размер здесь — до " + rules.smallBytes()
                                + " байт включительно, давнее изменение — раньше границы в " + rules.oldYears() + " года.")
                        + " Действующее хранение и защищающие зависимости исключают DELETE. Предложенная политика допускает предварительную карточку, при этом исполнение блокируется."
                        + "\n\nПри отсутствии надёжного журнала, как обычно бывает на ФС, U и S неизвестны. Временное расширение или папка вместе с признаком малого размера либо давней даты дают REVIEW_REQUIRED. "
                        + "Та же нехватка истории в S3 тоже ограничивает выводы. Проверенный демонстрационный журнал S3 позволяет рассчитать предварительные карточки, исполнение по нему заблокировано."
                        + "\n\nДля физического удаления Core отдельно проверяет поддерживаемый источник, актуальность сбора, сведения о хранении, полноту графа, зависимости, идентичность объекта и запись о проверенном архиве. Физическое удаление на ФС недоступно.";
                case SAVINGS -> "Потенциальная экономия суммирует известные размеры экземпляров, отмеченных кандидатами на устранение, включая устраняемые копии в группах дубликатов. "
                        + "Сохраняемый экземпляр и размеры архивных копий в эту сумму не входят. Для временных файлов без истории объём потенциальной экономии в карточке не определён. "
                        + "Если размер хотя бы одного кандидата неизвестен, сумма по его карточке остаётся неизвестной. Сводка складывает карточки с известной суммой и отдельно учитывает неопределённые. "
                        + "Исполнимая экономия учитывает только экземпляры, у которых Core установил статус доступности операции.";
                case CAPABILITIES -> "Я могу объяснить расчёты и ограничения DACS. Для выбранного завершённого сбора я могу проверить метаданные документа, "
                        + "оценки старения, сведения аудита, категории ПДн, сроки хранения, зависимости, дубликаты, рекомендации и экономию. "
                        + "Я могу перечислить пользовательские шаблоны аккаунта. Мои инструменты чата читают данные Core и не выполняют операции над файлами.";
                case UNAVAILABLE -> "Я не получаю исходное содержимое документов, обнаруженные значения ПДн, ключи доступа и данные других владельцев. "
                        + "В ответе по сбору я ограничен тем, что обработал Core для выбранного завершённого сбора. "
                        + "Если история чтения или бизнес-событие отсутствуют, я не могу восстановить их из даты изменения. "
                        + "Нормативные выводы ограничены действующим каталогом DACS.";
            };
        }
    }
}
