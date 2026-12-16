package com.jep.condors.data.orders;

import java.util.HashMap;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum PricingAttemptEnum {
    NoAttempt("NoAttempt"),
    Attempted("Attempted"),
    Complete("Complete");

    public final String label;

    private static final Map<String, PricingAttemptEnum> LOOKUP = new HashMap<>();

    static {
        for (PricingAttemptEnum state : values()) {
            LOOKUP.put(state.label.toUpperCase(), state);
            LOOKUP.put(state.name().toUpperCase(), state);
        }
    }

    PricingAttemptEnum(String label) {
        this.label = label;
    }

    @JsonCreator
    public static PricingAttemptEnum forString(String state) {
        if (state == null) {
            return null;
        }
        return LOOKUP.get(state.toUpperCase());
    }

    @JsonValue
    @Override
    public String toString() {
        return this.label;
    }
}
