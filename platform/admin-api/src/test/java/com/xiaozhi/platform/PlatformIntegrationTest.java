package com.xiaozhi.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.RequestDispatcher;
import java.sql.SQLException;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
@Import(PlatformIntegrationTest.TestController.class)
class PlatformIntegrationTest {
    @Container
    static final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4");

    @Container
    static final GenericContainer<?> redis = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", mysql::getJdbcUrl);
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        registry.add("spring.data.redis.password", () -> "");
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired Flyway flyway;

    @Test
    void healthReportsReadinessWithoutConnectionDetails() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());
    }

    @Test
    void openApiDescribesHealth() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi").isString())
                .andExpect(jsonPath("$.paths['/actuator/health'].get").exists());
    }

    @Test
    void missingResourcesReturnJson() throws Exception {
        mvc.perform(get("/api/missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    @Test
    void servletErrorsShareTheSameFormatAndKeepTheirStatus() throws Exception {
        mvc.perform(get("/error"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        mvc.perform(get("/error").requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 405))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
    }

    @RestController
    static class TestController {
        @GetMapping("/test/failure")
        void fail(@RequestParam int id) {
            throw new IllegalStateException("sensitive-value");
        }
    }

    @Test
    void invalidInputAndUnexpectedFailuresHideDetails() throws Exception {
        mvc.perform(get("/test/failure").param("id", "sensitive-value"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(content().string(not(containsString("sensitive-value"))));
        mvc.perform(get("/test/failure").param("id", "1"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(content().string(not(containsString("sensitive-value"))));
    }

    @Test
    void migrationIsRepeatableWithoutReapplyingVersions() {
        flyway.validate();
        assertThat(flyway.info().applied()).isNotEmpty();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
    }

    @Test
    @Transactional
    void deviceIdsAreCaseSensitiveAndBoundDevicesRequireAnOwner() {
        String create = "INSERT INTO device (device_id, model) VALUES (?, 'CoreS3')";
        db.update(create, "Demo");
        db.update(create, "demo");
        assertThatThrownBy(() -> db.update(create, "Demo")).isInstanceOf(DuplicateKeyException.class);
        assertThatThrownBy(() -> db.update("UPDATE device SET status = 'BOUND' WHERE device_id = 'Demo'"))
                .rootCause().isInstanceOfSatisfying(SQLException.class, error ->
                        assertThat(error.getErrorCode()).isEqualTo(3819)); // MySQL ER_CHECK_CONSTRAINT_VIOLATED
    }

    @Test
    @Transactional
    void configVersionsAreUniquePerDevice() {
        db.update("INSERT INTO device (device_id, model) VALUES ('first', 'CoreS3'), ('second', 'CoreS3')");
        String insert = """
                INSERT INTO device_config (device_id, version, config_json, updated_by)
                SELECT id, 1, JSON_OBJECT(), 'system' FROM device WHERE device_id = ?
                """;
        assertThat(db.update(insert, "first")).isOne();
        assertThat(db.update(insert, "second")).isOne();
        assertThatThrownBy(() -> db.update(insert, "first")).isInstanceOf(DuplicateKeyException.class);
    }
}
