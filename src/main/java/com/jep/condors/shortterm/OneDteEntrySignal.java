package com.jep.condors.shortterm;

import java.time.LocalDate;

import lombok.Builder;
import lombok.Value;

/**
 * Immutable value object describing a 1 DTE shadow entry context.
 * Produced by OneDteGexScanner; consumed by OneDteSeederService.
 * Carries market context only — no strikes.
 */
@Value
@Builder
public class OneDteEntrySignal {

    String symbol;
    LocalDate expiration;

    /** IC, PUT_VERTICAL, or CALL_VERTICAL */
    String strategy;

    /** Underlying spot price at scan time (~3pm ET). */
    double underlyingPrice;

    /* ====================== GEX corridor context ====================== */

    /** Max PUT wall strike — lower bound of the GEX corridor. */
    double gexMaxPutStrike;

    /** Min CALL wall strike — upper bound of the GEX corridor. */
    double gexMinCallStrike;

    /** BULLISH, NEUTRAL, or BEARISH */
    String gexBias;

    /* ====================== Technical / volatility context ====================== */

    /** May be null if enrichment failed at seed time. */
    OneDteTechContext techContext;
}
