package com.jep.condors.analytics.outcome;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class StopCooldownGateTest {

    @Mock PositionOutcomeRepository repository;

    @InjectMocks StopCooldownGate gate;

    @BeforeEach
    void setup() {}

    @Test
    void putSpreadStop_blocksPutCandidate() {
        PositionOutcomeEntity stop = stop("DVN", StrategyType.PUT_SPREAD);
        when(repository.findRecentStopLosses(any(), eq(1L))).thenReturn(List.of(stop));

        gate.refresh(1L);

        assertThat(gate.isBlocked("DVN", "Put spread")).isTrue();
    }

    @Test
    void putSpreadStop_doesNotBlockCallCandidate() {
        PositionOutcomeEntity stop = stop("DVN", StrategyType.PUT_SPREAD);
        when(repository.findRecentStopLosses(any(), eq(1L))).thenReturn(List.of(stop));

        gate.refresh(1L);

        assertThat(gate.isBlocked("DVN", "Call spread")).isFalse();
    }

    @Test
    void callSpreadStop_blocksCallCandidate() {
        PositionOutcomeEntity stop = stop("AMAT", StrategyType.CALL_SPREAD);
        when(repository.findRecentStopLosses(any(), eq(1L))).thenReturn(List.of(stop));

        gate.refresh(1L);

        assertThat(gate.isBlocked("AMAT", "Call spread")).isTrue();
    }

    @Test
    void callSpreadStop_doesNotBlockPutCandidate() {
        PositionOutcomeEntity stop = stop("AMAT", StrategyType.CALL_SPREAD);
        when(repository.findRecentStopLosses(any(), eq(1L))).thenReturn(List.of(stop));

        gate.refresh(1L);

        assertThat(gate.isBlocked("AMAT", "Put spread")).isFalse();
    }

    @Test
    void ironCondorStop_blocksBothSides() {
        PositionOutcomeEntity stop = stop("SPY", StrategyType.IRON_CONDOR);
        when(repository.findRecentStopLosses(any(), eq(1L))).thenReturn(List.of(stop));

        gate.refresh(1L);

        assertThat(gate.isBlocked("SPY", "Put spread")).isTrue();
        assertThat(gate.isBlocked("SPY", "Call spread")).isTrue();
    }

    @Test
    void unknownStrategyStop_blocksNothing() {
        PositionOutcomeEntity stop = stop("XOM", StrategyType.UNKNOWN);
        when(repository.findRecentStopLosses(any(), eq(1L))).thenReturn(List.of(stop));

        gate.refresh(1L);

        assertThat(gate.isBlocked("XOM", "Put spread")).isFalse();
        assertThat(gate.isBlocked("XOM", "Call spread")).isFalse();
    }

    @Test
    void differentSymbol_notBlocked() {
        PositionOutcomeEntity stop = stop("DVN", StrategyType.PUT_SPREAD);
        when(repository.findRecentStopLosses(any(), eq(1L))).thenReturn(List.of(stop));

        gate.refresh(1L);

        assertThat(gate.isBlocked("XOM", "Put spread")).isFalse();
    }

    @Test
    void noStops_nothingBlocked() {
        when(repository.findRecentStopLosses(any(), eq(1L))).thenReturn(List.of());

        gate.refresh(1L);

        assertThat(gate.isBlocked("DVN", "Put spread")).isFalse();
    }

    @Test
    void isSymbolBlocked_trueIfEitherSideBlocked() {
        PositionOutcomeEntity stop = stop("DVN", StrategyType.PUT_SPREAD);
        when(repository.findRecentStopLosses(any(), eq(1L))).thenReturn(List.of(stop));

        gate.refresh(1L);

        assertThat(gate.isSymbolBlocked("DVN")).isTrue();
        assertThat(gate.isSymbolBlocked("XOM")).isFalse();
    }

    // ---- helpers ----

    private PositionOutcomeEntity stop(String symbol, StrategyType strategyType) {
        PositionOutcomeEntity e = new PositionOutcomeEntity();
        e.setUnderlyingSymbol(symbol);
        e.setStrategyType(strategyType);
        e.setExitReason(ExitReason.STOP_LOSS);
        e.setExitTimestamp(Instant.now().minus(1, ChronoUnit.DAYS));
        return e;
    }
}
