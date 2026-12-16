package com.jep.condors.gex.search.stage.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.util.Map;

import org.junit.jupiter.api.Test;

class KnobProfileInitializerTest {

    @Test
    @SuppressWarnings("unchecked")
    void econProfilesSeedCpiBlackoutActive() throws Exception {
        Field f = KnobProfileInitializer.class.getDeclaredField("ECON_WEIGHT_OVERRIDES");
        f.setAccessible(true);
        Map<String, String> overrides = (Map<String, String>) f.get(null);

        assertThat(overrides).containsEntry("cpiBlackoutDays", "3.0");
    }
}
