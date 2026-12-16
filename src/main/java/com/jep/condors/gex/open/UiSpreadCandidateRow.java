package com.jep.condors.gex.open;

import com.jep.condors.data.expertpanel.ExpertActivitySummary;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class UiSpreadCandidateRow {

    /* =====================================================
     * Identity
     * ===================================================== */
    private String symbol;
    private Double currentPrice;
    private String positionType;   // "Put spread", "Call spread"
    private long entryCandidateSnapshotId;

    private Integer dte;
    private Integer daysToEarnings;

    /* =====================================================
     * PUT side (optional)
     * ===================================================== */
    private String putStrikes;
    private String putGreeks;   // short leg delta / net spread theta (short - long)
    private String putCredit;

    /* =====================================================
     * CALL side (optional)
     * ===================================================== */
    private String callStrikes;
    private String callGreeks;  // short leg delta / net spread theta (short - long)
    private String callCredit;

    /* =====================================================
     * Scores
     * ===================================================== */
    private Double economicScore;     // 0.00 – 1.00
    private Double structureScore;    // 0.00 – 1.00
    private Double blendedScore;      // 0.00 – 1.00 (final rank)
    
    /* =====================================================
     * Structure
     * ===================================================== */
    private Double gexWall;           // 0.00 – 1.00 (side-wall confidence for spread direction)
    private Double gexAlign;          // 0.00 – 1.00
    private Double gexRisk;           // 0.00 – 1.00  (1 = safest)
    private Double wallDistanceRatio;
    private Boolean gexAnchored;      // true = wall found and used for containment geometry
    private Boolean wallCrossType;    // true = wall is from opposite-side cluster (weaker signal)
    private String gexBias;           // GexBias.name(): "BULLISH", "BEARISH", "NEUTRAL"
    private Double putWallConf;       // raw put-side wall confidence (0..1)
    private Double callWallConf;      // raw call-side wall confidence (0..1)
    
    /* =====================================================
     * Data quality
     * ===================================================== */
    private boolean techDataWarning;  // true when Tradier returned no OHLC data; technical/momentum scores unreliable

    /* =====================================================
     * Expert panel
     * ===================================================== */
    private ExpertActivitySummary expertActivity;  // null if no activity in lookback window

    /* =====================================================
     * Debug
     * ===================================================== */
    private String debugNotes;

    public String formattedToString() {

        boolean isPut  = "Put spread".equalsIgnoreCase(positionType);
        boolean isCall = "Call spread".equalsIgnoreCase(positionType);

        String strikes = isPut  ? putStrikes
                       : isCall ? callStrikes
                       : "-";
        String greeks  = isPut  ? putGreeks
                       : isCall ? callGreeks
                       : "-";
        String credit  = isPut  ? putCredit
                       : isCall ? callCredit
                       : "-";

        String otm = "-";
        if (currentPrice != null && strikes != null && strikes.contains("/")) {
            try {
                double shortStrike = Double.parseDouble(strikes.split("/")[0].trim());
                double pct = isPut  ? (currentPrice - shortStrike) / currentPrice * 100.0
                           : isCall ? (shortStrike  - currentPrice) / currentPrice * 100.0
                           : 0.0;
                otm = String.format("%.1f%%", pct);
            } catch (NumberFormatException ignored) {}
        }

        return String.format(
            "%-6s %3ddte $%7.2f  %-12s  %s  otm:%s  %s  %s" +
            "  | wall:%.2f  align:%.2f  dist:%.2f  safety:%.2f" +
            "  | struct:%.2f  econ:%.2f  blend:%.2f",
            symbol,
            dte != null ? dte : 0,
            currentPrice != null ? currentPrice : 0.0,
            positionType,
            strikes, otm, greeks, credit,
            gexWall           != null ? gexWall           : 0.0,
            gexAlign          != null ? gexAlign          : 0.0,
            wallDistanceRatio != null ? wallDistanceRatio : 0.0,
            gexRisk           != null ? gexRisk           : 0.0,
            structureScore    != null ? structureScore    : 0.0,
            economicScore     != null ? economicScore     : 0.0,
            blendedScore      != null ? blendedScore      : 0.0
        );
    }
}
