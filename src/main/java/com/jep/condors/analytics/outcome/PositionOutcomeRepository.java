package com.jep.condors.analytics.outcome;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface PositionOutcomeRepository
        extends JpaRepository<PositionOutcomeEntity, Long> {

    /**
     * Each position has exactly one outcome record.
     */
    Optional<PositionOutcomeEntity> findByPositionId(Long positionId);

    @Query("""
            select o.positionId
            from PositionOutcomeEntity o
            where o.postProcessed = false
              and o.userId = :userId
            """)
    List<Long> findIdsByPostProcessedFalseAndUserId(@Param("userId") long userId);

    @Modifying
    @Query("""
            update PositionOutcomeEntity o
            set o.postProcessed = false
            where o.spreadWidth = 0
              and o.postProcessed = true
              and o.userId = :userId
            """)
    void resetPostProcessedWhereZeroWidth(@Param("userId") long userId);

    List<PositionOutcomeEntity> findAllByUserId(long userId);

    @Query("""
            SELECT o FROM PositionOutcomeEntity o
            WHERE o.exitReason = com.jep.condors.analytics.outcome.ExitReason.STOP_LOSS
              AND o.exitTimestamp >= :since
              AND o.userId = :userId
            """)
    List<PositionOutcomeEntity> findRecentStopLosses(
            @Param("since") java.time.Instant since,
            @Param("userId") long userId
    );
}
