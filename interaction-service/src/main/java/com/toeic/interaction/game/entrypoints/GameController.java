package com.toeic.interaction.game.entrypoints;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;
import com.toeic.interaction.adapters.security.TokenService;
import com.toeic.interaction.game.core.GameRules;
import com.toeic.interaction.game.core.GameService;
import com.toeic.interaction.game.core.GameStore;

@RestController
@RequestMapping("/api/v1/interactions/game")
public class GameController {
    private static final Logger LOG = LoggerFactory.getLogger(GameController.class);
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_GOAL_BODY_BYTES = 1024;
    private final TokenService tokens;
    private final GameService game;
    private final ObjectReader json;

    public GameController(TokenService tokens, GameService game, ObjectMapper mapper) {
        this.tokens = tokens;
        this.game = game;
        this.json = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
    }

    @GetMapping("/me")
    GameService.Profile profile(HttpServletRequest request) {
        return game.profile(learner(request));
    }

    @GetMapping("/me/ledger")
    LedgerPage ledger(HttpServletRequest request) {
        UUID learner = learner(request);
        int page = number(request, "page", 0);
        int size = number(request, "size", 20);
        if (page < 0) {
            throw new InvalidField("page");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new InvalidField("size");
        }
        return new LedgerPage(game.ledger(learner, page, size), page, size);
    }

    @GetMapping("/badges")
    List<GameService.BadgeStatus> badges(HttpServletRequest request) {
        return game.badges(learner(request));
    }

    @PutMapping("/me/goal")
    Goal setGoal(HttpServletRequest request) throws java.io.IOException {
        UUID learner = learner(request);
        byte[] body = request.getInputStream().readNBytes(MAX_GOAL_BODY_BYTES + 1);
        if (body.length > MAX_GOAL_BODY_BYTES) {
            throw new InvalidField("dailyGoalXp");
        }
        int goal;
        try {
            var root = json.readTree(body);
            if (root == null || !root.isObject() || root.size() != 1) {
                throw new InvalidField("dailyGoalXp");
            }
            var value = root.path("dailyGoalXp");
            if (!value.isIntegralNumber()
                    || !value.canConvertToInt() || !GameRules.GOALS.contains(value.asInt())) {
                throw new InvalidField("dailyGoalXp");
            }
            goal = value.asInt();
        } catch (JacksonException e) {
            throw new InvalidField("dailyGoalXp");
        }
        game.setGoal(learner, goal);
        return new Goal(goal);
    }

    private UUID learner(HttpServletRequest request) {
        return tokens.require(request.getHeader(HttpHeaders.AUTHORIZATION)).userId();
    }

    private static int number(HttpServletRequest request, String field, int defaultValue) {
        String value = request.getParameter(field);
        try {
            return value == null ? defaultValue : Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new InvalidField(field);
        }
    }

    @ExceptionHandler(InvalidField.class)
    ResponseEntity<ErrorBody> invalid(InvalidField error) {
        return ResponseEntity.badRequest().body(
                new ErrorBody("VALIDATION_FAILED", "Invalid request field", Map.of("field", error.field)));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ErrorBody> unauthorized(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode())
                .body(new ErrorBody("UNAUTHORIZED", "Authentication is required", null));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorBody> unexpected(Exception error) {
        LOG.error("Unexpected game endpoint error ({})", error.getClass().getSimpleName());
        return ResponseEntity.internalServerError()
                .body(new ErrorBody("INTERNAL_ERROR", "Unexpected server error", null));
    }

    record LedgerPage(List<GameStore.LedgerEntry> items, int page, int size) {}
    record Goal(int dailyGoalXp) {}
    record ErrorBody(String code, String message, Map<String, String> details) {}

    private static final class InvalidField extends RuntimeException {
        private final String field;

        private InvalidField(String field) {
            this.field = field;
        }
    }
}
