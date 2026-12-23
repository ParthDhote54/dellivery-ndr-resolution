package com.dellivery.platform.web;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

@Configuration(proxyBeanMethods = false)
class HealthAccessConfiguration {

    @Bean
    SecurityFilterChain healthOnly(HttpSecurity http) {
        var paths = PathPatternRequestMatcher.withDefaults();
        return http
                .authorizeHttpRequests(access -> access
                        .requestMatchers(
                                paths.matcher(HttpMethod.GET, "/actuator/health/liveness"),
                                paths.matcher(HttpMethod.GET, "/actuator/health/readiness"))
                        .permitAll()
                        .anyRequest().denyAll())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, failure) ->
                                response.setStatus(HttpServletResponse.SC_FORBIDDEN))
                        .accessDeniedHandler((request, response, failure) ->
                                response.setStatus(HttpServletResponse.SC_FORBIDDEN)))
                .build();
    }
}
