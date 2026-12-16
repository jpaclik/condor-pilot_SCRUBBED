package com.jep.condors.gex.maintain;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import com.jep.condors.gex.defence.IronCondorMonitorResponse;

import lombok.Getter;
import lombok.Setter;

/**
 * Stateful, in-memory defense memory for a single position.
 *
 * NOT persisted. Lives across fast-monitor ticks only.
 */
@Getter
@Setter
public class FastDefenseState {

    private static final ZoneId MARKET_TZ = ZoneId.of("America/New_York");

    private Instant lastRollAt;
    private int rollsToday;
    private LocalDate rollDate;

    /**
     * Used for 2-step edge-loss confirmation.
     * First sighting arms the flag, second confirms.
     */
    private boolean edgeLossSeenOnce;

    /**
     * Null means not currently in persistent WARN window.
     */
    private Instant warnSince;

    private Instant dangerClearedAt;

    /** Last time a text alert was sent for this position. Persisted via FastDefenseStateRepository. */
    private Instant lastAlertSentAt;

    /**
     * Counts consecutive roll attempts that were rejected (e.g. market mid is a debit).
     * Reset when WARN clears, or when any defense action succeeds.
     * Allows escalation to close when a roll is persistently unexecutable.
     */
    private int failedRollAttempts;
    
    public void markDangerCleared(Instant now) {
        this.dangerClearedAt = now;
    }

    public boolean dangerCooloffSatisfied(Instant now, Duration cooloff) {
        if (dangerClearedAt == null) {
            return false;
        }
        return Duration.between(dangerClearedAt, now).compareTo(cooloff) >= 0;
    }

    public void resetDangerCooloff() {
        this.dangerClearedAt = null;
    }

    /**
     * Called on every fast-monitor tick to maintain WARN persistence memory.
     *
     * - If current overall risk is WARN (or worse), set warnSince if absent.
     * - If current overall risk is below WARN, clear warnSince.
     */
    public void updateWarnWindow(
            IronCondorMonitorResponse.RiskLevel overallRisk,
            Instant now
    ) {
        if (overallRisk != null &&
            overallRisk.ordinal() >= IronCondorMonitorResponse.RiskLevel.WARN.ordinal()) {

            if (warnSince == null) {
                warnSince = now;
            }
        } else {
            warnSince = null;
            failedRollAttempts = 0;
        }
    }

    public long minutesInWarnWindow(Instant now) {
        if (warnSince == null) {
            return 0L;
        }
        return Duration.between(warnSince, now).toMinutes();
    }

    public boolean inCooldown(Instant now, Duration cooldown) {
        return lastRollAt != null &&
               lastRollAt.plus(cooldown).isAfter(now);
    }

    public boolean exceededDailyCap(int maxPerDay, LocalDate today) {
        return today.equals(rollDate) && rollsToday >= maxPerDay;
    }

    public void markFailedRollAttempt() {
        failedRollAttempts++;
    }

    public void resetFailedRollAttempts() {
        failedRollAttempts = 0;
    }

    /** Call ONLY for roll actions */
    public void markRoll(Instant now) {
        LocalDate today = now.atZone(MARKET_TZ).toLocalDate();

        if (!today.equals(rollDate)) {
            rollDate = today;
            rollsToday = 0;
        }

        rollsToday++;
        lastRollAt = now;
    }

    /** Call for CLOSE actions (currently no-op, reserved for analytics) */
    public void markClose(Instant now) {
        // intentionally empty
    }

    /**
     * Two-step edge loss confirmation.
     *
     * @return true if edge loss is confirmed
     */
    public boolean confirmEdgeLoss() {
        if (!edgeLossSeenOnce) {
            edgeLossSeenOnce = true;
            return false;
        }
        return true;
    }

    public void clearEdgeLoss() {
        edgeLossSeenOnce = false;
    }
}
