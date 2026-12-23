package com.olivesmart.auth.repository;

import com.olivesmart.auth.entity.RoleEntity;
import com.olivesmart.auth.entity.RoleName;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface RoleRepository extends JpaRepository<RoleEntity, Short> {

    Optional<RoleEntity> findByName(RoleName name);

    List<RoleEntity> findByNameIn(Collection<RoleName> names);
}
