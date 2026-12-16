package com.jep.condors.versioning;

public final class CondorLogicVersions {

    private CondorLogicVersions() {}

    // ENTRY=1  Initial IC/spread entry filters (delta, GEX, IVR)
    // ENTRY=7  No-wall containmentScore changed from 0.5 (neutral) to 0.0 (unknown); suppresses wallless call spreads
    // ENTRY=8  Containment distance made directional; spread beyond wall (distEm < 0) now scores 0, not abs(dist)
    // ENTRY=9  VIX percentile uses strict-less-than; breadth denominators split by validity type;
    //          same-day earnings/ex-div events blocked; cross-type fallback walls enforce minWallConfidence
    // ENTRY=10 No-wall scoring overhauled: ATR-based containment (cap 0.6), IV skew + OI ratio
    //          synthetic wall confidence (cap 0.5); minWallConfidence cliff removed from primary walls;
    //          gexWeight default raised 0.25 → 0.30
    // ENTRY=11 ATR containment applied post-ranking (was silently zeroed by GexSuggestionService);
    //          UiRowAssembler reads sideWallConfidence from spread (shows synthetic conf for no-wall);
    //          ECON profile gexWeight migrated 0.1 → 0.25 (no-wall scoring now produces real signal);
    //          WALL_BEHIND_ALL: wall geometrically below all short strikes falls back to ATR path
    // ENTRY=12 market_regime_label and vix_percentile_bucket added to entry_candidate_snapshot;
    //          MarketRegimeDecision now carries vixPercentile for ML context
    // ENTRY=13 Put skew no longer restricts puts in STABLE_POSITIVE; call skew no longer restricts
    //          calls in STABLE_NEGATIVE. High skew on the trend-aligned side = premium opportunity,
    //          not a reason to stay out. VIX percentile gate already covers overall vol risk.
    // ENTRY=14 put_wall_confidence and call_wall_confidence now recorded separately in
    //          entry_candidate_snapshot (was only dominant side); wired through to position_gex_snapshot.
    // ENTRY=15 Exceptional candidate watcher: FD delta cap raised 0.20 → 0.30; shadow seeding and
    //          seen-counting no longer gated by FastDefense compatibility (FD gate now alert-only).
    // ENTRY=16 GEX window support: trading_window stamped on entry_candidate_snapshot,
    //          position_learning_record, position_outcome, learning_snapshot_outcome;
    //          ExceptionalCandidateScheduler selects GEX_AGGRESSIVE vs ECON_AGGRESSIVE
    //          based on calendar position; WatcherGuards window-aware expiration logic.
    // ENTRY=17 MACD+ADX momentum alignment wired into blendedScore as techWeight component;
    //          smaRegime enhanced: PULLBACK (SMA30>SMA200 but price<SMA50) and RECOVERY
    //          (SMA30<SMA200 but price>SMA50) distinguish retracements from trend reversals.
    // ENTRY=18 Intraday SPY drop gate: SPY down ≥spyIntradayDropBlock% from prior close
    //          triggers CHAOTIC regime regardless of VIX percentile, blocking or restricting
    //          entry on panic-open days (e.g. April 9 tariff shock).
    // ENTRY=19 GEX wall alignment gate in ScoreSymbolsByGex: two soft score penalties —
    //          (a) stability impact: walls that shifted in the last 48 h reduce score by up
    //          to gexWallStabilityImpact% (default 40%); (b) outside-wall penalty: price
    //          above dominant call-wall or below dominant put-wall reduces score by
    //          gexWallOutsidePenalty% (default 25%). Both penalties are tuning-knob
    //          controlled and default to neutral (0.5 stability) when no snapshot history
    //          exists yet. WallConvergence tag (Converging/Stable/Diverging/Mixed) added
    //          to GEX Wall Monitor cards based on 24 h put/call wall deltas.
    // ENTRY=20 Bid-ask slippage quality filter in SpreadScoringService: spreads with
    //          wide bid-ask relative to credit are penalized; effectively filters
    //          illiquid strikes where quoted credit is not realistically achievable.
    // ENTRY=21 IV/HV ratio multiplier in SpreadScoringService: blendedScore scaled by
    //          IV/HV ratio (capped); rewards entering when implied vol is elevated
    //          relative to realized vol (fat premium environment). HV loaded in
    //          LoadMarketData and carried through SearchLedger.
    // ENTRY=22 Trend-alignment penalty in BuildSpreadCandidates: PUT verticals in
    //          bearish-trending underlyings and CALL verticals in bullish-trending
    //          underlyings take a score penalty (TREND_ALIGN_PENALTY), discouraging
    //          spreads placed against the prevailing price trend.
    // ENTRY=23 Macro event proximity gate in BuildSpreadCandidates: CPI/FOMC within
    //          10 days lifts the effective OTM floor (Option A: +0.5% at ≤10d, +1.5%
    //          at ≤7d, +2.5% at ≤3d) and applies a blended score haircut (Option B:
    //          0.97× at ≤10d, 0.93× at ≤7d, 0.88× at ≤3d). Both apply to single
    //          spreads and IC rows. Additive with existing MIN_OTM_PCT knob value.
    // ENTRY=24 Macro proximity penalty bypassed for ECON_* profiles via
    //          macroProximityPenaltyEnabled knob (seeded 0 for ECON, 1 for all others).
    //          ECON searches run because of an event; penalising them for proximity
    //          to that event was self-defeating.
    // ENTRY=25 Two new blended score penalty multipliers in BuildSpreadCandidates:
    //          (a) LOW_IVR_PENALTY: reduces score when IVR bucket is LOW — selling credit
    //              in a low-vol environment produces thin premiums with elevated vega risk;
    //          (b) ADVERSE_GEX_BIAS_PENALTY: reduces score when GEX directional bias
    //              opposes the spread side (BULLISH GEX on a call spread; BEARISH GEX on
    //              a put spread) — market gamma pressure is pushing price toward the short
    //              strike. Both penalties default to 0.88× and apply to single spreads;
    //              LOW_IVR_PENALTY also applies to IC rows. Neither fires for ICs on the
    //              GEX bias check (ICs are directionally neutral). Active for all windows.
    // ENTRY=26 Window-level IVR environment gate in BuildSpreadCandidates: when median
    //          IVR across all loaded symbols is LOW (< 30th pct), no candidates are
    //          generated and the stage reports GATED. IvrEnvironmentClassifier computes
    //          the median from ledger.getIvrBySymbol(); IvrEnvironmentMonitor runs hourly
    //          at :05 during market hours, persists the IVR state to user_preferences
    //          (key="ivr_env_state"), and sends a Twilio SMS on LOW↔MID/HIGH transitions
    //          so the user knows when the window gate opens or closes.
    // ENTRY=27 ECON concurrent position cap in LoadSymbols: when open positions proximate
    //          to target expiry reach ECON_CONCURRENT_CAP (default 5), the ECON watchlist
    //          is suppressed entirely and search returns empty (ECON_CAP_HIT logged at WARN).
    //          Normal runs log econOpen=N/cap in the stage one-liner for visibility.
    // ENTRY=28 Hard block in FilterRegimeConflicts: when GEX regime directly opposes the
    //          spread direction AND no containing wall exists to cap price movement, the
    //          candidate is blocked entirely (BULLISH_GEX + no call wall → block call spread;
    //          BEARISH_GEX + no put wall → block put spread).
    // ENTRY=29 Hard block in FilterRegimeConflicts: PUT spreads are blocked when RSI bucket
    //          is OVERBOUGHT — selling put premium into an overbought market increases the
    //          probability of a pullback compressing the short strike.
    // ENTRY=30 RegimeFilterV1 SMA conflict gate tightened: isSmaConflict now requires
    //          SMA30 and SMA200 to be ≥3% of price apart before flagging conflict.
    //          Prevents false-positive blocks when MAs are converging/flat — the
    //          regime ambiguity signal is only meaningful when divergence is real.
    // ENTRY=31 callBullishGexExtraPenalty knob added (default 0.90): stacks on
    //          adverseGexBiasPenalty (0.88×) for CALL_VERTICAL+BULLISH GEX, giving a
    //          combined 0.79× multiplier. T+2 analysis (2026-05-25) showed 92%/60%
    //          stop rates for early-drop/stable CALL+BULLISH cohorts vs 71% baseline.
    //          Both cohorts now reliably land below the 0.62 sizing inflection point.
    // ENTRY=32 Hard block in FilterRegimeConflicts: CALL_VERTICAL spreads blocked when
    //          SMA regime is PULLBACK. June 2026 cohort analysis: 6/6 CALL+PULLBACK
    //          positions stopped (0% win rate) across live and paper, multiple symbols.
    //          computeTrendAlignmentMultiplier treated PULLBACK as mildContra (0.93–1.00×)
    //          — insufficient given candidates surface regardless of score floor.
    //          PULLBACK means underlying is actively retracing below SMA after a prior
    //          uptrend; call spreads face directional headwind from the first minute.
    // ENTRY=33 ALIGN buffer (shortLegAlignmentScore) changed from fixed 5%-of-spot
    //          threshold to EM-relative: bufferFactor = clamp01(spotBufferAbs / (0.30 × EM)).
    //          Old formula penalised any wall within 5% of spot regardless of dollar distance,
    //          understating alignment on high-priced stocks with small expected moves and
    //          overstating it on low-priced volatile names. New formula gives full alignment
    //          credit when spot is ≥0.30 EM above (put) or below (call) the GEX wall.
    // DEF=1    Initial defense thresholds and roll logic
    // DEF=2    GexStructuralDriftAnalyzer wired into IronCondorMonitor; drift score ≥ 0.70
    //          against position escalates edge-loss severity by one tier (WARNING→ACTIONABLE,
    //          ACTIONABLE→CRITICAL).
    // DEF=3    Three new exit paths added to IronCondorMonitor (all fire before edge-loss eval):
    //          (a) CAPITAL/residual: per-side close when spread mark ≤ DTE-tiered floor
    //              ($0.10 at ≤7 DTE … $0.40 at ≤45 DTE) — CloseOptions.maxResidualValueForDte
    //              was previously defined but never called (dead code);
    //          (b) ECON_EVENT: proactive close when FOMC or CPI falls within 3 days of
    //              expiration and DTE ≤ 14 — prevents holding through a near-expiry vol shock;
    //          (c) CAPITAL/DTE_FLOOR: unconditional close at DTE ≤ 7 for all months,
    //              catching any position that survived earlier exits.
    // DEF=4    Vertical soft-WARN gate bypassed when OTM% < 5% or edge loss confirmed,
    //          catching stale-greek scenarios where delta appears modest but price is
    //          compressing toward the short strike; WARN→DANGER escalation window for
    //          OTM-compressed verticals (OTM% < 5%) shortened from 45 → 15 minutes.
    // DEF=5    Defensive close orders enqueued in OrderRowRepository for 3-attempt
    //          repricing: initial mid-price (Attempted) → mid+$0.05 after 5 min →
    //          mid+$0.15 after 5 more min → Failed status + Twilio SMS. Previously
    //          FastCloseExecutor submitted the order and returned with no follow-up.
    // DEF=6    Soft-WARN gate bypass (stale-delta path) tightened: edgeLossConfirmed
    //          now requires ACTIONABLE+ severity, consistent with edgeAccelerated.
    //          WARNING-level edge signals (e.g. CALL_EDGE_WARNING_DELTA_EXPANDING) no
    //          longer bypass the soft gate when delta is stale — they dwell in WARN
    //          until the 45-min warnLimit fires, matching non-stale-delta behavior.
    // DEF=7    edgeAccelerated requires minimum 30-minute WARN dwell before firing.
    //          Prevents first-tick escalation when ACTIONABLE edge loss co-occurs with
    //          the initial WARN signal (both triggered at delta 0.30). Telemetry
    //          simulation across 33 WARN stop-losses showed 7 (21%) recovered within
    //          30 min and were stopped before that window closed under DEF=5/6.
    //          isExtremeRisk safety override (delta ≥ 0.45, riskPct ≤ -200%) is a
    //          separate path in FastDefenseService and remains unaffected.
    // DEF=8    P&L-duration floor added to IronCondorMonitor. If currentProfitPct ≤ −30%,
    //          overall risk is elevated to at minimum WARN regardless of delta.
    //          If currentProfitPct ≤ −60%, overall risk is elevated to DANGER.
    //          Catches slow bleeds where delta stays sub-threshold while the position
    //          deteriorates across sessions (GDX-style: posId=533, −46.2% final P&L,
    //          delta 0.18–0.22 throughout, WARN never triggered without this floor).
    // ENTRY=34 G5 hard block: PUT_VERTICAL + BULLISH GEX + no call wall → blocked.
    //          Data (2026-06-13, n=16 callConf=0): 75% stop rate, avg −25.5% P&L.
    //          z=2.71, p=0.007 vs strong-wall cohort (14.3% stop, +18.5% P&L).
    //          PUT_BULLISH_WEAK_CALL_WALL_PENALTY knob added (default 0.85): fires when
    //          0 < callConf < 0.50 (weak call wall), stacking on adverseGexBiasPenalty.
    //          Data (n=6 weak-wall): 50% stop rate vs 14.3% for strong-wall cohort.
    //          Stage 4 (ScoreSymbolsByGex) now passes preferredSide to GexWatchlistScorer
    //          so symbols are ranked by direction-relevant wall confidence when the
    //          market regime permits only one spread direction (Fix A).
    // DEF=9    Three slow-path (AnalyzeTastyPositions / MonitorGexPositions) defense fixes so
    //          upstream terminal closes actually reach the order path and are auditable:
    //          (a) applyDefenseDecision no longer clobbers an upstream terminal CLOSE. New guard
    //              isCriticalEdgeLossTerminal (edgeLost && edgeLossSeverity==CRITICAL) preserves a
    //              CRITICAL edge-loss close — including a GexStructuralDrift ACTIONABLE→CRITICAL
    //              escalation (DEF=2) — that IronCondorMonitor set, instead of overwriting it with
    //              the strategic-defense advisor's own CondorRiskSnapshot decision whenever
    //              !hitTargetProfit. This was neutralizing the drift escalation (DVN posId=497 rode
    //              −56% → −156% while the escalation screamed CLOSE 24×).
    //          (b) Deep-loss terminal close: a position at/under DEEP_LOSS_TERMINAL_PCT (−60%,
    //              mirrors IronCondorMonitor.PL_DURATION_DANGER_THRESHOLD) now force-closes
    //              ("CLOSE (PL_DURATION N%)", exitTrigger=RISK) regardless of the advisor's GEX
    //              HOLD veto — realizing the DEF=8 −60% duration floor the veto otherwise defeated
    //              (let DVN bleed −56%→−156%, C sit ~1 week to −66%). Slow path only.
    //          (c) Drift-escalation audit persistence: the slow loop now save()s any
    //              iron_condor_monitor_response whose edgeLossReason contains "_STRUCTURAL_DRIFT"
    //              (previously only the fast monitor persisted → escalations left 0 DB rows and no
    //              audit trail). Queryable via edge_loss_reason LIKE '%STRUCTURAL_DRIFT%'.
    // EDGE=1   First-generation edge-loss heuristics
    public static final String LOGIC_VERSION =
            "ENTRY=34;DEF=9;EDGE=2";

    public static final String OUTCOME_VERSION =
            "OUTCOME_v2";

    /**
     * The logic_version a position_outcome must carry: the version that was live when the position
     * was ENTERED, captured immutably on the entry_candidate_snapshot. NEVER the current build's
     * {@link #LOGIC_VERSION} at record/reprocess time — stamping that relabels every reprocessed
     * historical row as today's logic and destroys version-clean cohorting. Falls back to the
     * current constant only when no entry-time version exists (legacy/synthetic rows).
     */
    public static String outcomeLogicVersion(String entrySnapshotLogicVersion) {
        return (entrySnapshotLogicVersion == null || entrySnapshotLogicVersion.isBlank())
                ? LOGIC_VERSION
                : entrySnapshotLogicVersion;
    }
}
