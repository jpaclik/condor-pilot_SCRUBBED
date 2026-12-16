package com.jep.condors.controllers;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.jep.condors.preferences.PrefKeys;
import com.jep.condors.preferences.UserPreferencesService;
import com.jep.tw.shared.data.SessionBean;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/preferences")
@RequiredArgsConstructor
public class PreferencesController {

    private final UserPreferencesService prefsService;
    private final SessionBean sessionBean;

    @GetMapping
    public Map<String, String> getAll() {
        return prefsService.getAllForUser(sessionBean.getUserId());
    }

    @PostMapping
    public void save(@RequestBody Map<String, String> prefs) {
        long userId = sessionBean.getUserId();
        prefs.forEach((key, value) -> prefsService.set(userId, key, value));
    }

    @GetMapping("/defaults")
    public Map<String, String> getDefaults() {
        return PrefKeys.defaults();
    }
}
