package com.olivesmart.observation.controller;

import com.olivesmart.observation.config.ObservationAuthProperties;
import com.olivesmart.observation.config.ObservationSecurityConfig;
import com.olivesmart.observation.dto.StudyAreaSummary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;

import java.lang.reflect.Proxy;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(InternalStudyAreaController.class)
@Import({ObservationSecurityConfig.class, InternalStudyAreaControllerTest.StubConfig.class})
class InternalStudyAreaControllerTest {

    private static final UUID MEKNES_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID UNKNOWN_ID = UUID.fromString("99999999-9999-4999-8999-999999999999");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private StubJdbcTemplate jdbc;

    @BeforeEach
    void reset() {
        jdbc.area = new StudyAreaSummary(MEKNES_ID, "Meknès – oliveraies");
    }

    @Test
    void rejectsRequestWithoutTokenWith401() throws Exception {
        mockMvc.perform(get("/internal/areas/{areaId}", MEKNES_ID))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsTokenWithoutAreaReadScopeWith403() throws Exception {
        mockMvc.perform(get("/internal/areas/{areaId}", MEKNES_ID)
                        .with(jwt().authorities(
                                new SimpleGrantedAuthority("TOKEN_KIND_SERVICE"),
                                new SimpleGrantedAuthority("SCOPE_access:read"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void returnsAreaSummaryWhenAuthorizedWithAreaReadScope() throws Exception {
        mockMvc.perform(get("/internal/areas/{areaId}", MEKNES_ID)
                        .with(jwt().authorities(
                                new SimpleGrantedAuthority("TOKEN_KIND_SERVICE"),
                                new SimpleGrantedAuthority("SCOPE_area:read"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(MEKNES_ID.toString()))
                .andExpect(jsonPath("$.name").value("Meknès – oliveraies"));
    }

    @Test
    void returns404WhenStudyAreaDoesNotExist() throws Exception {
        jdbc.area = null;

        mockMvc.perform(get("/internal/areas/{areaId}", UNKNOWN_ID)
                        .with(jwt().authorities(
                                new SimpleGrantedAuthority("TOKEN_KIND_SERVICE"),
                                new SimpleGrantedAuthority("SCOPE_area:read"))))
                .andExpect(status().isNotFound());
    }

    @TestConfiguration
    @EnableConfigurationProperties(ObservationAuthProperties.class)
    static class StubConfig {
        @Bean
        StubJdbcTemplate jdbcTemplate() {
            return new StubJdbcTemplate();
        }
    }

    static final class StubJdbcTemplate extends JdbcTemplate {
        StudyAreaSummary area;

        @Override
        public void afterPropertiesSet() {
            // No DataSource required for WebMvc slice stub.
        }

        @Override
        public <T> List<T> query(String sql, RowMapper<T> rowMapper, Object... args) {
            if (area == null) {
                return List.of();
            }
            ResultSet rs = (ResultSet) Proxy.newProxyInstance(
                    ResultSet.class.getClassLoader(),
                    new Class<?>[]{ResultSet.class},
                    (proxy, method, methodArgs) -> switch (method.getName()) {
                        case "getObject" -> area.id();
                        case "getString" -> area.name();
                        default -> throw new UnsupportedOperationException(method.getName());
                    }
            );
            try {
                return List.of(rowMapper.mapRow(rs, 0));
            } catch (SQLException e) {
                throw new RuntimeException(e);
            }
        }
    }
}
