package com.dellivery.platform.database;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix="dellivery.hosted.database",ignoreUnknownFields=false)
record HostedDatabaseProperties(
        @NotBlank @Pattern(regexp="[A-Za-z0-9.-]{1,253}") String host,
        @Min(1) @Max(65535) int port,
        @NotBlank @Pattern(regexp="[A-Za-z0-9_]{1,63}") String name,
        @NotBlank String runtimeUser,@NotBlank String runtimePassword,
        @NotBlank String migrationUser,@NotBlank String migrationPassword,
        @NotBlank String rootCertificate) {
    @Override public String toString(){return "Hosted PostgreSQL settings (protected credentials)";}
}
