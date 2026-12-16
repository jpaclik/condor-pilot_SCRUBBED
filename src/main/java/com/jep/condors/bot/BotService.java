package com.jep.condors.bot;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.jep.condors.analytics.outcome.PositionOutcomeEntity;
import com.jep.condors.analytics.outcome.PositionOutcomeRepository;
import com.jep.condors.candidate.watch.WatcherGuards;
import com.jep.condors.candidate.watch.WatcherGuards.TradingWindow;
import com.jep.condors.data.ordertxs.SymbolPositions;
import com.jep.condors.data.ordertxs.SymbolPositionsRepository;
import com.jep.condors.preferences.PrefKeys;
import com.jep.condors.preferences.UserPreferencesService;
import com.jep.condors.user.UserProfileEntity;
import com.jep.condors.user.UserProfileRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class BotService {

    private static final Set<Integer> VALID_SLIPPAGE   = Set.of(0, 5, 10, 15);
    private static final Set<String>  VALID_GEX_BIASES = Set.of("BULLISH", "BEARISH", "NEUTRAL");

    private final BotRepository botRepository;
    private final UserProfileRepository userProfileRepository;
    private final SymbolPositionsRepository symbolPositionsRepository;
    private final PositionOutcomeRepository outcomeRepository;
    private final WatcherGuards watcherGuards;
    private final UserPreferencesService prefsService;

    public List<BotSummaryDto> listForUser(long sessionUserId) {
        UserProfileEntity profile = resolveProfile(sessionUserId);
        TradingWindow currentWindow = watcherGuards.getCurrentWindow();
        return botRepository.findByUserProfileId(profile.getId()).stream()
                .map(bot -> toSummary(bot, currentWindow))
                .toList();
    }

    @Transactional
    public BotSummaryDto create(long sessionUserId, BotRequest req) {
        UserProfileEntity profile = resolveProfile(sessionUserId);
        validateRequest(req);

        if (botRepository.existsByUserProfileIdAndName(profile.getId(), req.getName())) {
            throw new IllegalArgumentException("A bot named '" + req.getName() + "' already exists");
        }

        BotEntity bot = new BotEntity();
        bot.setUserProfileId(profile.getId());
        bot.setCreatedAt(Instant.now());
        applyRequest(bot, req);
        bot = botRepository.save(bot);
        seedBotDefensePrefs(bot.userId());

        log.info("BOT_CREATED id={} name={} userId={}", bot.getId(), bot.getName(), bot.userId());
        return toSummary(bot, watcherGuards.getCurrentWindow());
    }

    @Transactional
    public BotSummaryDto update(long botId, BotRequest req) {
        BotEntity bot = findOrThrow(botId);
        validateRequest(req);

        boolean nameChanged = !bot.getName().equals(req.getName());
        if (nameChanged && botRepository.existsByUserProfileIdAndName(bot.getUserProfileId(), req.getName())) {
            throw new IllegalArgumentException("A bot named '" + req.getName() + "' already exists");
        }

        applyRequest(bot, req);
        bot = botRepository.save(bot);
        return toSummary(bot, watcherGuards.getCurrentWindow());
    }

    @Transactional
    public BotSummaryDto setActive(long botId, boolean active) {
        BotEntity bot = findOrThrow(botId);
        bot.setActive(active);
        if (active && bot.getActivatedAt() == null) {
            bot.setActivatedAt(Instant.now());
        }
        bot = botRepository.save(bot);
        log.info("BOT_ACTIVE_CHANGED id={} name={} active={}", bot.getId(), bot.getName(), active);
        return toSummary(bot, watcherGuards.getCurrentWindow());
    }

    @Transactional
    public void delete(long botId) {
        BotEntity bot = findOrThrow(botId);
        botRepository.delete(bot);
        log.info("BOT_DELETED id={} name={}", botId, bot.getName());
    }

    // ---------------------------------------------------------------
    // Package-visible helpers used by the scheduler (Phase 3)
    // ---------------------------------------------------------------

    public List<BotEntity> findActiveBots() {
        return botRepository.findByActiveTrue();
    }

    @Transactional
    public void recordWindowRun(BotEntity bot, LocalDate runDate) {
        if (!runDate.equals(bot.getLastRunDate())) {
            bot.setWindowDaysActive(bot.getWindowDaysActive() + 1);
            bot.setLastRunDate(runDate);
            botRepository.save(bot);
        }
    }

    // ---------------------------------------------------------------
    // Private helpers
    // ---------------------------------------------------------------

    private BotSummaryDto toSummary(BotEntity bot, TradingWindow currentWindow) {
        long botUserId = bot.userId();

        // Open position count
        List<SymbolPositions> symbolPositions = symbolPositionsRepository.findByUserId(botUserId);
        int openPositions = (int) symbolPositions.stream()
                .flatMap(sp -> sp.getPositionContainers().stream())
                .filter(c -> !"Closed".equalsIgnoreCase(c.getStatus()))
                .count();

        int positionsOpened = (int) symbolPositions.stream()
                .mapToLong(sp -> sp.getPositionContainers().size())
                .sum();

        // Outcome stats from closed positions
        List<PositionOutcomeEntity> outcomes = outcomeRepository.findAllByUserId(botUserId);
        int positionsClosed = outcomes.size();
        double totalPl = outcomes.stream().mapToDouble(PositionOutcomeEntity::getRealizedPlDollars).sum();
        long wins = outcomes.stream().filter(o -> o.getRealizedPlDollars() > 0).count();
        Double winRate = positionsClosed > 0 ? (double) wins / positionsClosed : null;
        Double maxProfit = outcomes.stream().mapToDouble(PositionOutcomeEntity::getRealizedPlDollars)
                .max().isPresent()
                ? outcomes.stream().mapToDouble(PositionOutcomeEntity::getRealizedPlDollars).max().getAsDouble()
                : null;
        Double maxDrawdown = outcomes.stream().mapToDouble(PositionOutcomeEntity::getRealizedPlDollars)
                .min().isPresent()
                ? outcomes.stream().mapToDouble(PositionOutcomeEntity::getRealizedPlDollars).min().getAsDouble()
                : null;

        // Days active
        int calendarDays = 0;
        if (bot.getActivatedAt() != null) {
            LocalDate activatedDate = bot.getActivatedAt().atZone(ZoneId.systemDefault()).toLocalDate();
            calendarDays = (int) ChronoUnit.DAYS.between(activatedDate, LocalDate.now());
        }

        return BotSummaryDto.builder()
                .id(bot.getId())
                .userProfileId(bot.getUserProfileId())
                .name(bot.getName())
                .searchProfile(bot.getSearchProfile())
                .scoreThreshold(bot.getScoreThreshold())
                .maxOpenPositions(bot.getMaxOpenPositions())
                .maxPositionsPerSearch(bot.getMaxPositionsPerSearch())
                .contractMultiplier(bot.getContractMultiplier())
                .slippagePct(bot.getSlippagePct())
                .active(bot.isActive())
                .minPersistenceRuns(bot.getMinPersistenceRuns())
                .allowedGexBiases(bot.getAllowedGexBiases())
                .botUserId(bot.userId())
                .currentState(resolveCurrentState(bot, currentWindow))
                .openPositions(openPositions)
                .configSummary(buildConfigSummary(bot))
                .calendarDays(calendarDays)
                .windowDays(bot.getWindowDaysActive())
                .totalPlDollars(totalPl)
                .positionsOpened(positionsOpened)
                .positionsClosed(positionsClosed)
                .winRate(winRate)
                .maxProfit(maxProfit)
                .maxDrawdown(maxDrawdown)
                .build();
    }

    private String resolveCurrentState(BotEntity bot, TradingWindow currentWindow) {
        if (!bot.isActive()) return "Inactive";
        return switch (currentWindow) {
            case ECON -> "ECON Window";
            case GEX  -> "GEX Window";
            case NONE -> "Dormant";
        };
    }

    private String buildConfigSummary(BotEntity bot) {
        String biasLabel = (bot.getAllowedGexBiases() != null && !bot.getAllowedGexBiases().isBlank())
                ? " | GEX:" + bot.getAllowedGexBiases()
                : " | GEX:ALL";
        return String.format("%s | ≥%.2f | Max:%d | %dx | %d%% slip | P:%d%s",
                bot.getSearchProfile().name(),
                bot.getScoreThreshold(),
                bot.getMaxOpenPositions(),
                bot.getContractMultiplier(),
                bot.getSlippagePct(),
                bot.getMinPersistenceRuns(),
                biasLabel);
    }

    private void applyRequest(BotEntity bot, BotRequest req) {
        bot.setName(req.getName());
        bot.setSearchProfile(req.getSearchProfile());
        bot.setScoreThreshold(req.getScoreThreshold());
        bot.setMaxOpenPositions(req.getMaxOpenPositions());
        bot.setMaxPositionsPerSearch(req.getMaxPositionsPerSearch());
        bot.setContractMultiplier(req.getContractMultiplier());
        bot.setSlippagePct(req.getSlippagePct());
        bot.setMinPersistenceRuns(req.getMinPersistenceRuns());
        bot.setAllowedGexBiases(normalizeGexBiases(req.getAllowedGexBiases()));
    }

    private UserProfileEntity resolveProfile(long sessionUserId) {
        int userId = (int) sessionUserId;
        return userProfileRepository.findByPaperAccountNumber(userId)
                .or(() -> userProfileRepository.findByLiveAccountNumber(userId))
                .orElseThrow(() -> new IllegalStateException("No user profile found for userId=" + sessionUserId));
    }

    private BotEntity findOrThrow(long botId) {
        return botRepository.findById(botId)
                .orElseThrow(() -> new IllegalArgumentException("Bot not found: " + botId));
    }

    private void seedBotDefensePrefs(long botUserId) {
        prefsService.set(botUserId, PrefKeys.DEFENSE_AUTO_ROLL_CLOSE_ENABLED,     "true");
        prefsService.set(botUserId, PrefKeys.DEFENSE_AUTO_DATE_ROLL_ENABLED,       "true");
        prefsService.set(botUserId, PrefKeys.DEFENSE_MAX_FAST_ROLLS_PER_DAY,       "2");
        prefsService.set(botUserId, PrefKeys.DEFENSE_SEND_TEXT_ALERT,              "false");
        prefsService.set(botUserId, PrefKeys.DEFENSE_SEND_FOLLOW_UP_TEXT_ALERTS,   "0");
        log.info("BOT_DEFENSE_PREFS_SEEDED userId={}", botUserId);
    }

    private void validateRequest(BotRequest req) {
        if (req.getName() == null || req.getName().isBlank()) {
            throw new IllegalArgumentException("Bot name is required");
        }
        if (req.getSearchProfile() == null) {
            throw new IllegalArgumentException("Search profile is required");
        }
        if (req.getScoreThreshold() < 0.55 || req.getScoreThreshold() > 0.65) {
            throw new IllegalArgumentException("scoreThreshold must be between 0.55 and 0.65");
        }
        if (req.getMaxOpenPositions() < 5 || req.getMaxOpenPositions() > 20) {
            throw new IllegalArgumentException("maxOpenPositions must be between 5 and 20");
        }
        if (req.getMaxPositionsPerSearch() < 1 || req.getMaxPositionsPerSearch() > 3) {
            throw new IllegalArgumentException("maxPositionsPerSearch must be between 1 and 3");
        }
        if (req.getContractMultiplier() < 1 || req.getContractMultiplier() > 3) {
            throw new IllegalArgumentException("contractMultiplier must be between 1 and 3");
        }
        if (!VALID_SLIPPAGE.contains(req.getSlippagePct())) {
            throw new IllegalArgumentException("slippagePct must be one of 0, 5, 10, 15");
        }
        if (req.getMinPersistenceRuns() < 1 || req.getMinPersistenceRuns() > 5) {
            throw new IllegalArgumentException("minPersistenceRuns must be between 1 and 5");
        }
        String biases = req.getAllowedGexBiases();
        if (biases != null && !biases.isBlank()) {
            for (String token : biases.split(",")) {
                if (!VALID_GEX_BIASES.contains(token.trim())) {
                    throw new IllegalArgumentException(
                            "Invalid GEX bias '" + token.trim() + "' — must be BULLISH, BEARISH, or NEUTRAL");
                }
            }
        }
    }

    /** Null/blank → null (no filter); otherwise trims and normalises the comma-separated list. */
    private static String normalizeGexBiases(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String[] tokens = raw.split(",");
        if (tokens.length == VALID_GEX_BIASES.size()) return null; // all three = no filter
        return String.join(",", java.util.Arrays.stream(tokens)
                .map(String::trim).filter(s -> !s.isEmpty()).toArray(String[]::new));
    }
}
