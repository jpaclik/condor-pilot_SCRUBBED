package com.jep.condors.analytics.learning.scan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.jep.condors.analytics.outcome.StopCooldownGate;
import com.jep.condors.gex.search.GexAnalysisService;
import com.jep.condors.gex.search.MarketContext;
import com.jep.condors.gex.search.TechnicalSnapshotBuilder;
import com.jep.tw.shared.service.tradier.marketdata.CachedOptionChainService;

@ExtendWith(MockitoExtension.class)
class LearningCandidateBuilderStopCooldownTest {

    @Mock GexAnalysisService gexAnalysisService;
    @Mock CachedOptionChainService cachedOptionChainService;
    @Mock TechnicalSnapshotBuilder technicalSnapshotBuilder;
    @Mock LearningOptimizerScorer learningOptimizerScorer;
    @Mock StopCooldownGate stopCooldownGate;

    @InjectMocks LearningCandidateBuilder builder;

    @Test
    void blockedByStopCooldown_setTrue_whenSymbolInCooldown() {
        when(stopCooldownGate.isSymbolBlocked("DVN")).thenReturn(true);

        Optional<LearningCandidateSnapshotEntity> result =
                builder.buildLearningSnapshot("RUN-1", "DVN", minimalCtx(), Map.of(), Map.of(), 30.0, 15.0);

        assertThat(result).isPresent();
        assertThat(result.get().isBlockedByStopCooldown()).isTrue();
        assertThat(result.get().isEligibleAfterGates()).isFalse();
        assertThat(result.get().getRejectionCodes()).contains("STOP_COOLDOWN");
    }

    @Test
    void blockedByStopCooldown_setFalse_whenSymbolNotInCooldown() {
        when(stopCooldownGate.isSymbolBlocked("IBM")).thenReturn(false);

        Optional<LearningCandidateSnapshotEntity> result =
                builder.buildLearningSnapshot("RUN-1", "IBM", minimalCtx(), Map.of(), Map.of(), 30.0, 150.0);

        assertThat(result).isPresent();
        assertThat(result.get().isBlockedByStopCooldown()).isFalse();
        assertThat(result.get().getRejectionCodes() == null
                || !result.get().getRejectionCodes().contains("STOP_COOLDOWN")).isTrue();
    }

    private MarketContext minimalCtx() {
        return new MarketContext(
                LocalDate.now(),
                LocalDate.now().plusDays(30),
                30L,
                Instant.now()
        );
    }
}
