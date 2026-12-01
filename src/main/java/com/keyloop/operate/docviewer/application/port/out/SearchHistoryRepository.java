package com.keyloop.operate.docviewer.application.port.out;

import com.keyloop.operate.docviewer.domain.model.SearchHistory;

/**
 * Stores one search-history row. A failure from this port must propagate so a search is not reported as saved.
 */
public interface SearchHistoryRepository {

    void save(SearchHistory history);
}
