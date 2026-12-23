package com.dellivery.platform.database;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class LocalDatabaseConfigurationTest {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(LocalDatabaseConfiguration.class);

    @Test
    void refusesMissingDatabaseSettings() {
        context.run(app -> assertThat(app.getStartupFailure())
                .hasRootCauseInstanceOf(BindValidationException.class));
    }

    @Test
    void refusesOutOfRangePort() {
        context.withPropertyValues(
                        "dellivery.database.port=65536",
                        "dellivery.database.name=dellivery_test",
                        "dellivery.database.password=synthetic-test-value")
                .run(app -> assertThat(app.getStartupFailure())
                        .hasRootCauseInstanceOf(BindValidationException.class));
    }

    @Test
    void rejectsDatabaseNameWithUrlParameters() {
        context.withPropertyValues(
                        "dellivery.database.port=5432",
                        "dellivery.database.name=dellivery_test?sslmode=disable",
                        "dellivery.database.password=synthetic-test-value")
                .run(app -> assertThat(app.getStartupFailure())
                        .hasRootCauseInstanceOf(BindValidationException.class));
    }

    @Test
    void configuresOnlyLoopbackAndOmitsPasswordFromStringRepresentation() {
        context.withPropertyValues(
                        "dellivery.database.port=15432",
                        "dellivery.database.name=dellivery_test",
                        "dellivery.database.password=synthetic-test-value")
                .run(app -> {
                    assertThat(app).hasSingleBean(HikariDataSource.class);
                    assertThat(app.getBean(HikariDataSource.class).getJdbcUrl())
                            .isEqualTo("jdbc:postgresql://127.0.0.1:15432/dellivery_test");
                    assertThat(app.getBean(LocalDatabaseProperties.class).toString())
                            .doesNotContain("synthetic-test-value");
                });
    }
}
