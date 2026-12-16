package com.jep.condors.preferences;

import java.io.Serializable;
import java.util.Objects;

public class UserPreferencesId implements Serializable {

    private long userId;
    private String prefKey;

    public UserPreferencesId() {}

    public UserPreferencesId(long userId, String prefKey) {
        this.userId = userId;
        this.prefKey = prefKey;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof UserPreferencesId that)) return false;
        return userId == that.userId && Objects.equals(prefKey, that.prefKey);
    }

    @Override
    public int hashCode() {
        return Objects.hash(userId, prefKey);
    }
}
