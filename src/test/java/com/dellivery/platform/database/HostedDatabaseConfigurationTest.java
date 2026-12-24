package com.dellivery.platform.database;

import com.zaxxer.hikari.HikariDataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;

class HostedDatabaseConfigurationTest {
    @TempDir Path temp;
    @Test void separatesRolesAndEnforcesTlsForPreparedHostedProfile() throws Exception {
        Path ca=Files.createFile(temp.resolve("synthetic-ca.pem"));
        new ApplicationContextRunner().withInitializer(context->context.getEnvironment().setActiveProfiles("hosted"))
                .withUserConfiguration(HostedDatabaseConfiguration.class,LocalDatabaseConfiguration.class)
                .withPropertyValues("dellivery.hosted.database.host=db.example.invalid","dellivery.hosted.database.port=5432",
                        "dellivery.hosted.database.name=dellivery","dellivery.hosted.database.runtime-user=runtime",
                        "dellivery.hosted.database.runtime-password=synthetic-value","dellivery.hosted.database.migration-user=migration",
                        "dellivery.hosted.database.migration-password=synthetic-other-value","dellivery.hosted.database.root-certificate="+ca)
                .run(context->{
                    assertThat(context).hasNotFailed();
                    var runtime=context.getBean("runtimeDataSource",HikariDataSource.class);
                    var migration=context.getBean("migrationDataSource",HikariDataSource.class);
                    assertThat(runtime.getUsername()).isNotEqualTo(migration.getUsername());
                    assertThat(migration.getMaximumPoolSize()).isGreaterThanOrEqualTo(2);
                    assertThat(runtime.getDataSourceProperties().getProperty("sslmode")).isEqualTo("verify-full");
                    assertThat(migration.getDataSourceProperties().getProperty("sslmode")).isEqualTo("verify-full");
                    assertThat(runtime.getJdbcUrl()).isEqualTo("jdbc:postgresql://db.example.invalid:5432/dellivery");
                });
    }
}
