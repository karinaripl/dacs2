package com.trustworthyq.core.ai.service.impl;

import com.trustworthyq.core.chat.dto.MessageResponse;
import com.trustworthyq.core.chat.enums.MessageRole;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.trustworthyq.core.ai.service.impl.DacsExplanation.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class DacsExplanationTest {
    @Test
    void distinguishesExplanationFromCollectionAndDocumentEvidence() {
        assertQuestion("Почему истечение минимума само по себе не разрешает удаление документа?", Purpose.RESTRICTION, Fact.MINIMUM);
        assertQuestion("Если минимальные пять лет уже прошли, уберёт ли DACS запрет автоматически?", Purpose.RESTRICTION, Fact.MINIMUM);
        assertQuestion("Как система определяет, что документ устарел?", Purpose.ALGORITHM, Fact.AGING);
        assertQuestion("Что происходит, когда я изменяю шаблон хранения?", Purpose.SETTINGS, Fact.TEMPLATE_CHANGE);
        assertQuestion("Почему система не может определить срок хранения некоторых документов?", Purpose.RESTRICTION, Fact.UNKNOWN_TERM);
        assertThat(assess("Почему дата изменения не равна дате последнего использования и как считается старение?", List.of())
                .explanatory()).isTrue();
        for (String question : List.of("Какие файлы можно рассмотреть для удаления и почему?",
                "Какие старые документы нельзя удалить из-за сроков хранения?",
                "Почему в файловой системе нет строгих кандидатов на удаление?",
                "Почему акт выполненных работ необходимо хранить до 2030 года?",
                "Какие файлы содержат ПДн и какие политики к ним применены?",
                "Как начать оптимизацию с учётом зависимостей?",
                "Почему нельзя удалить brief.docx?")) {
            assertThat(assess(question, List.of()).explanatory()).as(question).isFalse();
        }
    }

    @Test
    void shortFollowUpInheritsScopeOfPreviousUserQuestion() {
        var conceptual = userTurn("Почему истечение нормативного минимума само по себе не разрешает удаление?");
        var intermediate = userTurn("А если он уже истёк?");
        var followUp = assess("Почему?", List.of(conceptual, intermediate));
        assertThat(followUp.purpose()).isEqualTo(Purpose.FOLLOW_UP);
        assertThat(followUp.fallback()).containsExactly(Fact.MINIMUM);
        assertThat(assess("Почему?", List.of(userTurn("Какие файлы можно удалить?"))).explanatory()).isFalse();
    }

    @Test
    void changingScopeWinsOverRecentRetentionDiscussion() {
        var history = List.of(userTurn("Почему истечение минимума само по себе не разрешает удаление?"));
        assertThat(assess("А какие нормативные законы есть в системе?", history).purpose()).isEqualTo(Purpose.CATALOG);
        assertThat(assess("Что входит в каталог нормативных политик?", history).purpose()).isEqualTo(Purpose.CATALOG);
        assertThat(assess("Какие документы моего сбора им соответствуют?",
                List.of(userTurn("Какие нормативные политики есть в системе?"))).purpose()).isEqualTo(Purpose.POLICY_MATCHES);
        var algorithm = assess("Я про систему спрашиваю, как работает определение кандидатов на удаление?", history);
        assertThat(algorithm.purpose()).isEqualTo(Purpose.ALGORITHM);
        assertThat(algorithm.context()).isEmpty();
        assertThat(algorithm.select("MINIMUM")).containsExactly(Fact.DELETE_ALGORITHM);
        assertThat(assess("Почему на ФС и S3 результаты отличаются?", history).hints())
                .containsExactly(Fact.DELETE_ALGORITHM);
        assertThat(assess("По каким признакам отбираются файлы для устранения?", history).hints())
                .containsExactly(Fact.DELETE_ALGORITHM);
        assertThat(assess("Как рассчитывается потенциальная экономия?", history).hints()).containsExactly(Fact.SAVINGS);
        assertThat(OllamaChatServiceImpl.renderCatalog()).contains("Первичные учётные документы",
                "Документы учётной политики", "ст. 29 ч. 1", "ст. 29 ч. 2", "1 января следующего года");
    }

    @Test
    void deicticGraphQuestionUsesIndividuallyResolvedDocumentAcrossTopicChange() {
        var resolved = mock(MessageResponse.class);
        when(resolved.role()).thenReturn(MessageRole.AGENT);
        when(resolved.content()).thenReturn("**Файл:** `file:///docs/акт выполненных работ.txt`");
        String followUp = ResearchPlanner.resolveReference("Какие связи есть у этого акта?",
                List.of(resolved, userTurn("Как система строит граф?")));
        assertThat(ResearchPlanner.documentReference(followUp)).isEqualTo("file:///docs/акт выполненных работ.txt");
        assertThat(ResearchPlanner.plan(followUp, List.of(), true).intent()).isEqualTo(ResearchPlanner.Intent.DEPENDENCIES);
    }

    @Test
    void onlyRecognizedModelCodesCanSelectFacts() {
        var question = assess("Как вообще работает DACS?", List.of());
        assertThat(question.select("AGING")).containsExactly(Fact.AGING);
        assertThat(question.select("AGING unknown")).isEmpty();
        var restriction = assess("Почему истечение минимума не разрешает удаление?", List.of());
        assertThat(restriction.select("ARCHIVE")).containsExactly(Fact.MINIMUM);
        assertThat(restriction.select("ARCHIVE MINIMUM")).containsExactly(Fact.MINIMUM);
    }

    private static void assertQuestion(String text, Purpose purpose, Fact expected) {
        var question = assess(text, List.of());
        assertThat(question.purpose()).isEqualTo(purpose);
        assertThat(question.hints()).containsExactly(expected);
    }

    private static MessageResponse userTurn(String content) {
        var turn = mock(MessageResponse.class);
        when(turn.role()).thenReturn(MessageRole.USER);
        when(turn.content()).thenReturn(content);
        return turn;
    }
}
