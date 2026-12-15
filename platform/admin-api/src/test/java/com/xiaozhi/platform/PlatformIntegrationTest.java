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
import org.springframework.context.annotation.Import;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@org.springframework.test.context.TestPropertySource(properties={"WECHAT_MP_APPID=", "WECHAT_OPEN_APPID="})
@Import(PlatformIntegrationTest.TestController.class)
class PlatformIntegrationTest extends IntegrationTest {
    @Autowired Flyway flyway;

    @Test
    void healthReportsReadinessWithoutConnectionDetails() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());
    }

    @Test
    void unconfiguredWeChatIsHiddenAndReturnsExplicitError() throws Exception {
        mvc.perform(get("/api/app/auth/wechat/options")).andExpect(jsonPath("$.mp").value(false));
        mvc.perform(get("/api/app/auth/wechat/authorize-url").param("scene","mp"))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("WECHAT_NOT_CONFIGURED"));
    }

    @Test
    void openApiDescribesHealth() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi").isString())
                .andExpect(jsonPath("$.paths['/actuator/health'].get").exists());
    }

    @Test
    void loginSchemasExposeTheRightFieldsForEachClient() throws Exception {
        var spec = body(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()));
        for (String path : new String[]{"/api/admin/auth/login", "/api/app/auth/email/login"}) {
            String ref = spec.get("paths").get(path).at("/post/requestBody/content/application~1json/schema/$ref").asText();
            var fields = spec.at(ref.substring(1)).get("properties");
            assertThat(fields.has("password")).isEqualTo(path.contains("/admin/"));
            assertThat(fields.has("code")).isEqualTo(path.contains("/app/"));
        }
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
