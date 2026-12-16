package com.jep.condors.gex.search.stage.support;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class StageResult {

    private final String stageKey;
    private final String stageTitle;

    private final Instant started;
    private Instant finished;

    private boolean failed;

    private String summary;

    @Setter(AccessLevel.PROTECTED)
    private String oneLineLog;

    private Map<String, Object> diagnostics = new LinkedHashMap<>();
    private Map<String, Long> funnel = new LinkedHashMap<>();
    private List<String> warnings = new ArrayList<>();

    private Object data;

    public <T> void data(T payload) {
        this.data = payload;
    }

    public void diagnostic(String key, Object value) {
        diagnostics.put(key, value);
    }

    public void funnel(String key, long value) {
        funnel.put(key, value);
    }

    public void funnel(String key, int value) {
        funnel.put(key, (long) value);
    }

    public void clearFunnel() {
        funnel.clear();
    }
    
    public void replaceFunnel(Map<String, Long> source) {
        funnel.clear();
        if (source == null) {
            return;
        }
        funnel.putAll(source);
    }

    public void warn(String message) {
        warnings.add(message);
    }

    public StageResult(String stageKey, String stageTitle) {
        this.stageKey = stageKey;
        this.stageTitle = stageTitle;
        this.started = Instant.now();
    }

    public void finish() {
        this.finished = Instant.now();
    }

    public long elapsedMs() {
        if (finished == null) {
            return -1;
        }
        return Duration.between(started, finished).toMillis();
    }
}