package com.jep.condors.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.jep.condors.gex.defence.IronCondorMonitorResponse.ExitTrigger;

class AnalyzeTastyPositionsAutoCloseTest {

    @Test
    void autoCloses_onSlowPaperWithExitTrigger() {
        assertThat(AnalyzeTastyPositions.shouldAutoCloseDebit(true, true, ExitTrigger.PROFIT_TARGET)).isTrue();
        assertThat(AnalyzeTastyPositions.shouldAutoCloseDebit(true, true, ExitTrigger.DTE_GATE)).isTrue();
        assertThat(AnalyzeTastyPositions.shouldAutoCloseDebit(true, true, ExitTrigger.CAPITAL)).isTrue();
    }

    @Test
    void doesNotAutoClose_onHold_fastLoop_orLive() {
        assertThat(AnalyzeTastyPositions.shouldAutoCloseDebit(true, true, ExitTrigger.NONE)).isFalse();    // HOLD
        assertThat(AnalyzeTastyPositions.shouldAutoCloseDebit(false, true, ExitTrigger.PROFIT_TARGET)).isFalse(); // fast loop
        assertThat(AnalyzeTastyPositions.shouldAutoCloseDebit(true, false, ExitTrigger.PROFIT_TARGET)).isFalse(); // live
    }
}
