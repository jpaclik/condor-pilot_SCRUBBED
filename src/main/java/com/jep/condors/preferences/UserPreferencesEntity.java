package com.jep.condors.preferences;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "user_preferences")
@IdClass(UserPreferencesId.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class UserPreferencesEntity {

    @Id
    @Column(name = "user_id", nullable = false)
    private long userId;

    @Id
    @Column(name = "pref_key", nullable = false, length = 64)
    private String prefKey;

    @Column(name = "pref_value", nullable = false, length = 255)
    private String prefValue;
}
