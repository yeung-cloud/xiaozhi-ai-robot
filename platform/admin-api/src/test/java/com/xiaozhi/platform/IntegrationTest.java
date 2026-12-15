package com.xiaozhi.platform;

import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public abstract class IntegrationTest {
    protected static final String PASSWORD = UUID.randomUUID().toString();
    protected static final String INTERNAL = UUID.randomUUID().toString();
    private static final String SECRET = UUID.randomUUID().toString();

    @Container
    static final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4");

    @Container
    static final GenericContainer<?> redis = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> mysql.getJdbcUrl() + (mysql.getJdbcUrl().contains("?") ? "&" : "?") + "connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true");
        registry.add("JWT_SECRET", () -> SECRET);
        registry.add("PLATFORM_INTERNAL_TOKEN", () -> INTERNAL);
        registry.add("ADMIN_BOOTSTRAP_USERNAME", () -> "operator");
        registry.add("ADMIN_BOOTSTRAP_PASSWORD", () -> PASSWORD);
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        registry.add("spring.data.redis.password", () -> "");
    }

    @Autowired protected MockMvc mvc;
    @Autowired protected JdbcTemplate db;
    @Autowired protected com.fasterxml.jackson.databind.ObjectMapper json;

    protected com.fasterxml.jackson.databind.JsonNode body(org.springframework.test.web.servlet.ResultActions call)
            throws Exception {
        return json.readTree(call.andReturn().getResponse().getContentAsByteArray());
    }

    protected String adminToken() throws Exception {
        return body(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .post("/api/admin/auth/login").contentType("application/json")
                .content(json.writeValueAsBytes(java.util.Map.of("username", "operator", "password", PASSWORD))))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()))
                .get("accessToken").asText();
    }
}
