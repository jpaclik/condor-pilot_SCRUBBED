package com.jep.condors.gex.maintain;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.jep.condors.bot.BotNameResolver;
import com.jep.condors.gex.defence.IronCondorMonitorResponse;
import com.jep.condors.gex.defence.IronCondorMonitorResponse.RiskLevel;
import com.jep.condors.preferences.PrefKeys;
import com.jep.condors.preferences.UserPreferencesService;
import com.jep.condors.service.AnalyzeTastyPositions;
import com.jep.condors.service.TwilioService;
import com.jep.tw.shared.data.AccountContext;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class MorningSummaryService {

    private final AnalyzeTastyPositions analyzeTastyPositions;
    private final TwilioService twilioService;
    private final UserPreferencesService prefsService;
    private final BotNameResolver botNameResolver;

    /** Global kill switch for the morning texts; overrides the per-user pref when true. */
    @Value("${notifications.morning-summary.suspended:false}")
    private boolean suspended;

    public void sendMarketDaySummary(AccountContext ctx) {
        if (!isSummaryEnabled(ctx)) return;
        if (!acquireSendSlot(ctx)) return;

        String prefix = accountPrefix(ctx);
        List<IronCondorMonitorResponse> positions = analyzeTastyPositions.processPositions(false, ctx);

        if (positions.isEmpty()) {
            twilioService.sendTextMessage(prefix + "PRE-MKT: No open positions");
            return;
        }

        List<IronCondorMonitorResponse> danger = positions.stream()
                .filter(r -> r.getOverallRisk() == RiskLevel.DANGER)
                .collect(Collectors.toList());
        List<IronCondorMonitorResponse> warn = positions.stream()
                .filter(r -> r.getOverallRisk() == RiskLevel.WARN)
                .collect(Collectors.toList());

        if (danger.isEmpty() && warn.isEmpty()) {
            twilioService.sendTextMessage(prefix + "PRE-MKT: " + positions.size() + " positions, all OK");
            return;
        }

        int okCount = positions.size() - danger.size() - warn.size();
        StringBuilder sb = new StringBuilder(prefix + "PRE-MKT: ")
                .append(positions.size()).append(" positions");
        if (okCount > 0) sb.append(", ").append(okCount).append(" OK");
        for (IronCondorMonitorResponse r : danger) sb.append(" | ").append(formatNonOkPosition(r));
        for (IronCondorMonitorResponse r : warn)   sb.append(" | ").append(formatNonOkPosition(r));

        log.info("Sending morning market-day summary");
        twilioService.sendTextMessage(sb.toString());
    }

    public void sendHolidaySummary(AccountContext ctx) {
        if (!isSummaryEnabled(ctx)) return;
        if (!acquireSendSlot(ctx)) return;

        String prefix = accountPrefix(ctx);
        List<IronCondorMonitorResponse> positions = analyzeTastyPositions.processPositions(false, ctx);

        String message = positions.isEmpty()
                ? prefix + "HOLIDAY: Markets closed. No open positions."
                : prefix + "HOLIDAY: Markets closed. " + positions.size() + " open positions.";

        log.info("Sending morning holiday summary");
        twilioService.sendTextMessage(message);
    }

    private boolean isSummaryEnabled(AccountContext ctx) {
        if (suspended) {
            log.debug("MORNING_SUMMARY_SUSPENDED skipping send for userId={}", ctx.userId());
            return false;
        }
        boolean defaultEnabled = !ctx.isPaperMoney();
        return prefsService.getBoolean(ctx.userId(), PrefKeys.MORNING_SUMMARY_ENABLED, defaultEnabled);
    }

    private String accountPrefix(AccountContext ctx) {
        return botNameResolver.accountLabel(ctx);
    }

    /**
     * Returns true if no summary has been sent today for this account.
     * Persisted to user_preferences so both JVM instances share the same dedup state.
     */
    private boolean acquireSendSlot(AccountContext ctx) {
        String today = LocalDate.now().toString();
        String lastSent = prefsService.get(ctx.userId(), PrefKeys.MORNING_SUMMARY_LAST_SENT_DATE, null);
        if (today.equals(lastSent)) {
            log.warn("MORNING_SUMMARY_DEDUP skipped duplicate send for userId={} (already sent today)",
                    ctx.userId());
            return false;
        }
        prefsService.set(ctx.userId(), PrefKeys.MORNING_SUMMARY_LAST_SENT_DATE, today);
        return true;
    }

    private String formatNonOkPosition(IronCondorMonitorResponse r) {
        String expFormatted = LocalDate.parse(r.getExpDate())
                .format(DateTimeFormatter.ofPattern("MMMd", Locale.ENGLISH));
        String pnl = r.getRiskPctOfOpeningCredit() != null
                ? String.format("%+.0f%%", r.getRiskPctOfOpeningCredit() * 100)
                : "?%";
        return String.format("%s: %s %s %ddte %s",
                r.getOverallRisk(), r.getUnderlyingSymbol(), expFormatted, r.getDte(), pnl);
    }
}
