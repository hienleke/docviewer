package com.keyloop.operate.docviewer.application.service;

import com.keyloop.operate.docviewer.application.RequestIds;
import com.keyloop.operate.docviewer.application.exception.SearchOverloadedException;
import com.keyloop.operate.docviewer.application.port.in.SearchDocumentsUseCase;
import com.keyloop.operate.docviewer.application.port.out.SalesDocumentPort;
import com.keyloop.operate.docviewer.application.port.out.SearchHistoryRepository;
import com.keyloop.operate.docviewer.application.port.out.ServiceDocumentPort;
import com.keyloop.operate.docviewer.domain.model.Document;
import com.keyloop.operate.docviewer.domain.model.DocumentSearchResult;
import com.keyloop.operate.docviewer.domain.model.DocumentSource;
import com.keyloop.operate.docviewer.domain.model.SearchHistory;
import com.keyloop.operate.docviewer.domain.exception.SourceFailureException;
import com.keyloop.operate.docviewer.domain.model.SourceResult;
import com.keyloop.operate.docviewer.domain.exception.SourceTimeoutException;
import com.keyloop.operate.docviewer.domain.model.Vin;

import org.slf4j.MDC;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Calls Sales and Service together, keeps each outcome separate, and records the search.
 * The calls overlap. Each call may spend 1 second connecting and 1.5 seconds reading,
 * 2.5 seconds altogether, inside this 3 second deadline. The remaining half second is
 * for scheduling and assembling the result. Completing a future at the deadline does
 * not cancel an HTTP request that is already running.
 */
public final class SearchDocumentsService implements SearchDocumentsUseCase {

    public static final Duration AGGREGATION_DEADLINE = Duration.ofSeconds(3);

    private static final System.Logger LOG = System.getLogger(SearchDocumentsService.class.getName());

    private final SalesDocumentPort salesDocuments;
    private final ServiceDocumentPort serviceDocuments;
    private final SearchHistoryRepository searchHistory;
    private final Executor executor;
    private final Clock clock;
    private final Duration aggregationDeadline;

    public SearchDocumentsService(
            SalesDocumentPort salesDocuments,
            ServiceDocumentPort serviceDocuments,
            SearchHistoryRepository searchHistory,
            Executor executor,
            Clock clock,
            Duration aggregationDeadline) {
        this.salesDocuments = Objects.requireNonNull(salesDocuments, "salesDocuments");
        this.serviceDocuments = Objects.requireNonNull(serviceDocuments, "serviceDocuments");
        this.searchHistory = Objects.requireNonNull(searchHistory, "searchHistory");
        this.executor = Objects.requireNonNull(executor, "executor");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.aggregationDeadline = requireDeadline(aggregationDeadline);
    }

    @Override
    public DocumentSearchResult search(Vin vin) {
        Objects.requireNonNull(vin, "vin");
        long startedAt = System.nanoTime();
        CompletableFuture<SourceResult> sales = submit(
                DocumentSource.SALES, () -> salesDocuments.findByVin(vin));
        CompletableFuture<SourceResult> service = submit(
                DocumentSource.SERVICE, () -> serviceDocuments.findByVin(vin));
        await(sales, service);

        DocumentSearchResult result = new DocumentSearchResult(
                vin, sales.join(), service.join(), clock.instant());
        searchHistory.save(SearchHistory.from(result));
        LOG.log(System.Logger.Level.INFO, outcomeMessage(
                result, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt), currentRequestId()));
        return result;
    }

    private CompletableFuture<SourceResult> submit(DocumentSource source, Supplier<List<Document>> fetch) {
        try {
            return CompletableFuture.supplyAsync(() -> call(source, fetch), executor);
        } catch (RejectedExecutionException ignored) {
            LOG.log(System.Logger.Level.WARNING, "document search was not accepted requestId=" + currentRequestId());
            throw new SearchOverloadedException();
        }
    }

    private void await(CompletableFuture<SourceResult> sales, CompletableFuture<SourceResult> service) {
        try {
            CompletableFuture.allOf(sales, service)
                    .get(aggregationDeadline.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException exception) {
            sales.complete(SourceResult.timeout(DocumentSource.SALES));
            service.complete(SourceResult.timeout(DocumentSource.SERVICE));
            LOG.log(System.Logger.Level.WARNING, "document aggregation exceeded its deadline", exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("document search was interrupted", exception);
        } catch (ExecutionException exception) {
            throw new IllegalStateException("document search failed unexpectedly", exception.getCause());
        }
    }

    private SourceResult call(DocumentSource source, Supplier<List<Document>> fetch) {
        try {
            List<Document> found = fetch.get();
            if (found == null) {
                LOG.log(System.Logger.Level.ERROR, () -> source + " document source returned null");
                return SourceResult.failure(source);
            }
            List<Document> labeled = found.stream()
                    .map(document -> document.withSource(source))
                    .toList();
            return SourceResult.success(source, labeled);
        } catch (SourceTimeoutException exception) {
            LOG.log(System.Logger.Level.WARNING, timeoutMessage(source, currentRequestId()));
            return SourceResult.timeout(source);
        } catch (SourceFailureException exception) {
            LOG.log(System.Logger.Level.WARNING, failureMessage(source, exception, currentRequestId()));
            return SourceResult.failure(source);
        } catch (RuntimeException exception) {
            LOG.log(System.Logger.Level.ERROR, source + " document source failed unexpectedly", exception);
            return SourceResult.failure(source);
        }
    }

    static String outcomeMessage(DocumentSearchResult result, long durationMs, String requestId) {
        return "document search completed"
                + " aggregationStatus=" + result.aggregationStatus()
                + " salesStatus=" + result.sales().status()
                + " serviceStatus=" + result.service().status()
                + " documentCount=" + result.documents().size()
                + " durationMs=" + durationMs
                + " requestId=" + requestId;
    }

    static String failureMessage(DocumentSource source, SourceFailureException exception, String requestId) {
        StringBuilder message = new StringBuilder()
                .append(source)
                .append(" source failed category=")
                .append(exception.category());
        if (exception.httpStatus() != null) {
            message.append(" httpStatus=").append(exception.httpStatus());
        }
        return message.append(" requestId=").append(requestId).toString();
    }

    static String timeoutMessage(DocumentSource source, String requestId) {
        return source + " source failed category=timeout requestId=" + requestId;
    }

    private static String currentRequestId() {
        String requestId = MDC.get(RequestIds.MDC_KEY);
        return requestId == null || requestId.isBlank() ? "-" : requestId;
    }

    private static Duration requireDeadline(Duration deadline) {
        Objects.requireNonNull(deadline, "aggregationDeadline");
        if (deadline.isZero() || deadline.isNegative() || deadline.toMillis() < 1) {
            throw new IllegalArgumentException("aggregation deadline must be at least 1 millisecond");
        }
        return deadline;
    }
}
