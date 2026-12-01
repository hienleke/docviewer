package com.keyloop.operate.docviewer.infrastructure;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.http.Fault;
import com.keyloop.operate.docviewer.application.port.out.SalesDocumentPort;
import com.keyloop.operate.docviewer.application.port.out.ServiceDocumentPort;
import com.keyloop.operate.docviewer.domain.exception.SourceFailureException;
import com.keyloop.operate.docviewer.domain.exception.SourceTimeoutException;
import com.keyloop.operate.docviewer.domain.model.Document;
import com.keyloop.operate.docviewer.domain.model.DocumentSource;
import com.keyloop.operate.docviewer.domain.model.Vin;
import com.keyloop.operate.docviewer.infrastructure.sales.SalesDocumentAdapter;
import com.keyloop.operate.docviewer.infrastructure.service.ServiceDocumentAdapter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.ClientHttpRequestFactorySettings;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.Instant;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class ExternalDocumentAdapterTest {

    private static final Vin VIN = Vin.parse("1HGCM82633A004352");
    private static final String SALES_PATH = "/vehicles/" + VIN.value() + "/documents";
    private static final String SERVICE_PATH = "/vehicles/" + VIN.value() + "/repair-orders";
    private static final WireMockServer SERVER = new WireMockServer(WireMockConfiguration.options().dynamicPort());

    @Autowired
    private SalesDocumentAdapter sales;

    @Autowired
    private ServiceDocumentAdapter service;

    @Autowired
    private ObjectProvider<RestClient.Builder> restClientBuilders;

    @DynamicPropertySource
    static void mocks(DynamicPropertyRegistry registry) {
        if (!SERVER.isRunning()) {
            SERVER.start();
        }
        registry.add("docviewer.sales.base-url", SERVER::baseUrl);
        registry.add("docviewer.service.base-url", SERVER::baseUrl);
        registry.add("docviewer.external.connect-timeout", () -> "400ms");
        registry.add("docviewer.external.response-timeout", () -> "400ms");
    }

    @AfterAll
    static void stopMock() {
        SERVER.stop();
    }

    @BeforeEach
    void resetMock() {
        SERVER.resetAll();
    }

    @Test
    void mapsSalesDocumentsAndIgnoresASourceField() {
        SERVER.stubFor(get(urlPathEqualTo(SALES_PATH)).willReturn(okJson("""
                {"salesDocuments":[
                  {"documentId":"s-1","title":"Order","documentType":"CONTRACT",
                   "createdAt":"2024-05-01T10:15:30Z","externalReference":"SO-1","source":"SERVICE"},
                  {"documentId":"s-2","title":"Invoice","documentType":"INVOICE",
                   "createdAt":"2024-06-01T00:00:00Z","externalReference":"SO-2"}
                ]}
                """)));

        assertThat(sales.findByVin(VIN)).containsExactly(
                document("s-1", "Order", "CONTRACT", "2024-05-01T10:15:30Z", "SO-1", DocumentSource.SALES),
                document("s-2", "Invoice", "INVOICE", "2024-06-01T00:00:00Z", "SO-2", DocumentSource.SALES));
        SERVER.verify(1, getRequestedFor(urlPathEqualTo(SALES_PATH)));
    }

    @Test
    void mapsServiceRepairOrdersAndIgnoresASourceField() {
        SERVER.stubFor(get(urlPathEqualTo(SERVICE_PATH)).willReturn(okJson("""
                {"repairOrders":[
                  {"orderId":"r-1","description":"Brake service","category":"REPAIR",
                   "openedAt":"2024-05-01T10:15:30Z","documentKey":"RO-1","source":"SALES"},
                  {"orderId":"r-2","description":"Inspection","category":"CHECK",
                   "openedAt":"2024-06-01T00:00:00Z","documentKey":"RO-2"}
                ]}
                """)));

        assertThat(service.findByVin(VIN)).containsExactly(
                document("r-1", "Brake service", "REPAIR", "2024-05-01T10:15:30Z", "RO-1", DocumentSource.SERVICE),
                document("r-2", "Inspection", "CHECK", "2024-06-01T00:00:00Z", "RO-2", DocumentSource.SERVICE));
        SERVER.verify(1, getRequestedFor(urlPathEqualTo(SERVICE_PATH)));
    }

    @Test
    void emptyArraysAreSuccessful() {
        SERVER.stubFor(get(urlPathEqualTo(SALES_PATH)).willReturn(okJson("{\"salesDocuments\":[]}")));
        SERVER.stubFor(get(urlPathEqualTo(SERVICE_PATH)).willReturn(okJson("{\"repairOrders\":[]}")));

        assertThat(sales.findByVin(VIN)).isEmpty();
        assertThat(service.findByVin(VIN)).isEmpty();
    }

    @Test
    void http404And500FailTheSourceOnce() {
        assertHttpFailure(sales, SALES_PATH, 404, "sales returned HTTP 404");
        SERVER.resetAll();
        assertHttpFailure(service, SERVICE_PATH, 500, "service returned HTTP 500");
    }

    @Test
    void malformedJsonAndMissingFieldsFailTheSource() {
        SERVER.stubFor(get(urlPathEqualTo(SALES_PATH)).willReturn(okJson("{")));
        assertThatThrownBy(() -> sales.findByVin(VIN))
                .isInstanceOf(SourceFailureException.class)
                .hasMessage("sales returned a body that cannot be read");

        SERVER.resetAll();
        SERVER.stubFor(get(urlPathEqualTo(SERVICE_PATH)).willReturn(okJson("""
                {"repairOrders":[
                  {"orderId":"r-1","category":"REPAIR","openedAt":"2024-05-01T10:15:30Z","documentKey":"RO-1"},
                  {"orderId":"r-2","description":"Inspection","category":"CHECK",
                   "openedAt":"2024-06-01T00:00:00Z","documentKey":"RO-2"}
                ]}
                """)));
        assertThatThrownBy(() -> service.findByVin(VIN))
                .isInstanceOf(SourceFailureException.class)
                .hasMessage("service returned a document that is missing a required field");
    }

    @Test
    void oversizedAndControlCharacterFieldsFailWithoutEchoingThePayload() {
        String oversized = "T".repeat(Document.MAX_TEXT_LENGTH + 1);
        SERVER.stubFor(get(urlPathEqualTo(SALES_PATH)).willReturn(okJson("""
                {"salesDocuments":[
                  {"documentId":"s-1","title":"%s","documentType":"CONTRACT",
                   "createdAt":"2024-05-01T10:15:30Z","externalReference":"SO-1"}
                ]}
                """.formatted(oversized))));
        assertThatThrownBy(() -> sales.findByVin(VIN))
                .isInstanceOf(SourceFailureException.class)
                .hasMessageNotContaining(oversized);

        SERVER.resetAll();
        SERVER.stubFor(get(urlPathEqualTo(SERVICE_PATH)).willReturn(okJson("""
                {"repairOrders":[
                  {"orderId":"r-1","description":"Brake\\r\\nSet-Cookie: injected","category":"REPAIR",
                   "openedAt":"2024-05-01T10:15:30Z","documentKey":"RO-1"}
                ]}
                """)));
        assertThatThrownBy(() -> service.findByVin(VIN))
                .isInstanceOf(SourceFailureException.class)
                .hasMessageNotContaining("Set-Cookie")
                .hasMessageNotContaining("\r");
    }

    @Test
    void aNullListAndTooManyDocumentsFailTheSource() {
        SERVER.stubFor(get(urlPathEqualTo(SALES_PATH)).willReturn(okJson("{}")));
        assertThatThrownBy(() -> sales.findByVin(VIN))
                .isInstanceOf(SourceFailureException.class)
                .hasMessage("sales returned no document list");

        SERVER.resetAll();
        SERVER.stubFor(get(urlPathEqualTo(SERVICE_PATH)).willReturn(okJson(tooManyRepairOrders())));
        assertThatThrownBy(() -> service.findByVin(VIN))
                .isInstanceOf(SourceFailureException.class)
                .hasMessage("service returned more than 100 documents");
    }

    @Test
    void aResetConnectionIsAFailureAndIsNotRetried() {
        SERVER.stubFor(get(urlPathEqualTo(SALES_PATH))
                .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

        assertThatThrownBy(() -> sales.findByVin(VIN))
                .isInstanceOf(SourceFailureException.class)
                .hasMessage("sales could not be reached");
        SERVER.verify(1, getRequestedFor(urlPathEqualTo(SALES_PATH)));
    }

    @Test
    @Timeout(5)
    void aSlowResponseTimesOutAndIsNotRetried() {
        SERVER.stubFor(get(urlPathEqualTo(SERVICE_PATH))
                .willReturn(okJson("{\"repairOrders\":[]}").withFixedDelay(2_000)));

        assertThatThrownBy(() -> service.findByVin(VIN))
                .isInstanceOf(SourceTimeoutException.class)
                .hasMessage("service timed out");
        SERVER.verify(1, getRequestedFor(urlPathEqualTo(SERVICE_PATH)));
    }

    @Test
    @Timeout(5)
    void aConnectTimeoutIsASourceTimeout() {
        RestClient client = restClientBuilders.getObject()
                .baseUrl("http://192.0.2.1:81")
                .requestFactory(ClientHttpRequestFactoryBuilder.jdk().build(
                        ClientHttpRequestFactorySettings.defaults()
                                .withTimeouts(Duration.ofMillis(400), Duration.ofMillis(400))))
                .build();

        assertThatThrownBy(() -> new SalesDocumentAdapter(client).findByVin(VIN))
                .isInstanceOf(SourceTimeoutException.class)
                .hasMessage("sales timed out");
    }

    private void assertHttpFailure(
            SalesDocumentPort port,
            String path,
            int status,
            String message) {
        SERVER.stubFor(get(urlPathEqualTo(path)).willReturn(status(status)));
        assertThatThrownBy(() -> port.findByVin(VIN))
                .isInstanceOf(SourceFailureException.class)
                .hasMessage(message);
        SERVER.verify(1, getRequestedFor(urlPathEqualTo(path)));
    }

    private void assertHttpFailure(
            ServiceDocumentPort port,
            String path,
            int status,
            String message) {
        SERVER.stubFor(get(urlPathEqualTo(path)).willReturn(status(status)));
        assertThatThrownBy(() -> port.findByVin(VIN))
                .isInstanceOf(SourceFailureException.class)
                .hasMessage(message);
        SERVER.verify(1, getRequestedFor(urlPathEqualTo(path)));
    }

    private static ResponseDefinitionBuilder status(int status) {
        return aResponse().withStatus(status).withBody("{\"detail\":\"hidden\"}");
    }

    private static Document document(
            String id, String name, String type, String createdAt, String reference, DocumentSource source) {
        return new Document(id, name, type, Instant.parse(createdAt), reference, source);
    }

    private static String tooManyRepairOrders() {
        String orders = IntStream.rangeClosed(1, 101)
                .mapToObj(index -> """
                        {"orderId":"r-%d","description":"Job","category":"REPAIR","openedAt":"2024-05-01T10:15:30Z","documentKey":"RO-%d"}
                        """.formatted(index, index))
                .collect(Collectors.joining(","));
        return "{\"repairOrders\":[" + orders + "]}";
    }
}
