package com.keyloop.operate.docviewer.infrastructure.persistence;

import com.keyloop.operate.docviewer.application.port.out.SearchHistoryRepository;
import com.keyloop.operate.docviewer.domain.model.AggregationStatus;
import com.keyloop.operate.docviewer.domain.model.DocumentSearchResult;
import com.keyloop.operate.docviewer.domain.model.DocumentSource;
import com.keyloop.operate.docviewer.domain.model.SearchHistory;
import com.keyloop.operate.docviewer.domain.model.SourceResult;
import com.keyloop.operate.docviewer.domain.model.SourceStatus;
import com.keyloop.operate.docviewer.domain.model.Vin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class JdbcSearchHistoryRepositoryTest {

    private static final Vin VIN = Vin.parse("1HGCM82633A004352");

    @Autowired
    private SearchHistoryRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void removeRowsInsertedByThisClass() {
        jdbc.update("delete from search_history where searched_at in (?, ?, ?)",
                Timestamp.from(Instant.parse("2024-05-01T10:15:30Z")),
                Timestamp.from(Instant.parse("2024-05-02T08:00:00Z")),
                Timestamp.from(Instant.parse("2024-05-03T09:00:00Z")));
    }

    @Test
    void savesEverySearchHistoryField() {
        Instant searchedAt = Instant.parse("2024-05-01T10:15:30Z");
        SearchHistory history = new SearchHistory(
                VIN, searchedAt, SourceStatus.SUCCESS, SourceStatus.FAILED, 2);

        repository.save(history);

        SavedRow row = rowAt(searchedAt);
        assertThat(row.vin()).isEqualTo(VIN.value());
        assertThat(row.searchedAt()).isEqualTo(searchedAt);
        assertThat(row.salesStatus()).isEqualTo(SourceStatus.SUCCESS);
        assertThat(row.serviceStatus()).isEqualTo(SourceStatus.FAILED);
        assertThat(row.documentCount()).isEqualTo(2);
        assertThat(row.id()).isPositive();
    }

    @Test
    void storedStatusesStillDeriveTheAggregationStatus() {
        Instant searchedAt = Instant.parse("2024-05-02T08:00:00Z");
        repository.save(new SearchHistory(
                VIN, searchedAt, SourceStatus.TIMED_OUT, SourceStatus.SUCCESS, 0));

        SavedRow row = rowAt(searchedAt);
        assertThat(aggregationOf(row)).isEqualTo(AggregationStatus.PARTIAL_SUCCESS);
        assertThat(columns()).doesNotContain("aggregation_status");
    }

    @Test
    void rejectsANullHistoryWithoutInserting() {
        int before = count();

        assertThatThrownBy(() -> repository.save(null))
                .isInstanceOf(NullPointerException.class);

        assertThat(count()).isEqualTo(before);
    }

    @Test
    void aDatabaseFailurePropagates() {
        Instant searchedAt = Instant.parse("2024-05-03T09:00:00Z");
        jdbc.execute("alter table search_history rename to search_history_hidden");
        try {
            assertThatThrownBy(() -> repository.save(new SearchHistory(
                    VIN, searchedAt, SourceStatus.FAILED, SourceStatus.TIMED_OUT, 0)))
                    .isInstanceOf(DataAccessException.class);
        } finally {
            jdbc.execute("alter table search_history_hidden rename to search_history");
        }
        assertThat(rowAt(searchedAt)).isNull();
    }

    private SavedRow rowAt(Instant searchedAt) {
        List<SavedRow> rows = jdbc.query("""
                select id, vin, searched_at, sales_status, service_status, document_count
                from search_history
                where searched_at = ?
                """, (result, rowNumber) -> new SavedRow(
                result.getLong("id"),
                result.getString("vin"),
                result.getTimestamp("searched_at").toInstant(),
                SourceStatus.valueOf(result.getString("sales_status")),
                SourceStatus.valueOf(result.getString("service_status")),
                result.getInt("document_count")), Timestamp.from(searchedAt));
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private int count() {
        return jdbc.queryForObject("select count(*) from search_history", Integer.class);
    }

    private List<String> columns() {
        return jdbc.queryForList("""
                select column_name
                from information_schema.columns
                where table_name = 'search_history'
                """, String.class);
    }

    private static AggregationStatus aggregationOf(SavedRow row) {
        return new DocumentSearchResult(
                VIN,
                source(DocumentSource.SALES, row.salesStatus()),
                source(DocumentSource.SERVICE, row.serviceStatus()),
                row.searchedAt()).aggregationStatus();
    }

    private static SourceResult source(DocumentSource source, SourceStatus status) {
        return switch (status) {
            case SUCCESS -> SourceResult.success(source, List.of());
            case FAILED -> SourceResult.failure(source);
            case TIMED_OUT -> SourceResult.timeout(source);
        };
    }

    private record SavedRow(
            long id,
            String vin,
            Instant searchedAt,
            SourceStatus salesStatus,
            SourceStatus serviceStatus,
            int documentCount) {
    }
}
