package com.jep.condors.gex.search.stage.support;

import org.springframework.stereotype.Component;

import com.jep.condors.gex.search.stage.SearchLedger;

import jakarta.servlet.http.HttpSession;

@Component
public class SearchLedgerSessionStore {

    public static final String SESSION_KEY = "SEARCH_LEDGER";

    public SearchLedger getRequired(HttpSession session) {
        SearchLedger ledger = (SearchLedger) session.getAttribute(SESSION_KEY);
        if (ledger == null) {
            throw new IllegalStateException("No active search ledger in session");
        }
        return ledger;
    }

    public void save(HttpSession session, SearchLedger ledger) {
        session.setAttribute(SESSION_KEY, ledger);
    }

    public SearchLedger createNew(HttpSession session) {
        SearchLedger ledger = new SearchLedger();
        ledger.initForNewSearch();
        save(session, ledger);
        return ledger;
    }

    public void clear(HttpSession session) {
        session.removeAttribute(SESSION_KEY);
    }
}
