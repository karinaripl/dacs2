package com.trustworthyq.core.ai.service.impl;

import org.junit.jupiter.api.Test;

import java.util.List;

import static com.trustworthyq.core.ai.service.impl.ResearchPlanner.Intent.*;
import static org.assertj.core.api.Assertions.assertThat;

class RetentionPlannerTest {
    @Test
    void retentionScopeTakesPrecedenceOverAnExecutionWord() {
        assertThat(ResearchPlanner.plan("Что подпадает под федеральные законы и когда файлы можно удалить?", List.of(), true).intent())
                .isEqualTo(RETENTION);
        assertThat(ResearchPlanner.plan("Какие файлы содержат ПДн и какие политики к ним применены?", List.of(), true).intent())
                .isEqualTo(RETENTION);
        assertThat(ResearchPlanner.plan("Как начать оптимизацию с учётом зависимостей?", List.of(), true).intent())
                .isEqualTo(OPTIMIZATION_WITH_DEPENDENCIES);
    }

    @Test
    void preservesStandaloneRecommendationAndPiiRoutes() {
        assertThat(ResearchPlanner.plan("Какие файлы можно рассмотреть для удаления?", List.of(), true).intent()).isEqualTo(DELETE);
        assertThat(ResearchPlanner.plan("Какие документы содержат персональные данные?", List.of(), true).intent()).isEqualTo(PII);
        assertThat(ResearchPlanner.plan("Какие пользовательские шаблоны у меня настроены?", List.of(), true).intent()).isEqualTo(TEMPLATES);
        assertThat(ResearchPlanner.plan("Какие дубликаты лучше сохранить?", List.of(), true).intent()).isEqualTo(DUPLICATES);
        assertThat(ResearchPlanner.plan("Какие проблемы есть в моём хранилище и с чего начать оптимизацию?", List.of(), true).intent())
                .isEqualTo(OPTIMIZATION);
    }
}
