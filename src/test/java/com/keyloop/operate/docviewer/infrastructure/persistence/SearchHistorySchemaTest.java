package com.keyloop.operate.docviewer.infrastructure.persistence;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class SearchHistorySchemaTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void flywayCreatesTheSearchHistoryTable() {
        assertThat(jdbc.queryForObject(
                "select count(*) from flyway_schema_history where version = '1' and success = true",
                Integer.class)).isEqualTo(1);
        assertThat(columns()).containsExactly(
                "id", "vin", "searched_at", "sales_status", "service_status", "document_count");
    }

    @Test
    void storesOneHistoryRowAndRejectsACountWithoutASuccessfulSource() {
        jdbc.update("""
                insert into search_history (vin, searched_at, sales_status, service_status, document_count)
                values ('1HGCM82633A004352', '2024-05-01T10:15:30Z', 'SUCCESS', 'FAILED', 2)
                """);

        String vin = jdbc.queryForObject(
                "select vin from search_history where sales_status = 'SUCCESS'",
                String.class);
        assertThat(vin).isEqualTo("1HGCM82633A004352");

        assertThatThrownBy(() -> jdbc.update("""
                insert into search_history (vin, searched_at, sales_status, service_status, document_count)
                values ('1HGCM82633A004352', '2024-05-01T10:15:30Z', 'FAILED', 'TIMED_OUT', 1)
                """)).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }

    private List<String> columns() {
        return jdbc.queryForList("""
                select column_name
                from information_schema.columns
                where table_name = 'search_history'
                order by ordinal_position
                """, String.class);
    }
}
