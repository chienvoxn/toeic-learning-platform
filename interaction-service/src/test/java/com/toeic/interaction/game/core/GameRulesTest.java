package com.toeic.interaction.game.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class GameRulesTest {
    @Test
    void economyAndLevelBoundariesMatchTheApprovedContract() {
        assertThat(GameRules.flashcardXp(false)).isEqualTo(5);
        assertThat(GameRules.flashcardXp(true)).isEqualTo(8);
        assertThat(GameRules.Source.FLASHCARD.dailyCap()).isEqualTo(150);
        assertThat(GameRules.Source.LISTENING_EXERCISE.dailyCap()).isEqualTo(120);
        assertThat(GameRules.listeningXp(79, 100)).isEqualTo(20);
        assertThat(GameRules.listeningXp(4, 5)).isEqualTo(30);
        assertThat(GameRules.GOALS).containsExactlyInAnyOrder(20, 50, 100);
        assertThat(GameRules.DEFAULT_GOAL).isEqualTo(50);
        assertThat(GameRules.GOAL_REWARD).isEqualTo(25);
        assertThat(GameRules.level(99)).isEqualTo(1);
        assertThat(GameRules.level(100)).isEqualTo(2);
        assertThat(GameRules.level(299)).isEqualTo(2);
        assertThat(GameRules.level(300)).isEqualTo(3);
        assertThat(GameRules.level(999)).isEqualTo(4);
        assertThat(GameRules.level(1000)).isEqualTo(5);
        assertThat(GameRules.level(4500)).isEqualTo(10);
    }

    @Test
    void eventIdUsesApprovedNamespaceAndCanonicalUtf8Key() {
        assertThat(GameEventIds.NAMESPACE).isEqualTo(UUID.fromString("37e35ebd-245b-446f-975d-1a4e1f8f8e66"));
        assertThat(GameEventIds.forActivity(
                "vocab.review:00000000-0000-4000-8000-000000000001:00000000-0000-4000-8000-000000000002:1"))
                .isEqualTo(UUID.fromString("09366729-88c4-53d0-82e0-e1def4a10a17"));
    }

    @Test
    void allApprovedBadgesUseTheContractThresholds() {
        assertThat(GameRules.BadgeRule.values())
                .extracting(rule -> rule.name() + ":" + rule.metric + ":" + rule.threshold)
                .containsExactly("FIRST_REVIEW:REVIEW:1", "REVIEWS_100:REVIEW:100", "REVIEWS_1000:REVIEW:1000",
                        "STREAK_3:STREAK:3", "STREAK_7:STREAK:7", "STREAK_30:STREAK:30",
                        "FIRST_LISTENING_EXERCISE:LISTENING:1", "LISTENING_10:LISTENING:10",
                        "DAILY_GOAL_7:GOAL:7", "LEVEL_5:LEVEL:5", "LEVEL_10:LEVEL:10");
    }
}
