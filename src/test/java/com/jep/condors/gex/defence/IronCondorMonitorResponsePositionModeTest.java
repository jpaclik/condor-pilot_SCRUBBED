package com.jep.condors.gex.defence;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.jep.condors.gex.open.PositionMode;

class IronCondorMonitorResponsePositionModeTest {

    @Test
    void defaultsToCredit() {
        IronCondorMonitorResponse r = new IronCondorMonitorResponse();
        assertThat(r.getPositionMode()).isEqualTo(PositionMode.CREDIT);
    }

    @Test
    void canBeSetToDebit() {
        IronCondorMonitorResponse r = new IronCondorMonitorResponse();
        r.setPositionMode(PositionMode.DEBIT);
        assertThat(r.getPositionMode()).isEqualTo(PositionMode.DEBIT);
    }
}
