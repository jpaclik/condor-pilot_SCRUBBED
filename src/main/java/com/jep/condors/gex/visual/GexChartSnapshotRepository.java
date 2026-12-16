package com.jep.condors.gex.visual;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface GexChartSnapshotRepository
        extends JpaRepository<GexChartSnapshotEntity, Long> {

    List<GexChartSnapshotEntity> findByPositionIdOrderByCapturedAtAsc(Long positionId);
    Optional<GexChartSnapshotEntity> findTopByPositionIdOrderByCapturedAtDesc(Long positionId);

}
