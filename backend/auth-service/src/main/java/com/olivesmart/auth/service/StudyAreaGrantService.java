package com.olivesmart.auth.service;

import com.olivesmart.auth.client.ObservationAreaClient;
import com.olivesmart.auth.dto.StudyAreaGrantResponse;
import com.olivesmart.auth.entity.StudyAreaGrantEntity;
import com.olivesmart.auth.exception.AuthApiException;
import com.olivesmart.auth.mapper.UserMapper;
import com.olivesmart.auth.repository.StudyAreaGrantRepository;
import com.olivesmart.auth.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

@Service
public class StudyAreaGrantService {

    private final UserRepository userRepository;
    private final StudyAreaGrantRepository grantRepository;
    private final ObservationAreaClient observationAreaClient;
    private final AuditService auditService;
    private final UserMapper userMapper;

    public StudyAreaGrantService(
            UserRepository userRepository,
            StudyAreaGrantRepository grantRepository,
            ObservationAreaClient observationAreaClient,
            AuditService auditService,
            UserMapper userMapper
    ) {
        this.userRepository = userRepository;
        this.grantRepository = grantRepository;
        this.observationAreaClient = observationAreaClient;
        this.auditService = auditService;
        this.userMapper = userMapper;
    }

    @Transactional
    public StudyAreaGrantResponse grantArea(UUID userId, UUID areaId, String actorId) {
        if (!userRepository.existsById(userId)) {
            throw new AuthApiException(HttpStatus.NOT_FOUND, "User not found");
        }

        // Always verify study area existence through Observation Service before granting access.
        observationAreaClient.assertAreaExists(areaId);

        StudyAreaGrantEntity grant = grantRepository.findByUserIdAndAreaId(userId, areaId)
                .orElseGet(() -> grantRepository.save(new StudyAreaGrantEntity(userId, areaId)));

        auditService.recordInCurrentTransaction(
                "STUDY_AREA_GRANTED",
                actorId,
                userId.toString(),
                Map.of("areaId", areaId.toString())
        );
        return userMapper.toGrantResponse(grant);
    }

    @Transactional
    public void revokeArea(UUID userId, UUID areaId, String actorId) {
        if (!userRepository.existsById(userId)) {
            throw new AuthApiException(HttpStatus.NOT_FOUND, "User not found");
        }

        long deleted = grantRepository.deleteByUserIdAndAreaId(userId, areaId);
        if (deleted == 0) {
            throw new AuthApiException(HttpStatus.NOT_FOUND, "Study area grant not found");
        }

        auditService.recordInCurrentTransaction(
                "STUDY_AREA_REVOKED",
                actorId,
                userId.toString(),
                Map.of("areaId", areaId.toString())
        );
    }
}
