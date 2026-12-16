package com.jep.condors.bot;

import java.util.List;

import org.springframework.stereotype.Service;

import com.jep.tw.shared.data.AccountContext;

import lombok.RequiredArgsConstructor;

/**
 * Provides {@link AccountContext} instances for all currently active bots.
 * Used by the scheduling loops to include bot accounts in position monitoring.
 */
@Service
@RequiredArgsConstructor
public class BotAccountContextProvider {

    private final BotRepository botRepository;

    /** Returns one AccountContext per active bot, each with isPaperMoney=true. */
    public List<AccountContext> getActiveBotContexts() {
        return botRepository.findByActiveTrue().stream()
                .map(bot -> new AccountContext(bot.userId(), true))
                .toList();
    }
}
