package com.jep.condors.preferences;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface UserPreferencesRepository extends JpaRepository<UserPreferencesEntity, UserPreferencesId> {

    List<UserPreferencesEntity> findByUserId(long userId);
}
