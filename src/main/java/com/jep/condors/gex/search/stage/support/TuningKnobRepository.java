package com.jep.condors.gex.search.stage.support;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface TuningKnobRepository extends JpaRepository<TuningKnobEntity, Long> {

    Optional<TuningKnobEntity> findByStageKeyAndKnobName(String stageKey, String knobName);

    List<TuningKnobEntity> findByStageKey(String stageKey);

    void deleteByStageKeyAndKnobName(String stageKey, String knobName);

    @Query("""
    	    select t.value
    	    from TuningKnobEntity t
    	    where t.stageKey = :stageKey
    	    and t.knobName = :knobName
    	""")
    	Optional<String> findValue(String stageKey, String knobName);
}