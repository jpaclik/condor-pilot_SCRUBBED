package com.jep.condors.gex.ivr;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.jep.condors.gex.ivr.IvrEnvironmentClassifier.IvrEnvironment;
import com.jep.condors.preferences.UserPreferencesEntity;
import com.jep.condors.preferences.UserPreferencesId;
import com.jep.condors.preferences.UserPreferencesRepository;
import com.jep.condors.service.TwilioService;
import com.jep.tw.shared.data.tasty.metrics.MarketMetricsResponse;
import com.jep.tw.shared.service.tasty.GetMarketMetrics;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Monitors the broad IVR environment hourly during market hours.
 * Sends a Twilio SMS when the environment transitions between LOW and MID/HIGH —
 * i.e., when the ECON/GEX window gate opens or closes.
 *
 * State is persisted to user_preferences (key="ivr_env_state") so restarts
 * do not produce spurious alerts.
 *
 * <p>The SMS is this monitor's ONLY output — the persisted state exists solely to detect
 * LOW&harr;MID/HIGH transitions for that alert, and nothing else reads it. The entry gate that
 * actually suppresses trades samples the environment independently in
 * {@code BuildSpreadCandidates} via the {@code IVR_ENVIRONMENT_GATE} knob. So when alerts are
 * off, this bean is pure API cost, and {@code notifications.ivr-monitor.enabled=false} disables
 * it with no effect on trading behavior.
 */
@Component
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(
        name = {"condor.scheduling.enabled", "notifications.ivr-monitor.enabled"},
        havingValue = "true",
        matchIfMissing = true
)
public class IvrEnvironmentMonitor {

    private static final String PREF_KEY = "ivr_env_state";

    /**
     * Representative symbols used to sample the broad IVR environment.
     * Covers broad market (SPY/QQQ/IWM), commodities (GLD), mega-cap tech,
     * and financials — correlated enough with the full watchlist for a reliable signal.
     */
    private static final List<String> SAMPLE_SYMBOLS = List.of(
            "SPY", "QQQ", "IWM", "GLD",
            "AAPL", "MSFT", "NVDA", "AMZN",
            "GS", "XLF"
    );

    private final GetMarketMetrics getMarketMetrics;
    private final UserPreferencesRepository prefsRepo;
    private final TwilioService twilioService;
    private final com.jep.condors.scheduling.MarketCalendarHelper marketCalendarHelper;

    @Value("${condor.userId:1}")
    private long userId;

    // Runs hourly at :05 past the hour, 10:05 → 15:05 ET, market days
    @Scheduled(cron = "0 5 10-15 * * MON-FRI")
    public void checkIvrEnvironment() {
        if (!marketCalendarHelper.isMarketDay(LocalDate.now())) {
            return;
        }

        IvrEnvironment current = sampleEnvironment();
        if (current.isUnknown()) {
            log.warn("IVR_ENV_MONITOR: could not determine environment — all {} sample symbols failed",
                    SAMPLE_SYMBOLS.size());
            return;
        }

        String previous = loadPersistedState();
        log.info("IVR_ENV_MONITOR: current={} median={:.2f} ({} symbols) previous={}",
                current.bucket(),
                current.median(),
                current.symbolCount(),
                previous != null ? previous : "none");

        persistState(current.bucket());

        if (previous == null) {
            // First run after startup — establish baseline, no alert
            log.info("IVR_ENV_MONITOR: baseline established — {}", current.bucket());
            return;
        }

        boolean wasLow  = "LOW".equals(previous);
        boolean nowLow  = current.isLow();

        if (wasLow && !nowLow) {
            String msg = String.format(
                    "Moonpie IVR alert: environment improved %s → %s (median %d%%). " +
                    "ECON/GEX window gate LIFTED — entries now permitted.",
                    previous, current.bucket(), pct(current.median()));
            log.info("IVR_ENV_MONITOR: gate LIFTED — sending SMS");
            twilioService.sendTextMessage(msg);

        } else if (!wasLow && nowLow) {
            String msg = String.format(
                    "Moonpie IVR alert: environment dropped %s → LOW (median %d%%). " +
                    "ECON/GEX window gate ACTIVE — new entries suppressed.",
                    previous, pct(current.median()));
            log.info("IVR_ENV_MONITOR: gate CLOSED — sending SMS");
            twilioService.sendTextMessage(msg);
        }
    }

    private IvrEnvironment sampleEnvironment() {
        Map<String, Double> ivrBySymbol = new HashMap<>();

        for (String symbol : SAMPLE_SYMBOLS) {
            try {
                MarketMetricsResponse resp = getMarketMetrics.getMarketMetrics(symbol);
                if (resp != null
                        && resp.getData() != null
                        && resp.getData().getItems() != null
                        && !resp.getData().getItems().isEmpty()
                        && resp.getData().getItems().get(0) != null) {

                    double ivr = resp.getData().getItems().get(0).getImpliedVolatilityIndexRank();
                    // Normalize to 0–1 (Tasty API returns either scale)
                    if (ivr > 1.5) ivr = ivr / 100.0;
                    ivrBySymbol.put(symbol, ivr);
                }
            } catch (Exception e) {
                log.warn("IVR_ENV_MONITOR: failed to fetch IVR for {} — {}", symbol, e.getMessage());
            }
        }

        return IvrEnvironmentClassifier.classify(ivrBySymbol.values());
    }

    private String loadPersistedState() {
        Optional<UserPreferencesEntity> pref =
                prefsRepo.findById(new UserPreferencesId(userId, PREF_KEY));
        return pref.map(UserPreferencesEntity::getPrefValue).orElse(null);
    }

    private void persistState(String bucket) {
        UserPreferencesEntity entity = new UserPreferencesEntity(userId, PREF_KEY, bucket);
        prefsRepo.save(entity);
    }

    private static int pct(double v) {
        return (int) Math.round(v * 100.0);
    }
}
