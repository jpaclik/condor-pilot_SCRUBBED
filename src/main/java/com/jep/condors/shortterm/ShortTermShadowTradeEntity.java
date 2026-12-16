package com.jep.condors.shortterm;

import java.time.Instant;
import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import lombok.Getter;
import lombok.Setter;

/**
 * Shadow trade record for short-term (1 DTE) entries seeded at 3pm ET.
 *
 * Three rows are written per symbol per expiration day — one per target delta (0.05, 0.10, 0.16).
 * Each row shares the same market context but carries different IC strikes and credit.
 */
@Entity
@Table(
    name = "short_term_shadow_trade",
    indexes = {
        @Index(name = "idx_stst_symbol_exp", columnList = "symbol, expiration"),
        @Index(name = "idx_stst_seeded_at",  columnList = "seeded_at"),
        @Index(name = "idx_stst_user_id",    columnList = "user_id")
    }
)
@Getter
@Setter
public class ShortTermShadowTradeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private long userId;

    /* ====================== Trade identity ====================== */

    @Column(name = "symbol", nullable = false, length = 16)
    private String symbol;

    @Column(name = "expiration", nullable = false)
    private LocalDate expiration;

    /** IC, PUT_VERTICAL, or CALL_VERTICAL */
    @Column(name = "strategy", nullable = false, length = 16)
    private String strategy;

    @Column(name = "entry_dte", nullable = false)
    private int entryDte;

    /* ====================== Entry context (ML features) ====================== */

    /** Underlying spot price at seed time (~3pm ET on entry day). */
    @Column(name = "underlying_price")
    private Double underlyingPrice;

    /** GEX corridor lower bound (max PUT wall strike) at entry time. */
    @Column(name = "gex_max_put_strike")
    private Double gexMaxPutStrike;

    /** GEX corridor upper bound (min CALL wall strike) at entry time. */
    @Column(name = "gex_min_call_strike")
    private Double gexMinCallStrike;

    /** BULLISH, NEUTRAL, or BEARISH — from GEX signed skew at seed time. */
    @Column(name = "gex_bias", length = 16)
    private String gexBias;

    @Column(name = "seeded_at", nullable = false)
    private Instant seededAt;

    @Column(name = "logic_version", nullable = false, length = 128)
    private String logicVersion;

    /* ====================== Outcome (raw price data) ====================== */

    /** Intraday high of the underlying on expiration day. */
    @Column(name = "session_high")
    private Double sessionHigh;

    /** Intraday low of the underlying on expiration day. */
    @Column(name = "session_low")
    private Double sessionLow;

    /** Official closing price of the underlying on expiration day. */
    @Column(name = "closing_price")
    private Double closingPrice;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    /* ====================== Technical / volatility features (ML inputs) ====================== */

    @Column(name = "rsi_14")
    private Double rsi14;

    @Column(name = "atr_14")
    private Double atr14;

    /** (spot − SMA50) / SMA50 × 100 */
    @Column(name = "pct_from_sma50")
    private Double pctFromSma50;

    /** 5-trading-day return % */
    @Column(name = "return_5d_pct")
    private Double return5dPct;

    @Column(name = "macd_hist")
    private Double macdHist;

    @Column(name = "adx_14")
    private Double adx14;

    /** IV Rank 0–100 from Tasty */
    @Column(name = "iv_rank")
    private Double ivRank;

    /** 30-day ATM IV (fraction) from Tasty */
    @Column(name = "iv_30day")
    private Double iv30day;

    @Column(name = "vix_level")
    private Double vixLevel;

    /** (minCallWall − maxPutWall) / spot × 100 */
    @Column(name = "gex_corridor_pct")
    private Double gexCorridorPct;

    /** 1=Monday … 5=Friday */
    @Column(name = "day_of_week")
    private Integer dayOfWeek;

    /* ====================== IC strikes & credit (SPX paper trades only) ====================== */

    @Column(name = "short_put_strike")
    private Double shortPutStrike;

    @Column(name = "long_put_strike")
    private Double longPutStrike;

    @Column(name = "short_call_strike")
    private Double shortCallStrike;

    @Column(name = "long_call_strike")
    private Double longCallStrike;

    @Column(name = "spread_width")
    private Double spreadWidth;

    /** Net IC credit per share (bid-ask midpoint sum). Multiply by 100 for per-contract P&L. */
    @Column(name = "opening_credit")
    private Double openingCredit;

    /** Absolute delta of the short put leg at entry. */
    @Column(name = "entry_delta_put")
    private Double entryDeltaPut;

    /** Delta of the short call leg at entry. */
    @Column(name = "entry_delta_call")
    private Double entryDeltaCall;

    /** Target delta used to select IC legs (0.05, 0.10, or 0.16). Distinguishes rows seeded on the same day. */
    @Column(name = "target_delta")
    private Double targetDelta;

    /** Daily expected move at entry: (iv_30day × underlying_price) / √252. */
    @Column(name = "entry_expected_move")
    private Double entryExpectedMove;

    /* ====================== Outcome (set by resolver) ====================== */

    /** WIN, PUT_BREACH, CALL_BREACH, or BOTH_BREACH — based on session high/low vs short strikes. */
    @Column(name = "outcome_label", length = 16)
    private String outcomeLabel;

    /** Simulated P&L per contract in dollars. */
    @Column(name = "simulated_pnl")
    private Double simulatedPnl;
}
