package com.autocut.repository;

import com.autocut.entity.SystemRoleEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface SystemRoleRepository extends JpaRepository<SystemRoleEntity, String> {
    Optional<SystemRoleEntity> findByCodeIgnoreCase(String code);
    List<SystemRoleEntity> findAllByOrderByIsSystemDescCreatedAtAsc();
}
