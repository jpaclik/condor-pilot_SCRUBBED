package com.jep.condors.versioning;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * logic_version on a position_outcome must record the ENTRY logic that produced the candidate
 * (captured immutably on the entry snapshot), NOT the build's current compile-time constant at
 * record/reprocess time. Stamping the constant relabelled every reprocessed historical row as
 * today's logic, collapsing months of different configs into one fake cohort.
 */
class CondorLogicVersionsTest {

    @Test
    void outcomeLogicVersion_usesEntrySnapshotVersion_whenPresent() {
        assertThat(CondorLogicVersions.outcomeLogicVersion("ENTRY=30;DEF=7;EDGE=2"))
                .isEqualTo("ENTRY=30;DEF=7;EDGE=2");
    }

    @Test
    void outcomeLogicVersion_fallsBackToCurrentConstant_whenNull() {
        assertThat(CondorLogicVersions.outcomeLogicVersion(null))
                .isEqualTo(CondorLogicVersions.LOGIC_VERSION);
    }

    @Test
    void outcomeLogicVersion_fallsBackToCurrentConstant_whenBlank() {
        assertThat(CondorLogicVersions.outcomeLogicVersion("   "))
                .isEqualTo(CondorLogicVersions.LOGIC_VERSION);
    }
}
