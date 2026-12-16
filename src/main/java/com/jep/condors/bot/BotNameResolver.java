package com.jep.condors.bot;

import org.springframework.stereotype.Service;

import com.jep.tw.shared.data.AccountContext;

import lombok.RequiredArgsConstructor;

/**
 * Resolves a display label for any account userId, including bot accounts.
 * Replaces the inline {@code ctx.isPaperMoney() ? "[PAPER] " : "[LIVE] "} pattern
 * used throughout the defense and alert services.
 */
@Service
@RequiredArgsConstructor
public class BotNameResolver {

    private final BotRepository botRepository;

    /** Returns a bracket-wrapped label with a trailing space, e.g. "[LIVE] ", "[MyBot] ". */
    public String accountLabel(long userId) {
        if (userId == AccountContext.LIVE.userId())  return "[LIVE] ";
        if (userId == AccountContext.PAPER.userId()) return "[PAPER] ";
        if (userId > BotEntity.BOT_USER_ID_BASE) {
            long botId = userId - BotEntity.BOT_USER_ID_BASE;
            return botRepository.findById(botId)
                    .map(bot -> "[" + bot.getName() + "] ")
                    .orElse("[BOT-" + botId + "] ");
        }
        return "[?] ";
    }

    public String accountLabel(AccountContext ctx) {
        return accountLabel(ctx.userId());
    }
}
