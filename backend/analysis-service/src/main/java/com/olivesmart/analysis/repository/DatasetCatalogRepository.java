package com.olivesmart.analysis.repository;

import com.olivesmart.analysis.entity.DatasetCatalogEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface DatasetCatalogRepository extends JpaRepository<DatasetCatalogEntity, UUID> {
    List<DatasetCatalogEntity> findByAreaIdOrderByUpdatedAtDesc(UUID areaId);
}
