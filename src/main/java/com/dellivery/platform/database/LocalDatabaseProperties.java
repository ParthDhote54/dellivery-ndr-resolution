package com.dellivery.platform.database;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "dellivery.database", ignoreUnknownFields = false)
record LocalDatabaseProperties(
        @Min(1) @Max(65535) int port,
        @NotBlank @Pattern(regexp = "dellivery_[a-z0-9_]{1,32}") String name,
        @NotBlank String password
) {
    @Override
    public String toString() {
        return "LocalDatabaseProperties[port=%d, name=%s]".formatted(port, name);
    }
}
