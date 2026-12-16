package com.jep.condors.backtest.chain;

import java.time.LocalDate;
import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(
    name = "option_chain_snapshot",
    uniqueConstraints = @UniqueConstraint(
        name = "uq_chain_snapshot",
        columnNames = {"symbol", "snapshot_date", "expiration", "strike", "option_type"}
    ),
    indexes = {
        @Index(name = "idx_chain_symbol_date", columnList = "symbol, snapshot_date"),
        @Index(name = "idx_chain_symbol_exp",  columnList = "symbol, expiration")
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OptionChainSnapshotEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /* ======================
     * Identity
     * ====================== */

    @Column(nullable = false, length = 20)
    private String symbol;

    @Column(nullable = false)
    private LocalDate snapshotDate;         // market date this snapshot represents

    @Column(nullable = false, length = 12)
    private String expiration;              // "YYYY-MM-DD"

    @Column(nullable = false)
    private Double strike;

    @Column(nullable = false, length = 1)
    private String optionType;             // "C" or "P"

    /* ======================
     * Quote
     * ====================== */

    private Double bid;
    private Double ask;
    private Double mid;

    /* ======================
     * Greeks
     * ====================== */

    private Double delta;
    private Double gamma;
    private Double theta;
    private Double vega;
    private Double impliedVol;

    /* ======================
     * Volume / OI
     * ====================== */

    private Integer openInterest;
    private Integer volume;

    /* ======================
     * Context
     * ====================== */

    private Double underlyingPrice;

    @Column(nullable = false)
    private Integer dte;

    @Column(nullable = false, length = 20)
    private String source;                  // "THETADATA" or "TRADIER"

    @Column(nullable = false)
    private LocalDateTime capturedAt;
}
