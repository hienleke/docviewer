package com.keyloop.operate.docviewer.api;

import com.keyloop.operate.docviewer.application.service.SearchDocumentsService;
import com.keyloop.operate.docviewer.infrastructure.config.ExternalApiProperties;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ActuatorHealthTest {

    private static final PostgreSQLContainer<?> POSTGRES = new StablePortPostgres();

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.datasource.hikari.connection-timeout", () -> "2000");
        registry.add("spring.datasource.hikari.validation-timeout", () -> "1000");
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ExternalApiProperties timeouts;

    @Value("${docviewer.sales.base-url}")
    private String salesBaseUrl;

    @Value("${docviewer.service.base-url}")
    private String serviceBaseUrl;

    @Test
    @Order(1)
    void livenessAndReadinessStayUpWhenSalesAndServiceAreUnreachable() throws Exception {
        Duration budget = timeouts.connectTimeout().plus(timeouts.responseTimeout());
        assertThat(budget).isLessThan(SearchDocumentsService.AGGREGATION_DEADLINE);
        assertThat(SearchDocumentsService.AGGREGATION_DEADLINE.minus(budget))
                .isGreaterThanOrEqualTo(Duration.ofMillis(500));
        assertThat(salesBaseUrl).isEqualTo("http://sales.test");
        assertThat(serviceBaseUrl).isEqualTo("http://service.test");
        assertThat(productionProperty("management.endpoints.web.exposure.include")).isEqualTo("health");
        assertThat(productionProperty("management.endpoint.health.probes.enabled")).isEqualTo("true");
        assertThat(productionProperty("management.endpoint.health.group.liveness.include")).isEqualTo("livenessState");
        assertThat(productionProperty("management.endpoint.health.group.readiness.include"))
                .isEqualTo("readinessState,db");
        assertThat(productionProperty("management.endpoint.health.show-details")).isEqualTo("never");
        assertThat(productionProperty("management.endpoint.health.show-components")).isEqualTo("never");
        assertThat(productionProperty("management.endpoint.env.show-values")).isEqualTo("never");
        assertThat(productionProperty("management.endpoint.configprops.show-values")).isEqualTo("never");
        assertThat(productionProperty("server.error.include-message")).isEqualTo("never");
        assertThat(productionProperty("server.error.include-binding-errors")).isEqualTo("never");
        assertThat(productionProperty("server.error.include-stacktrace")).isEqualTo("never");
        assertThat(productionProperty("server.max-http-request-header-size")).isEqualTo("8KB");

        mvc.perform(get("/api/v1/vehicles/{vin}/documents", "1HGCM82633A004352"))
                .andExpect(status().isBadGateway());

        assertUp("/actuator/health/liveness");
        assertUp("/actuator/health/readiness");
        mvc.perform(get("/actuator/env")).andExpect(status().isNotFound());
        mvc.perform(get("/actuator/beans")).andExpect(status().isNotFound());
        mvc.perform(get("/actuator/configprops")).andExpect(status().isNotFound());
        mvc.perform(get("/actuator/metrics")).andExpect(status().isNotFound());
        mvc.perform(get("/actuator/heapdump")).andExpect(status().isNotFound());
        mvc.perform(get("/actuator/threaddump")).andExpect(status().isNotFound());
        mvc.perform(get("/actuator/loggers")).andExpect(status().isNotFound());
        mvc.perform(get("/actuator/mappings")).andExpect(status().isNotFound());
        mvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist())
                .andExpect(content().string(not(containsString("password"))))
                .andExpect(content().string(not(containsString("docviewer"))));
    }

    @Test
    @Order(2)
    void readinessGoesDownWhenPostgreSqlStopsAndLivenessStaysUp() throws Exception {
        POSTGRES.stop();

        assertUp("/actuator/health/liveness");
        awaitReadiness(503, "DOWN");
    }

    @Test
    @Order(3)
    void readinessComesBackWhenPostgreSqlStartsAgain() throws Exception {
        POSTGRES.start();

        assertUp("/actuator/health/liveness");
        awaitReadiness(200, "UP");
    }

    private static String productionProperty(String key) throws Exception {
        Properties properties = new Properties();
        try (var reader = Files.newBufferedReader(Path.of("src/main/resources/application.properties"))) {
            properties.load(reader);
        }
        return properties.getProperty(key);
    }

    private void assertUp(String path) throws Exception {
        mvc.perform(get(path))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    private void awaitReadiness(int httpStatus, String bodyStatus) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        AssertionError last = null;
        while (System.nanoTime() < deadline) {
            try {
                mvc.perform(get("/actuator/health/readiness"))
                        .andExpect(status().is(httpStatus))
                        .andExpect(jsonPath("$.status").value(bodyStatus));
                return;
            } catch (AssertionError error) {
                last = error;
                Thread.sleep(500);
            }
        }
        if (last != null) {
            throw last;
        }
    }

    private static final class StablePortPostgres extends PostgreSQLContainer<StablePortPostgres> {

        private static final int HOST_PORT = 55432;

        private StablePortPostgres() {
            super("postgres:16-alpine");
            addFixedExposedPort(HOST_PORT, 5432);
        }
    }
}
