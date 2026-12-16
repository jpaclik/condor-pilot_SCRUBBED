package com.jep.condors.gex.open;

import org.springframework.stereotype.Component;

import com.jep.condors.gex.data.GexBias;

/**
 * Decides whether — and in which direction — to emit a directional DEBIT vertical,
 * redirecting a regime-blocked same-direction credit window rather than passing entirely.
 *
 * Directional mapping:
 *   BULLISH regime: the bullish CREDIT play is a PUT spread (bull put). When that credit
 *                   side is blocked, redirect to a bullish CALL debit (bull call spread).
 *   BEARISH regime: the bearish CREDIT play is a CALL spread (bear call). When blocked,
 *                   redirect to a bearish PUT debit (bear put spread).
 *
 * Decoupled from the concrete regime decision type: callers pass plain allow-booleans.
 * Paper-only is a hard safety invariant — debit never activates on a live account.
 */
@Component
public class DebitActivationPolicy {

    public record DebitActivation(boolean emit, boolean isCall, String positionType) {
        static final DebitActivation NONE = new DebitActivation(false, false, null);
    }

    public DebitActivation decide(
            boolean enabled,
            boolean paperAccount,
            GexBias bias,
            boolean putCreditAllowed,
            boolean callCreditAllowed
    ) {
        if (!enabled || !paperAccount || bias == null) {
            return DebitActivation.NONE;
        }
        switch (bias) {
            case BULLISH:
                // bullish credit = put spread; if blocked, redirect to a bullish call debit
                return putCreditAllowed
                        ? DebitActivation.NONE
                        : new DebitActivation(true, true, "CALL_DEBIT_VERTICAL");
            case BEARISH:
                // bearish credit = call spread; if blocked, redirect to a bearish put debit
                return callCreditAllowed
                        ? DebitActivation.NONE
                        : new DebitActivation(true, false, "PUT_DEBIT_VERTICAL");
            default:
                return DebitActivation.NONE;
        }
    }
}
