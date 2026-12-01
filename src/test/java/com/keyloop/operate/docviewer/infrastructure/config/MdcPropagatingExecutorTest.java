package com.keyloop.operate.docviewer.infrastructure.config;

import com.keyloop.operate.docviewer.application.RequestIds;
import com.keyloop.operate.docviewer.application.port.out.SalesDocumentPort;
import com.keyloop.operate.docviewer.application.port.out.SearchHistoryRepository;
import com.keyloop.operate.docviewer.application.port.out.ServiceDocumentPort;
import com.keyloop.operate.docviewer.application.service.SearchDocumentsService;
import com.keyloop.operate.docviewer.domain.model.Vin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MdcPropagatingExecutorTest {

    private static final Vin VIN = Vin.parse("1HGCM82633A004352");

    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(
            1,
            1,
            0L,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(8),
            new ThreadPoolExecutor.AbortPolicy());

    @AfterEach
    void stop() {
        MDC.clear();
        pool.shutdownNow();
    }

    @Test
    void bothSourcesSeeTheSameRequestIdAndTheWorkerDoesNotKeepIt() throws Exception {
        AtomicReference<String> salesId = new AtomicReference<>();
        AtomicReference<String> serviceId = new AtomicReference<>();
        SalesDocumentPort sales = mock(SalesDocumentPort.class);
        ServiceDocumentPort service = mock(ServiceDocumentPort.class);
        when(sales.findByVin(VIN)).thenAnswer(invocation -> {
            salesId.set(MDC.get(RequestIds.MDC_KEY));
            return List.of();
        });
        when(service.findByVin(VIN)).thenAnswer(invocation -> {
            serviceId.set(MDC.get(RequestIds.MDC_KEY));
            return List.of();
        });
        SearchDocumentsService search = new SearchDocumentsService(
                sales,
                service,
                mock(SearchHistoryRepository.class),
                new MdcPropagatingExecutor(pool),
                Clock.fixed(Instant.parse("2024-05-01T10:15:30Z"), ZoneOffset.UTC),
                SearchDocumentsService.AGGREGATION_DEADLINE);

        MDC.put(RequestIds.MDC_KEY, "req-shared");
        search.search(VIN);

        assertThat(salesId).hasValue("req-shared");
        assertThat(serviceId).hasValue("req-shared");
        assertThat(MDC.get(RequestIds.MDC_KEY)).isEqualTo("req-shared");

        MDC.clear();
        AtomicReference<String> reused = new AtomicReference<>("leftover");
        pool.submit(() -> reused.set(MDC.get(RequestIds.MDC_KEY))).get(2, TimeUnit.SECONDS);
        assertThat(reused.get()).isNull();
    }

    @Test
    void aFailingTaskStillClearsTheWorker() throws Exception {
        MdcPropagatingExecutor executor = new MdcPropagatingExecutor(pool);
        MDC.put(RequestIds.MDC_KEY, "req-fail");
        executor.execute(() -> {
            throw new IllegalStateException("boom");
        });
        MDC.clear();

        AtomicReference<String> reused = new AtomicReference<>("leftover");
        pool.submit(() -> reused.set(MDC.get(RequestIds.MDC_KEY))).get(2, TimeUnit.SECONDS);
        assertThat(reused.get()).isNull();
    }
}
