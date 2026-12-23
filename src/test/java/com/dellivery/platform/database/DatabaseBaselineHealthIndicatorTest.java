package com.dellivery.platform.database;

import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Status;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

class DatabaseBaselineHealthIndicatorTest {

    @Test
    void readyWithBaseline() {
        var indicator = indicatorWith(() -> true);
        assertThat(indicator.health().getStatus()).isEqualTo(Status.UP);
    }

    @Test
    void downWithoutBaseline() {
        var indicator = indicatorWith(() -> false);
        assertThat(indicator.health().getStatus()).isEqualTo(Status.DOWN);
    }

    @Test
    void downWithoutLeakingDatabaseException() {
        var indicator = indicatorWith(() -> {
            throw new DataAccessResourceFailureException("internal diagnostic");
        });

        var health = indicator.health();
        assertThat(health.getStatus()).isEqualTo(Status.DOWN);
        assertThat(health.getDetails()).isEmpty();
    }

    private static DatabaseBaselineHealthIndicator indicatorWith(Supplier<Boolean> databaseResult) {
        JdbcTemplate jdbc = new JdbcTemplate() {
            @Override
            public <T> T queryForObject(String sql, Class<T> requiredType) {
                return requiredType.cast(databaseResult.get());
            }
        };
        return new DatabaseBaselineHealthIndicator(jdbc);
    }
}
