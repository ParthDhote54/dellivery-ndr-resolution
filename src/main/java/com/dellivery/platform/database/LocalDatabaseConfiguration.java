package com.dellivery.platform.database;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("!hosted")
@EnableConfigurationProperties(LocalDatabaseProperties.class)
class LocalDatabaseConfiguration {

    @Bean
    HikariDataSource dataSource(LocalDatabaseProperties database) {
        HikariDataSource source = new HikariDataSource();
        source.setJdbcUrl("jdbc:postgresql://127.0.0.1:%d/%s".formatted(database.port(), database.name()));
        source.setUsername("dellivery");
        source.setPassword(database.password());
        source.setMaximumPoolSize(4);
        source.setMinimumIdle(0);
        source.setConnectionTimeout(2_000);
        source.setValidationTimeout(1_000);
        source.setConnectionInitSql("SET TIME ZONE 'UTC'");
        source.addDataSourceProperty("connectTimeout", "2");
        source.addDataSourceProperty("socketTimeout", "5");
        return source;
    }
}
