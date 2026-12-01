package com.keyloop.operate.docviewer.infrastructure.config;

import com.keyloop.operate.docviewer.application.port.out.SalesDocumentPort;
import com.keyloop.operate.docviewer.application.port.out.SearchHistoryRepository;
import com.keyloop.operate.docviewer.application.port.out.ServiceDocumentPort;
import com.keyloop.operate.docviewer.application.service.SearchDocumentsService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Constructs the existing search service. The database transaction stays on the history insert,
 * which runs after both external calls have finished.
 */
@Configuration(proxyBeanMethods = false)
public class SearchDocumentsConfiguration {

    static final int SEARCH_THREADS = 2;
    static final int SEARCH_QUEUE_CAPACITY = 8;

    @Bean(name = "documentSearchExecutor", destroyMethod = "shutdown")
    ThreadPoolExecutor documentSearchExecutor() {
        AtomicInteger sequence = new AtomicInteger();
        return new ThreadPoolExecutor(
                SEARCH_THREADS,
                SEARCH_THREADS,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(SEARCH_QUEUE_CAPACITY),
                runnable -> {
                    Thread thread = new Thread(runnable);
                    thread.setName("document-search-" + sequence.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.AbortPolicy());
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    SearchDocumentsService searchDocumentsService(
            SalesDocumentPort salesDocuments,
            ServiceDocumentPort serviceDocuments,
            SearchHistoryRepository searchHistory,
            @Qualifier("documentSearchExecutor") Executor documentSearchExecutor,
            Clock clock) {
        return new SearchDocumentsService(
                salesDocuments,
                serviceDocuments,
                searchHistory,
                new MdcPropagatingExecutor(documentSearchExecutor),
                clock,
                SearchDocumentsService.AGGREGATION_DEADLINE);
    }
}
