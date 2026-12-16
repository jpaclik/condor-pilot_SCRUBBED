package com.jep.condors.gex.maintain;

import java.time.Duration;

import lombok.Data;

/**
 * Runtime configuration struct for FastDefenseService.
 * Values are populated from user_preferences via UserPreferencesService.
 * The backing DB table (defence_config) is no longer used and can be dropped.
 */
@Data
public class FastDefenseConfig {

    private Long userId;

    /** MASTER SWITCH — false = alert-only, true = allow auto-roll */
    private boolean autoRollCloseEnabled = false;

    /** Allow date rolls (DATE_ONLY, STRIKE_AND_DATE). Requires autoRollCloseEnabled. */
    private boolean autoDateRollEnabled = false;

    private boolean sendTextAlert = true;
    private int sendFollowUpTextAlerts = 0;

    /** Do not fast-roll if slow monitor runs soon */
    private Duration minGapToSlowMonitor = Duration.ofMinutes(5);

    /** Cooldown between fast defenses on same position */
    private Duration cooldown = Duration.ofMinutes(30);

    /** Hard safety cap */
    private int maxFastRollsPerDay = 2;

    /** Delta velocity amplifier */
    private double deltaVelocityDanger = 0.08;
}

