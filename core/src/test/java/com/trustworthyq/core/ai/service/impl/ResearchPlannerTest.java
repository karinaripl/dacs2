package com.trustworthyq.core.ai.service.impl;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class ResearchPlannerTest {
    @Test
    void selectsResearchSequenceFromUserIntentWithoutCalculatingBusinessResults() {
        var dependencies = ResearchPlanner.plan("Исследуй связи и зависимости договора");
        var collection = ResearchPlanner.plan("Сделай сводку по всему сбору");
        var analyzedCollection = ResearchPlanner.plan("Попроси агента проанализировать сбор");
        var retention = ResearchPlanner.plan("Можно ли архивировать файл и какой срок хранения?");

        assertThat(dependencies.intent()).isEqualTo(ResearchPlanner.Intent.DEPENDENCIES);
        assertThat(dependencies.steps()).contains("выполнить getDependencyResearch");
        assertThat(dependencies.skills()).extracting(ResearchSkillCatalog.Skill::id)
                .containsExactly("dependency-analysis");
        assertThat(collection.intent()).isEqualTo(ResearchPlanner.Intent.COLLECTION);
        assertThat(collection.steps().getFirst()).isEqualTo("getCollectionSummary");
        assertThat(analyzedCollection.intent()).isEqualTo(ResearchPlanner.Intent.COLLECTION);
        assertThat(analyzedCollection.skills()).extracting(ResearchSkillCatalog.Skill::id)
                .containsExactly("reporting-recommendation");
        assertThat(retention.intent()).isEqualTo(ResearchPlanner.Intent.RETENTION);
        assertThat(retention.steps()).contains("проверить применимые правила хранения");
    }

    @Test
    void everyPlanCarriesFiniteExecutionLimits() {
        var plan = ResearchPlanner.plan("compare these two documents");

        assertThat(plan.intent()).isEqualTo(ResearchPlanner.Intent.COMPARISON);
        assertThat(ResearchPlanner.MAX_TOOL_CALLS).isEqualTo(8);
        assertThat(ResearchPlanner.MAX_DURATION_SECONDS).isEqualTo(180);
        assertThat(plan.instructions()).contains("не более 8", "180 секунд", "сообщи о неполноте",
                "цель, выполненные проверки", "подтверждённые факты с доказательствами", "для простого вопроса ответь кратко");
    }

    @Test
    void catalogRegistersFiveVersionedSkillsAndPlannerComposesApplicableWorkflows() {
        var all = ResearchSkillCatalog.all();
        var combined = ResearchPlanner.plan("Сравни документы, проверь связи, аудит, сроки хранения и подготовь отчёт");

        assertThat(all).hasSize(5).allSatisfy(skill -> {
            assertThat(skill.id()).isNotBlank();
            assertThat(skill.name()).isNotBlank();
            assertThat(skill.purpose()).isNotBlank();
            assertThat(skill.version()).matches("\\d+\\.\\d+");
            assertThat(skill.inputs()).isNotEmpty();
            assertThat(skill.tools()).isNotEmpty();
            assertThat(skill.steps()).isNotEmpty();
            assertThat(skill.verificationRules()).isNotEmpty();
            assertThat(skill.resultShape()).isNotBlank();
            assertThat(skill.constraints()).isNotBlank();
        });
        assertThat(combined.skills()).extracting(ResearchSkillCatalog.Skill::id)
                .containsExactly("document-analysis", "usage-history", "dependency-analysis",
                        "retention-analysis", "reporting-recommendation");
        assertThat(combined.steps()).contains("проверить качество и покрытие аудита", "ограниченно обойти входящие/исходящие пути",
                "проверить блокировки и ограничения анализа");
        assertThat(combined.instructions()).contains("сверять количества с totalFiles/totalMatching");
    }

    @ParameterizedTest
    @CsvSource({
            "'Проанализируй документ договора', document-analysis",
            "'Проанализируй сбор', reporting-recommendation",
            "'Проанализировать сбор', reporting-recommendation",
            "'Проверь историю использования и аудит', usage-history",
            "'Исследуй связи документа', dependency-analysis",
            "'Какой срок хранения и можно ли архивировать?', retention-analysis",
            "'Подготовь отчёт по всему сбору', reporting-recommendation"
    })
    void eachSpecializedSkillIsSelectableFromItsUserIntent(String prompt, String expectedSkill) {
        assertThat(ResearchPlanner.plan(prompt).skills()).extracting(ResearchSkillCatalog.Skill::id)
                .contains(expectedSkill);
    }

    @Test
    void focusedIntentDoesNotSelectUnrelatedDocumentSkill() {
        assertThat(ResearchPlanner.plan("Проверь историю использования и покрытие аудита").skills())
                .extracting(ResearchSkillCatalog.Skill::id).containsExactly("usage-history");
        assertThat(ResearchPlanner.plan("Сделай сводку по всему сбору").skills())
                .extracting(ResearchSkillCatalog.Skill::id).containsExactly("reporting-recommendation");
    }

    @Test
    void everySkillToolNameMapsToAnAnnotatedTypedAgentTool() {
        Map<String, Method> tools = Arrays.stream(OllamaChatServiceImpl.ScoringTools.class.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(Tool.class))
                .collect(Collectors.toMap(Method::getName, method -> method));

        assertThat(ResearchSkillCatalog.all()).flatExtracting(ResearchSkillCatalog.Skill::tools)
                .allSatisfy(name -> {
                    assertThat(tools).containsKey(name);
                    Method method = tools.get(name);
                    assertThat(method.getReturnType()).isNotEqualTo(void.class);
                    assertThat(Arrays.stream(method.getParameters())
                            .allMatch(parameter -> parameter.isAnnotationPresent(ToolParam.class))).isTrue();
                });
    }
}
