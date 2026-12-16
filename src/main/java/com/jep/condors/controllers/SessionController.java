package com.jep.condors.controllers;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.jep.tw.shared.data.SessionBean;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/session")
@RequiredArgsConstructor
public class SessionController {

    private final SessionBean sessionBean;

    @GetMapping("/account-type")
    public Map<String, String> getAccountType() {
        return Map.of("accountType", sessionBean.isPaperMoney() ? "PAPER" : "LIVE");
    }
}
