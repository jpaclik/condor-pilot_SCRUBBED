package com.jep.condors.preferences;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class UserPreferencesService {

    private final UserPreferencesRepository repo;

    public String get(long userId, String key, String defaultValue) {
        return repo.findById(new UserPreferencesId(userId, key))
                   .map(UserPreferencesEntity::getPrefValue)
                   .orElse(defaultValue);
    }

    public double getDouble(long userId, String key, double defaultValue) {
        String raw = get(userId, key, null);
        if (raw == null) return defaultValue;
        try {
            return Double.parseDouble(raw);
        } catch (NumberFormatException e) {
            log.warn("Pref {}/{} has non-numeric value '{}', using default {}", userId, key, raw, defaultValue);
            return defaultValue;
        }
    }

    public int getInt(long userId, String key, int defaultValue) {
        String raw = get(userId, key, null);
        if (raw == null) return defaultValue;
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            log.warn("Pref {}/{} has non-integer value '{}', using default {}", userId, key, raw, defaultValue);
            return defaultValue;
        }
    }

    public boolean getBoolean(long userId, String key, boolean defaultValue) {
        String raw = get(userId, key, null);
        if (raw == null) return defaultValue;
        return Boolean.parseBoolean(raw);
    }

    public void set(long userId, String key, String value) {
        repo.save(new UserPreferencesEntity(userId, key, value));
    }

    /** Returns all stored preferences for the user, merged with system defaults for any missing keys. */
    public Map<String, String> getAllForUser(long userId) {
        Map<String, String> result = new LinkedHashMap<>(PrefKeys.defaults());
        repo.findByUserId(userId).forEach(e -> result.put(e.getPrefKey(), e.getPrefValue()));
        return result;
    }
}
