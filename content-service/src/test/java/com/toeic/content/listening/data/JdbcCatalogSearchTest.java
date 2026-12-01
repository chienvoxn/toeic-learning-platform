package com.toeic.content.listening.data;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class JdbcCatalogSearchTest {
    @Test
    void escapesLikeWildcardsAndEscapeCharacterAndLeavesBackslashLiteral() {
        assertThat(JdbcLessonRepository.literalContainsPattern("100%_Plan\\!"))
                .isEqualTo("%100!%!_Plan\\!!%");
    }
}
