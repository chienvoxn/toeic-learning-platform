package com.toeic.content.listening;

import static com.toeic.content.listening.entrypoints.ListeningController.BASE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.toeic.content.listening.core.ExerciseQuestion;
import com.toeic.content.listening.core.ExerciseQuestion.Options;
import com.toeic.content.listening.core.ExerciseService;
import com.toeic.content.listening.core.ListeningException;
import com.toeic.content.listening.entrypoints.ExerciseController;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

class ListeningExerciseUnitTest {
    @Test
    void textLimitsUseCodePointsAfterTrimAndNormalizeEmptyExplanation() {
        String emoji = "🙂";
        String maxPrompt = emoji.repeat(500);
        String maxChoice = emoji.repeat(200);
        var options = new Options(" " + maxChoice + " ", " second  ", " third ", null);
        var question = ExerciseQuestion.create(1, " " + maxPrompt + " ", options, "A", " \n ", null, null);
        assertThat(question.prompt()).isEqualTo(maxPrompt);
        assertThat(question.options()).containsEntry("A", maxChoice).containsEntry("B", "second")
                .doesNotContainKey("D");
        assertThat(question.explanation()).isNull();
        assertThat(ExerciseQuestion.create(1, "Prompt", options, "B", emoji.repeat(1000), 1, 2).explanation())
                .isEqualTo(emoji.repeat(1000));

        assertInvalid("prompt", () -> ExerciseQuestion.create(1, maxPrompt + emoji, options, "A", null, null, null));
        assertInvalid("options.A", () -> ExerciseQuestion.create(1, "Prompt",
                new Options(maxChoice + emoji, "B", "C", null), "A", null, null, null));
        assertInvalid("explanation", () -> ExerciseQuestion.create(1, "Prompt", options, "A", emoji.repeat(1001),
                null, null));
    }

    @Test
    void disabledListeningDoesNotRegisterExerciseBeansOrRoutes() {
        new WebApplicationContextRunner()
                .withUserConfiguration(ListeningConfiguration.class, ExerciseController.class, MvcConfiguration.class)
                .withPropertyValues("listening.enabled=false")
                .run(context -> {
                    assertThat(context).hasNotFailed().doesNotHaveBean(ExerciseService.class)
                            .doesNotHaveBean(ExerciseController.class);
                    var mvc = MockMvcBuilders.webAppContextSetup(context).build();
                    var id = UUID.randomUUID();
                    mvc.perform(get(BASE + "/lessons/{id}/exercises", id)).andExpect(status().isNotFound());
                    mvc.perform(put(BASE + "/lessons/{id}/exercises", id)).andExpect(status().isNotFound());
                    mvc.perform(get(BASE + "/internal/lessons/{id}/exercise-snapshot", id))
                            .andExpect(status().isNotFound());
                });
    }

    private static void assertInvalid(String field, Runnable action) {
        assertThatExceptionOfType(ListeningException.class).isThrownBy(action::run).satisfies(error -> {
            assertThat(error.code()).isEqualTo("VALIDATION_FAILED");
            assertThat(error.details().get("field")).isEqualTo(field);
        });
    }

    @EnableWebMvc
    static class MvcConfiguration {}
}
