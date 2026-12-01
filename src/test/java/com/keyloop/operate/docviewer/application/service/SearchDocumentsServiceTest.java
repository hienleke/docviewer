package com.keyloop.operate.docviewer.application.service;

import com.keyloop.operate.docviewer.application.exception.SearchOverloadedException;
import com.keyloop.operate.docviewer.application.port.out.SalesDocumentPort;
import com.keyloop.operate.docviewer.application.port.out.SearchHistoryRepository;
import com.keyloop.operate.docviewer.application.port.out.ServiceDocumentPort;
import com.keyloop.operate.docviewer.domain.model.AggregationStatus;
import com.keyloop.operate.docviewer.domain.model.Document;
import com.keyloop.operate.docviewer.domain.model.DocumentSearchResult;
import com.keyloop.operate.docviewer.domain.model.DocumentSource;
import com.keyloop.operate.docviewer.domain.model.SearchHistory;
import com.keyloop.operate.docviewer.domain.exception.SourceFailureException;
import com.keyloop.operate.docviewer.domain.model.SourceResult;
import com.keyloop.operate.docviewer.domain.model.SourceStatus;
import com.keyloop.operate.docviewer.domain.exception.SourceTimeoutException;
import com.keyloop.operate.docviewer.domain.model.Vin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SearchDocumentsServiceTest {

    private static final Vin VIN = Vin.parse("1HGCM82633A004352");
    private static final Instant SEARCHED_AT = Instant.parse("2024-05-01T10:15:30Z");

    private final SalesDocumentPort salesDocuments = mock(SalesDocumentPort.class);
    private final ServiceDocumentPort serviceDocuments = mock(ServiceDocumentPort.class);
    private final SearchHistoryRepository searchHistory = mock(SearchHistoryRepository.class);
    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private final Clock clock = Clock.fixed(SEARCHED_AT, ZoneOffset.UTC);

    @AfterEach
    void shutdownExecutor() {
        executor.shutdownNow();
    }

    @Test
    void bothSourcesSucceedAndHistoryRecordsTheMergedCount() {
        when(salesDocuments.findByVin(VIN)).thenReturn(List.of(sales("sal-1"), sales("sal-2")));
        when(serviceDocuments.findByVin(VIN)).thenReturn(List.of(service("svc-9")));

        DocumentSearchResult result = service(Duration.ofSeconds(3)).search(VIN);

        assertThat(result.aggregationStatus()).isEqualTo(AggregationStatus.SUCCESS);
        assertThat(result.documents()).extracting(Document::id).containsExactly("sal-1", "sal-2", "svc-9");
        assertThat(savedHistory()).isEqualTo(new SearchHistory(
                VIN, SEARCHED_AT, SourceStatus.SUCCESS, SourceStatus.SUCCESS, 3));
    }

    @Test
    void emptyResultsStaySuccessful() {
        when(salesDocuments.findByVin(VIN)).thenReturn(List.of());
        when(serviceDocuments.findByVin(VIN)).thenReturn(List.of());

        DocumentSearchResult result = service(Duration.ofSeconds(3)).search(VIN);

        assertThat(result.aggregationStatus()).isEqualTo(AggregationStatus.SUCCESS);
        assertThat(result.sales().status()).isEqualTo(SourceStatus.SUCCESS);
        assertThat(result.service().status()).isEqualTo(SourceStatus.SUCCESS);
        assertThat(result.documents()).isEmpty();
        assertThat(savedHistory().documentCount()).isZero();
    }

    @Test
    void salesSuccessAndServiceFailureIsPartial() {
        when(salesDocuments.findByVin(VIN)).thenReturn(List.of(sales("sal-1")));
        when(serviceDocuments.findByVin(VIN)).thenThrow(new SourceFailureException("service unavailable"));

        DocumentSearchResult result = service(Duration.ofSeconds(3)).search(VIN);

        assertThat(result.aggregationStatus()).isEqualTo(AggregationStatus.PARTIAL_SUCCESS);
        assertThat(result.sales().status()).isEqualTo(SourceStatus.SUCCESS);
        assertThat(result.service().status()).isEqualTo(SourceStatus.FAILED);
        assertThat(result.documents()).extracting(Document::id).containsExactly("sal-1");
    }

    @Test
    void serviceSuccessAndSalesFailureIsPartial() {
        when(salesDocuments.findByVin(VIN)).thenThrow(new SourceFailureException("sales unavailable"));
        when(serviceDocuments.findByVin(VIN)).thenReturn(List.of(service("svc-9")));

        DocumentSearchResult result = service(Duration.ofSeconds(3)).search(VIN);

        assertThat(result.aggregationStatus()).isEqualTo(AggregationStatus.PARTIAL_SUCCESS);
        assertThat(result.documents()).extracting(Document::id, Document::source)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("svc-9", DocumentSource.SERVICE));
        assertThat(savedHistory().salesStatus()).isEqualTo(SourceStatus.FAILED);
        assertThat(savedHistory().documentCount()).isEqualTo(1);
    }

    @Test
    void salesTimeoutKeepsServiceDocuments() {
        when(salesDocuments.findByVin(VIN))
                .thenThrow(new SourceTimeoutException("sales timed out", new RuntimeException("deadline")));
        when(serviceDocuments.findByVin(VIN)).thenReturn(List.of(service("svc-9")));

        DocumentSearchResult result = service(Duration.ofSeconds(3)).search(VIN);

        assertThat(result.aggregationStatus()).isEqualTo(AggregationStatus.PARTIAL_SUCCESS);
        assertThat(result.sales().status()).isEqualTo(SourceStatus.TIMED_OUT);
        assertThat(result.service().status()).isEqualTo(SourceStatus.SUCCESS);
        assertThat(result.documents()).extracting(Document::source).containsExactly(DocumentSource.SERVICE);
    }

    @Test
    void serviceTimeoutKeepsSalesDocuments() {
        when(salesDocuments.findByVin(VIN)).thenReturn(List.of(sales("sal-1")));
        when(serviceDocuments.findByVin(VIN))
                .thenThrow(new SourceTimeoutException("service timed out", new RuntimeException("deadline")));

        DocumentSearchResult result = service(Duration.ofSeconds(3)).search(VIN);

        assertThat(result.aggregationStatus()).isEqualTo(AggregationStatus.PARTIAL_SUCCESS);
        assertThat(result.service().status()).isEqualTo(SourceStatus.TIMED_OUT);
        assertThat(result.documents()).extracting(Document::id).containsExactly("sal-1");
    }

    @Test
    void bothSourcesFailWithoutDocuments() {
        when(salesDocuments.findByVin(VIN)).thenThrow(new SourceFailureException("sales down"));
        when(serviceDocuments.findByVin(VIN)).thenThrow(new SourceFailureException("service down"));

        DocumentSearchResult result = service(Duration.ofSeconds(3)).search(VIN);

        assertThat(result.aggregationStatus()).isEqualTo(AggregationStatus.FAILED);
        assertThat(result.documents()).isEmpty();
        assertThat(result.sales().status()).isEqualTo(SourceStatus.FAILED);
        assertThat(result.service().status()).isEqualTo(SourceStatus.FAILED);
        assertThat(savedHistory().documentCount()).isZero();
    }

    @Test
    void unexpectedExceptionFailsThatSourceOnly() {
        when(salesDocuments.findByVin(VIN)).thenReturn(List.of(sales("sal-1")));
        when(serviceDocuments.findByVin(VIN)).thenThrow(new IllegalStateException("mapper bug"));

        DocumentSearchResult result = service(Duration.ofSeconds(3)).search(VIN);

        assertThat(result.aggregationStatus()).isEqualTo(AggregationStatus.PARTIAL_SUCCESS);
        assertThat(result.service().status()).isEqualTo(SourceStatus.FAILED);
        assertThat(result.service().documents()).isEmpty();
        assertThat(result.documents()).extracting(Document::id).containsExactly("sal-1");
    }

    @Test
    void nullResponseIsFailureRatherThanEmptySuccess() {
        when(salesDocuments.findByVin(VIN)).thenReturn(null);
        when(serviceDocuments.findByVin(VIN)).thenReturn(List.of());

        DocumentSearchResult result = service(Duration.ofSeconds(3)).search(VIN);

        assertThat(result.sales().status()).isEqualTo(SourceStatus.FAILED);
        assertThat(result.service().status()).isEqualTo(SourceStatus.SUCCESS);
        assertThat(result.aggregationStatus()).isEqualTo(AggregationStatus.PARTIAL_SUCCESS);
    }

    @Test
    @Timeout(5)
    void callsBothPortsConcurrently() throws Exception {
        CountDownLatch started = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        when(salesDocuments.findByVin(VIN)).thenAnswer(invocation -> {
            started.countDown();
            awaitRelease(release);
            return List.of(sales("sal-1"));
        });
        when(serviceDocuments.findByVin(VIN)).thenAnswer(invocation -> {
            started.countDown();
            awaitRelease(release);
            return List.of(service("svc-9"));
        });

        ExecutorService caller = Executors.newSingleThreadExecutor();
        try {
            Future<DocumentSearchResult> pending = caller.submit(
                    () -> service(Duration.ofSeconds(5)).search(VIN));
            boolean bothStarted = started.await(2, TimeUnit.SECONDS);
            release.countDown();
            assertThat(bothStarted).isTrue();
            assertThat(pending.get(2, TimeUnit.SECONDS).aggregationStatus()).isEqualTo(AggregationStatus.SUCCESS);
        } finally {
            release.countDown();
            caller.shutdownNow();
        }
    }

    @Test
    @Timeout(4)
    void overallDeadlineTimesOutSourcesThatHaveNotFinished() throws Exception {
        CountDownLatch started = new CountDownLatch(2);
        when(salesDocuments.findByVin(VIN)).thenAnswer(invocation -> {
            started.countDown();
            sleepUntilInterrupted();
            return List.of(sales("sal-1"));
        });
        when(serviceDocuments.findByVin(VIN)).thenAnswer(invocation -> {
            started.countDown();
            sleepUntilInterrupted();
            return List.of(service("svc-9"));
        });

        DocumentSearchResult result = service(Duration.ofSeconds(1)).search(VIN);

        assertThat(started.await(1, TimeUnit.SECONDS)).isTrue();
        assertThat(result.aggregationStatus()).isEqualTo(AggregationStatus.FAILED);
        assertThat(result.sales().status()).isEqualTo(SourceStatus.TIMED_OUT);
        assertThat(result.service().status()).isEqualTo(SourceStatus.TIMED_OUT);
        assertThat(result.documents()).isEmpty();
        assertThat(savedHistory().salesStatus()).isEqualTo(SourceStatus.TIMED_OUT);
        assertThat(savedHistory().serviceStatus()).isEqualTo(SourceStatus.TIMED_OUT);
    }

    @Test
    @Timeout(4)
    void deadlineDoesNotDiscardASourceThatAlreadySucceeded() {
        when(salesDocuments.findByVin(VIN)).thenReturn(List.of(sales("sal-1")));
        when(serviceDocuments.findByVin(VIN)).thenAnswer(invocation -> {
            sleepUntilInterrupted();
            return List.of(service("svc-9"));
        });

        DocumentSearchResult result = service(Duration.ofSeconds(1)).search(VIN);

        assertThat(result.aggregationStatus()).isEqualTo(AggregationStatus.PARTIAL_SUCCESS);
        assertThat(result.sales().status()).isEqualTo(SourceStatus.SUCCESS);
        assertThat(result.service().status()).isEqualTo(SourceStatus.TIMED_OUT);
        assertThat(result.documents()).extracting(Document::id).containsExactly("sal-1");
    }

    @Test
    void historyFailurePropagates() {
        when(salesDocuments.findByVin(VIN)).thenReturn(List.of(sales("sal-1")));
        when(serviceDocuments.findByVin(VIN)).thenReturn(List.of());
        doThrow(new IllegalStateException("database unavailable")).when(searchHistory).save(any());

        assertThatThrownBy(() -> service(Duration.ofSeconds(3)).search(VIN))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("database unavailable");
    }

    @Test
    void aRejectedSubmissionDoesNotSearchOrSaveHistory() {
        Executor rejecting = command -> {
            throw new RejectedExecutionException("queue capacity 8");
        };
        SearchDocumentsService search = new SearchDocumentsService(
                salesDocuments, serviceDocuments, searchHistory, rejecting, clock, Duration.ofSeconds(3));

        assertThatThrownBy(() -> search.search(VIN))
                .isInstanceOf(SearchOverloadedException.class)
                .hasMessage("The search could not be accepted.")
                .hasMessageNotContaining("queue");

        verifyNoInteractions(salesDocuments, serviceDocuments, searchHistory);
    }

    @Test
    void rejectionAfterTheFirstSubmitDoesNotSaveHistory() {
        AtomicInteger submissions = new AtomicInteger();
        Executor rejectingSecond = command -> {
            if (submissions.incrementAndGet() > 1) {
                throw new RejectedExecutionException("saturated");
            }
            command.run();
        };
        when(salesDocuments.findByVin(VIN)).thenReturn(List.of());
        SearchDocumentsService search = new SearchDocumentsService(
                salesDocuments, serviceDocuments, searchHistory, rejectingSecond, clock, Duration.ofSeconds(3));

        assertThatThrownBy(() -> search.search(VIN))
                .isInstanceOf(SearchOverloadedException.class);

        verify(salesDocuments).findByVin(VIN);
        verifyNoInteractions(serviceDocuments, searchHistory);
    }

    @Test
    void outcomeAndFailureMessagesOmitUpstreamBodiesAndUrls() {
        DocumentSearchResult result = new DocumentSearchResult(
                VIN,
                SourceResult.success(DocumentSource.SALES, List.of(sales("sal-1"))),
                SourceResult.failure(DocumentSource.SERVICE),
                SEARCHED_AT);
        String outcome = SearchDocumentsService.outcomeMessage(result, 25, "req-1");
        assertThat(outcome).contains(
                "aggregationStatus=PARTIAL_SUCCESS",
                "salesStatus=SUCCESS",
                "serviceStatus=FAILED",
                "documentCount=1",
                "durationMs=25",
                "requestId=req-1");
        assertThat(outcome).doesNotContain("Vehicle order", "http://", VIN.value());

        SourceFailureException failure = new SourceFailureException(
                "sales returned HTTP 500",
                "http_status",
                500,
                new RuntimeException("GET http://localhost:9091/vehicles/" + VIN.value()
                        + "/documents body \"secret upstream\""));
        String logged = SearchDocumentsService.failureMessage(DocumentSource.SALES, failure, "req-1");
        assertThat(logged).isEqualTo("SALES source failed category=http_status httpStatus=500 requestId=req-1");
        assertThat(logged).doesNotContain("http://", "secret upstream", VIN.value());
        assertThat(SearchDocumentsService.timeoutMessage(DocumentSource.SERVICE, "req-1"))
                .isEqualTo("SERVICE source failed category=timeout requestId=req-1");
    }

    private SearchDocumentsService service(Duration deadline) {
        return new SearchDocumentsService(
                salesDocuments, serviceDocuments, searchHistory, executor, clock, deadline);
    }

    private SearchHistory savedHistory() {
        ArgumentCaptor<SearchHistory> captor = ArgumentCaptor.forClass(SearchHistory.class);
        verify(searchHistory).save(captor.capture());
        return captor.getValue();
    }

    private static void sleepUntilInterrupted() {
        try {
            Thread.sleep(30_000);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private static void awaitRelease(CountDownLatch release) {
        try {
            if (!release.await(2, TimeUnit.SECONDS)) {
                throw new IllegalStateException("call was not released");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("call was interrupted", exception);
        }
    }

    private static Document sales(String id) {
        return new Document(id, "Vehicle order", "ORDER", Instant.parse("2024-05-01T00:00:00Z"), "sales:" + id, DocumentSource.SALES);
    }

    private static Document service(String id) {
        return new Document(id, "Invoice", "INVOICE", Instant.parse("2024-06-02T08:00:00Z"), "service:" + id, DocumentSource.SERVICE);
    }
}
