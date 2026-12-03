package com.toeic.content.data.persistence;

import com.toeic.content.core.Quiz;
import com.toeic.content.core.QuizQuestion;
import java.util.List;
import org.springframework.stereotype.Repository;

@Repository
public class QuizWriter {
    private final QuizRepo quizzes;
    private final QuizQuestionRepo questions;

    public QuizWriter(QuizRepo quizzes, QuizQuestionRepo questions) {
        this.quizzes = quizzes;
        this.questions = questions;
    }

    public Quiz insert(Quiz quiz, List<QuizQuestion> rows) {
        Quiz saved = quizzes.save(quiz);
        questions.saveAll(rows);
        return saved;
    }

    public void flush() {
        quizzes.flush();
    }
}
