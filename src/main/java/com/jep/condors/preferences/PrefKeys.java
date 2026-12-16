package com.jep.condors.preferences;

import java.util.LinkedHashMap;
import java.util.Map;

public final class PrefKeys {

    private PrefKeys() {}

    // === Alert thresholds ===
    public static final String EXCELLENT_THRESHOLD       = "alert.excellent_threshold";
    public static final String SHADOW_THRESHOLD          = "alert.shadow_threshold";
    public static final String FD_MIN_OTM_PCT            = "alert.fd_min_otm_pct";
    public static final String FD_NO_GEX_MIN_OTM_PCT     = "alert.fd_no_gex_min_otm_pct";
    public static final String FD_MAX_SHORT_DELTA_ABS    = "alert.fd_max_short_delta_abs";
    public static final String STRONG_PERSISTENCE        = "alert.strong_persistence";

    // === Alert follow-up ===
    /** 0 = latch forever (current behavior). Positive = re-alert after N minutes. */
    public static final String ALERT_COOLDOWN_MINUTES    = "alert.cooldown_minutes";

    // === Defense automation (replaces defence_config table) ===
    public static final String DEFENSE_AUTO_ROLL_CLOSE_ENABLED         = "defense.auto_roll_close_enabled";
    public static final String DEFENSE_AUTO_DATE_ROLL_ENABLED           = "defense.auto_date_roll_enabled";
    public static final String DEFENSE_SEND_TEXT_ALERT                  = "defense.send_text_alert";
    public static final String DEFENSE_SEND_FOLLOW_UP_TEXT_ALERTS       = "defense.send_follow_up_text_alerts";
    public static final String DEFENSE_MAX_FAST_ROLLS_PER_DAY           = "defense.max_fast_rolls_per_day";
    /** Cooldown between fast actions on the same position (minutes). */
    public static final String DEFENSE_COOLDOWN_MINUTES                 = "defense.cooldown_minutes";
    /** Do not fast-roll if slow monitor runs within this many minutes. */
    public static final String DEFENSE_MIN_GAP_TO_SLOW_MONITOR_MINUTES  = "defense.min_gap_to_slow_monitor_minutes";
    /** Delta velocity threshold for WARN→DANGER escalation. */
    public static final String DEFENSE_DELTA_VELOCITY_DANGER            = "defense.delta_velocity_danger";

    // === Morning summary ===
    public static final String MORNING_SUMMARY_ENABLED        = "notifications.morning_summary_enabled";
    public static final String MORNING_SUMMARY_LAST_SENT_DATE = "notifications.morning_summary_last_sent_date";

    // === Candidate alerts ===
    public static final String EXCEPTIONAL_CANDIDATE_TEXT_ENABLED = "notifications.exceptional_candidate_text_enabled";

    // === UI ===
    public static final String THEME                     = "ui.theme";

    /** System defaults — mirrors hardcoded values in ExceptionalCandidateWatcher and FastDefenseConfig. */
    public static Map<String, String> defaults() {
        Map<String, String> d = new LinkedHashMap<>();
        // Alert thresholds
        d.put(EXCELLENT_THRESHOLD,    "0.65");
        d.put(SHADOW_THRESHOLD,       "0.60");
        d.put(FD_MIN_OTM_PCT,         "5.0");
        d.put(FD_NO_GEX_MIN_OTM_PCT,  "6.0");
        d.put(FD_MAX_SHORT_DELTA_ABS, "0.30");
        d.put(STRONG_PERSISTENCE,     "3");
        d.put(ALERT_COOLDOWN_MINUTES, "0");
        // Defense
        d.put(DEFENSE_AUTO_ROLL_CLOSE_ENABLED,        "false");
        d.put(DEFENSE_AUTO_DATE_ROLL_ENABLED,          "false");
        d.put(DEFENSE_SEND_TEXT_ALERT,                 "true");
        d.put(DEFENSE_SEND_FOLLOW_UP_TEXT_ALERTS,      "0");
        d.put(DEFENSE_MAX_FAST_ROLLS_PER_DAY,          "2");
        d.put(DEFENSE_COOLDOWN_MINUTES,                "30");
        d.put(DEFENSE_MIN_GAP_TO_SLOW_MONITOR_MINUTES, "5");
        d.put(DEFENSE_DELTA_VELOCITY_DANGER,           "0.08");
        // Morning summary
        d.put(MORNING_SUMMARY_ENABLED, "true");
        // Candidate alerts
        d.put(EXCEPTIONAL_CANDIDATE_TEXT_ENABLED, "true");
        // UI
        d.put(THEME, "dark");
        return d;
    }
}
