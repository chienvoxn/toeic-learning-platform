package com.toeic.identity;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ListeningPermissionMigrationTest {

    private static final String MIGRATION_DIRECTORY = "/db/migration/";

    @Test
    void v4OnlyAddsPrivateListeningPermissionAndGrantsItToThreeRoles() throws IOException {
        String path = MIGRATION_DIRECTORY + "V4__listening_permissions.sql";
        try (var migration = getClass().getResourceAsStream(path)) {
            assertNotNull(migration, "Missing migration: " + path);
            String sql = new String(migration.readAllBytes(), StandardCharsets.UTF_8);
            String expectedSql = """
                    INSERT INTO identity_permissions VALUES
                      ('listening:private:write','Create and manage own private listening lessons and media');
                    INSERT INTO identity_role_permissions VALUES
                      ('LEARNER','listening:private:write'),
                      ('TEACHER','listening:private:write'),
                      ('ADMIN','listening:private:write');
                    """;

            assertEquals(expectedSql.strip().replaceAll("\\s+", " "),
                    sql.strip().replaceAll("\\s+", " "),
                    "V4 must contain only the permission INSERT and the three role grants");
        }
    }

    @Test
    void earlierIdentityMigrationsRemainOnClasspath() {
        for (String filename : new String[]{"V1__identity.sql", "V2__credentials.sql", "V3__rbac.sql"}) {
            String path = MIGRATION_DIRECTORY + filename;
            assertNotNull(getClass().getResource(path), "Missing migration: " + path);
        }
    }
}
