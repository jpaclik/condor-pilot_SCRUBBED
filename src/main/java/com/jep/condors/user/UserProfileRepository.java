package com.jep.condors.user;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface UserProfileRepository extends JpaRepository<UserProfileEntity, Long> {

    Optional<UserProfileEntity> findByPaperAccountNumber(int paperAccountNumber);

    Optional<UserProfileEntity> findByLiveAccountNumber(int liveAccountNumber);
}
