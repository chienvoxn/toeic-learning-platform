package com.toeic.content.listening;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.toeic.content.listening.core.Lesson;
import com.toeic.content.listening.core.ListeningException;
import com.toeic.content.listening.core.TranscriptValidation;
import com.toeic.content.listening.core.YoutubeUrl;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ListeningLessonUnitTest {
    @ParameterizedTest
    @ValueSource(strings = {
            "https://www.youtube.com/watch?v=aBcD_123-Xy&t=9",
            "https://youtube.com/watch?list=playlist&v=aBcD_123-Xy",
            "https://m.youtube.com/shorts/aBcD_123-Xy",
            "https://youtu.be/aBcD_123-Xy?si=abc",
            "https://www.youtube-nocookie.com/embed/aBcD_123-Xy"
    })
    void extractsYoutubeIdWithoutNetwork(String value) {
        // AT-L06
        assertThat(YoutubeUrl.videoId(value)).isEqualTo("aBcD_123-Xy");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://www.youtube.com/watch?v=aBcD_123-Xy",
            "https://youtube.com.evil.com/watch?v=aBcD_123-Xy",
            "https://user@youtube.com/watch?v=aBcD_123-Xy",
            "javascript:alert(1)",
            "data:text/html,test",
            "https://youtube.com/playlist?list=test",
            "https://youtube.com/watch?list=test",
            "https://www.youtube.com/@channel",
            "https://www.youtube.com/watch?v=short",
            "https://youtu.be/aBcD_123%2dXy",
            "https://youtube.com/watch?v=aBcD_123-Xy&v=aBcD_123-Xy",
            "https://youtube.com:81/watch?v=aBcD_123-Xy",
            "https://youtube.com/watch?v=short&key=ignored"
    })
    void rejectsInvalidYoutubeUrlWithoutEchoingIt(String value) {
        // AT-L07
        assertThatThrownBy(() -> YoutubeUrl.videoId(value)).isInstanceOfSatisfying(ListeningException.class, error -> {
            assertThat(error.code()).isEqualTo("INVALID_YOUTUBE_URL");
            assertThat(error).hasMessage("Invalid YouTube URL").hasNoCause();
        });
    }

    @Test
    void acceptsAdjacentSegmentsAndVerbatimText() {
        var first = new Lesson.Segment(0, 100, "<script>hello</script>");
        var second = new Lesson.Segment(100, 101, "c".repeat(500));
        TranscriptValidation.validate(List.of(first, second));
        TranscriptValidation.validate(List.of());
    }

    @Test
    void rejectsNullNegativeBackwardsOverlappingOrTooLongSegments() {
        var first = new Lesson.Segment(1, 5, "one");
        for (List<Lesson.Segment> invalid : List.of(Arrays.asList(first, null),
                List.of(new Lesson.Segment(null, 1, "null start")),
                List.of(new Lesson.Segment(-1, 1, "negative start")),
                List.of(new Lesson.Segment(1, 1, "empty range")),
                List.of(first, new Lesson.Segment(4, 6, "overlap")),
                List.of(first, new Lesson.Segment(0, 1, "backwards")),
                List.of(new Lesson.Segment(0, 1, "x".repeat(501))),
                List.of(new Lesson.Segment(0, 1, null)))) {
            assertThatThrownBy(() -> TranscriptValidation.validate(invalid))
                    .isInstanceOfSatisfying(ListeningException.class,
                            error -> assertThat(error.code()).isEqualTo("VALIDATION_FAILED"));
        }
    }
}
