package com.keyloop.operate.docviewer.infrastructure.persistence;

import com.keyloop.operate.docviewer.application.port.out.SearchHistoryRepository;
import com.keyloop.operate.docviewer.domain.model.SearchHistory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;

/**
 * Inserts one {@link SearchHistory} row. The database assigns {@code id}.
 * A database failure is not caught here, so the search is not reported as saved.
 */
@Component
public class JdbcSearchHistoryRepository implements SearchHistoryRepository {

    private final JdbcClient jdbc;

    public JdbcSearchHistoryRepository(JdbcClient jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    @Transactional
    public void save(SearchHistory history) {
        Objects.requireNonNull(history, "history");
        jdbc.sql("""
                insert into search_history (
                    vin, searched_at, sales_status, service_status, document_count
                ) values (
                    :vin, :searchedAt, :salesStatus, :serviceStatus, :documentCount
                )
                """)
                .param("vin", history.vin().value())
                .param("searchedAt", OffsetDateTime.ofInstant(history.searchedAt(), ZoneOffset.UTC))
                .param("salesStatus", history.salesStatus().name())
                .param("serviceStatus", history.serviceStatus().name())
                .param("documentCount", history.documentCount())
                .update();
    }
}
