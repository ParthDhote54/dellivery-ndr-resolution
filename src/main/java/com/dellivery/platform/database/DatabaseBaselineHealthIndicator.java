package com.dellivery.platform.database;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component("databaseBaseline")
class DatabaseBaselineHealthIndicator implements HealthIndicator {

    private final JdbcTemplate jdbc;

    DatabaseBaselineHealthIndicator(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Health health() {
        // Flyway validates all migrations at startup. Check the required baseline on the live connection.
        try {
            Boolean present = jdbc.queryForObject("""
                    SELECT to_regclass('public.tenant') IS NOT NULL
                        AND to_regclass('public.ndr_case') IS NOT NULL
                        AND EXISTS (
                            SELECT 1 FROM public.flyway_schema_history
                            WHERE version = '1' AND success
                        )
                        AND EXISTS (
                            SELECT 1 FROM public.flyway_schema_history
                            WHERE version = '2' AND success
                        )
                        AND EXISTS (
                            SELECT 1 FROM public.flyway_schema_history
                            WHERE version = '3' AND success
                        )
                        AND EXISTS (
                            SELECT 1 FROM public.flyway_schema_history
                            WHERE version = '4' AND success
                        )
                        AND EXISTS (
                            SELECT 1 FROM public.flyway_schema_history
                            WHERE version = '5' AND success
                        )
                        AND EXISTS (
                            SELECT 1 FROM public.flyway_schema_history
                            WHERE version = '6' AND success
                        )
                        AND EXISTS (
                            SELECT 1 FROM public.flyway_schema_history
                            WHERE version = '7' AND success
                        )
                        AND EXISTS (
                            SELECT 1 FROM public.flyway_schema_history
                            WHERE version = '8' AND success
                        )
                    """, Boolean.class);
            return Boolean.TRUE.equals(present) ? Health.up().build() : Health.down().build();
        } catch (DataAccessException unavailable) {
            return Health.down().build();
        }
    }
}
