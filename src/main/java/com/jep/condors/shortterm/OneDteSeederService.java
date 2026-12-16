package com.jep.condors.shortterm;

import java.time.Instant;
import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.jep.tw.shared.data.AccountContext;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class OneDteSeederService {

    private static final List<Double> DELTA_TARGETS = List.of(0.05, 0.10, 0.16);

    private final ShortTermShadowTradeRepository repository;

    @Autowired(required = false)
    private OneDteStrikeSelector strikeSelector;

    @Transactional
    public void seedAll(List<OneDteEntrySignal> signals) {
        int rowsSaved = 0;
        for (OneDteEntrySignal signal : signals) {
            try {
                rowsSaved += seedAllDeltas(signal);
            } catch (Exception e) {
                log.error("1DTE seed failed for {}: {}", signal.getSymbol(), e.getMessage(), e);
            }
        }
        log.info("1DTE daily seed complete — {} rows saved ({} signals × {} deltas)",
                rowsSaved, signals.size(), DELTA_TARGETS.size());
    }

    private int seedAllDeltas(OneDteEntrySignal s) {
        boolean hasStrikes = ("SPX".equals(s.getSymbol()) || "QQQ".equals(s.getSymbol()))
                && strikeSelector != null;

        double spot    = s.getUnderlyingPrice();
        double putWall = s.getGexMaxPutStrike();
        double callWall = s.getGexMinCallStrike();

        Double corridorPct = (spot > 0.0 && callWall > 0.0 && putWall > 0.0)
                ? (callWall - putWall) / spot * 100.0 : null;

        OneDteTechContext tc = s.getTechContext();

        Double entryExpectedMove = null;
        if (tc != null && tc.getIv30day() != null && spot > 0.0) {
            entryExpectedMove = tc.getIv30day() * spot / Math.sqrt(252.0);
        }

        int saved = 0;
        for (double targetDelta : DELTA_TARGETS) {
            if (repository.existsBySymbolAndExpirationAndTargetDelta(
                    s.getSymbol(), s.getExpiration(), targetDelta)) {
                log.debug("1DTE: duplicate delta={} — skipping {} {}", targetDelta,
                        s.getSymbol(), s.getExpiration());
                continue;
            }

            ShortTermShadowTradeEntity entity = new ShortTermShadowTradeEntity();
            entity.setUserId(AccountContext.PAPER.userId());
            entity.setSymbol(s.getSymbol());
            entity.setExpiration(s.getExpiration());
            entity.setStrategy(s.getStrategy());
            entity.setEntryDte(1);
            entity.setUnderlyingPrice(spot);
            entity.setGexMaxPutStrike(s.getGexMaxPutStrike());
            entity.setGexMinCallStrike(s.getGexMinCallStrike());
            entity.setGexBias(s.getGexBias());
            entity.setSeededAt(Instant.now());
            entity.setLogicVersion(OneDteGexScanner.LOGIC_VERSION);
            entity.setTargetDelta(targetDelta);
            entity.setGexCorridorPct(corridorPct);
            entity.setEntryExpectedMove(entryExpectedMove);

            if (tc != null) {
                entity.setRsi14(tc.getRsi14());
                entity.setAtr14(tc.getAtr14());
                entity.setPctFromSma50(tc.getPctFromSma50());
                entity.setReturn5dPct(tc.getReturn5dPct());
                entity.setMacdHist(tc.getMacdHist());
                entity.setAdx14(tc.getAdx14());
                entity.setIvRank(tc.getIvRank());
                entity.setIv30day(tc.getIv30day());
                entity.setVixLevel(tc.getVixLevel());
                entity.setDayOfWeek(tc.getDayOfWeek());
            }

            if (hasStrikes) {
                try {
                    OneDteIcQuote quote = strikeSelector.selectIc(
                            s.getSymbol(), s.getExpiration().toString(), spot, targetDelta);
                    if (quote != null) {
                        entity.setShortPutStrike(quote.getShortPutStrike());
                        entity.setLongPutStrike(quote.getLongPutStrike());
                        entity.setShortCallStrike(quote.getShortCallStrike());
                        entity.setLongCallStrike(quote.getLongCallStrike());
                        entity.setSpreadWidth(quote.getSpreadWidth());
                        entity.setOpeningCredit(quote.getOpeningCredit());
                        entity.setEntryDeltaPut(quote.getEntryDeltaPut());
                        entity.setEntryDeltaCall(quote.getEntryDeltaCall());
                    }
                } catch (Exception e) {
                    log.warn("1DTE: strike selection failed for {} {} delta={}: {}",
                            s.getSymbol(), s.getExpiration(), targetDelta, e.getMessage());
                }
            }

            repository.save(entity);
            log.info("1DTE seeded: {} {} delta={} spot={} bias={} shortPut={} shortCall={} credit={} em={}",
                    s.getSymbol(), s.getExpiration(), targetDelta,
                    spot, s.getGexBias(),
                    entity.getShortPutStrike(), entity.getShortCallStrike(),
                    entity.getOpeningCredit(),
                    entryExpectedMove != null ? String.format("%.2f", entryExpectedMove) : null);
            saved++;
        }
        return saved;
    }
}
