package com.jep.condors.ai;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AiExplanationCacheRepository
        extends JpaRepository<AiExplanationCacheEntity, Long> {

    Optional<AiExplanationCacheEntity> findBySnapshotHash(String snapshotHash);
}