package com.trustworthyq.core.ai.service.impl;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Versioned reusable research workflows shared by the single DACS assistant. */
public final class ResearchSkillCatalog {
    private static final List<Skill> SKILLS = List.of(
            new Skill("document-analysis", "Анализ документов", "Исследовать метаданные, сравнение и доказательства документов.",
                    "1.1", List.of("document", "документ", "сравн", "дубликат", "похож", "совпаден", "содержим"),
                    List.of("path", "runId"), List.of("getFileEvidence", "compareFiles", "getDuplicateFindings"),
                    List.of("для сравнения двух документов получить getFileEvidence для обоих, чтобы проверить историю и ограничения",
                            "compareFiles принимает полные пути или однозначные имена и может вызываться вместе с обоими getFileEvidence",
                            "если требуется проверить рекомендацию о точной группе дубликатов, использовать getDuplicateFindings только для этой пары"),
                    List.of("точный SHA-256 означает бинарное совпадение", "текстовое сходство не означает идентичность",
                            "сравнивать историю использования только при подтверждённом покрытии аудита",
                            "различать точные копии и потенциально похожие документы", "обосновывать предпочтение по фактам обоих документов и проверять ограничения"),
                    "facts, duplicateGroups, binaryIdentity, fingerprintOverlap, limitations", "Не раскрывать содержимое документа и не рекомендовать безусловное удаление."),
            new Skill("usage-history", "История использования", "Оценить чтения документа и достоверность аудита.",
                    "1.0", List.of("использован", "аудит", "читал", "чтени", "актив", "usage"),
                    List.of("path", "runId"), List.of("getUsageHistory", "getFileEvidence", "scoreFiles"),
                    List.of("получить журнал и оценку использования для выбранного документа",
                            "при сравнении использовать историю обоих документов; повторно запрашивать её отдельно только при недостатке полей getFileEvidence",
                            "проверить период, качество и покрытие аудита"),
                    List.of("не выводить неактивность из неполного журнала", "отделять качество журнала от факта отдельного чтения"),
                    "auditFacts, U, S, status, missingData", "Не считать отсутствие событий доказательством отсутствия использования."),
            new Skill("dependency-analysis", "Анализ зависимостей", "Исследовать явные прямые и косвенные ссылки между документами.",
                    "1.0", List.of("связ", "ссыла", "зависим", "граф", "dependency", "reference"),
                    List.of("path", "runId"), List.of("getFileEvidence", "getDependencyResearch"),
                    List.of("получить явные связи и связанные документы выбранного файла",
                            "ограниченно обойти входящие/исходящие пути",
                            "если вопрос касается архивирования или удаления, оценить последствия по подтверждённым входящим зависимостям"),
                    List.of("различать прямую ссылку, транзитивную зависимость, точную копию, общий идентификатор и текстовое сходство",
                            "объяснять направление только для явных ссылок", "показывать циклы и неполноту обхода",
                            "не считать общие идентификаторы или фрагменты бизнес-зависимостью"),
                    "directEdges, transitivePaths, cycles, coverage", "Сходство и общие фрагменты не считать зависимостью."),
            new Skill("retention-analysis", "Анализ хранения", "Проверить настроенные правила хранения и ограничения рекомендаций.",
                    "1.0", List.of("хранен", "хранить", "норматив", "закон", "архив", "удал", "retention", "archive"),
                    List.of("path", "runId"), List.of("getRetentionEvidence", "getFileEvidence", "getRecommendations", "getRecommendationDetails"),
                    List.of("получить действующие правила хранения", "проверить блокировки и ограничения анализа", "сверить основание рекомендации Core"),
                    List.of("использовать только возвращённые правила", "требовать подтверждение для изменения данных"),
                    "applicableRules, blockers, recommendation, missingEvidence", "Не выдумывать нормативные сроки."),
            new Skill("reporting-recommendation", "Отчёт и рекомендации", "Собрать подтверждённые агрегаты и основания решений по завершённому сбору.",
                    "1.0", List.of("весь сбор", "все файлы", "сбор целиком", "по сбору", "коллекци",
                            "проанализируй сбор", "проанализировать сбор", "сводк", "отчёт", "отчет", "report"),
                    List.of("runId"), List.of("getCollectionSummary", "getFilesByStatus", "getRecommendations", "getRecommendationDetails", "getFileEvidence"),
                    List.of("получить сводку всего завершённого сбора", "проверить группы, рекомендации и проблемные записи"),
                    List.of("сверять количества с totalFiles/totalMatching", "указывать полноту и ограничения источников"),
                    "goal, totals, confirmedFacts, findings, limitations, nextChecks", "Не обобщать результаты одной страницы на весь сбор.")
    );

    private ResearchSkillCatalog() {}

    public static List<Skill> all() {
        return SKILLS;
    }

    public static List<Skill> select(String prompt) {
        String text = prompt == null ? "" : prompt.toLowerCase(Locale.ROOT);
        List<Skill> selected = new ArrayList<>();
        for (Skill skill : SKILLS) {
            if (skill.triggers().stream().anyMatch(text::contains)) selected.add(skill);
        }
        if (selected.isEmpty()) selected.add(SKILLS.getFirst());
        return List.copyOf(selected);
    }

    public record Skill(String id, String name, String purpose, String version, List<String> triggers, List<String> inputs,
                        List<String> tools, List<String> steps, List<String> verificationRules,
                        String resultShape, String constraints) {
        public Skill {
            triggers = List.copyOf(triggers);
            inputs = List.copyOf(inputs);
            tools = List.copyOf(tools);
            steps = List.copyOf(steps);
            verificationRules = List.copyOf(verificationRules);
        }

        public String instructions() {
            return id + " / " + name + " v" + version + ". Назначение: " + purpose
                    + " (tools: " + String.join(", ", tools) + "): "
                    + String.join("; ", steps) + ". Проверки: " + String.join("; ", verificationRules)
                    + ". Формат: " + resultShape + ". Ограничения: " + constraints;
        }
    }
}
