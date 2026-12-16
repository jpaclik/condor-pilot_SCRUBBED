package com.jep.condors.bot;

import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.jep.tw.shared.data.SessionBean;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/bots")
@RequiredArgsConstructor
public class BotController {

    private final BotService botService;
    private final SessionBean sessionBean;

    @GetMapping
    public List<BotSummaryDto> list() {
        return botService.listForUser(sessionBean.getUserId());
    }

    @PostMapping
    public BotSummaryDto create(@RequestBody BotRequest request) {
        return botService.create(sessionBean.getUserId(), request);
    }

    @PutMapping("/{id}")
    public BotSummaryDto update(@PathVariable long id, @RequestBody BotRequest request) {
        return botService.update(id, request);
    }

    @PutMapping("/{id}/active")
    public BotSummaryDto setActive(@PathVariable long id, @RequestBody Map<String, Boolean> body) {
        boolean active = Boolean.TRUE.equals(body.get("active"));
        return botService.setActive(id, active);
    }

    @DeleteMapping("/{id}")
    public void delete(@PathVariable long id) {
        botService.delete(id);
    }
}
