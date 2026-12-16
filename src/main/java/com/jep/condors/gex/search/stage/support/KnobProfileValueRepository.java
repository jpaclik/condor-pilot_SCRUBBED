package com.jep.condors.gex.search.stage.support;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface KnobProfileValueRepository
        extends JpaRepository<KnobProfileValueEntity, Long> {

    List<KnobProfileValueEntity> findByProfileId(Long profileId);

    List<KnobProfileValueEntity> findByProfileIdAndStageKey(Long profileId, String stageKey);
    
    boolean existsByProfileIdAndStageKeyAndKnobName(
            Long profileId,
            String stageKey,
            String knobName);

    void deleteByProfileId(Long profileId);

}