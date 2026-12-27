package com.dellivery;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.ConfigurableWebServerApplicationContext;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DelliveryFoundationIT {

    private static final String READINESS_PATH = "/actuator/health/readiness";
    private static final String LIVENESS_PATH = "/actuator/health/liveness";
    private static final String INSERT_TENANT = "INSERT INTO public.tenant (id) VALUES (?)";
    private static final String MIGRATION_TIMES = """
            SELECT installed_on FROM public.flyway_schema_history
            WHERE version IN ('1', '9') AND success
            ORDER BY installed_rank
            """;

    @Test
    void migratesEnforcesTenantIdentityAndRestartsWithoutReapplying() throws Exception {
        requireFreshTestDatabase();
        UUID tenantId = UUID.randomUUID();
        try (HttpClient client = HttpClient.newHttpClient()) {
            var installedAt = applyBaselineAndInsertFixture(client, tenantId);
            verifyRestartAndRemoveFixture(client, tenantId, installedAt);
        }
    }

    private List<Timestamp> applyBaselineAndInsertFixture(HttpClient client, UUID tenantId) throws Exception {
        try (var app = startApplication()) {
            var jdbc = app.getBean(JdbcTemplate.class);
            var tx = new TransactionTemplate(app.getBean(PlatformTransactionManager.class));
            assertThat(jdbc.queryForObject("SHOW server_version_num", Integer.class))
                    .isBetween(170000, 179999);
            assertThat(jdbc.queryForObject("SHOW TIME ZONE", String.class)).isEqualTo("UTC");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM public.flyway_schema_history WHERE success", Long.class))
                    .isEqualTo(9L);
            var installedAt = jdbc.queryForList(MIGRATION_TIMES, Timestamp.class);
            assertThat(installedAt).hasSize(2).doesNotContainNull();

            assertHealth(client, app, READINESS_PATH, 200, "UP");
            assertHealth(client, app, LIVENESS_PATH, 200, "UP");
            assertClosed(client, app, "GET", "/actuator");
            assertClosed(client, app, "GET", "/actuator/health");
            assertClosed(client, app, "GET", "/actuator/env");
            assertClosed(client, app, "POST", READINESS_PATH);
            assertClosed(client, app, "POST", "/api/eval/conversations");
            assertClosed(client, app, "POST", "/api/eval/conversations/local-test/messages");

            tx.executeWithoutResult(status -> assertThat(jdbc.update(INSERT_TENANT, tenantId)).isEqualTo(1));
            assertThatThrownBy(() -> tx.executeWithoutResult(status -> jdbc.update(INSERT_TENANT, tenantId)))
                    .isInstanceOf(DuplicateKeyException.class)
                    .rootCause().isInstanceOfSatisfying(SQLException.class, failure ->
                            assertThat(failure.getSQLState()).isEqualTo("23505"));
            return installedAt;
        }
    }

    private void verifyRestartAndRemoveFixture(
            HttpClient client, UUID tenantId, List<Timestamp> installedAt
    ) throws Exception {
        try (var app = startApplication()) {
            var jdbc = app.getBean(JdbcTemplate.class);
            try {
                assertHealth(client, app, READINESS_PATH, 200, "UP");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM public.flyway_schema_history WHERE success", Long.class))
                    .isEqualTo(9L);
                assertThat(jdbc.queryForList(MIGRATION_TIMES, Timestamp.class)).isEqualTo(installedAt);
                OffsetDateTime createdAt = jdbc.queryForObject(
                        "SELECT created_at FROM public.tenant WHERE id = ?",
                        (row, rowNumber) -> row.getObject("created_at", OffsetDateTime.class), tenantId);
                assertThat(createdAt).isNotNull();
            } finally {
                assertThat(jdbc.update("DELETE FROM public.tenant WHERE id = ?", tenantId)).isEqualTo(1);
            }
        }
    }

    private static void requireFreshTestDatabase() throws SQLException {
        assertThat(System.getenv("DELLIVERY_DB_NAME"))
                .as("integration tests require a dedicated disposable dellivery_it database")
                .isEqualTo("dellivery_it");
        int port = Integer.parseInt(System.getenv("DELLIVERY_DB_PORT"));
        assertThat(port).isBetween(1, 65535);
        assertThat(System.getenv("DELLIVERY_DB_PASSWORD")).isNotBlank();
        try (var connection = DriverManager.getConnection(
                "jdbc:postgresql://127.0.0.1:%d/dellivery_it?connectTimeout=2&socketTimeout=5".formatted(port),
                "dellivery", System.getenv("DELLIVERY_DB_PASSWORD"));
             var statement = connection.prepareStatement("""
                     SELECT to_regclass('public.tenant') IS NULL
                         AND to_regclass('public.flyway_schema_history') IS NULL
                     """);
             var result = statement.executeQuery()) {
            assertThat(result.next() && result.getBoolean(1))
                    .as("integration tests require a fresh database with no tenant or Flyway table")
                    .isTrue();
        }
    }

    private static ConfigurableWebServerApplicationContext startApplication() {
        return (ConfigurableWebServerApplicationContext) new SpringApplicationBuilder(DelliveryApplication.class)
                .profiles("local")
                .run("--server.port=0", "--spring.main.banner-mode=off");
    }

    private static void assertHealth(
            HttpClient client, ConfigurableWebServerApplicationContext app, String path, int status, String expected
    ) throws Exception {
        var response = request(client, app, "GET", path);
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.body()).isEqualTo("{\"status\":\"%s\"}".formatted(expected));
    }

    private static void assertClosed(
            HttpClient client, ConfigurableWebServerApplicationContext app, String method, String path
    ) throws Exception {
        var response = request(client, app, method, path);
        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).isEmpty();
    }

    private static HttpResponse<String> request(
            HttpClient client, ConfigurableWebServerApplicationContext app, String method, String path
    ) throws Exception {
        var uri = URI.create("http://127.0.0.1:" + app.getWebServer().getPort() + path);
        var request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(10))
                .method(method, HttpRequest.BodyPublishers.noBody())
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
