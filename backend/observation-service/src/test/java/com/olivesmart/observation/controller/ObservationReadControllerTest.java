package com.olivesmart.observation.controller;

import com.olivesmart.observation.client.AuthAccessClient;
import com.olivesmart.observation.config.ObservationAuthProperties;
import com.olivesmart.observation.config.ObservationSecurityConfig;
import com.olivesmart.observation.dto.DatasetStatisticsDto;
import com.olivesmart.observation.dto.GeoJsonPage;
import com.olivesmart.observation.security.AreaAccessService;
import com.olivesmart.observation.service.InternalDatasetService;
import com.olivesmart.observation.service.ObservationReadService;
import com.olivesmart.observation.service.ResourceAreaResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ObservationReadController.class)
@Import({ObservationSecurityConfig.class, ObservationReadControllerTest.StubConfig.class})
class ObservationReadControllerTest {

    private static final UUID DATASET_ID = UUID.fromString("190dd400-30df-4b78-b1aa-125c51d32c95");
    private static final UUID AREA_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID USER_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private StubObservationReadService service;

    @BeforeEach
    void resetStub() {
        service.reset();
    }

    private static JwtRequestPostProcessor humanReaderJwt() {
        return jwt()
                .jwt(j -> j.subject(USER_ID.toString()))
                .authorities(
                        new SimpleGrantedAuthority("TOKEN_KIND_USER"),
                        new SimpleGrantedAuthority("ROLE_LECTEUR")
                );
    }

    @Test
    void getMapReturnsGeoJsonFeatureCollectionWithValidAndMaskedInvalidFeatures() throws Exception {
        UUID pixel1 = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID pixel2 = UUID.fromString("00000000-0000-0000-0000-000000000002");

        service.mapResponse = new GeoJsonPage(
                "FeatureCollection",
                DATASET_ID,
                2024,
                16,
                LocalDate.of(2024, 4, 15),
                2,
                pixel2,
                List.of(
                        new GeoJsonPage.Feature(
                                "Feature",
                                pixel1,
                                new GeoJsonPage.PointGeometry("Point", List.of(-5.35, 33.83)),
                                new GeoJsonPage.PixelProperties(
                                        pixel1, "PX_001", LocalDate.of(2024, 4, 16),
                                        0.62f, 0.34f, 0.12f, 0.45f, true
                                )
                        ),
                        new GeoJsonPage.Feature(
                                "Feature",
                                pixel2,
                                new GeoJsonPage.PointGeometry("Point", List.of(-5.34, 33.84)),
                                new GeoJsonPage.PixelProperties(
                                        pixel2, "PX_002", null,
                                        null, null, null, null, false
                                )
                        )
                )
        );

        mockMvc.perform(get("/api/v1/observations/map")
                        .with(humanReaderJwt())
                        .param("datasetVersion", DATASET_ID.toString())
                        .param("year", "2024")
                        .param("week", "16"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("FeatureCollection"))
                .andExpect(jsonPath("$.datasetVersion").value(DATASET_ID.toString()))
                .andExpect(jsonPath("$.year").value(2024))
                .andExpect(jsonPath("$.week").value(16))
                .andExpect(jsonPath("$.weekStart").value("2024-04-15"))
                .andExpect(jsonPath("$.count").value(2))
                .andExpect(jsonPath("$.nextCursor").value(pixel2.toString()))
                .andExpect(jsonPath("$.features.length()").value(2))
                .andExpect(jsonPath("$.features[0].type").value("Feature"))
                .andExpect(jsonPath("$.features[0].id").value(pixel1.toString()))
                .andExpect(jsonPath("$.features[0].geometry.type").value("Point"))
                .andExpect(jsonPath("$.features[0].geometry.coordinates[0]").value(-5.35))
                .andExpect(jsonPath("$.features[0].geometry.coordinates[1]").value(33.83))
                .andExpect(jsonPath("$.features[0].properties.pixelId").value(pixel1.toString()))
                .andExpect(jsonPath("$.features[0].properties.sourcePixelId").value("PX_001"))
                .andExpect(jsonPath("$.features[0].properties.sceneDate").value("2024-04-16"))
                .andExpect(jsonPath("$.features[0].properties.valid").value(true))
                .andExpect(jsonPath("$.features[1].properties.valid").value(false))
                .andExpect(jsonPath("$.features[1].properties.ndvi").value(nullValue()))
                .andExpect(jsonPath("$.features[1].properties.ndre").value(nullValue()))
                .andExpect(jsonPath("$.features[1].properties.ndwi").value(nullValue()))
                .andExpect(jsonPath("$.features[1].properties.savi").value(nullValue()));

        assertThat(service.lastLimit).isEqualTo(1000);
        assertThat(service.lastBbox).isNull();
        assertThat(service.lastCursor).isNull();
    }

    @Test
    void getMapReturnsEmptyFeatureCollectionWithNullNextCursor() throws Exception {
        service.mapResponse = new GeoJsonPage(
                "FeatureCollection",
                DATASET_ID,
                2024,
                16,
                LocalDate.of(2024, 4, 15),
                0,
                null,
                List.of()
        );

        mockMvc.perform(get("/api/v1/observations/map")
                        .with(humanReaderJwt())
                        .param("datasetVersion", DATASET_ID.toString())
                        .param("year", "2024")
                        .param("week", "16")
                        .param("bbox", "0,0,1,1")
                        .param("limit", "2000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("FeatureCollection"))
                .andExpect(jsonPath("$.count").value(0))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()))
                .andExpect(jsonPath("$.features").isArray())
                .andExpect(jsonPath("$.features.length()").value(0));

        assertThat(service.lastBbox).isEqualTo("0,0,1,1");
        assertThat(service.lastLimit).isEqualTo(2000);
    }

    @Test
    void getMapReturnsBadRequestForInvalidUuidOrCursorOrMissingParams() throws Exception {
        mockMvc.perform(get("/api/v1/observations/map")
                        .with(humanReaderJwt())
                        .param("datasetVersion", "not-a-uuid")
                        .param("year", "2024")
                        .param("week", "16"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/observations/map")
                        .with(humanReaderJwt())
                        .param("datasetVersion", DATASET_ID.toString())
                        .param("year", "2024")
                        .param("week", "16")
                        .param("cursor", "bad-cursor"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/observations/map")
                        .with(humanReaderJwt())
                        .param("datasetVersion", DATASET_ID.toString())
                        .param("year", "2024"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void getMapPropagatesNotFoundAndConflictStatuses() throws Exception {
        service.mapError = new ResponseStatusException(HttpStatus.NOT_FOUND, "Dataset not found");

        mockMvc.perform(get("/api/v1/observations/map")
                        .with(humanReaderJwt())
                        .param("datasetVersion", DATASET_ID.toString())
                        .param("year", "2024")
                        .param("week", "16"))
                .andExpect(status().isNotFound());

        service.mapError = new ResponseStatusException(HttpStatus.CONFLICT, "Dataset is not READY");

        mockMvc.perform(get("/api/v1/observations/map")
                        .with(humanReaderJwt())
                        .param("datasetVersion", DATASET_ID.toString())
                        .param("year", "2024")
                        .param("week", "16"))
                .andExpect(status().isConflict());
    }

    @Test
    void getStatisticsReturnsExpectedJsonPayload() throws Exception {
        service.statsResponse = new DatasetStatisticsDto(
                DATASET_ID, AREA_ID, "READY", 2020, 2024,
                11_173L, 2_904_980L, 2_904_979L, 2_128_814L, 776_165L, 1L,
                73.281562, 99.999966, 265L, 0L,
                List.of(new DatasetStatisticsDto.YearStatistics(
                        2020, 580_996L, 580_995L, 383_694L, 197_301L, 1L, 66.040844, 0.551279
                ))
        );

        mockMvc.perform(get("/api/v1/datasets/{id}/stats", DATASET_ID)
                        .with(humanReaderJwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.datasetVersion").value(DATASET_ID.toString()))
                .andExpect(jsonPath("$.areaId").value(AREA_ID.toString()))
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.pixels").value(11173))
                .andExpect(jsonPath("$.expectedObservations").value(2904980))
                .andExpect(jsonPath("$.observations").value(2904979))
                .andExpect(jsonPath("$.validObservations").value(2128814))
                .andExpect(jsonPath("$.invalidObservations").value(776165))
                .andExpect(jsonPath("$.missingObservations").value(1))
                .andExpect(jsonPath("$.acquisitionLogRows").value(265))
                .andExpect(jsonPath("$.weatherDays").value(0))
                .andExpect(jsonPath("$.yearly[0].year").value(2020))
                .andExpect(jsonPath("$.yearly[0].observations").value(580995))
                .andExpect(jsonPath("$.yearly[0].validObservations").value(383694))
                .andExpect(jsonPath("$.yearly[0].meanNdvi").value(0.551279));
    }

    @Test
    void getStatisticsHandlesInvalidUuidNotFoundAndConflict() throws Exception {
        mockMvc.perform(get("/api/v1/datasets/not-a-uuid/stats")
                        .with(humanReaderJwt()))
                .andExpect(status().isBadRequest());

        service.statsError = new ResponseStatusException(HttpStatus.NOT_FOUND, "Dataset not found");
        mockMvc.perform(get("/api/v1/datasets/{id}/stats", DATASET_ID)
                        .with(humanReaderJwt()))
                .andExpect(status().isNotFound());

        service.statsError = new ResponseStatusException(HttpStatus.CONFLICT, "Dataset is not READY");
        mockMvc.perform(get("/api/v1/datasets/{id}/stats", DATASET_ID)
                        .with(humanReaderJwt()))
                .andExpect(status().isConflict());
    }

    @TestConfiguration
    @EnableConfigurationProperties(ObservationAuthProperties.class)
    static class StubConfig {
        @Bean
        StubObservationReadService observationReadService() {
            return new StubObservationReadService();
        }

        @Bean
        InternalDatasetService internalDatasetService() {
            return new InternalDatasetService(null);
        }

        @Bean
        ResourceAreaResolver resourceAreaResolver() {
            return new ResourceAreaResolver(null) {
                @Override
                public UUID resolveDatasetAreaId(UUID datasetVersionId) {
                    return AREA_ID;
                }
            };
        }

        @Bean
        AreaAccessService areaAccessService() {
            AuthAccessClient allowAll = (userId, areaId) -> new AuthAccessClient.AccessDecision(true, Set.of("LECTEUR"));
            return new AreaAccessService(allowAll);
        }
    }

    static final class StubObservationReadService extends ObservationReadService {
        GeoJsonPage mapResponse;
        RuntimeException mapError;
        DatasetStatisticsDto statsResponse;
        RuntimeException statsError;
        String lastBbox;
        UUID lastCursor;
        int lastLimit;

        StubObservationReadService() {
            super(null);
        }

        void reset() {
            mapResponse = null;
            mapError = null;
            statsResponse = null;
            statsError = null;
            lastBbox = null;
            lastCursor = null;
            lastLimit = 0;
        }

        @Override
        public GeoJsonPage getMap(UUID datasetVersion, int year, int week, String bbox, UUID cursor, int limit) {
            this.lastBbox = bbox;
            this.lastCursor = cursor;
            this.lastLimit = limit;
            if (mapError != null) throw mapError;
            return mapResponse;
        }

        @Override
        public DatasetStatisticsDto getStatistics(UUID datasetVersion) {
            if (statsError != null) throw statsError;
            return statsResponse;
        }
    }
}
