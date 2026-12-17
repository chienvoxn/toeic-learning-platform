package com.toeic.content.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.toeic.content.exam.core.ExamBlueprint;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class ExamBlueprintTest {
    @Test
    void validatesAllSevenPartsAndMediaReferences() throws Exception {
        assertThat(ExamBlueprint.validate(ExamFixture.manifest(1))).containsOnlyKeys("clip.mp3", "photo.png");
        assertThat(ExamBlueprint.parts()).extracting(ExamBlueprint.Part::questionCount)
                .containsExactly(6, 25, 39, 30, 30, 16, 54);
    }

    @Test
    void rejectsWrongCountAndWrongGroupShape() throws Exception {
        // Remove from the last part so prior positions remain valid and count is the first failure.
        var last = ExamFixture.manifest(1);
        ((ArrayNode) last.at("/sections/6/groups")).remove(14);
        assertThatThrownBy(() -> ExamBlueprint.validate(last)).hasMessageContaining("wrong question count");
        var shape = ExamFixture.manifest(1);
        ((ObjectNode) shape.at("/sections/2/groups/0")).put("kind", "talk");
        assertThatThrownBy(() -> ExamBlueprint.validate(shape)).hasMessageContaining("invalid group in Part 3");
    }

    @Test
    void rejectsPartTwoChoiceDAndDiscontinuousPositions() throws Exception {
        var choices = ExamFixture.manifest(1);
        ((ObjectNode) choices.at("/sections/1/groups/0/questions/0/choices")).put("D", "Choice D");
        assertThatThrownBy(() -> ExamBlueprint.validate(choices)).isInstanceOf(IllegalArgumentException.class);
        var position = ExamFixture.manifest(1);
        ((ObjectNode) position.at("/sections/0/groups/0/questions/0")).put("examPosition", 2);
        assertThatThrownBy(() -> ExamBlueprint.validate(position)).hasMessageContaining("continuous");
    }
}
