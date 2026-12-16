package com.jep.condors.gex.maintain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.jep.condors.gex.defence.IronCondorMonitorResponse;

/**
 * The structural-drift escalation runs only on the slow monitor, whose responses were never
 * persisted to iron_condor_monitor_response (only the fast monitor persists, and it does not
 * compute drift). That made every escalation invisible in the DB. MonitorGexPositions now
 * persists a response when it carries a drift-escalation marker so escalations are auditable.
 */
class MonitorGexPositionsEscalationAuditTest {

    @Test
    void detectsStructuralDriftEscalation() {
        IronCondorMonitorResponse r = new IronCondorMonitorResponse();
        r.setEdgeLossReason("PUT_VERT_EDGE_LOST_LOSS_CONFIRMED_STRUCTURAL_DRIFT");
        assertThat(MonitorGexPositions.wasStructuralDriftEscalated(r)).isTrue();
    }

    @Test
    void ignoresPlainEdgeLossReason() {
        IronCondorMonitorResponse r = new IronCondorMonitorResponse();
        r.setEdgeLossReason("PUT_VERT_EDGE_LOST_LOSS_CONFIRMED");
        assertThat(MonitorGexPositions.wasStructuralDriftEscalated(r)).isFalse();
    }

    @Test
    void ignoresNullReason() {
        IronCondorMonitorResponse r = new IronCondorMonitorResponse();
        assertThat(MonitorGexPositions.wasStructuralDriftEscalated(r)).isFalse();
    }
}
