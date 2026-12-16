package com.jep.condors.gex.defence;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class GexCondorDefenseAdvisor {

    /**
     * If you're already losing >= 200% of opening credit, prefer closing over rolling.
     * (This is intentionally conservative; tune later using outcomes.)
     */
    private static final double DEEP_LOSS_CLOSE_GATE = -2.0; // ratio (=-200%)

    public CondorDefenseAnnotatedDecision evaluate(CondorRiskSnapshot snapshot) {

        final String sym = snapshot.getSymbol();

        // 1) Profit target is terminal: close what exists
        if (snapshot.isHitTargetProfit()) {
            CondorDefenseDecision decision = profitTargetDecision(snapshot);
            String desc = String.format("%s → %s  profit target", sym, decision);
            log.debug(desc);
            return new CondorDefenseAnnotatedDecision(decision, desc);
        }

        // 2) No elevated risk → HOLD
        if (snapshot.getOverallRisk().ordinal() < IronCondorMonitorResponse.RiskLevel.WARN.ordinal()) {
            return new CondorDefenseAnnotatedDecision(
                    CondorDefenseDecision.HOLD,
                    String.format("%s → HOLD  no elevated risk", sym)
            );
        }

        // 3) Deep loss gate: if we're very deep red, bias toward closing
        boolean deepLoss = snapshot.getRiskPctOfOpeningCredit() <= DEEP_LOSS_CLOSE_GATE;

        // 4) Danger handling (prefer roll if available, else close)
        boolean callDanger = snapshot.getCallRisk() == IronCondorMonitorResponse.RiskLevel.DANGER;
        boolean putDanger  = snapshot.getPutRisk()  == IronCondorMonitorResponse.RiskLevel.DANGER;

        if (callDanger || putDanger) {
            CondorDefenseDecision decision = decideDanger(snapshot, deepLoss, callDanger, putDanger);
            String desc = String.format(
                    "%s → %s  %s%s",
                    sym,
                    decision,
                    perilSides(snapshot),
                    deepLoss ? "  ⚠ deep loss" : ""
            );
            log.warn(desc);
            return new CondorDefenseAnnotatedDecision(decision, desc);
        }

        // 5) WARN/INFO handling: try roll if challenged side has a candidate
        CondorDefenseDecision warnDecision = decideWarn(snapshot);
        if (warnDecision != CondorDefenseDecision.HOLD) {
            String desc = String.format(
                    "%s → %s  %s",
                    sym,
                    warnDecision,
                    perilSides(snapshot)
            );
            log.warn(desc);
            return new CondorDefenseAnnotatedDecision(warnDecision, desc);
        }

        // 6) Otherwise HOLD (this is your "GEX veto" placeholder behavior)
        return new CondorDefenseAnnotatedDecision(
                CondorDefenseDecision.HOLD,
                String.format("%s → HOLD  %s (no roll candidate)", sym, perilSides(snapshot))
        );
    }

    private CondorDefenseDecision profitTargetDecision(CondorRiskSnapshot s) {
        if (s.hasPutSpread() && s.hasCallSpread()) {
            return CondorDefenseDecision.CLOSE_BOTH;
        }
        if (s.hasPutSpread()) {
            return CondorDefenseDecision.CLOSE_PUT;
        }
        if (s.hasCallSpread()) {
            return CondorDefenseDecision.CLOSE_CALL;
        }
        return CondorDefenseDecision.HOLD;
    }

    private CondorDefenseDecision decideDanger(
            CondorRiskSnapshot s,
            boolean deepLoss,
            boolean callDanger,
            boolean putDanger
    ) {
        // If both sides exist and both are danger:
        if (s.hasPutSpread() && s.hasCallSpread() && callDanger && putDanger) {

            if (!deepLoss && s.hasPutRollCandidate() && s.hasCallRollCandidate()) {
                return CondorDefenseDecision.ROLL_BOTH;
            }
            // If roll candidates are missing on one/both sides or deepLoss, close both.
            return CondorDefenseDecision.CLOSE_BOTH;
        }

        // Put danger (put spread exists):
        if (putDanger && s.hasPutSpread()) {
            if (!deepLoss && s.hasPutRollCandidate()) {
                return CondorDefenseDecision.ROLL_PUT;
            }
            return CondorDefenseDecision.CLOSE_PUT;
        }

        // Call danger (call spread exists):
        if (callDanger && s.hasCallSpread()) {
            if (!deepLoss && s.hasCallRollCandidate()) {
                return CondorDefenseDecision.ROLL_CALL;
            }
            return CondorDefenseDecision.CLOSE_CALL;
        }

        // Fallback
        return CondorDefenseDecision.HOLD;
    }

    private CondorDefenseDecision decideWarn(CondorRiskSnapshot s) {

        boolean putChallenged =
                s.hasPutSpread() &&
                s.getPutRisk().ordinal() >= IronCondorMonitorResponse.RiskLevel.WARN.ordinal();

        boolean callChallenged =
                s.hasCallSpread() &&
                s.getCallRisk().ordinal() >= IronCondorMonitorResponse.RiskLevel.WARN.ordinal();

        // If both sides are challenged and both roll candidates exist → roll both
        if (putChallenged && callChallenged && s.hasPutRollCandidate() && s.hasCallRollCandidate()) {
            return CondorDefenseDecision.ROLL_BOTH;
        }

        // Otherwise roll the challenged side if candidate exists
        if (putChallenged && s.hasPutRollCandidate()) {
            return CondorDefenseDecision.ROLL_PUT;
        }
        if (callChallenged && s.hasCallRollCandidate()) {
            return CondorDefenseDecision.ROLL_CALL;
        }

        return CondorDefenseDecision.HOLD;
    }

    /** Returns only the sides that are not OK, e.g. "Put:DANGER" or "Put:WARN Call:WARN". */
    private String perilSides(CondorRiskSnapshot s) {
        StringBuilder sb = new StringBuilder();
        if (s.hasPutSpread() && s.getPutRisk() != IronCondorMonitorResponse.RiskLevel.OK) {
            sb.append("Put:").append(s.getPutRisk());
        }
        if (s.hasCallSpread() && s.getCallRisk() != IronCondorMonitorResponse.RiskLevel.OK) {
            if (sb.length() > 0) sb.append("  ");
            sb.append("Call:").append(s.getCallRisk());
        }
        return sb.toString();
    }
}