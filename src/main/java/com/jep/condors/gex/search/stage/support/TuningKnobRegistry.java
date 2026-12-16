package com.jep.condors.gex.search.stage.support;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.aop.support.AopUtils;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;

@Component
public class TuningKnobRegistry {

    private final Map<String, List<TuningKnobDefinition<?>>> knobsByStage;
    private final Map<String, TuningKnobDefinition<?>> knobsByFullKey;

    public TuningKnobRegistry(ApplicationContext context) {
        Map<String, KnobProvider> providers = context.getBeansOfType(KnobProvider.class);

        Map<String, List<TuningKnobDefinition<?>>> stageMap = new HashMap<>();
        Map<String, TuningKnobDefinition<?>> fullKeyMap = new LinkedHashMap<>();

        for (KnobProvider provider : providers.values()) {
            Class<?> clazz = AopUtils.getTargetClass(provider);

            for (Field field : clazz.getDeclaredFields()) {
                if (!TuningKnobDefinition.class.isAssignableFrom(field.getType())) {
                    continue;
                }

                if (!Modifier.isStatic(field.getModifiers())) {
                    throw new IllegalStateException(
                            "Knob definition field must be static: "
                                    + clazz.getSimpleName()
                                    + "."
                                    + field.getName()
                    );
                }

                field.setAccessible(true);

                try {
                    TuningKnobDefinition<?> knob =
                            (TuningKnobDefinition<?>) field.get(null);

                    if (knob == null) {
                        throw new IllegalStateException(
                                "Knob definition field resolved to null: "
                                        + clazz.getSimpleName()
                                        + "."
                                        + field.getName()
                        );
                    }

                    TuningKnobDefinition<?> existing = fullKeyMap.putIfAbsent(knob.fullKey(), knob);
                    if (existing != null) {
                        throw new IllegalStateException(
                                "Duplicate knob fullKey detected: " + knob.fullKey()
                        );
                    }

                    stageMap
                            .computeIfAbsent(knob.getStageKey(), k -> new ArrayList<>())
                            .add(knob);

                } catch (IllegalAccessException ex) {
                    throw new IllegalStateException(
                            "Failed reading knob definition from "
                                    + clazz.getSimpleName()
                                    + "."
                                    + field.getName(),
                            ex
                    );
                }
            }
        }

        for (List<TuningKnobDefinition<?>> knobs : stageMap.values()) {
            knobs.sort(Comparator.comparing(TuningKnobDefinition::getName));
        }

        this.knobsByStage = Map.copyOf(stageMap);
        this.knobsByFullKey = Map.copyOf(fullKeyMap);
    }

    public List<TuningKnobDefinition<?>> getStageDefinitions(String stageKey) {
        return knobsByStage.getOrDefault(stageKey, List.of());
    }

    public List<TuningKnobDefinition<?>> getAllDefinitions() {
        return List.copyOf(knobsByFullKey.values());
    }

    public TuningKnobDefinition<?> getByFullKey(String fullKey) {
        return knobsByFullKey.get(fullKey);
    }
}