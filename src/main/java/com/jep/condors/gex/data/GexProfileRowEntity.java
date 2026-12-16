package com.jep.condors.gex.data;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "gex_profile_row")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class GexProfileRowEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "snapshot_id", nullable = false)
    private GexProfileSnapshotEntity snapshot;

    @Column(name = "side", length = 8)
    private String side; // "CALL" or "PUT"

    @Column(name = "side_order")
    private Integer sideOrder; // CALL=1, PUT=0

    @Column(name = "short_strike", nullable = false)
    private double shortStrike;

    @Column(name = "short_delta")
    private double shortDelta;

    // GEX fields
    @Column(name = "gex_signed")
    private Double gexSigned; // Δ * Γ * OI * spot (signed, same as ScoredSpread)

    @Column(name = "gex_score")
    private Double gexScore;  // optional pre-normalized score (0..1 if you use it)
}

