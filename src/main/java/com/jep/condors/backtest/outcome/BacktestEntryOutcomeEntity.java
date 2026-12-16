package com.jep.condors.backtest.outcome;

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
    name = "backtest_entry_outcome",
    indexes = {
        @Index(name = "idx_beo_candidate",   columnList = "candidate_id"),
        @Index(name = "idx_beo_exp_symbol",  columnList = "expiration, symbol"),
        @Index(name = "idx_beo_exit_reason", columnList = "exit_reason")
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BacktestEntryOutcomeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "candidate_id", nullable = false)
    private Long candidateId;

    // Denormalized for query convenience
    @Column(name = "expiration",  nullable = false, length = 16)
    private String expiration;

    @Column(name = "symbol",      nullable = false, length = 16)
    private String symbol;

    @Column(name = "side",        nullable = false, length = 16)
    private String side;

    @Column(name = "entry_date",  nullable = false)
    private LocalDate entryDate;

    @Column(name = "exit_date",   nullable = false)
    private LocalDate exitDate;

    /** STOP_LOSS | DTE_21_CLOSE | DATA_CUTOFF | EXPIRED_WORTHLESS | EXPIRED_ITM */
    @Column(name = "exit_reason", nullable = false, length = 24)
    private String exitReason;

    @Column(name = "entry_credit")
    private Double entryCredit;

    @Column(name = "exit_debit")
    private Double exitDebit;

    /** entryCredit - exitDebit  (positive = profit) */
    @Column(name = "pnl")
    private Double pnl;

    /** pnl / width */
    @Column(name = "pnl_pct")
    private Double pnlPct;

    @Column(name = "days_held")
    private Integer daysHeld;

    @Column(name = "exit_spot")
    private Double exitSpot;

    /** True if underlying price ever crossed the short strike during the hold period */
    @Column(name = "short_strike_breeched")
    private Boolean shortStrikeBreeched;

    @Column(name = "stop_multiplier")
    private Double stopMultiplier;

    @Column(name = "outcome_version", nullable = false, length = 32)
    private String outcomeVersion;

    @Column(name = "params_version", length = 16)
    private String paramsVersion;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}
