package com.olivesmart.analysis.repository;

import com.olivesmart.analysis.entity.ModelManifestMetadataEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface ModelManifestMetadataRepository extends JpaRepository<ModelManifestMetadataEntity, UUID> {
    Optional<ModelManifestMetadataEntity> findByModelVersionAndManifestChecksum(
            String modelVersion, String manifestChecksum);
}
