package com.jep.condors.bot;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface BotRepository extends JpaRepository<BotEntity, Long> {

    List<BotEntity> findByUserProfileId(Long userProfileId);

    List<BotEntity> findByActiveTrue();

    boolean existsByUserProfileIdAndName(Long userProfileId, String name);
}
