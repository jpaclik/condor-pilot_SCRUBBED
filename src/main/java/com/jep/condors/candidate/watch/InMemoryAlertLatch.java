package com.jep.condors.candidate.watch;

import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import org.springframework.stereotype.Component;

import com.jep.condors.preferences.PrefKeys;
import com.jep.condors.preferences.UserPreferencesService;
import com.jep.tw.shared.data.AccountContext;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class InMemoryAlertLatch implements AlertLatch {

    private final UserPreferencesService prefsService;

    /**
     * Maps each AlertKey to the Instant it was latched.
     * Null value is never stored — absence means not latched.
     */
    private final ConcurrentMap<AlertKey, Instant> latchedAt = new ConcurrentHashMap<>();

    @Override
    public boolean tryLatch(AlertKey key) {
        int cooldownMinutes = prefsService.getInt(
                AccountContext.PAPER.userId(),
                PrefKeys.ALERT_COOLDOWN_MINUTES,
                0
        );
        Instant now = Instant.now();
        boolean[] fired = {false};
        latchedAt.compute(key, (k, existing) -> {
            if (existing == null) {
                fired[0] = true;
                return now;
            }
            if (cooldownMinutes > 0 && now.isAfter(existing.plusSeconds(cooldownMinutes * 60L))) {
                fired[0] = true;
                return now;
            }
            return existing;
        });
        return fired[0];
    }

    @Override
    public void reset(AlertKey key) {
        latchedAt.remove(key);
    }

    @Override
    public void resetAll() {
        latchedAt.clear();
    }
}
