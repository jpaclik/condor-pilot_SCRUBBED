package com.jep.condors.gex.search.stage.support;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface KnobProfileRepository
        extends JpaRepository<KnobProfileEntity, Long> {

    Optional<KnobProfileEntity> findByProfileName(String profileName);

    boolean existsByProfileName(String profileName);

}