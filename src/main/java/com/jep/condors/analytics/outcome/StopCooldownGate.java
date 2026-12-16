package com.jep.condors.analytics.outcome;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;


import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Direction-specific stop-out cooldown gate.
 *
 * Call {@link #refresh()} once per scan run, then use {@link #isBlocked} /
 * {@link #isSymbolBlocked} for O(1) per-candidate lookups.
 *
 * A STOP_LOSS on a PUT_SPREAD blocks further PUT candidates on that symbol
 * for COOLDOWN_DAYS calendar days. CALL_SPREAD stops block CALL candidates.
 * IRON_CONDOR stops block both sides.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class StopCooldownGate {

    static final int COOLDOWN_DAYS = 5;

    private final PositionOutcomeRepository repository;

    /** Keys: "SYMBOL:PUT" or "SYMBOL:CALL" */
    private volatile Set<String> blockedKeys = Set.of();

    /** Load (or reload) recent stops. Call once per scan run. */
    public void refresh(long userId) {
        Instant since = Instant.now().minus(COOLDOWN_DAYS, ChronoUnit.DAYS);
        List<PositionOutcomeEntity> stops =
                repository.findRecentStopLosses(since, userId);

        Set<String> keys = new HashSet<>();
        for (PositionOutcomeEntity stop : stops) {
            String sym = stop.getUnderlyingSymbol();
            StrategyType st = stop.getStrategyType();
            if (st == StrategyType.PUT_SPREAD || st == StrategyType.IRON_CONDOR) {
                keys.add(sym + ":PUT");
            }
            if (st == StrategyType.CALL_SPREAD || st == StrategyType.IRON_CONDOR) {
                keys.add(sym + ":CALL");
            }
        }

        blockedKeys = Set.copyOf(keys);
        log.debug("StopCooldownGate refreshed: {} blocked keys", blockedKeys.size());
    }

    /**
     * Direction-specific check for the trading path.
     *
     * @param symbol       the candidate symbol
     * @param positionType the candidate's position type string (e.g. "Put spread", "PUT_VERTICAL")
     */
    public boolean isBlocked(String symbol, String positionType) {
        if (positionType == null) return false;
        String lower = positionType.toLowerCase();
        if (lower.contains("put"))  return blockedKeys.contains(symbol + ":PUT");
        if (lower.contains("call")) return blockedKeys.contains(symbol + ":CALL");
        return false;
    }

    /**
     * Symbol-level check for the learning path (no direction available).
     * Returns true if the symbol is blocked in ANY direction.
     */
    public boolean isSymbolBlocked(String symbol) {
        return blockedKeys.contains(symbol + ":PUT")
                || blockedKeys.contains(symbol + ":CALL");
    }
}
