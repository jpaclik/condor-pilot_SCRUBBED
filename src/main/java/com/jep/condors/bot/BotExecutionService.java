package com.jep.condors.bot;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.jep.condors.candidate.watch.WatcherGuards.TradingWindow;
import com.jep.condors.data.ordertxs.ProcessTastyOrderTxs;
import com.jep.condors.data.ordertxs.SymbolPositionsRepository;
import com.jep.condors.gex.open.UiSpreadCandidateRow;
import com.jep.condors.gex.search.stage.support.SearchProfile;
import com.jep.tw.shared.data.AccountContext;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class BotExecutionService {

    private final BotService botService;
    private final BotPositionOpener positionOpener;
    private final ProcessTastyOrderTxs processTastyOrderTxs;
    private final SymbolPositionsRepository symbolPositionsRepository;

    /**
     * Global off switch for bot debit trading. When false (default), bots skip any
     * "Put debit"/"Call debit" candidate the search emits — debits stay visible in a
     * manual paper search but are never opened by a bot. Flip to true only once the
     * debit score is validated/normalized for the bot score_threshold.
     */
    @Value("${bot.debit-trading-enabled:false}")
    private boolean botDebitTradingEnabled;

    // Per-bot seen counts: botId → (symbol|positionType → run count above threshold).
    // Incremented each scheduler run a candidate stays above threshold; reset to 0 if it
    // drops below. Cleared for a key when a position is opened. In-memory only — resets
    // on app restart, so the first run after a bounce acts as if persistence = 1.
    private final ConcurrentMap<Long, ConcurrentMap<String, Integer>> seenByBot =
            new ConcurrentHashMap<>();

    /**
     * Executes bot logic for all active bots matching the given base profile.
     * Filters search results by each bot's threshold, respects position caps,
     * and syncs opened positions into SymbolPositions immediately.
     *
     * @param rows         candidates from a completed search run
     * @param baseProfile  which base profile (AGGRESSIVE/MODERATE/CONSERVATIVE) these results belong to
     * @param expirationDate  "YYYY-MM-DD" expiration used for this search
     * @param window       current trading window
     */
    public void execute(
            List<UiSpreadCandidateRow> rows,
            BotSearchProfile baseProfile,
            String expirationDate,
            TradingWindow window) {

        if (rows == null || rows.isEmpty()) {
            return;
        }

        List<BotEntity> matchingBots = botService.findActiveBots().stream()
                .filter(bot -> bot.getSearchProfile() == baseProfile)
                .toList();

        if (matchingBots.isEmpty()) {
            return;
        }

        LocalDate today = LocalDate.now();

        for (BotEntity bot : matchingBots) {
            ConcurrentMap<String, Integer> seenCounts =
                    seenByBot.computeIfAbsent(bot.getId(), k -> new ConcurrentHashMap<>());
            int opened = executeForBot(bot, rows, expirationDate, seenCounts);
            if (opened > 0) {
                // Sync all newly opened OrderRows into SymbolPositions
                processTastyOrderTxs.process(new AccountContext(bot.userId(), true));
            }
            botService.recordWindowRun(bot, today);
        }
    }

    /**
     * Returns the set of base profiles needed by at least one active bot,
     * excluding AGGRESSIVE (which the scheduler always runs).
     * Used by the scheduler to decide which additional profile searches to run.
     */
    public Set<BotSearchProfile> additionalProfilesNeeded() {
        return botService.findActiveBots().stream()
                .map(BotEntity::getSearchProfile)
                .filter(p -> p != BotSearchProfile.AGGRESSIVE)
                .collect(Collectors.toSet());
    }

    private int executeForBot(
            BotEntity bot,
            List<UiSpreadCandidateRow> rows,
            String expirationDate,
            ConcurrentMap<String, Integer> seenCounts) {

        // Update seen counts: increment if above threshold, reset if below
        for (UiSpreadCandidateRow row : rows) {
            String key = seenKey(row);
            if (row.getBlendedScore() != null && row.getBlendedScore() >= bot.getScoreThreshold()) {
                seenCounts.merge(key, 1, Integer::sum);
            } else {
                seenCounts.remove(key);
            }
        }

        int currentOpen = symbolPositionsRepository.countOpenContainersByUserId(bot.userId());
        int availableSlots = bot.getMaxOpenPositions() - currentOpen;

        if (availableSlots <= 0) {
            log.debug("BOT_AT_CAPACITY bot={} open={} max={}", bot.getName(), currentOpen, bot.getMaxOpenPositions());
            return 0;
        }

        // Mutable — updated after each open so same-symbol duplicates within one batch are blocked.
        Set<String> openSymbols = new java.util.HashSet<>(symbolPositionsRepository.findOpenSymbolsByUserId(bot.userId()));
        int minPersistence = bot.getMinPersistenceRuns();

        // Deduplicate by symbol: keep highest-scoring row per symbol so the search returning
        // multiple strike variants for the same symbol never opens more than one position.
        Set<String> allowedBiases = parseAllowedBiases(bot.getAllowedGexBiases());

        if (!botDebitTradingEnabled) {
            long debitSkipped = rows.stream()
                    .filter(BotExecutionService::isDebitRow)
                    .filter(r -> r.getBlendedScore() != null && r.getBlendedScore() >= bot.getScoreThreshold())
                    .count();
            if (debitSkipped > 0) {
                log.info("BOT_SKIP_DEBIT bot={} count={} (bot.debit-trading-enabled=false)",
                        bot.getName(), debitSkipped);
            }
        }

        List<UiSpreadCandidateRow> qualified = rows.stream()
                .filter(r -> botDebitTradingEnabled || !isDebitRow(r))
                .filter(r -> r.getBlendedScore() != null && r.getBlendedScore() >= bot.getScoreThreshold())
                .filter(r -> seenCounts.getOrDefault(seenKey(r), 0) >= minPersistence)
                .filter(r -> allowedBiases == null || r.getGexBias() == null || allowedBiases.contains(r.getGexBias()))
                .filter(r -> !openSymbols.contains(r.getSymbol()))
                .collect(Collectors.toMap(
                        UiSpreadCandidateRow::getSymbol,
                        r -> r,
                        (a, b) -> a.getBlendedScore() >= b.getBlendedScore() ? a : b))
                .values().stream()
                .toList();

        if (qualified.isEmpty()) {
            Map<String, Integer> aboveThreshold = rows.stream()
                    .filter(r -> r.getBlendedScore() != null && r.getBlendedScore() >= bot.getScoreThreshold())
                    .collect(Collectors.toMap(this::seenKey,
                             r -> seenCounts.getOrDefault(seenKey(r), 0)));
            log.debug("BOT_NO_QUALIFIED bot={} threshold={} minPersistence={} seenAboveThreshold={}",
                    bot.getName(), bot.getScoreThreshold(), minPersistence, aboveThreshold);
            return 0;
        }

        int toOpen = Math.min(qualified.size(), Math.min(bot.getMaxPositionsPerSearch(), availableSlots));
        int opened = 0;

        for (int i = 0; i < toOpen; i++) {
            UiSpreadCandidateRow row = qualified.get(i);
            if (positionOpener.openPosition(bot, row, expirationDate)) {
                seenCounts.remove(seenKey(row));
                openSymbols.add(row.getSymbol());
                opened++;
            }
        }

        log.info("BOT_EXECUTION_SUMMARY bot={} qualified={} opened={} totalOpen={} minPersistence={}",
                bot.getName(), qualified.size(), opened, currentOpen + opened, minPersistence);

        return opened;
    }

    private String seenKey(UiSpreadCandidateRow row) {
        return row.getSymbol() + "|" + row.getPositionType();
    }

    /** Debit rows carry positionType "Put debit"/"Call debit" (set by UiRowAssembler). */
    private static boolean isDebitRow(UiSpreadCandidateRow row) {
        String t = row.getPositionType();
        return "Put debit".equalsIgnoreCase(t) || "Call debit".equalsIgnoreCase(t);
    }

    /** Returns null (no filter) when allowedGexBiases is blank, otherwise the parsed set. */
    private static Set<String> parseAllowedBiases(String allowedGexBiases) {
        if (allowedGexBiases == null || allowedGexBiases.isBlank()) return null;
        return Set.of(allowedGexBiases.split(","));
    }
}
