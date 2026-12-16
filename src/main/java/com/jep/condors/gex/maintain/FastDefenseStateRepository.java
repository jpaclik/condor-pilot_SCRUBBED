package com.jep.condors.gex.maintain;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Repository;

import com.jep.tw.shared.data.AccountContext;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Write-through cache for FastDefenseState.
 *
 * Reads come from the in-memory cache (no DB latency on every 2-min tick).
 * Writes go to both the cache and the DB so state survives a restart.
 * On startup, all existing DB rows are loaded into the cache for all accounts.
 */
@Repository
@RequiredArgsConstructor
@Slf4j
public class FastDefenseStateRepository {

    private final FastDefenseStateJpaRepository jpa;

    private final Map<Integer, FastDefenseState> cache = new ConcurrentHashMap<>();

    @PostConstruct
    public void loadFromDatabase() {
        int count = 0;
        for (AccountContext ctx : AccountContext.ALL_ACCOUNTS) {
            for (FastDefenseStateEntity entity : jpa.findAllByUserId(ctx.userId())) {
                cache.put(entity.getPositionId(), toState(entity));
                count++;
            }
        }
        if (count > 0) {
            log.info("FAST_DEFENSE_STATE loaded {} position state(s) from DB into cache", count);
        }
    }

    public FastDefenseState findOrCreate(int positionId) {
        return cache.computeIfAbsent(positionId, id -> new FastDefenseState());
    }

    public void save(int positionId, FastDefenseState state, long userId) {
        cache.put(positionId, state);
        jpa.save(toEntity(positionId, state, userId));
    }

    public void remove(int positionId, long userId) {
        cache.remove(positionId);
        jpa.deleteByPositionIdAndUserId(positionId, userId);
    }

    public void clear(long userId) {
        cache.clear();
        jpa.findAllByUserId(userId)
                .forEach(e -> jpa.deleteById(e.getPositionId()));
    }

    /**
     * Returns the last alert sent time for a position, sourced from the persisted state.
     * Used by ManageTextAlerts to throttle SMS alerts across restarts.
     */
    public Instant getLastAlertSentAt(long positionId) {
        FastDefenseState state = cache.get((int) positionId);
        if (state != null) {
            return state.getLastAlertSentAt();
        }
        return jpa.findById((int) positionId)
                .map(FastDefenseStateEntity::getLastAlertSentAt)
                .orElse(null);
    }

    /**
     * Persists the last alert sent time for a position.
     * Called by ManageTextAlerts after a successful SMS send.
     */
    public void saveLastAlertSentAt(long positionId, Instant sentAt, long userId) {
        FastDefenseState state = findOrCreate((int) positionId);
        state.setLastAlertSentAt(sentAt);
        save((int) positionId, state, userId);
    }

    // ── Mapping ───────────────────────────────────────────────────────────────

    private FastDefenseState toState(FastDefenseStateEntity e) {
        FastDefenseState s = new FastDefenseState();
        s.setWarnSince(e.getWarnSince());
        s.setDangerClearedAt(e.getDangerClearedAt());
        s.setLastRollAt(e.getLastRollAt());
        s.setRollsToday(e.getRollsToday());
        s.setRollDate(e.getRollDate());
        s.setEdgeLossSeenOnce(e.isEdgeLossSeenOnce());
        s.setLastAlertSentAt(e.getLastAlertSentAt());
        return s;
    }

    private FastDefenseStateEntity toEntity(int positionId, FastDefenseState s, long userId) {
        FastDefenseStateEntity e = new FastDefenseStateEntity();
        e.setPositionId(positionId);
        e.setUserId(userId);
        e.setWarnSince(s.getWarnSince());
        e.setDangerClearedAt(s.getDangerClearedAt());
        e.setLastRollAt(s.getLastRollAt());
        e.setRollsToday(s.getRollsToday());
        e.setRollDate(s.getRollDate());
        e.setEdgeLossSeenOnce(s.isEdgeLossSeenOnce());
        e.setLastAlertSentAt(s.getLastAlertSentAt());
        e.setUpdatedAt(Instant.now());
        return e;
    }
}
