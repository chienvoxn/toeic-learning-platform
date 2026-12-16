package com.toeic.content.media.service;

import com.toeic.content.adapters.security.TokenService.Actor;
import com.toeic.content.media.core.EntitlementUnavailable;
import com.toeic.content.media.core.MediaEntitlementPort;
import com.toeic.content.media.core.QuizMediaKind;
import com.toeic.content.media.core.QuizMediaRecord;
import com.toeic.content.media.core.QuizMediaStatus;
import com.toeic.content.media.data.JdbcQuizMediaRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@Service
public class QuizMediaRead {
    private final JdbcQuizMediaRepository registry;
    private final MediaEntitlementPort entitlements;

    public QuizMediaRead(JdbcQuizMediaRepository registry, MediaEntitlementPort entitlements) {
        this.registry = registry;
        this.entitlements = entitlements;
    }

    public QuizMediaRecord publicMedia(String file) {
        return registry.findPublicMedia(file).orElseThrow(QuizMediaRead::notFound);
    }

    public QuizMediaRecord contextMedia(UUID quiz, UUID question, QuizMediaKind kind, Actor actor,
                                       boolean adminRoute) {
        if (adminRoute && !actor.can("rbac:manage")) throw notFound();
        var context = registry.findContextMedia(quiz, question, kind).orElseThrow(QuizMediaRead::notFound);
        if (adminRoute || (actor.can("content:write") && actor.userId().equals(context.ownerId()))) {
            return context.media();
        }
        if (!context.published() || actor.hasRole("TEACHER")) throw notFound();
        if (context.premium() && !entitled(actor.userId(), quiz)) throw new PremiumRequired();
        return context.media();
    }

    public QuizMediaRecord internalMedia(String file) {
        return registry.findByFileName(file).filter(media -> media.status() == QuizMediaStatus.READY)
                .orElseThrow(QuizMediaRead::notFound);
    }

    public QuizMediaRecord upload(UUID media, UUID uploader) {
        return registry.findUnlinkedUpload(media, uploader).orElseThrow(QuizMediaRead::notFound);
    }

    private boolean entitled(UUID userId, UUID quizId) {
        try {
            return entitlements.canReadPremiumMedia(userId, quizId);
        } catch (RuntimeException ex) {
            throw new EntitlementUnavailable();
        }
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    public static final class PremiumRequired extends RuntimeException {}
}
