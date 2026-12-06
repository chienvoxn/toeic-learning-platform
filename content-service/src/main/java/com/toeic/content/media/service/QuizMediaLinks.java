package com.toeic.content.media.service;

import com.toeic.content.core.QuizQuestion;
import com.toeic.content.media.core.LegacyMediaReferenceParser;
import com.toeic.content.media.core.QuizMediaKind;
import com.toeic.content.media.core.QuizMediaRecord;
import com.toeic.content.media.core.QuizMediaStatus;
import com.toeic.content.media.data.JdbcQuizMediaRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class QuizMediaLinks {
    private final JdbcQuizMediaRepository repository;

    public QuizMediaLinks(JdbcQuizMediaRepository repository) {
        this.repository = repository;
    }

    private record Reference(QuizMediaKind role, String value) {}
    private record Slot(UUID questionId, Reference reference, String fileName) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public void replace(UUID actor, UUID quizId, List<QuizQuestion> previous, List<QuizQuestion> next) {
        repository.lockAgainstLegacyVerifier();
        var existing = new HashSet<Reference>();
        for (QuizQuestion question : previous) {
            existing.add(reference(QuizMediaKind.AUDIO, question.audioUrl));
            existing.add(reference(QuizMediaKind.IMAGE, question.imageUrl));
        }

        var slots = new ArrayList<Slot>();
        var names = new TreeSet<String>();
        for (QuizQuestion question : next) {
            addSlot(slots, names, question.questionId, reference(QuizMediaKind.AUDIO, question.audioUrl));
            addSlot(slots, names, question.questionId, reference(QuizMediaKind.IMAGE, question.imageUrl));
        }

        var mediaByName = new HashMap<String, Optional<QuizMediaRecord>>();
        for (String name : names) {
            mediaByName.put(name, repository.lockByFileName(name));
        }

        repository.retireQuizLinks(quizId);
        for (Slot slot : slots) {
            QuizMediaRecord media = slot.fileName() == null
                    ? null : mediaByName.get(slot.fileName()).orElse(null);
            if (canLink(media, actor, slot.reference().role())) {
                repository.linkQuestion(media.mediaId(), quizId, slot.questionId(), slot.reference().role());
            } else if (!existing.contains(slot.reference())) {
                throw new InvalidReference();
            }
        }
    }

    private static boolean canLink(QuizMediaRecord media, UUID actor, QuizMediaKind role) {
        if (media == null || media.kind() != role || media.verifiedAt() == null) {
            return false;
        }
        if (media.legacy()) {
            return media.status() == QuizMediaStatus.READY;
        }
        return actor.equals(media.uploaderUserId())
                && (media.status() == QuizMediaStatus.UNLINKED || media.status() == QuizMediaStatus.READY);
    }

    private static Reference reference(QuizMediaKind role, String value) {
        return new Reference(role, value == null ? "" : value.strip());
    }

    private static void addSlot(List<Slot> slots, TreeSet<String> names, UUID questionId, Reference reference) {
        if (reference.value().isEmpty()) {
            return;
        }
        var parsed = LegacyMediaReferenceParser.classify(reference.value());
        if (parsed.fileName() != null) {
            names.add(parsed.fileName());
        }
        slots.add(new Slot(questionId, reference, parsed.fileName()));
    }

    public static final class InvalidReference extends RuntimeException {}
}
