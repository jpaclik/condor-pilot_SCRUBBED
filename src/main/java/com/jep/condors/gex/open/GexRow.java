package com.jep.condors.gex.open;

/**
 * Lightweight row representation for clustering GEX walls.
 */
public class GexRow {

    private final double strike;
    private final boolean call;
    private final Double delta;
    private final Double gamma;
    private final Long openInterest;
    private final double signedGex;

    public GexRow(
            double strike,
            boolean call,
            Double delta,
            Double gamma,
            Long openInterest,
            double signedGex
    ) {
        this.strike = strike;
        this.call = call;
        this.delta = delta;
        this.gamma = gamma;
        this.openInterest = openInterest;
        this.signedGex = signedGex;
    }

    public double getStrike() {
        return strike;
    }

    public boolean isCall() {
        return call;
    }

    public Double getDelta() {
        return delta;
    }

    public Double getGamma() {
        return gamma;
    }

    public Long getOpenInterest() {
        return openInterest;
    }

    /**
     * Signed GEX notional for this strike.
     * Calls are typically +, puts -.
     */
    public double getSignedGex() {
        return signedGex;
    }
}
