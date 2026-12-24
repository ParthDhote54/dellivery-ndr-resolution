package com.dellivery.platform.database;

import java.nio.file.Files;
import java.nio.file.Path;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.flyway.autoconfigure.FlywayDataSource;
import org.springframework.context.annotation.*;

@Configuration(proxyBeanMethods=false)
@Profile("hosted")
@EnableConfigurationProperties(HostedDatabaseProperties.class)
class HostedDatabaseConfiguration {
    @Bean @Primary
    HikariDataSource runtimeDataSource(HostedDatabaseProperties settings){
        return source(settings,settings.runtimeUser(),settings.runtimePassword(),4);
    }
    @Bean @FlywayDataSource
    HikariDataSource migrationDataSource(HostedDatabaseProperties settings){
        return source(settings,settings.migrationUser(),settings.migrationPassword(),2);
    }
    private static HikariDataSource source(HostedDatabaseProperties settings,String user,String password,int poolSize){
        if(settings.runtimeUser().equals(settings.migrationUser())||!Files.isRegularFile(Path.of(settings.rootCertificate())))
            throw new IllegalArgumentException("Hosted PostgreSQL requires distinct roles and a trusted CA file");
        var source=new HikariDataSource();
        source.setJdbcUrl("jdbc:postgresql://%s:%d/%s".formatted(settings.host(),settings.port(),settings.name()));
        source.setUsername(user);source.setPassword(password);
        source.setMaximumPoolSize(poolSize);source.setMinimumIdle(0);
        source.setConnectionTimeout(10000);source.setValidationTimeout(2000);
        source.setConnectionInitSql("SET TIME ZONE 'UTC'");
        source.addDataSourceProperty("connectTimeout","10");
        source.addDataSourceProperty("socketTimeout","15");
        source.addDataSourceProperty("sslmode","verify-full");
        source.addDataSourceProperty("sslrootcert",settings.rootCertificate());
        return source;
    }
}
