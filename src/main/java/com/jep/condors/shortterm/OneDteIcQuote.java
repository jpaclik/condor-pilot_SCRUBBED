package com.jep.condors.shortterm;

import lombok.Builder;
import lombok.Value;

/**
 * Immutable result from OneDteStrikeSelector: selected IC strikes and entry credit.
 */
@Value
@Builder
public class OneDteIcQuote {
    double shortPutStrike;
    double longPutStrike;
    double shortCallStrike;
    double longCallStrike;
    double spreadWidth;
    /** IC credit per share (bid-ask midpoint sum). Multiply by 100 for per-contract dollars. */
    double openingCredit;
    /** Absolute delta of the short put leg at entry. */
    double entryDeltaPut;
    /** Delta of the short call leg at entry. */
    double entryDeltaCall;
}
