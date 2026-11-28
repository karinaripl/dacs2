package com.trustworthyq.core.ai.service.impl;

import java.util.List;
import java.util.LinkedHashSet;
import java.util.Locale;

/** Deterministic intent hints and execution limits for one LLM research turn. */
public final class ResearchPlanner {
    public static final int MAX_TOOL_CALLS = 8;
    public static final int MAX_DURATION_SECONDS = 900;

    private ResearchPlanner() {}

    public static Plan plan(String prompt) {
        String text = prompt == null ? "" : prompt.toLowerCase(Locale.ROOT);
        if (containsAny(text, "весь сбор", "все файлы", "всё хранилище", "все хранилище", "сводк",
                "проанализируй сбор", "проанализировать сбор", "анализ сбора", "анализируй сбор", "сбор целиком", "по сбору",
                "последний сбор", "последнем сборе", "последнего сбора", "сбор данных",
                "коллекци", "набора данных", "entire collection", "whole storage", "collection")) {
            return plan(Intent.COLLECTION, prompt, "getCollectionSummary", "проверить существенные статусы через getFilesByStatus",
                    "исследовать конкретные проблемные файлы через getFileEvidence");
        }
        if (containsAny(text, "зависим", "связ", "ссыла", "граф", "dependency", "reference")) {
            return plan(Intent.DEPENDENCIES, prompt, "получить evidence точного файла", "выполнить getDependencyResearch",
                    "разделить прямые ссылки и транзитивные пути; проверить полноту и циклы");
        }
        if (containsAny(text, "сравн", "похож", "дубликат", "верси", "compare", "duplicate", "similar")) {
            return plan(Intent.COMPARISON, prompt, "вызвать compareFiles для двух указанных файлов",
                    "сверить метаданные каждого файла через getFileEvidence при необходимости",
                    "сравнить только доступные SHA-256, связи и текстовые отпечатки",
                    "отделить точную идентичность от сходства и возможной версии");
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

    public enum Intent { COLLECTION, DOCUMENT, USAGE_HISTORY, DEPENDENCIES, COMPARISON, RETENTION }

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
                    + "Для сложного исследования кратко укажи цель, выполненные проверки, подтверждённые факты с доказательствами, ограничения, рекомендации и дополнительные проверки; для простого вопроса ответь кратко. "
                    + "Лимит этого ответа: не более " + MAX_TOOL_CALLS + " вызовов инструментов и "
                    + MAX_DURATION_SECONDS + " секунд. При достижении лимита сообщи о неполноте.";
        }
    }
}
