package com.jep.condors.gex.search.stage.support;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

@Service
public class TuningKnobService {

    private final TuningKnobRepository repo;
    private final TuningKnobRegistry registry;

    public TuningKnobService(TuningKnobRepository repo, TuningKnobRegistry registry) {
        this.repo = repo;
        this.registry = registry;
    }
    
    public List<KnobDto> getStageKnobs(String stageKey) {

        Map<String,String> dbValues = new HashMap<>();

        for (TuningKnobEntity e : repo.findByStageKey(stageKey)) {
            dbValues.put(stageKey + "." + e.getKnobName(), e.getValue());
        }

        List<KnobDto> knobs = new ArrayList<>();

        for (TuningKnobDefinition<?> def : registry.getStageDefinitions(stageKey)) {

            String key = def.fullKey();

            String current =
                    dbValues.getOrDefault(
                            key,
                            String.valueOf(def.getDefaultValue())
                    );

            knobs.add(
                new KnobDto(
                    key,
                    def.getHelp(),
                    def.getPossibleValues(),
                    def.getDefaultValue(),
                    current
                )
            );
        }

        return knobs;
    }
    
    public Map<String,String> getStageKnobValues(String stageKey) {

        Map<String,String> map = new HashMap<>();

        // defaults from definitions
        for (TuningKnobDefinition<?> def : registry.getStageDefinitions(stageKey)) {

            map.put(
                def.fullKey(),
                String.valueOf(def.getDefaultValue())
            );
        }

        // override with DB values
        for (TuningKnobEntity e : repo.findByStageKey(stageKey)) {

            map.put(
                stageKey + "." + e.getKnobName(),
                e.getValue()
            );
        }

        return map;
    }
    
    public void updateKnobs(String stageKey, Map<String,String> updates) {

        for (Map.Entry<String,String> entry : updates.entrySet()) {

            String fullKey = entry.getKey();
            String value = entry.getValue();

            String knobName = fullKey.substring(fullKey.indexOf('.') + 1);

            TuningKnobEntity entity = repo
                .findByStageKeyAndKnobName(stageKey, knobName)
                .orElseGet(TuningKnobEntity::new);

            entity.setStageKey(stageKey);
            entity.setKnobName(knobName);
            entity.setValue(value);
            entity.setUpdatedAt(Instant.now());

            repo.save(entity);
        }
    }
    
    public boolean hasKnobs(String stageKey) {
        return !registry.getStageDefinitions(stageKey).isEmpty();
    }
}