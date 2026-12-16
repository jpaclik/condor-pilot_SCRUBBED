package com.jep.condors.gex.maintain;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface FastDefenseStateJpaRepository
        extends JpaRepository<FastDefenseStateEntity, Integer> {

    List<FastDefenseStateEntity> findAllByUserId(long userId);

    void deleteByPositionIdAndUserId(int positionId, long userId);
}
