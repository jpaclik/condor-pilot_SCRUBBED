package com.jep.condors.analytics.shadow;

import java.time.Instant;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.jep.condors.analytics.snapshot.EntryCandidateSnapshotEntity;
import com.jep.condors.analytics.snapshot.EntryCandidateSnapshotRepository;
import com.jep.condors.gex.open.UiSpreadCandidateRow;
import com.jep.tw.shared.data.AccountContext;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class ShadowTradeSeederService {

    private final ShadowTradeRepository shadowTradeRepository;
    private final EntryCandidateSnapshotRepository entryCandidateSnapshotRepository;

    @Transactional
    public void seedFromAlert(UiSpreadCandidateRow row) {

        long entryCandidateSnapshotId = row.getEntryCandidateSnapshotId();

        if (shadowTradeRepository
                .existsByEntryCandidateSnapshotId(entryCandidateSnapshotId)) {
            return;
        }

        EntryCandidateSnapshotEntity snap =
                entryCandidateSnapshotRepository
                        .findById(entryCandidateSnapshotId)
                        .orElseThrow(() ->
                                new IllegalStateException(
                                        "EntryCandidateSnapshot not found: "
                                                + entryCandidateSnapshotId
                                )
                        );

        // Dedup on position structure: one ACTIVE shadow per unique
        // symbol/expiration/strategy/strikes combination. Different scans
        // produce different snapshot IDs for the same effective trade —
        // the snapshot-ID check above won't catch those.
        Double shortPut  = null, longPut  = null;
        Double shortCall = null, longCall = null;

        boolean isPut = row.getPositionType() != null
                && row.getPositionType().toLowerCase().contains("put");

        if (isPut && row.getPutStrikes() != null) {
            double[] s = parseStrikes(row.getPutStrikes());
            if (s != null) { shortPut = s[0]; longPut = s[1]; }
        } else if (!isPut && row.getCallStrikes() != null) {
            double[] s = parseStrikes(row.getCallStrikes());
            if (s != null) { shortCall = s[0]; longCall = s[1]; }
        }

        if (shadowTradeRepository.existsActiveByStructure(
                snap.getSymbol(),
                snap.getExpiration(),
                snap.getPositionType(),
                shortPut, longPut, shortCall, longCall)) {
            log.debug("seedFromAlert: ACTIVE shadow already exists for {} {} {} — skipping duplicate",
                    snap.getSymbol(), snap.getExpiration(), snap.getPositionType());
            return;
        }

        ShadowTradeEntity trade = new ShadowTradeEntity();
        trade.setUserId(AccountContext.PAPER.userId());

        /* ======================
         * Anchor
         * ====================== */
        trade.setEntryCandidateSnapshotId(snap.getId());
        trade.setLogicVersion(snap.getLogicVersion());

        /* ======================
         * Identity
         * ====================== */
        trade.setSymbol(snap.getSymbol());
        trade.setExpiration(snap.getExpiration());
        trade.setStrategy(snap.getPositionType());
        trade.setEntryDte(snap.getEntryDte());
        trade.setSpreadWidth(snap.getSpreadWidth());

        /* ======================
         * Strikes (reuse values parsed for dedup check above)
         * ====================== */
        trade.setShortPutStrike(shortPut);
        trade.setLongPutStrike(longPut);
        trade.setShortCallStrike(shortCall);
        trade.setLongCallStrike(longCall);

        if (shortPut == null && shortCall == null) {
            log.warn("seedFromAlert: no strikes available for snapshot={} positionType={}",
                    entryCandidateSnapshotId, row.getPositionType());
        }

        /* ======================
         * Alert context
         * ====================== */
        trade.setAlertedAt(Instant.now());
        trade.setAlertScore(snap.getBlendedScore());

        /* ======================
         * Lifecycle
         * ====================== */
        trade.setState(ShadowTradeState.ACTIVE);

        shadowTradeRepository.save(trade);
    }

    /**
     * Parses "short/long" strike string (e.g. "220/210" or "175/185").
     * Returns [shortStrike, longStrike] or null if unparseable.
     */
    private double[] parseStrikes(String strikes) {
        if (strikes == null || strikes.isBlank()) {
            return null;
        }
        int slash = strikes.indexOf('/');
        if (slash <= 0 || slash >= strikes.length() - 1) {
            return null;
        }
        try {
            double shortStrike = Double.parseDouble(strikes.substring(0, slash).trim());
            double longStrike  = Double.parseDouble(strikes.substring(slash + 1).trim());
            return new double[]{ shortStrike, longStrike };
        } catch (NumberFormatException e) {
            log.warn("Failed to parse strikes: '{}'", strikes);
            return null;
        }
    }
}
