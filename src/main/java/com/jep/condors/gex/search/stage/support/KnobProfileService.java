package com.jep.condors.gex.search.stage.support;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class KnobProfileService {

    private final KnobProfileRepository profileRepository;
    private final KnobProfileValueRepository valueRepository;
    private final TuningKnobRepository overrideRepository;

    public Map<String,String> resolveProfile(String profileName) {
        Map<String,String> values = new HashMap<>();

        KnobProfileEntity profile =
                profileRepository
                        .findByProfileName(profileName)
                        .orElseThrow(() ->
                                new IllegalArgumentException(
                                        "Unknown knob profile: " + profileName));
        
        List<KnobProfileValueEntity> profileValues =
                valueRepository.findByProfileId(profile.getId());

    	log.info("RESOLVE_PROFILE requested={}", profileName);
    	log.info("RESOLVE_PROFILE foundProfileId={} name={}", profile.getId(), profile.getProfileName());

    	for (KnobProfileValueEntity v : profileValues) {
    	    log.info("PROFILE_ROW stage={} knob={} value={}",
    	            v.getStageKey(),
    	            v.getKnobName(),
    	            v.getValue());
    	}

        for (KnobProfileValueEntity v : profileValues) {
            values.put(v.getStageKey() + "." + v.getKnobName(), v.getValue());
        }

        return values;
    }
}