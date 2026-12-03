package com.toeic.identity.entrypoints;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.toeic.identity.adapters.security.TokenService;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest(properties = "auth.jwt-secret=rbac-database-it-signing-key-only")
class RbacServiceDatabaseIT {
    private static final String PATH = "/ms/v1/identity/admin/users/{id}/roles";
    private static final String SCHEMA = "rbac_it_" + UUID.randomUUID().toString().replace("-", "");
    private static DriverManagerDataSource database;

    @Autowired private JdbcTemplate jdbc;
    @Autowired private IdentityDirectoryController controller;
    @Autowired private TokenService tokens;
    private MockMvc mvc;
    private UUID actor;
    private UUID target;
    private String authorization;

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry) {
        String url = requiredEnvironment("TOEIC_TEST_DB_URL");
        String user = requiredEnvironment("TOEIC_TEST_DB_USER");
        String password = requiredEnvironment("TOEIC_TEST_DB_PASSWORD");
        database = new DriverManagerDataSource(url, user, password);
        registry.add("spring.datasource.url", () -> url + (url.contains("?") ? "&" : "?")
                + "currentSchema=" + SCHEMA);
        registry.add("spring.datasource.username", () -> user);
        registry.add("spring.datasource.password", () -> password);
        registry.add("spring.flyway.schemas", () -> SCHEMA);
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
    }

    private static String requiredEnvironment(String name) {
        String value = System.getenv(name);
        assertThat(value).as("%s must be set for RbacServiceDatabaseIT", name).isNotBlank();
        return value;
    }

    @AfterAll
    static void dropTestSchema() {
        if (database != null) {
            new JdbcTemplate(database).execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
        jdbc.update("DELETE FROM identity_user_roles");
        jdbc.update("DELETE FROM identity_users");
        actor = createUser("LEARNER", "ADMIN");
        target = createUser("LEARNER", "TEACHER");
        authorization = "Bearer " + tokens.issue(actor, Set.of("ADMIN"), Set.of("rbac:manage"));
    }

    @Test
    void postGrantsTeacherAndRetainsLearner() throws Exception {
        UUID learner = createUser("LEARNER");

        mvc.perform(post(PATH, learner).header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"TEACHER\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roles.length()").value(2));

        assertRoles(learner, "LEARNER", "TEACHER");
    }

    @Test
    void putReplacingTeacherWithLearnerRemovesTeacher() throws Exception {
        replace(target, "{\"role\":\"LEARNER\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roles.length()").value(1))
                .andExpect(jsonPath("$.roles[0]").value("LEARNER"));

        assertRoles(target, "LEARNER");
    }

    @Test
    void putRejectsEmptyRoleSelectionAndPreservesRoles() throws Exception {
        replace(target, "{}").andExpect(status().isBadRequest());

        assertRoles(target, "LEARNER", "TEACHER");
    }

    @Test
    void putRejectsSelfDemotionEvenWithAnotherAdmin() throws Exception {
        createUser("LEARNER", "ADMIN");

        replace(actor, "{\"role\":\"LEARNER\"}").andExpect(status().isForbidden())
                .andExpect(result -> assertThat(result.getResolvedException())
                        .isInstanceOfSatisfying(ResponseStatusException.class,
                                error -> assertThat(error.getReason()).isEqualTo("Cannot remove your own ADMIN role")));

        assertRoles(actor, "LEARNER", "ADMIN");
    }

    @Test
    void putRejectsRemovingLastAdminFromAnotherAccount() throws Exception {
        UUID lastAdmin = createUser("LEARNER", "ADMIN");
        // The actor still holds a valid token issued before their ADMIN role was removed.
        jdbc.update("DELETE FROM identity_user_roles WHERE user_id = ? AND role_code = 'ADMIN'", actor);

        replace(lastAdmin, "{\"role\":\"LEARNER\"}").andExpect(status().isConflict())
                .andExpect(result -> assertThat(result.getResolvedException())
                        .isInstanceOfSatisfying(ResponseStatusException.class,
                                error -> assertThat(error.getReason()).isEqualTo("Cannot remove the last ADMIN role")));

        assertRoles(lastAdmin, "LEARNER", "ADMIN");
    }

    private ResultActions replace(UUID user, String body) throws Exception {
        return mvc.perform(put(PATH, user).header("Authorization", authorization)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private UUID createUser(String... roles) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO identity_users (user_id, email, display_name, password_hash) VALUES (?, ?, ?, ?)",
                id, id + "@example.test", "RBAC test user", "unused-test-credential");
        for (String role : roles) {
            jdbc.update("INSERT INTO identity_user_roles (user_id, role_code) VALUES (?, ?)", id, role);
        }
        return id;
    }

    private void assertRoles(UUID user, String... expected) {
        assertThat(jdbc.queryForList("SELECT role_code FROM identity_user_roles WHERE user_id = ?", String.class, user))
                .containsExactlyInAnyOrder(expected);
    }
}
