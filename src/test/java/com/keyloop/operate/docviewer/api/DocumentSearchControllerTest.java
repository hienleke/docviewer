package com.keyloop.operate.docviewer.api;

import com.keyloop.operate.docviewer.application.exception.SearchOverloadedException;
import com.keyloop.operate.docviewer.application.port.in.SearchDocumentsUseCase;
import com.keyloop.operate.docviewer.domain.exception.InvalidVinException;
import com.keyloop.operate.docviewer.domain.model.Document;
import com.keyloop.operate.docviewer.domain.model.DocumentSearchResult;
import com.keyloop.operate.docviewer.domain.model.DocumentSource;
import com.keyloop.operate.docviewer.domain.model.SourceResult;
import com.keyloop.operate.docviewer.domain.model.Vin;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Instant;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(DocumentSearchController.class)
@Import({ApiExceptionHandler.class, ApiSecurityHeadersFilter.class})
class DocumentSearchControllerTest {

    private static final Vin VIN = Vin.parse("1HGCM82633A004352");
    private static final Instant SEARCHED_AT = Instant.parse("2024-05-01T10:15:30Z");
    private static final Instant CREATED_AT = Instant.parse("2024-01-01T00:00:00Z");

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private SearchDocumentsUseCase searchDocuments;

    @Test
    void successfulSearchReturnsTheAggregatedDocuments() throws Exception {
        when(searchDocuments.search(VIN)).thenReturn(new DocumentSearchResult(
                VIN,
                SourceResult.success(DocumentSource.SALES, List.of(
                        document("sales-1", "Order form", "sales-1-ref", DocumentSource.SALES),
                        document("sales-2", "Invoice", "sales-2-ref", DocumentSource.SALES))),
                SourceResult.success(DocumentSource.SERVICE, List.of(
                        document("service-1", "Repair order", "service-1-ref", DocumentSource.SERVICE))),
                SEARCHED_AT));

        expectSecurityHeaders(mvc.perform(get("/api/v1/vehicles/{vin}/documents", VIN.value())))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.vin").value("1HGCM82633A004352"))
                .andExpect(jsonPath("$.aggregationStatus").value("SUCCESS"))
                .andExpect(jsonPath("$.salesStatus").value("SUCCESS"))
                .andExpect(jsonPath("$.serviceStatus").value("SUCCESS"))
                .andExpect(jsonPath("$.documents[0].id").value("sales-1"))
                .andExpect(jsonPath("$.documents[0].name").value("Order form"))
                .andExpect(jsonPath("$.documents[0].type").value("PDF"))
                .andExpect(jsonPath("$.documents[0].createdAt").value("2024-01-01T00:00:00Z"))
                .andExpect(jsonPath("$.documents[0].reference").value("sales-1-ref"))
                .andExpect(jsonPath("$.documents[0].source").value("SALES"))
                .andExpect(jsonPath("$.documents[1].id").value("sales-2"))
                .andExpect(jsonPath("$.documents[1].source").value("SALES"))
                .andExpect(jsonPath("$.documents[2].id").value("service-1"))
                .andExpect(jsonPath("$.documents[2].source").value("SERVICE"));
    }

    @Test
    void anEmptySuccessReturnsAnEmptyDocumentList() throws Exception {
        when(searchDocuments.search(VIN)).thenReturn(new DocumentSearchResult(
                VIN,
                SourceResult.success(DocumentSource.SALES, List.of()),
                SourceResult.success(DocumentSource.SERVICE, List.of()),
                SEARCHED_AT));

        mvc.perform(get("/api/v1/vehicles/{vin}/documents", VIN.value()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.aggregationStatus").value("SUCCESS"))
                .andExpect(jsonPath("$.salesStatus").value("SUCCESS"))
                .andExpect(jsonPath("$.serviceStatus").value("SUCCESS"))
                .andExpect(jsonPath("$.documents").isEmpty());
    }

    @Test
    void anInvalidVinIsRejectedBeforeTheSearch() throws Exception {
        expectSecurityHeaders(mvc.perform(get("/api/v1/vehicles/{vin}/documents", "1HGCM82633A00435I")))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Invalid VIN"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value(new InvalidVinException().getMessage()));

        verifyNoInteractions(searchDocuments);
    }

    @Test
    void vinsWithOOrQAreRejectedBeforeTheSearch() throws Exception {
        for (String vin : new String[] {"1HGCM82633A00435O", "1HGCM82633A00435Q"}) {
            mvc.perform(get("/api/v1/vehicles/{vin}/documents", vin))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.status").value(400))
                    .andExpect(jsonPath("$.detail").value(new InvalidVinException().getMessage()));
        }

        verifyNoInteractions(searchDocuments);
    }

    @Test
    void aLowercaseVinIsParsedBeforeTheSearch() throws Exception {
        when(searchDocuments.search(VIN)).thenReturn(new DocumentSearchResult(
                VIN,
                SourceResult.success(DocumentSource.SALES, List.of()),
                SourceResult.success(DocumentSource.SERVICE, List.of()),
                SEARCHED_AT));

        mvc.perform(get("/api/v1/vehicles/{vin}/documents", "1hgcm82633a004352"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vin").value("1HGCM82633A004352"));

        verify(searchDocuments).search(VIN);
    }

    @Test
    void aPartialFailureKeepsTheSuccessfulDocuments() throws Exception {
        when(searchDocuments.search(VIN)).thenReturn(new DocumentSearchResult(
                VIN,
                SourceResult.success(DocumentSource.SALES, List.of(
                        document("sales-1", "Order form", "sales-1-ref", DocumentSource.SALES))),
                SourceResult.failure(DocumentSource.SERVICE),
                SEARCHED_AT));

        mvc.perform(get("/api/v1/vehicles/{vin}/documents", VIN.value()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.aggregationStatus").value("PARTIAL_SUCCESS"))
                .andExpect(jsonPath("$.salesStatus").value("SUCCESS"))
                .andExpect(jsonPath("$.serviceStatus").value("FAILED"))
                .andExpect(jsonPath("$.documents[0].id").value("sales-1"))
                .andExpect(jsonPath("$.documents[0].source").value("SALES"))
                .andExpect(jsonPath("$.documents[1]").doesNotExist());
    }

    @Test
    void bothSourcesFailingReturnsBadGatewayWithoutDocuments() throws Exception {
        when(searchDocuments.search(VIN)).thenReturn(new DocumentSearchResult(
                VIN,
                SourceResult.failure(DocumentSource.SALES),
                SourceResult.timeout(DocumentSource.SERVICE),
                SEARCHED_AT));

        expectSecurityHeaders(mvc.perform(get("/api/v1/vehicles/{vin}/documents", VIN.value())))
                .andExpect(status().isBadGateway())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Document sources unavailable"))
                .andExpect(jsonPath("$.status").value(502))
                .andExpect(jsonPath("$.detail").value("Sales and Service did not return documents."))
                .andExpect(jsonPath("$.salesStatus").value("FAILED"))
                .andExpect(jsonPath("$.serviceStatus").value("TIMED_OUT"))
                .andExpect(jsonPath("$.documents").doesNotExist());
    }

    @Test
    void bothSourcesTimingOutReturnsBadGateway() throws Exception {
        when(searchDocuments.search(VIN)).thenReturn(new DocumentSearchResult(
                VIN,
                SourceResult.timeout(DocumentSource.SALES),
                SourceResult.timeout(DocumentSource.SERVICE),
                SEARCHED_AT));

        mvc.perform(get("/api/v1/vehicles/{vin}/documents", VIN.value()))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.status").value(502))
                .andExpect(jsonPath("$.salesStatus").value("TIMED_OUT"))
                .andExpect(jsonPath("$.serviceStatus").value("TIMED_OUT"))
                .andExpect(jsonPath("$.documents").doesNotExist());
    }

    @Test
    void aPersistenceFailureHidesTheDatabaseMessage() throws Exception {
        when(searchDocuments.search(VIN)).thenThrow(new DataAccessResourceFailureException(
                "jdbc:postgresql://localhost/docviewer password=secret"));

        expectSecurityHeaders(mvc.perform(get("/api/v1/vehicles/{vin}/documents", VIN.value())))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Search failed"))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.detail").value("The search could not be completed."))
                .andExpect(content().string(not(containsString("password=secret"))))
                .andExpect(content().string(not(containsString("jdbc:postgresql"))));
    }

    @Test
    void anUnexpectedApplicationFailureHidesTheExceptionMessage() throws Exception {
        when(searchDocuments.search(VIN)).thenThrow(new IllegalStateException("document search failed unexpectedly"));

        mvc.perform(get("/api/v1/vehicles/{vin}/documents", VIN.value()))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Search failed"))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.detail").value("The search could not be completed."))
                .andExpect(content().string(not(containsString("document search failed unexpectedly"))));
    }

    @Test
    void aNullPointerFailureHidesTheExceptionMessage() throws Exception {
        when(searchDocuments.search(VIN)).thenThrow(new NullPointerException("salesDocuments is null"));

        mvc.perform(get("/api/v1/vehicles/{vin}/documents", VIN.value()))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Search failed"))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.detail").value("The search could not be completed."))
                .andExpect(content().string(not(containsString("salesDocuments is null"))))
                .andExpect(content().string(not(containsString("NullPointerException"))));
    }

    @Test
    void anUnexpectedRuntimeFailureHidesTheExceptionMessage() throws Exception {
        when(searchDocuments.search(VIN)).thenThrow(
                new RuntimeException("SalesDocumentAdapter returned jdbc:postgresql password=secret"));

        mvc.perform(get("/api/v1/vehicles/{vin}/documents", VIN.value()))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Search failed"))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.detail").value("The search could not be completed."))
                .andExpect(content().string(not(containsString("SalesDocumentAdapter"))))
                .andExpect(content().string(not(containsString("password=secret"))));
    }

    @Test
    void anOverloadedSearchIsUnavailableAndHidesThePool() throws Exception {
        when(searchDocuments.search(VIN)).thenThrow(new SearchOverloadedException());

        expectSecurityHeaders(mvc.perform(get("/api/v1/vehicles/{vin}/documents", VIN.value())))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Search unavailable"))
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.detail").value("The search could not be accepted."))
                .andExpect(content().string(not(containsString("RejectedExecution"))))
                .andExpect(content().string(not(containsString("queue"))))
                .andExpect(content().string(not(containsString("ThreadPool"))));
    }

    @Test
    void anUnknownRouteStaysNotFound() throws Exception {
        expectSecurityHeaders(mvc.perform(get("/api/v1/unknown")))
                .andExpect(status().isNotFound())
                .andExpect(content().string(not(containsString("Search failed"))));
    }

    @Test
    void anUnsupportedMethodStaysMethodNotAllowed() throws Exception {
        expectSecurityHeaders(mvc.perform(post("/api/v1/vehicles/{vin}/documents", VIN.value())))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(content().string(not(containsString("Search failed"))));
    }

    private static ResultActions expectSecurityHeaders(ResultActions result) throws Exception {
        return result
                .andExpect(header().string(ApiSecurityHeadersFilter.CONTENT_TYPE_OPTIONS, "nosniff"))
                .andExpect(header().string(ApiSecurityHeadersFilter.CACHE_CONTROL, "no-store"))
                .andExpect(header().string(ApiSecurityHeadersFilter.FRAME_OPTIONS, "DENY"))
                .andExpect(header().string(ApiSecurityHeadersFilter.REFERRER_POLICY, "no-referrer"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"))
                .andExpect(header().doesNotExist("Strict-Transport-Security"))
                .andExpect(header().doesNotExist("Content-Security-Policy"));
    }

    private static Document document(String id, String name, String reference, DocumentSource source) {
        return new Document(id, name, "PDF", CREATED_AT, reference, source);
    }
}
