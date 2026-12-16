package com.jep.condors.gex.search;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.jep.condors.analytics.snapshot.EntryCandidateSnapshotEntity;
import com.jep.condors.analytics.snapshot.EntryCandidateSnapshotRepository;
import com.jep.condors.data.ordertxs.OrderTxsContainer;
import com.jep.condors.data.ordertxs.OrderTxsContainerRepository;
import com.jep.tw.shared.data.AccountContext;
import com.jep.tw.shared.data.tasty.positions.AccountPositionsResponse;
import com.jep.tw.shared.data.tasty.positions.PositionItem;
import com.jep.tw.shared.service.tasty.GetAccountPositions;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@Slf4j
@RequiredArgsConstructor
public class WatchlistPositionFilter {

    private static final DateTimeFormatter EXP_DATE_FMT = DateTimeFormatter.ofPattern("M/d/yy");
    // OCC symbol format: SSSSSSYYMMDDTXXXXXXXX — option type follows 6-digit date
    private static final Pattern OCC_OPTION_TYPE = Pattern.compile("\\d{6}([PC])");

    private final GetAccountPositions getAccountPositions;
    private final OrderTxsContainerRepository orderTxsContainerRepository;
    private final EntryCandidateSnapshotRepository snapshotRepository;

    /**
     * Returns symbol → side ("PUT"/"CALL"/"UNKNOWN") → set of expiration date strings (ISO format).
     * "UNKNOWN" means the position exists but side could not be determined — treated conservatively.
     */
    public Map<String, Map<String, Set<String>>> loadExistingPositions(AccountContext ctx) {

        if (ctx.isPaperMoney()) {
            return loadExistingPositionsFromDb(ctx.userId());
        }

        AccountPositionsResponse resp =
                getAccountPositions.getAccountPositions(ctx.orderType());

        if (resp == null || resp.getData() == null) {
            log.warn("WatchlistPositionFilter: Tastytrade position fetch failed — falling back to DB open positions");
            return loadExistingPositionsFromDb(ctx.userId());
        }

        Map<String, Map<String, Set<String>>> existing = new HashMap<>();

        for (PositionItem item : resp.getData().getItems()) {
            if (!"Equity Option".equalsIgnoreCase(item.getInstrumentType())) {
                continue;
            }
            Instant ts = Instant.parse(item.getExpiresAt());
            LocalDate exp = ts.atZone(ZoneId.of("America/New_York")).toLocalDate();
            String side = optionSideFromOccSymbol(item.getSymbol());
            existing
                    .computeIfAbsent(item.getUnderlyingSymbol(), k -> new HashMap<>())
                    .computeIfAbsent(side, k -> new HashSet<>())
                    .add(exp.toString());
        }

        return existing;
    }

    private Map<String, Map<String, Set<String>>> loadExistingPositionsFromDb(long userId) {
        Map<String, Map<String, Set<String>>> existing = new HashMap<>();

        List<OrderTxsContainer> openContainers =
                orderTxsContainerRepository.findByUserIdAndStatus(userId, "Open");

        for (OrderTxsContainer container : openContainers) {
            String symbol = container.getSymbol();
            String expDates = container.getExpDates();
            if (symbol == null || expDates == null) {
                continue;
            }
            String side = resolveSide(container);
            for (String rawDate : expDates.split(",")) {
                try {
                    LocalDate exp = LocalDate.parse(rawDate.trim(), EXP_DATE_FMT);
                    existing
                            .computeIfAbsent(symbol, k -> new HashMap<>())
                            .computeIfAbsent(side, k -> new HashSet<>())
                            .add(exp.toString());
                } catch (Exception e) {
                    log.warn("WatchlistPositionFilter: could not parse expDate '{}' for symbol {}",
                            rawDate.trim(), symbol);
                }
            }
        }

        log.info("WatchlistPositionFilter: DB found {} open position(s) across {} symbol(s)",
                openContainers.size(), existing.size());
        return existing;
    }

    private String resolveSide(OrderTxsContainer container) {
        int positionId = container.getPositionId();
        if (positionId <= 0) {
            return "UNKNOWN";
        }
        Optional<EntryCandidateSnapshotEntity> snapshot =
                snapshotRepository.findFirstByPositionIdOrderByIdDesc((long) positionId);
        return snapshot
                .map(s -> normalizeSide(s.getPositionType()))
                .orElse("UNKNOWN");
    }

    public static String normalizeSide(String positionType) {
        if (positionType == null) return "UNKNOWN";
        String lower = positionType.toLowerCase();
        if (lower.contains("put")) return "PUT";
        if (lower.contains("call")) return "CALL";
        return "UNKNOWN";
    }

    private static String optionSideFromOccSymbol(String occSymbol) {
        if (occSymbol == null) return "UNKNOWN";
        Matcher m = OCC_OPTION_TYPE.matcher(occSymbol);
        if (m.find()) {
            return m.group(1).equals("P") ? "PUT" : "CALL";
        }
        return "UNKNOWN";
    }
}
