package com.jep.condors.backtest.entry;

import java.time.LocalDate;
import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(
    name = "backtest_entry_candidate",
    indexes = {
        @Index(name = "idx_bec_date_exp",    columnList = "replay_date, expiration"),
        @Index(name = "idx_bec_symbol_date", columnList = "symbol, replay_date")
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BacktestEntryCandidateEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "replay_date", nullable = false)
    private LocalDate replayDate;

    @Column(name = "expiration", nullable = false, length = 16)
    private String expiration;

    @Column(name = "symbol", nullable = false, length = 16)
    private String symbol;

    @Column(name = "side", nullable = false, length = 16)
    private String side;                   // PUT_VERTICAL, CALL_VERTICAL

    @Column(name = "short_strike")
    private Double shortStrike;

    @Column(name = "long_strike")
    private Double longStrike;

    @Column(name = "credit")
    private Double credit;                 // spread mid price (spreadFee)

    @Column(name = "width")
    private Double width;                  // |shortStrike - longStrike|

    @Column(name = "dte")
    private Integer dte;

    @Column(name = "spot_price")
    private Double spotPrice;

    @Column(name = "short_delta")
    private Double shortDelta;

    @Column(name = "atm_iv")
    private Double atmIv;                  // ATM implied vol at snapshot date

    @Column(name = "economic_score")
    private Double economicScore;

    @Column(name = "structure_score")
    private Double structureScore;

    @Column(name = "gex_score")
    private Double gexScore;

    @Column(name = "blended_score")
    private Double blendedScore;

    @Column(name = "placement_mode", length = 32)
    private String placementMode;          // ANCHORED, UNANCHORED, etc.

    @Column(name = "wall_strike")
    private Double wallStrike;

    @Column(name = "wall_confidence")
    private Double wallConfidence;

    @Column(name = "containment_dist_em")
    private Double containmentDistEm;

    @Column(name = "containment_score")
    private Double containmentScore;

    @Column(name = "gex_bias", length = 16)
    private String gexBias;               // BULLISH, BEARISH, NEUTRAL

    @Column(name = "total_gex")
    private Double totalGex;

    @Column(name = "logic_version", length = 64)
    private String logicVersion;

    @Column(name = "params_version", length = 16)
    private String paramsVersion;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}
