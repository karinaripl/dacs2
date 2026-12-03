package com.trustworthyq.core.ai.service.impl;

import java.util.List;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.trustworthyq.core.chat.dto.MessageResponse;
import com.trustworthyq.core.chat.enums.MessageRole;
import com.trustworthyq.core.collection.recommendations.Recommendation.Type;

/** Deterministic intent hints and execution limits for one LLM research turn. */
public final class ResearchPlanner {
    public static final int MAX_TOOL_CALLS = 8;
    public static final int MAX_DURATION_SECONDS = 900;
    private static final Pattern STORAGE_ACTION = Pattern.compile("(?iu)(?<!\\p{L})хран(?:ен\\p{L}*|ить(?:ся)?|ится|ятся|ят)(?!\\p{L})");
    private static final Pattern DOCUMENT_REFERENCE_PRONOUN = Pattern.compile("(?U)\\b(?:этого|этой|этим|этот|эту|него|неё)\\b");

    private ResearchPlanner() {}

    public static Plan plan(String prompt, List<MessageResponse> history) {
        return plan(prompt, history, false);
    }

    public static Plan plan(String prompt, List<MessageResponse> history, boolean collectionAttached) {
        String text = prompt == null ? "" : prompt.toLowerCase(Locale.ROOT);
        boolean collectionContext = collectionAttached || containsAny(text, "сбор", "коллекци", "collection", "набора данных")
                || history != null && history.stream()
                .filter(message -> message.role() == MessageRole.USER)
                .map(MessageResponse::content)
                .filter(java.util.Objects::nonNull)
                .map(value -> value.toLowerCase(Locale.ROOT))
                .anyMatch(value -> containsAny(value, "сбор", "коллекци", "collection", "набора данных"));
        if (!collectionContext) return plan(prompt);

        String context = followsUp(text) && history != null ? history.reversed().stream()
                .filter(turn -> turn.role() == MessageRole.USER && turn.content() != null
                        && !followsUp(turn.content().toLowerCase(Locale.ROOT)))
                .map(MessageResponse::content).findFirst().orElse("") : "";
        String topic = (text + " " + context).toLowerCase(Locale.ROOT);
        if (containsAny(topic, "пользовательские шаблон", "настроены шаблон", "мои шаблон", "внутренние правил", "custom templates")) {
            return plan(Intent.TEMPLATES, prompt, "перечислить пользовательские шаблоны выбранного аккаунта");
        }
        if (retentionTopic(topic)) {
            return plan(Intent.RETENTION, prompt, "получить доказательства сроков для нужных документов",
                    "различить основания, подтверждение, расчёт и ограничения исполнения");
        }
        if (containsAny(topic, "оптимиз", "освободить", "сократить объём", "cleanup")
                && containsAny(topic, "зависим", "связ", "граф", "dependency")) {
            return plan(Intent.OPTIMIZATION_WITH_DEPENDENCIES, prompt, "сопоставить рекомендации с явными зависимостями");
        }
        Intent recommendation = recommendationIntent(prompt);
        if (recommendation == null && !context.isBlank()) recommendation = recommendationIntent(context);
        if (recommendation == null && history != null && containsAny(text, "а какие", "какие именно", "покажи список",
                "перечисли их", "покажи их", "полный список", "весь список", "перечисли все")) {
            for (var turn : history.reversed()) {
                if (turn.role() != MessageRole.USER) continue;
                var previous = recommendationIntent(turn.content());
                if (previous == Intent.DELETE || previous == Intent.ARCHIVE || previous == Intent.DUPLICATES) {
                    recommendation = previous;
                }
                break;
            }
        }
        if (recommendation != null) {
            return plan(recommendation, prompt, "получить доказательства выбранного сбора",
                    "объяснить только запрошенный тип рекомендации и ограничения исполнения");
        }

        if (containsAny(text, "в файловой системе", "без истории", "без журнала") && containsAny(text, "удал", "устран")) {
            return plan(Intent.DELETE, prompt, "сверить доказательность кандидатов и предварительных карточек");
        }
        if (containsAny(text, "дубликат", "копи") && documentReferences(prompt).isEmpty()) {
            return plan(Intent.DUPLICATES, "по сбору " + prompt,
                    "получить группы точных и потенциально похожих документов через getDuplicateFindings",
                    "показать доказательства и ограничения каждой группы; не приравнивать текстовое сходство к идентичности");
        }
        if (containsAny(text, "связ", "ссыл", "граф", "зависим", "relationship", "dependency")
                && documentReferences(prompt).isEmpty()) {
            return plan(Intent.COLLECTION_RELATIONSHIPS, "по сбору " + prompt,
                    "получить компактную сводку подтверждённых рёбер графа",
                    "отделить явные ссылки от точных копий, общих идентификаторов и текстовых совпадений",
                    "сопоставить вывод с полнотой графа и явно указать неполноту");
        }
        if (containsAny(text, "без истории", "без журнала", "что можно узнать", "ограничен", "недостаточ", "обойти", "пробел данных")
                || isBroadCollectionOverview(text, collectionContext)) {
            return plan(Intent.COLLECTION, "по сбору " + prompt,
                    "получить сводку через getCollectionSummary",
                    "не останавливаться на INSUFFICIENT_DATA: проверить независимые данные о метаданных, размере, датах, SHA-256, дубликатах и связях доступными инструментами",
                    "разделить подтверждённые факты, неполные источники и неизвестные значения");
        }
        return plan(prompt);
    }

    static boolean retentionTopic(String text) {
        return STORAGE_ACTION.matcher(text).find()
                || containsAny(text, "норматив", "федеральн", "закон", "срок", "политик",
                "год события", "отсчёт", "отсчет", "retention", "statutory");
    }

    static boolean followsUp(String text) {
        return documentReferences(text).isEmpty() && (text.strip().matches("(?:а )?(?:почему|why)[?!. ]*")
                || containsAny(text, "этот срок", "этого срока", "этот документ", "а какие ещё",
                "а какие еще", "от какой даты", "когда его", "почему его", "его нельзя", "this period"));
    }

    static String resolveReference(String prompt, List<MessageResponse> history) {
        if (prompt == null || !documentReferences(prompt).isEmpty()) return prompt;
        String text = prompt.toLowerCase(Locale.ROOT);
        if (needsDocumentForLinks(prompt)) {
            for (var turn : history.reversed()) {
                if (turn.role() != MessageRole.AGENT || turn.content() == null) continue;
                var previous = turn.content().strip();
                // Only an individually resolved file can ground a deictic graph query.
                if (previous.startsWith("**Файл:**")) {
                    var paths = documentReferences(previous.lines().findFirst().orElse(""));
                    if (paths.size() == 1) return prompt + "\n`" + paths.getFirst() + "`";
                }
            }
        }
        if (containsAny(text, "кандидат") && containsAny(text, "какие", "покажи", "перечисли")
                && recommendationIntent(prompt) == null
                && DacsExplanation.latestUserQuestion(history).stream()
                .map(previous -> previous.toLowerCase(Locale.ROOT))
                .anyMatch(DacsExplanation.Fact.DELETE_ALGORITHM::matches)) {
            return prompt + "\nКандидаты на удаление.";
        }
        return prompt;
    }

    static boolean refersToDocument(String text) {
        return DOCUMENT_REFERENCE_PRONOUN.matcher(text).find();
    }

    static boolean needsDocumentForLinks(String prompt) {
        if (prompt == null || !documentReferences(prompt).isEmpty()) return false;
        String text = prompt.toLowerCase(Locale.ROOT);
        return refersToDocument(text) && containsAny(text, "связ", "ссыл", "зависим", "граф");
    }

    public static Plan plan(String prompt) {
        String text = prompt == null ? "" : prompt.toLowerCase(Locale.ROOT);
        if (isBroadCollectionOverview(text, false) || containsAny(text, "весь сбор", "все файлы", "всё хранилище", "все хранилище", "сводк",
                "проанализируй сбор", "проанализировать сбор", "проанализируй этот сбор", "проанализировать этот сбор", "анализ сбора", "анализируй сбор", "сбор целиком", "по сбору",
                "последний сбор", "последнем сборе", "последнего сбора", "сбор данных",
                "коллекци", "набора данных", "entire collection", "whole storage", "collection")) {
            return plan(Intent.COLLECTION, prompt, "getCollectionSummary", "проверить существенные статусы через getFilesByStatus",
                    "исследовать конкретные проблемные файлы через getFileEvidence");
        }
        if (containsAny(text, "зависим", "связ", "ссыла", "граф", "dependency", "reference")) {
            return plan(Intent.DEPENDENCIES, prompt, "получить evidence точного файла", "выполнить getDependencyResearch",
                    "разделить прямые ссылки и транзитивные пути; проверить полноту и циклы");
        }
        if (isDuplicateCollectionRequest(prompt)) {
            return plan(Intent.DUPLICATES, prompt, "получить группы точных и потенциально похожих документов из рекомендаций Core",
                    "показать число групп, документы, доказательства совпадений и ограничения устранения избыточности");
        }
        if (containsAny(text, "сравн", "похож", "дубликат", "верси", "compare", "duplicate", "similar")) {
            return plan(Intent.COMPARISON, prompt, "вызвать compareFiles для двух указанных файлов",
                    "сверить метаданные каждого файла через getFileEvidence при необходимости",
                    "сравнить только доступные SHA-256, связи и текстовые отпечатки",
                    "отделить точную идентичность от сходства и возможной версии");
        }
        if (isSingleDocumentAnalysis(prompt)) {
            return plan(Intent.DOCUMENT_ANALYSIS, prompt, "однократно вызвать getFileEvidence для указанного документа",
                    "объяснить состояние, U/B/S, аудит и рекомендацию только по полученным доказательствам");
        }
        if (containsAny(text, "аудит", "использован", "читал", "чтени", "актив", "usage", "audit")) {
            return plan(Intent.USAGE_HISTORY, prompt, "получить getFileEvidence", "проверить качество и период аудита",
                    "не делать вывод о неактивности при неполном покрытии");
        }
        if (containsAny(text, "хранен", "архив", "удал", "retention", "archive")) {
            return plan(Intent.RETENTION, prompt, "получить getFileEvidence", "проверить применимые правила хранения",
                    "не рекомендовать изменение без достаточных доказательств");
        }
        return plan(Intent.DOCUMENT, prompt, "получить getFileEvidence для точного файла",
                "сверить заключение с доказательствами и ограничениями");
    }

    public static boolean isAggregateCollectionRequest(String prompt) {
        return isAggregateCollectionRequest(prompt, false);
    }

    public static boolean isAggregateCollectionRequest(String prompt, boolean collectionAttached) {
        String text = prompt == null ? "" : prompt.toLowerCase(Locale.ROOT);
        boolean generalAnalysis = isBroadCollectionOverview(text, collectionAttached)
                || containsAny(text, "проанализируй сбор", "проанализировать сбор",
                "проанализируй этот сбор", "проанализировать этот сбор",
                "проанализируй весь сбор", "проанализируй последний сбор", "проанализировать последний сбор",
                "анализ сбора", "анализ последнего сбора", "анализируй сбор", "сбор целиком",
                "сводка по сбору", "сводка сбора", "сводка последнего сбора");
        boolean excludesUsageHistory = containsAny(text, "без истории", "без журнала", "не используя историю",
                "не используя журнал", "не учитывая историю", "without usage history");
        boolean asksUsageDetails = !excludesUsageHistory && containsAny(text, "истори", "аудит", "журнал", "usage history");
        boolean requiresResearch = asksUsageDetails || containsAny(text, "файл", "документ", "назван", "имена", "список",
                "перечисли", "путь к", "конкретн", "связ", "зависим", "ссыл", "сравн",
                "дубликат", "объясни для", "по каждому");
        return generalAnalysis && !requiresResearch;
    }

    private static boolean isBroadCollectionOverview(String text, boolean collectionAttached) {
        boolean collectionScope = collectionAttached
                || containsAny(text, "сбор", "коллекци", "collection", "хранилищ", "набора данных");
        boolean asksOverview = containsAny(text, "расскажи", "рассказать", "что можно узнать", "что известно",
                "обзор", "overview", "общая картин", "в целом", "подведи итог", "итоги",
                "что показывает", "какие результаты", "какие данные", "опиши", "оцени состояние",
                "проанализируй", "проанализировать", "анализируй", "анализ", "ограничен", "неполнот",
                "без истории", "без журнала");
        boolean excludesUsageHistory = containsAny(text, "без истории", "без журнала", "не используя историю",
                "не используя журнал", "не учитывая историю", "without usage history");
        boolean asksUsageDetails = !excludesUsageHistory
                && containsAny(text, "истори", "аудит", "журнал", "usage history");
        boolean asksForSpecificResearch = asksUsageDetails || !documentReferences(text).isEmpty()
                || containsAny(text, "конкретн", "список", "перечисли", "назван", "имена", "дубликат",
                "связ", "ссыл", "зависим", "сравн", "рекомендац", "удал", "архив", "файл", "документ");
        return collectionScope && asksOverview && !asksForSpecificResearch;
    }

    public static boolean isDuplicateCollectionRequest(String prompt) {
        String text = prompt == null ? "" : prompt.toLowerCase(Locale.ROOT);
        boolean asksForGroups = containsAny(text, "найди дубликат", "найти дубликат", "поиск дубликат",
                "дубликаты документов", "duplicate documents");
        boolean collectionScope = containsAny(text, "выбранном сборе", "в сборе", "сбора", "collection");
        return asksForGroups && collectionScope;
    }

    public static boolean isSingleDocumentAnalysis(String prompt) {
        String text = prompt == null ? "" : prompt.toLowerCase(Locale.ROOT);
        boolean identifiesDocument = text.matches("(?s).*\\b[a-z0-9а-яё_ .-]+\\.(pdf|docx?|xlsx?|pptx?|txt|csv|json|xml|md)\\b.*")
                || containsAny(text, "документ ", "файл ", "документе ", "файле ");
        boolean asksForAnalysis = containsAny(text, "проанализируй", "проанализировать", "анализируй", "объясни", "обоснуй")
                && containsAny(text, "состояни", "показател", "оценк", "истори", "использован", "рекомендац", "u, b", "u b s");
        return identifiesDocument && asksForAnalysis;
    }

    public static String documentReference(String prompt) {
        return documentReferences(prompt).stream().findFirst().orElse(null);
    }

    static Intent recommendationIntent(String prompt) {
        String text = prompt == null ? "" : prompt.toLowerCase(Locale.ROOT);
        var named = documentReferences(prompt);
        boolean delete = containsAny(text, "удал", "устран", "delet", "remov");
        boolean archive = containsAny(text, "архив", "archiv");
        boolean duplicates = containsAny(text, "дубликат", "duplicate", "лишние копии", "точные копии");
        boolean specific = !named.isEmpty() || refersToPreviousFile(text)
                || containsAny(text, "почему нельзя удалить файл", "почему нельзя удалить документ");
        boolean evidence = containsAny(text, "почему", "основан", "скор", "оценк", "хранен", "ограничен", "нельзя", "истори", "аудит");
        boolean related = containsAny(text, "связ", "ссыл", "зависим", "граф", "relationship");
        if (named.size() > 1 && containsAny(text, "сравн", "похож", "верси", "compare")) return null;
        if (specific && (delete || archive || duplicates || evidence || refersToPreviousFile(text))
                && (!related || delete || archive)) return Intent.RECOMMENDATION_FILE;
        if (related || named.size() > 1) return null;
        if (containsAny(text, "эконом", "освободить", "сколько места", "сколько байт", "disk space", "savings")) {
            return Intent.SAVINGS;
        }
        if ((containsAny(text, "персональн", "пдн", "пии", "pii", "снилс", "паспорт")
                || text.matches("(?sU).*\\bинн\\b.*"))
                && !delete && !archive) return Intent.PII;
        if (delete && !duplicates) return Intent.DELETE;
        if (archive) return Intent.ARCHIVE;
        if (duplicates && !specific) return Intent.DUPLICATES;
        if (!specific && containsAny(text, "рекомендац", "оптимиз", "что можно сделать", "что делать",
                "что мне", "с чего начать", "what should i do")) return Intent.OPTIMIZATION;
        if (!specific && containsAny(text, "скор", "почему не рассчит")) return Intent.SCORE_LIMITATIONS;
        return null;
    }

    private static boolean refersToPreviousFile(String text) {
        return containsAny(text, "этот файл", "этого файла", "этот документ", "этого документа", "эту копию",
                "этот экземпляр", "первый экземпляр", "второй экземпляр", "его нельзя", "его удалить", "его архив",
                "почему его", "this file");
    }

    static List<String> recommendationReferences(String prompt, List<MessageResponse> history) {
        var current = documentReferences(prompt).stream().distinct().toList();
        if (!current.isEmpty() || history == null || prompt == null) return current;
        for (var turn : history.reversed()) {
            if (turn.content() != null && turn.content().startsWith("**Файл:**")) {
                return documentReferences(turn.content().lines().findFirst().orElse("")).stream().distinct().toList();
            }
            var references = documentReferences(turn.content()).stream().distinct().toList();
            if (!references.isEmpty()) return references;
        }
        return List.of();
    }

    static Type fileRecommendationType(String prompt) {
        var text = prompt.toLowerCase(Locale.ROOT);
        if (containsAny(text, "удал", "устран", "delet", "remov")) {
            return Type.DELETE;
        }
        if (containsAny(text, "архив", "archiv")) return Type.ARCHIVE;
        if (containsAny(text, "дубликат", "duplicate", "точные копии")) {
            return Type.REMOVE_DUPLICATES;
        }
        return null;
    }

    static boolean temporaryScope(String prompt) {
        return prompt != null && containsAny(prompt.toLowerCase(Locale.ROOT), "временн", "temporary", ".tmp", ".temp");
    }

    static java.util.Set<Type> savingsTypes(String prompt) {
        String text = prompt.toLowerCase(Locale.ROOT);
        var types = java.util.EnumSet.noneOf(Type.class);
        boolean duplicates = containsAny(text, "дубликат", "избыточн", "duplicate", "лишних коп");
        if (duplicates) types.add(Type.REMOVE_DUPLICATES);
        if (temporaryScope(prompt) || !duplicates && containsAny(text, "удал", "устран", "delet", "remov")) {
            types.add(Type.DELETE);
        }
        if (containsAny(text, "архив", "archiv")) types.add(Type.ARCHIVE);
        return types;
    }

    static AnswerFocus answerFocus(String prompt) {
        String text = prompt == null ? "" : prompt.toLowerCase(Locale.ROOT);
        return new AnswerFocus(containsAny(text, "полный список", "весь список", "без сокращений", "все кандидаты",
                        "перечисли все", "покажи все ", "все файлы поимённо", "full list"),
                containsAny(text, "полны", "путь", "пути", "path")
                        || documentReferences(prompt).stream().anyMatch(path -> path.contains("/")),
                containsAny(text, "sha-256", "sha256", "хеш", "хэш", "контрольная сумма", "контрольную сумму"),
                containsAny(text, "нельзя", "запрещ", "запрет", "прямо сейчас", "что мешает", "блокир"));
    }

    record AnswerFocus(boolean fullList, boolean paths, boolean hashes, boolean executionOnly) {}

    public static List<String> documentReferences(String prompt) {
        if (prompt == null) return List.of();
        String extensions = "(?:pdf|docx?|xlsx?|pptx?|txt|csv|json|xml|md|tmp|temp)";
        Matcher matcher = Pattern.compile("(?iu)[`\"«]([^`\"»\\r\\n]+\\." + extensions + ")[`\"»]"
                + "|(?:(?:s3://|file:///|[a-z]:[/\\\\])?(?:[\\p{L}\\p{N}_.%+-]+[/\\\\])*)"
                + "[\\p{L}\\p{N}_.%+-]+\\." + extensions + "\\b")
                .matcher(prompt);
        List<String> references = new java.util.ArrayList<>();
        while (matcher.find()) references.add((matcher.group(1) == null ? matcher.group() : matcher.group(1)).replace('\\', '/'));
        return List.copyOf(references);
    }

    private static Plan plan(Intent intent, String prompt, String... steps) {
        List<ResearchSkillCatalog.Skill> skills = ResearchSkillCatalog.select(prompt);
        var orderedSteps = new LinkedHashSet<>(List.of(steps));
        skills.forEach(skill -> orderedSteps.addAll(skill.steps()));
        return new Plan(intent, List.copyOf(orderedSteps), skills);
    }

    private static boolean containsAny(String text, String... terms) {
        for (String term : terms) if (text.contains(term)) return true;
        return false;
    }

    public enum Intent { COLLECTION, COLLECTION_RELATIONSHIPS, DOCUMENT, DOCUMENT_ANALYSIS, DUPLICATES, USAGE_HISTORY,
        DEPENDENCIES, COMPARISON, RETENTION, TEMPLATES, DELETE, ARCHIVE, RECOMMENDATION_FILE, SAVINGS, OPTIMIZATION,
        OPTIMIZATION_WITH_DEPENDENCIES, PII, SCORE_LIMITATIONS }

    public record Plan(Intent intent, List<String> steps, List<ResearchSkillCatalog.Skill> skills) {
        public Plan {
            steps = List.copyOf(steps);
            skills = List.copyOf(skills);
        }

        public String instructions() {
            return "План исследования (" + intent + "): " + String.join("; ", steps)
                    + ". Применимые навыки: " + skills.stream().map(ResearchSkillCatalog.Skill::instructions)
                    .reduce((first, second) -> first + " | " + second).orElse("document-analysis v1.0")
                    + ". Выполни только необходимые шаги, пересматривай план по новым фактам, не повторяй уже выполненные проверки. "
                    + "INSUFFICIENT_DATA ограничивает только оценку использования; продолжай независимые проверки метаданных, размеров, дат, хешей, дубликатов и связей. "
                    + "Для сложного исследования кратко укажи цель, выполненные проверки, подтверждённые факты с доказательствами, ограничения, рекомендации и дополнительные проверки; для простого вопроса ответь кратко. "
                    + "Лимит этого ответа: не более " + MAX_TOOL_CALLS + " вызовов инструментов и "
                    + MAX_DURATION_SECONDS + " секунд. При достижении лимита сообщи о неполноте.";
        }
    }
}
