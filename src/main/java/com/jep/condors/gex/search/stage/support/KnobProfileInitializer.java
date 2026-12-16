package com.jep.condors.gex.search.stage.support;

import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
public class KnobProfileInitializer {

    private final KnobProfileRepository profileRepository;
    private final KnobProfileValueRepository valueRepository;
    private final TuningKnobRegistry knobRegistry;

    private static final String STAGE_BUILD_SPREAD = "build-spread-candidates";

    /**
     * Blend weight overrides for the ECON window (35-45 DTE).
     * GEX walls are less common at this range, but no-wall scoring (ATR containment +
     * IV skew + OI ratio) now produces real signal, so gex contribution is reduced
     * from the GEX-window default (0.35) but not eliminated.
     */
    private static final Map<String, String> ECON_WEIGHT_OVERRIDES = Map.of(
            "structureWeight",              "0.5",
            "econWeight",                   "0.4",
            "gexWeight",                    "0.25",
            "macroProximityPenaltyEnabled", "0",
            "cpiBlackoutDays",              "3.0"
    );

    /**
     * Blend weight overrides for the GEX window (post-monthly-expiration, Wed–Thu+7).
     * Walls are freshly formed and highly reliable at this point in the cycle.
     * GEX weight is elevated to its maximum; econ weight dropped to its minimum
     * since this is not an economic-catalyst window.
     */
    private static final Map<String, String> GEX_WEIGHT_OVERRIDES = Map.of(
            "structureWeight", "0.45",
            "econWeight",      "0.20",
            "gexWeight",       "0.35"
    );

    @PostConstruct
    public void initializeProfiles() {
        for (SearchProfile profile : SearchProfile.values()) {
            seedProfile(profile.profileName());
        }
        migrateEconGexWeight();
        migrateGexWeights();
        migrateMinOtmPct();
    }

    /**
     * One-time migration: ECON gexWeight was seeded as "0.1" before no-wall scoring
     * was introduced in ENTRY=10/11. The initializer skips existing rows, so any
     * DB record still at "0.1" must be updated explicitly.
     */
    private void migrateEconGexWeight() {
        String legacyValue = "0.1";
        String targetValue = ECON_WEIGHT_OVERRIDES.get("gexWeight");
        for (SearchProfile profile : SearchProfile.values()) {
            if (!profile.profileName().startsWith("ECON_")) continue;
            profileRepository.findByProfileName(profile.profileName()).ifPresent(p -> {
                List<KnobProfileValueEntity> stageValues =
                        valueRepository.findByProfileIdAndStageKey(p.getId(), STAGE_BUILD_SPREAD);
                for (KnobProfileValueEntity v : stageValues) {
                    if ("gexWeight".equals(v.getKnobName()) && legacyValue.equals(v.getValue())) {
                        v.setValue(targetValue);
                        valueRepository.save(v);
                        log.info("MIGRATE_KNOB profile={} knob=gexWeight {} → {}",
                                profile.profileName(), legacyValue, targetValue);
                    }
                }
            });
        }
    }

    /**
     * One-time migration: GEX profiles were seeded with default weights before
     * GEX_WEIGHT_OVERRIDES was introduced. Updates econWeight 0.30→0.20 and
     * gexWeight 0.30→0.35 for all GEX_ profiles.
     */
    private void migrateGexWeights() {
        for (SearchProfile profile : SearchProfile.values()) {
            if (!profile.profileName().startsWith("GEX_")) continue;
            profileRepository.findByProfileName(profile.profileName()).ifPresent(p -> {
                List<KnobProfileValueEntity> stageValues =
                        valueRepository.findByProfileIdAndStageKey(p.getId(), STAGE_BUILD_SPREAD);
                for (KnobProfileValueEntity v : stageValues) {
                    String target = GEX_WEIGHT_OVERRIDES.get(v.getKnobName());
                    if (target != null && !target.equals(v.getValue())) {
                        String old = v.getValue();
                        v.setValue(target);
                        valueRepository.save(v);
                        log.info("MIGRATE_KNOB profile={} knob={} {} → {}",
                                profile.profileName(), v.getKnobName(), old, target);
                    }
                }
            });
        }
    }

    /**
     * One-time migration: MIN_OTM_PCT was raised from [1.5, 2.0, 2.5, 3.0] to [5.0, 6.0, 7.0, 8.0].
     * Any profile record below 5.0 is updated to the profile-appropriate target.
     */
    private void migrateMinOtmPct() {
        Map<String, String> targets = Map.of(
                "AGGRESSIVE",   "5.0",
                "MODERATE",     "6.0",
                "CONSERVATIVE", "8.0"
        );
        for (SearchProfile profile : SearchProfile.values()) {
            String name = profile.profileName();
            String base = name.contains("_") ? name.substring(name.lastIndexOf('_') + 1) : name;
            String target = targets.get(base);
            if (target == null) continue;
            profileRepository.findByProfileName(name).ifPresent(p -> {
                List<KnobProfileValueEntity> stageValues =
                        valueRepository.findByProfileIdAndStageKey(p.getId(), STAGE_BUILD_SPREAD);
                for (KnobProfileValueEntity v : stageValues) {
                    if ("minOtmPct".equals(v.getKnobName())) {
                        try {
                            double current = Double.parseDouble(v.getValue());
                            if (current < 5.0) {
                                String old = v.getValue();
                                v.setValue(target);
                                valueRepository.save(v);
                                log.info("MIGRATE_KNOB profile={} knob=minOtmPct {} → {}",
                                        name, old, target);
                            }
                        } catch (NumberFormatException ignored) {}
                    }
                }
            });
        }
    }

    private void seedProfile(String profileName) {

        String window;
        String baseProfileName;

        if (profileName.startsWith("ECON_")) {
            window = "ECON";
            baseProfileName = profileName.substring(5);
        } else if (profileName.startsWith("GEX_")) {
            window = "GEX";
            baseProfileName = profileName.substring(4);
        } else {
            window = null;
            baseProfileName = profileName;
        }

        KnobProfileEntity profile =
                profileRepository.findByProfileName(profileName)
                        .orElseGet(() -> {
                            KnobProfileEntity p = new KnobProfileEntity();
                            p.setProfileName(profileName);
                            p.setSystemGenerated(false);
                            return profileRepository.save(p);
                        });

        List<TuningKnobDefinition<?>> knobs = knobRegistry.getAllDefinitions();

        for (TuningKnobDefinition<?> knob : knobs) {

            boolean exists =
                    valueRepository.existsByProfileIdAndStageKeyAndKnobName(
                            profile.getId(),
                            knob.getStageKey(),
                            knob.getName()
                    );

            if (exists) {
                continue;
            }

            Object value;

            // ECON window: override blend weight knobs with fixed econ-heavy values
            if ("ECON".equals(window)
                    && STAGE_BUILD_SPREAD.equals(knob.getStageKey())
                    && ECON_WEIGHT_OVERRIDES.containsKey(knob.getName())) {

                value = ECON_WEIGHT_OVERRIDES.get(knob.getName());

            // GEX window: override blend weight knobs with gex-elevated values
            } else if ("GEX".equals(window)
                    && STAGE_BUILD_SPREAD.equals(knob.getStageKey())
                    && GEX_WEIGHT_OVERRIDES.containsKey(knob.getName())) {

                value = GEX_WEIGHT_OVERRIDES.get(knob.getName());

            } else {

                value = switch (baseProfileName) {
                    case "MODERATE"     -> knob.getDefaultValue();
                    case "CONSERVATIVE" -> conservativeValue(knob);
                    case "AGGRESSIVE"   -> aggressiveValue(knob);
                    default -> throw new IllegalStateException("Unknown base profile: " + baseProfileName);
                };
            }

            KnobProfileValueEntity v = new KnobProfileValueEntity();
            v.setProfileId(profile.getId());
            v.setStageKey(knob.getStageKey());
            v.setKnobName(knob.getName());
            v.setValue(String.valueOf(value));

            valueRepository.save(v);
        }
    }

    private Object conservativeValue(TuningKnobDefinition<?> knob) {

        List<?> values = knob.getPossibleValues();

        if (values == null || values.isEmpty()) {
            return knob.getDefaultValue();
        }

        Object min = values.get(0);
        Object max = values.get(0);

        for (Object v : values) {
            double d    = Double.parseDouble(v.toString());
            double dMin = Double.parseDouble(min.toString());
            double dMax = Double.parseDouble(max.toString());
            if (d < dMin) min = v;
            if (d > dMax) max = v;
        }

        return knob.getProfileDirection() == KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
                ? max
                : min;
    }

    private Object aggressiveValue(TuningKnobDefinition<?> knob) {

        List<?> values = knob.getPossibleValues();

        if (values == null || values.isEmpty()) {
            return knob.getDefaultValue();
        }

        Object min = values.get(0);
        Object max = values.get(0);

        for (Object v : values) {
            double d    = Double.parseDouble(v.toString());
            double dMin = Double.parseDouble(min.toString());
            double dMax = Double.parseDouble(max.toString());
            if (d < dMin) min = v;
            if (d > dMax) max = v;
        }

        return knob.getProfileDirection() == KnobProfileDirection.HIGHER_IS_MORE_CONSERVATIVE
                ? min
                : max;
    }
}
