package com.jep.condors.gex.maintain;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Service;

import com.jep.condors.data.SpreadWithNumbers;
import com.jep.condors.data.orders.OrderRow;
import com.jep.condors.data.orders.OrderRowRepository;
import com.jep.condors.data.orders.SmartPricingAttempt;
import com.jep.condors.gex.defence.DefensiveExecutionMode;
import com.jep.condors.gex.defence.IronCondorMonitorResponse;
import com.jep.tw.shared.data.AccountContext;
import com.jep.tw.shared.data.tradier.Option;
import com.jep.tw.shared.data.tradier.quotes.Quote;
import com.jep.tw.shared.service.tasty.CreateOrder;
import com.jep.tw.shared.service.tasty.OrderType;
import com.jep.tw.shared.service.tasty.orders.PositionOrderBuilder;
import com.jep.tw.shared.service.tasty.orders.request.Order;
import com.jep.tw.shared.service.tasty.orders.response.OrderWithData;
import com.jep.tw.shared.service.tradier.marketdata.GetQuotes;
import com.jep.tw.shared.service.tradier.marketdata.OptionParameters;
import com.jep.tw.shared.service.tradier.trading.OccSymbolHelper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class FastRollExecutor {

    private final CreateOrder createOrder;
    private final OrderRowRepository orderRowRepository;
    private final GetQuotes getQuotes;

    private static final float MIN_ROLL_CREDIT = 0.10f;
    private static final float STARTER_ROLL_CREDIT = 0.10f;
    private static final float MAX_ACCEPTABLE_ROLL_DEBIT = -0.05f;
    private static final int MAX_STRIKE_CANDIDATES = 3;

    public boolean rollPutSide(IronCondorMonitorResponse resp, DefensiveExecutionMode deMode,
            RollMode rollMode, String targetExpDate, AccountContext ctx) {
        return rollSide(resp, deMode, false, "PUT", rollMode, targetExpDate, ctx);
    }

    public boolean rollCallSide(IronCondorMonitorResponse resp, DefensiveExecutionMode deMode,
            RollMode rollMode, String targetExpDate, AccountContext ctx) {
        return rollSide(resp, deMode, true, "CALL", rollMode, targetExpDate, ctx);
    }

    private boolean rollSide(
            IronCondorMonitorResponse resp,
            DefensiveExecutionMode mode,
            boolean isCall,
            String sideLabel,
            RollMode rollMode,
            String targetExpDate,
            AccountContext ctx
    ) {
    	if (mode == DefensiveExecutionMode.MARKET) {
    	    log.warn("FAST ROLL {} blocked — CRITICAL edge loss", sideLabel);
    	    return false;
    	}

        Option currentShort = isCall ? resp.getShortCallOption() : resp.getShortPutOption();
        Option currentLong  = isCall ? resp.getLongCallOption()  : resp.getLongPutOption();

        if (currentShort == null || currentLong == null) {
            log.warn("FAST ROLL {} aborted – missing current legs", sideLabel);
            return false;
        }

        // Determine expiration for the new legs (may be overridden by date-roll fallback below)
        String newExpDate = (rollMode == RollMode.DATE_ONLY || rollMode == RollMode.STRIKE_AND_DATE)
                && targetExpDate != null
                ? targetExpDate
                : resp.getExpDate();

        RollTargets targets;
        boolean isDateFallback = false;

        if (rollMode == RollMode.DATE_ONLY) {
            targets = new RollTargets(
                    (float) currentShort.getStrike(),
                    (float) currentLong.getStrike(),
                    Math.abs((float) (currentShort.getStrike() - currentLong.getStrike()))
            );
            log.info("FAST ROLL {} DATE_ONLY → same strikes {}/{} to exp {}",
                    sideLabel, targets.newShortStrike, targets.newLongStrike, newExpDate);

            Float mid = computeRollMarketMid(currentShort, currentLong,
                    buildOccSymbol(resp, targets.newShortStrike, isCall, newExpDate),
                    buildOccSymbol(resp, targets.newLongStrike,  isCall, newExpDate));
            if (mid != null) {
                log.info("FAST ROLL {} market mid={}", sideLabel, String.format("%.2f", mid));
                if (mid < MAX_ACCEPTABLE_ROLL_DEBIT) {
                    log.warn("FAST ROLL {} DATE_ONLY rejected — market mid {} is a debit", sideLabel, String.format("%.2f", mid));
                    return false;
                }
            }
        } else {
            // STRIKE_ONLY or STRIKE_AND_DATE: try ranked candidates in order, then L1, then date fallback
            targets = findViableStrikeTarget(resp, currentShort, currentLong, isCall, sideLabel, rollMode, newExpDate);

            if (targets == null) {
                // Option C: fall back to same-strike date roll if next expiry is available
                if (resp.getNextExpDate() != null) {
                    String fallbackExp = resp.getNextExpDate();
                    log.warn("FAST ROLL {} all strike candidates rejected — falling back to DATE_ONLY exp={}", sideLabel, fallbackExp);
                    RollTargets dateFallback = new RollTargets(
                            (float) currentShort.getStrike(),
                            (float) currentLong.getStrike(),
                            Math.abs((float) (currentShort.getStrike() - currentLong.getStrike()))
                    );
                    Float dateMid = computeRollMarketMid(currentShort, currentLong,
                            buildOccSymbol(resp, dateFallback.newShortStrike, isCall, fallbackExp),
                            buildOccSymbol(resp, dateFallback.newLongStrike,  isCall, fallbackExp));
                    if (dateMid != null) {
                        log.info("FAST ROLL {} DATE_ONLY fallback market mid={}", sideLabel, String.format("%.2f", dateMid));
                        if (dateMid < MAX_ACCEPTABLE_ROLL_DEBIT) {
                            log.warn("FAST ROLL {} DATE_ONLY fallback also a debit {}; aborted", sideLabel, String.format("%.2f", dateMid));
                            return false;
                        }
                    }
                    targets = dateFallback;
                    newExpDate = fallbackExp;
                    isDateFallback = true;
                } else {
                    log.warn("FAST ROLL {} aborted — all candidates rejected, no date fallback available", sideLabel);
                    return false;
                }
            }
        }

        float limitPrice = startingCreditFor(mode);

        Order order = PositionOrderBuilder.rollStrikesLimitOrder(
                resp.getNumberContracts(),
                Math.abs(limitPrice),
                "Credit",
                currentLong,
                currentShort,
                buildOption(resp, targets.newShortStrike, isCall, newExpDate),
                buildOption(resp, targets.newLongStrike,  isCall, newExpDate),
                null
        );

        if (ctx.isPaperMoney()) {
            return paperRoll(order, resp, sideLabel, targets, newExpDate, rollMode, ctx);
        }

        OrderWithData preview = createOrder.createOrder(OrderType.DryRun, order);

        if (preview == null || preview.getOrder() == null) {
            log.warn("FAST ROLL {} dry-run failed – no preview returned", sideLabel);
            return false;
        }

        float credit = preview.getOrder().getDollarAmount();

        if (mode == DefensiveExecutionMode.MARKET) {
            log.warn("FAST ROLL {} CRITICAL → forcing immediate execution at {}",
                    sideLabel, preview.getOrder().getFormattedDollarAmount());
            if (credit < MIN_ROLL_CREDIT) {
                log.warn("FAST ROLL {} CRITICAL → credit {} < {}, overriding minimum",
                        sideLabel, preview.getOrder().getFormattedDollarAmount(), MIN_ROLL_CREDIT);
            }
        } else {
            log.debug("FAST ROLL {} dry-run limit price={}", sideLabel, preview.getOrder().getFormattedDollarAmount());
        }

        log.info("FAST ROLL {} {} validated {} {} → {}/{} exp={} credit={}",
                sideLabel,
                isDateFallback ? "DATE_ONLY_FALLBACK" : rollMode,
                resp.getUnderlyingSymbol(),
                resp.getExpDate(),
                targets.newShortStrike,
                targets.newLongStrike,
                newExpDate,
                preview.getOrder().getFormattedDollarAmount());

        OrderWithData createOrderResponse = createOrder.createOrder(OrderType.Live, order);
        if (createOrderResponse == null) {
            log.error("Bad response creating order {}", order.orderSummary());
            return false;
        }

        return true;
    }

    /**
     * Tries ranked defensive spread candidates (up to MAX_STRIKE_CANDIDATES) in order,
     * checking the 4-leg combo market mid for each. Falls back to L1 if no ranked
     * candidates exist. Returns the first viable target, or null if all are net debits.
     */
    private RollTargets findViableStrikeTarget(
            IronCondorMonitorResponse resp,
            Option currentShort,
            Option currentLong,
            boolean isCall,
            String sideLabel,
            RollMode rollMode,
            String newExpDate
    ) {
        List<SpreadWithNumbers> stored = isCall
                ? resp.getRollToCallSpreadCandidates()
                : resp.getRollToPutSpreadCandidates();

        List<SpreadWithNumbers> candidates;
        if (stored != null && !stored.isEmpty()) {
            candidates = stored;
        } else {
            SpreadWithNumbers single = isCall ? resp.getRollToCallSpread() : resp.getRollToPutSpread();
            candidates = (single != null) ? List.of(single) : List.of();
        }

        int tried = 0;
        for (SpreadWithNumbers candidate : candidates) {
            if (tried >= MAX_STRIKE_CANDIDATES) break;
            if (candidate.getSpread() == null) continue;
            tried++;

            Option newShort = candidate.getSpread().getFirst();
            Option newLong  = candidate.getSpread().getSecond();
            RollTargets ct = new RollTargets(
                    (float) newShort.getStrike(),
                    (float) newLong.getStrike(),
                    Math.abs((float) (newShort.getStrike() - newLong.getStrike()))
            );

            Float mid = computeRollMarketMid(currentShort, currentLong,
                    buildOccSymbol(resp, ct.newShortStrike, isCall, newExpDate),
                    buildOccSymbol(resp, ct.newLongStrike,  isCall, newExpDate));
            if (mid != null) {
                log.info("FAST ROLL {} candidate {}/{} market mid={}", sideLabel,
                        ct.newShortStrike, ct.newLongStrike, String.format("%.2f", mid));
                if (mid < MAX_ACCEPTABLE_ROLL_DEBIT) {
                    log.warn("FAST ROLL {} candidate {}/{} rejected — debit {}; trying next",
                            sideLabel, ct.newShortStrike, ct.newLongStrike, String.format("%.2f", mid));
                    continue;
                }
            }

            log.info("FAST ROLL {} {} using ranked defensive spread → {}/{} delta={} score={} exp={}",
                    sideLabel, rollMode,
                    ct.newShortStrike, ct.newLongStrike,
                    candidate.getShortDelta(), candidate.getScoreCreditAndRiskReward(),
                    newExpDate);
            return ct;
        }

        // L1 fallback when no ranked candidates exist at all
        if (candidates.isEmpty()) {
            RollTargets l1 = ComputeL1RollTargets.computeTargets(currentShort.getStrike(), currentLong.getStrike(), isCall);
            if (l1 == null) {
                log.warn("FAST ROLL {} aborted – no defensive or L1 targets", sideLabel);
                return null;
            }
            Float l1Mid = computeRollMarketMid(currentShort, currentLong,
                    buildOccSymbol(resp, l1.newShortStrike, isCall, newExpDate),
                    buildOccSymbol(resp, l1.newLongStrike,  isCall, newExpDate));
            if (l1Mid != null) {
                log.info("FAST ROLL {} L1 market mid={}", sideLabel, String.format("%.2f", l1Mid));
                if (l1Mid < MAX_ACCEPTABLE_ROLL_DEBIT) {
                    log.warn("FAST ROLL {} L1 rejected — debit {}; no further fallbacks", sideLabel, String.format("%.2f", l1Mid));
                    return null;
                }
            }
            log.info("FAST ROLL {} {} falling back to L1 roll → {}/{} width={} exp={}",
                    sideLabel, rollMode, l1.newShortStrike, l1.newLongStrike, l1.width, newExpDate);
            return l1;
        }

        return null; // all ranked candidates rejected — caller will attempt date-roll fallback
    }
    
    private boolean paperRoll(Order order, IronCondorMonitorResponse resp, String sideLabel,
            RollTargets targets, String newExpDate, RollMode rollMode, AccountContext ctx) {
        OrderRow row = new OrderRow(ctx.userId(), LocalDateTime.now(), order);
        row.setStatus("Active");
        row.getPricingAttempts().add(new SmartPricingAttempt(0, order.getPrice()));
        orderRowRepository.save(row);
        log.info("PAPER ROLL {} queued posId={} symbol={} → {}/{} exp={} mode={}",
                sideLabel, resp.getPositionId(), resp.getUnderlyingSymbol(),
                targets.newShortStrike, targets.newLongStrike, newExpDate, rollMode);
        return true;
    }

    private float startingCreditFor(DefensiveExecutionMode mode) {
        return switch (mode) {
            case PASSIVE_LIMIT    -> 0.15f;  // patient
            case AGGRESSIVE_LIMIT -> 0.05f;  // cross most of spread
            case MARKET           -> 0.01f;  // legacy; CRITICAL rolls are blocked upstream
            default               -> STARTER_ROLL_CREDIT;
        };
    }
    
    private Option buildOption(
            IronCondorMonitorResponse resp,
            float strike,
            boolean isCall,
            String targetExpDate
    ) {
        OptionParameters params = new OptionParameters(
                resp.getUnderlyingSymbol(),
                targetExpDate,
                isCall ? "C" : "P",
                strike
        );

        String occSymbol = OccSymbolHelper.encodeOccSymbol(params, 6);

        Option opt = new Option();
        opt.setSymbol(occSymbol);
        opt.setUnderlying(resp.getUnderlyingSymbol());
        opt.setExpirationDate(targetExpDate);
        opt.setStrike(strike);
        opt.setOptionType(isCall ? "call" : "put");
        return opt;
    }

    private String buildOccSymbol(IronCondorMonitorResponse resp, float strike, boolean isCall, String targetExpDate) {
        OptionParameters params = new OptionParameters(
                resp.getUnderlyingSymbol(),
                targetExpDate,
                isCall ? "C" : "P",
                strike
        );
        return OccSymbolHelper.encodeOccSymbol(params);
    }

    private Float computeRollMarketMid(Option closingShort, Option closingLong,
            String newShortOcc, String newLongOcc) {
        try {
            if (closingShort.getBid() == 0 && closingShort.getAsk() == 0) {
                log.warn("FAST ROLL market mid check — current legs have no bid/ask data");
                return null;
            }
            List<Quote> quotes = getQuotes.getQuotes(newShortOcc + "," + newLongOcc);
            if (quotes == null || quotes.size() < 2) {
                log.warn("FAST ROLL market mid check — could not fetch quotes for new legs ({}, {})",
                        newShortOcc, newLongOcc);
                return null;
            }
            Quote newShortQ = null, newLongQ = null;
            for (Quote q : quotes) {
                if (q.getSymbol().trim().equalsIgnoreCase(newShortOcc.trim())) newShortQ = q;
                else if (q.getSymbol().trim().equalsIgnoreCase(newLongOcc.trim())) newLongQ = q;
            }
            if (newShortQ == null || newLongQ == null) {
                log.warn("FAST ROLL market mid check — symbol mismatch in quote response for ({}, {})",
                        newShortOcc, newLongOcc);
                return null;
            }
            float closingShortMid = (closingShort.getBid() + closingShort.getAsk()) / 2f;
            float closingLongMid  = (closingLong.getBid()  + closingLong.getAsk())  / 2f;
            float newShortMid     = (newShortQ.getBid() + newShortQ.getAsk()) / 2f;
            float newLongMid      = (newLongQ.getBid()  + newLongQ.getAsk())  / 2f;
            // Net combo: open new spread (sell short, buy long) + close current spread (sell long, buy short)
            return (newShortMid - newLongMid) + (closingLongMid - closingShortMid);
        } catch (Exception e) {
            log.warn("FAST ROLL market mid check failed: {}", e.getMessage());
            return null;
        }
    }

}
