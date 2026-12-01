package com.keyloop.operate.docviewer.application.service;

import com.keyloop.operate.docviewer.application.port.out.SalesDocumentPort;
import com.keyloop.operate.docviewer.application.port.out.SearchHistoryRepository;
import com.keyloop.operate.docviewer.application.port.out.ServiceDocumentPort;
import com.keyloop.operate.docviewer.domain.exception.SourceFailureException;
import com.keyloop.operate.docviewer.domain.model.AggregationStatus;
import com.keyloop.operate.docviewer.domain.model.Document;
import com.keyloop.operate.docviewer.domain.model.DocumentSearchResult;
import com.keyloop.operate.docviewer.domain.model.DocumentSource;
import com.keyloop.operate.docviewer.domain.model.SourceStatus;
import com.keyloop.operate.docviewer.domain.model.Vin;
import com.keyloop.operate.docviewer.infrastructure.persistence.JdbcSearchHistoryRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.AopProxyUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@SpringBootTest
class SearchDocumentsPersistenceIntegrationTest {

    private static final Vin SUCCESS_VIN = Vin.parse("1HGCM82633A111111");
    private static final Vin PARTIAL_VIN = Vin.parse("1HGCM82633A222222");
    private static final Vin FAILED_VIN = Vin.parse("1HGCM82633A333333");
    private static final Vin PERSISTENCE_VIN = Vin.parse("1HGCM82633A444444");

    @Autowired
    private SearchDocumentsService service;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoBean
    private SalesDocumentPort salesDocuments;

    @MockitoBean
    private ServiceDocumentPort serviceDocuments;

    @AfterEach
    void removeRowsForTheseVins() {
        jdbc.update("delete from search_history where vin in (?, ?, ?, ?)",
                SUCCESS_VIN.value(),
                PARTIAL_VIN.value(),
                FAILED_VIN.value(),
                PERSISTENCE_VIN.value());
    }

    @Test
    void successfulSearchPersistsOneHistoryRow() {
        when(salesDocuments.findByVin(SUCCESS_VIN)).thenReturn(List.of(
                document("sales-1", DocumentSource.SALES),
                document("sales-2", DocumentSource.SALES)));
        when(serviceDocuments.findByVin(SUCCESS_VIN)).thenReturn(List.of(
                document("service-1", DocumentSource.SERVICE)));

        DocumentSearchResult result = service.search(SUCCESS_VIN);

        assertThat(result.aggregationStatus()).isEqualTo(AggregationStatus.SUCCESS);
        assertThat(result.documents()).extracting(Document::id)
                .containsExactly("sales-1", "sales-2", "service-1");
        SavedRow row = onlyRow(SUCCESS_VIN);
        assertThat(row.salesStatus()).isEqualTo(SourceStatus.SUCCESS);
        assertThat(row.serviceStatus()).isEqualTo(SourceStatus.SUCCESS);
        assertThat(row.documentCount()).isEqualTo(3);
        assertThat(row.searchedAt().truncatedTo(ChronoUnit.MICROS))
                .isEqualTo(result.searchedAt().truncatedTo(ChronoUnit.MICROS));
    }

    @Test
    void partialFailurePersistsTheSuccessfulSource() {
        when(salesDocuments.findByVin(PARTIAL_VIN)).thenReturn(List.of(
                document("sales-1", DocumentSource.SALES),
                document("sales-2", DocumentSource.SALES)));
        when(serviceDocuments.findByVin(PARTIAL_VIN))
                .thenThrow(new SourceFailureException("service unavailable"));

        DocumentSearchResult result = service.search(PARTIAL_VIN);

        assertThat(result.aggregationStatus()).isEqualTo(AggregationStatus.PARTIAL_SUCCESS);
        assertThat(result.documents()).extracting(Document::id).containsExactly("sales-1", "sales-2");
        SavedRow row = onlyRow(PARTIAL_VIN);
        assertThat(row.salesStatus()).isEqualTo(SourceStatus.SUCCESS);
        assertThat(row.serviceStatus()).isEqualTo(SourceStatus.FAILED);
        assertThat(row.documentCount()).isEqualTo(2);
        assertThat(row.searchedAt().truncatedTo(ChronoUnit.MICROS))
                .isEqualTo(result.searchedAt().truncatedTo(ChronoUnit.MICROS));
    }

    @Test
    void bothSourcesFailAndTheHistoryRowIsStillSaved() {
        when(salesDocuments.findByVin(FAILED_VIN))
                .thenThrow(new SourceFailureException("sales unavailable"));
        when(serviceDocuments.findByVin(FAILED_VIN))
                .thenThrow(new SourceFailureException("service unavailable"));

        DocumentSearchResult result = service.search(FAILED_VIN);

        assertThat(result.aggregationStatus()).isEqualTo(AggregationStatus.FAILED);
        assertThat(result.documents()).isEmpty();
        SavedRow row = onlyRow(FAILED_VIN);
        assertThat(row.salesStatus()).isEqualTo(SourceStatus.FAILED);
        assertThat(row.serviceStatus()).isEqualTo(SourceStatus.FAILED);
        assertThat(row.documentCount()).isZero();
        assertThat(row.searchedAt().truncatedTo(ChronoUnit.MICROS))
                .isEqualTo(result.searchedAt().truncatedTo(ChronoUnit.MICROS));
    }

    @Test
    void persistenceFailurePropagatesFromTheWiredService() {
        when(salesDocuments.findByVin(PERSISTENCE_VIN)).thenReturn(List.of());
        when(serviceDocuments.findByVin(PERSISTENCE_VIN)).thenReturn(List.of());
        jdbc.execute("alter table search_history rename to search_history_hidden");
        try {
            assertThatThrownBy(() -> service.search(PERSISTENCE_VIN))
                    .isInstanceOf(DataAccessException.class);
        } finally {
            jdbc.execute("alter table search_history_hidden rename to search_history");
        }
        assertThat(rows(PERSISTENCE_VIN)).isEmpty();
    }

    @Test
    void springInjectsTheServiceAndTheJdbcRepository() {
        assertThat(context.getBean(SearchDocumentsService.class)).isSameAs(service);
        assertThat(AnnotationUtils.findAnnotation(SearchDocumentsService.class, Transactional.class)).isNull();

        String[] names = context.getBeanNamesForType(SearchHistoryRepository.class);
        assertThat(names).containsExactly("jdbcSearchHistoryRepository");
        Object repository = context.getBean(SearchHistoryRepository.class);
        assertThat(AopProxyUtils.ultimateTargetClass(repository)).isEqualTo(JdbcSearchHistoryRepository.class);
    }

    private SavedRow onlyRow(Vin vin) {
        List<SavedRow> rows = rows(vin);
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().vin()).isEqualTo(vin.value());
        return rows.getFirst();
    }

    private List<SavedRow> rows(Vin vin) {
        return jdbc.query("""
                select vin, searched_at, sales_status, service_status, document_count
                from search_history
                where vin = ?
                """, (result, rowNumber) -> new SavedRow(
                result.getString("vin"),
                result.getTimestamp("searched_at").toInstant(),
                SourceStatus.valueOf(result.getString("sales_status")),
                SourceStatus.valueOf(result.getString("service_status")),
                result.getInt("document_count")), vin.value());
    }

    private static Document document(String id, DocumentSource source) {
        return new Document(
                id, id + " name", "PDF", Instant.parse("2024-01-01T00:00:00Z"), id + "-ref", source);
    }

    private record SavedRow(
            String vin,
            Instant searchedAt,
            SourceStatus salesStatus,
            SourceStatus serviceStatus,
            int documentCount) {
    }
}
