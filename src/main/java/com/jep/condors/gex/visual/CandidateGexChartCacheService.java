package com.jep.condors.gex.visual;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import lombok.Value;

@Service
public class CandidateGexChartCacheService {

    // Keep it small; this is only for “latest search session” usability
    private static final int MAX_ENTRIES = 600;
    private static final Duration TTL = Duration.ofHours(2);

    private final Map<Long, CachedChart> cache = new ConcurrentHashMap<>();

    public void put(long candidateId, byte[] png) {
        if (png == null || png.length == 0) {
            return;
        }
        cache.put(candidateId, new CachedChart(Instant.now(), png));
        enforceMaxEntries();
    }

    public Optional<byte[]> get(long candidateId) {
        CachedChart c = cache.get(candidateId);
        if (c == null) {
            return Optional.empty();
        }
        if (isExpired(c.createdAt)) {
            cache.remove(candidateId);
            return Optional.empty();
        }
        return Optional.of(c.png);
    }

    private boolean isExpired(Instant createdAt) {
        return createdAt.plus(TTL).isBefore(Instant.now());
    }

    private void enforceMaxEntries() {
        int size = cache.size();
        if (size <= MAX_ENTRIES) {
            return;
        }

        // Evict oldest ~10%
        int toEvict = Math.max(1, (int) (MAX_ENTRIES * 0.10));
        cache.entrySet().stream()
                .sorted(Comparator.comparing(e -> e.getValue().createdAt))
                .limit(toEvict)
                .forEach(e -> cache.remove(e.getKey()));
    }

    @Scheduled(fixedDelay = 60_000)
    public void purgeExpired() {
        Instant now = Instant.now();
        cache.entrySet().removeIf(e -> e.getValue().createdAt.plus(TTL).isBefore(now));
    }

    @Value
    static class CachedChart {
        Instant createdAt;
        byte[] png;
    }
}
