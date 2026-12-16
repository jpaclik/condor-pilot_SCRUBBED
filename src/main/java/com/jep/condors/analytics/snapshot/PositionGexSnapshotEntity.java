package com.jep.condors.analytics.snapshot;

import com.jep.condors.gex.data.GexBias;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "position_gex_snapshot")
@Data
@NoArgsConstructor
public class PositionGexSnapshotEntity {

    @Id
    @Column(name = "position_id", nullable = false)
    private Long positionId;

    /* ===============================
     * Raw Regime
     * =============================== */

    @Column(name = "signed_total_gex", nullable = false)
    private double signedTotalGex;

    @Enumerated(EnumType.STRING)
    @Column(name = "gex_bias", nullable = false, length = 12)
    private GexBias gexBias;
    
    /* ===============================
     * Wall Structure
     * =============================== */

    @Column(name = "put_wall_confidence")
    private Double putWallConfidence;

    @Column(name = "call_wall_confidence")
    private Double callWallConfidence;

    @Column(name = "distance_to_put_wall")
    private Double distanceToPutWall;

    @Column(name = "distance_to_call_wall")
    private Double distanceToCallWall;

    @Column(name = "dominant_wall_side", length = 8)
    private String dominantWallSide;

    @Column(name = "cluster_count")
    private Integer clusterCount;

    @Column(name = "regime_sticky")
    private Boolean regimeSticky;

    /* ===============================
     * Factory
     * =============================== */

    public static PositionGexSnapshotEntity from(EntryCandidateSnapshotEntity entry) {

        if (entry == null) {
            return null;
        }

        PositionGexSnapshotEntity e = new PositionGexSnapshotEntity();

        e.setSignedTotalGex(entry.getSignedTotalGex());
        e.setGexBias(entry.getGexBias());

        e.setPutWallConfidence(entry.getPutWallConfidence());
        e.setCallWallConfidence(entry.getCallWallConfidence());

        e.setDistanceToPutWall(entry.getDistanceToPutWall());
        e.setDistanceToCallWall(entry.getDistanceToCallWall());
        e.setDominantWallSide(entry.getDominantWallSide());

        e.setClusterCount(entry.getGexClusterCount());
        e.setRegimeSticky(entry.isGexRegimeSticky());

        return e;
    }
}