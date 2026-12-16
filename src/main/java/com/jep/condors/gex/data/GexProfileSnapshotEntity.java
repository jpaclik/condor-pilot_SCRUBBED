package com.jep.condors.gex.data;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "gex_profile_snapshot")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class GexProfileSnapshotEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 32)
    private String symbol;

    @Column(name = "exp_date", nullable = false, length = 16)
    private String expDate; // same type as GexProfileResponse

    @Column(name = "current_price", nullable = false)
    private double currentPrice;

    @Column(name = "max_put_strike")
    private Double maxPutStrike;

    @Column(name = "min_call_strike")
    private Double minCallStrike;

    @Column(name = "max_pain_strike")
    private Double maxPainStrike;

    @Column(name = "atm_iv")
    private Double atmIv;            // Average midIv of nearest OTM put + call at capture time

    @Column(name = "captured_at", nullable = false)
    private Instant capturedAt;

    @OneToMany(
            mappedBy = "snapshot",
            cascade = CascadeType.ALL,
            orphanRemoval = true,
            fetch = FetchType.LAZY
    )
    @Builder.Default
    private List<GexProfileRowEntity> rows = new ArrayList<>();

    public void addRow(GexProfileRowEntity row) {
        if (row == null) {
            return;
        }
        row.setSnapshot(this);
        rows.add(row);
    }
}

