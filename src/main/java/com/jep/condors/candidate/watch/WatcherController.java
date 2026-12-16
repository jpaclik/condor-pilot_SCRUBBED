package com.jep.condors.candidate.watch;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/watcher")
@RequiredArgsConstructor
public class WatcherController {

    private final ExceptionalCandidateWatcher watcher;

    @GetMapping("/seen")
    public Map<String, ExceptionalCandidateWatcher.SeenSnapshot> getSeen() {
        return watcher.getSeenSnapshot();
    }
}
