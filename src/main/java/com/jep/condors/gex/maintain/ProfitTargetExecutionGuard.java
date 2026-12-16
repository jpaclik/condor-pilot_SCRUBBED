package com.jep.condors.gex.maintain;

import java.time.Duration;
import java.time.Instant;

import org.springframework.stereotype.Component;

import com.jep.condors.gex.defence.DefensiveExecutionMode;
import com.jep.condors.gex.defence.IronCondorMonitorResponse;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
public class ProfitTargetExecutionGuard {

    // Tunables (start conservative)
    private static final Duration MAX_PASSIVE_TIME = Duration.ofMinutes(10);
    private static final int MAX_ATTEMPTS = 2;

    /**
     * Decide whether execution mode should be escalated
     * due to repeated or prolonged profit-target exit failure.
     */
    public DefensiveExecutionMode adjustExecutionMode(
            IronCondorMonitorResponse resp,
            DefensiveExecutionMode currentMode,
            Instant now
    ) {
        if (!resp.isHitTargetProfit()) {
            return currentMode;
        }

        Instant lastAttempt = resp.getLastProfitCloseAttemptAt();
        int attempts = resp.getProfitCloseAttemptCount();

        if (lastAttempt == null) {
            return currentMode;
        }

        Duration sinceLastAttempt = Duration.between(lastAttempt, now);

        // Escalation ladder
        if (attempts >= MAX_ATTEMPTS) {
            log.warn(
                "PROFIT TARGET EXECUTION ESCALATION → MARKET posId={} attempts={}",
                resp.getPositionId(),
                attempts
            );
            return DefensiveExecutionMode.MARKET;
        }

        if (sinceLastAttempt.compareTo(MAX_PASSIVE_TIME) > 0
                && currentMode == DefensiveExecutionMode.PASSIVE_LIMIT) {

            log.warn(
                "PROFIT TARGET EXECUTION ESCALATION → AGGRESSIVE_LIMIT posId={} waited={}s",
                resp.getPositionId(),
                sinceLastAttempt.toSeconds()
            );
            return DefensiveExecutionMode.AGGRESSIVE_LIMIT;
        }

        return currentMode;
    }

    /**
     * Called after a failed close attempt.
     */
    public void recordFailedAttempt(IronCondorMonitorResponse resp, Instant now) {
        resp.setLastProfitCloseAttemptAt(now);
        resp.setProfitCloseAttemptCount(
                resp.getProfitCloseAttemptCount() + 1
        );
    }

    /**
     * Called after a successful close.
     */
    public void reset(IronCondorMonitorResponse resp) {
        resp.setLastProfitCloseAttemptAt(null);
        resp.setProfitCloseAttemptCount(0);
    }
}
