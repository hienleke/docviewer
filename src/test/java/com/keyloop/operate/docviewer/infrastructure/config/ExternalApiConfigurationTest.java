package com.keyloop.operate.docviewer.infrastructure.config;

import com.keyloop.operate.docviewer.application.service.SearchDocumentsService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.web.client.RestClientAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriBuilderFactory;

import java.lang.reflect.Field;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ExternalApiConfigurationTest {

    private static final String SALES_URL = "docviewer.sales.base-url=http://sales.test";
    private static final String SERVICE_URL = "docviewer.service.base-url=http://service.test";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(ExternalApiConfiguration.class, RestClientAutoConfiguration.class)
            .withPropertyValues(SALES_URL, SERVICE_URL);

    @Test
    void bindsSeparateBaseUrlsAndApprovedTimeoutDefaults() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(SalesApiProperties.class).baseUrl())
                    .isEqualTo(URI.create("http://sales.test"));
            assertThat(context.getBean(ServiceApiProperties.class).baseUrl())
                    .isEqualTo(URI.create("http://service.test"));
            ExternalApiProperties timeouts = context.getBean(ExternalApiProperties.class);
            assertThat(timeouts.connectTimeout()).isEqualTo(Duration.ofSeconds(1));
            assertThat(timeouts.responseTimeout()).isEqualTo(Duration.ofMillis(1_500));
            Duration budget = timeouts.connectTimeout().plus(timeouts.responseTimeout());
            assertThat(budget).isLessThan(SearchDocumentsService.AGGREGATION_DEADLINE);
            assertThat(SearchDocumentsService.AGGREGATION_DEADLINE.minus(budget))
                    .isGreaterThanOrEqualTo(Duration.ofMillis(500));
        });
    }

    @Test
    void createsIndependentRestClientsWithBothTimeouts() {
        runner.withPropertyValues(
                "docviewer.external.connect-timeout=1500ms",
                "docviewer.external.response-timeout=2500ms"
        ).run(context -> {
            RestClient sales = context.getBean("salesRestClient", RestClient.class);
            RestClient service = context.getBean("serviceRestClient", RestClient.class);
            assertThat(sales).isNotSameAs(service);
            assertThat(expanded(sales, "/vehicles/{vin}/documents"))
                    .isEqualTo(URI.create("http://sales.test/vehicles/VIN/documents"));
            assertThat(expanded(service, "/vehicles/{vin}/repair-orders"))
                    .isEqualTo(URI.create("http://service.test/vehicles/VIN/repair-orders"));
            assertThat(requestFactory(sales)).isNotSameAs(requestFactory(service));
            assertThat(connectTimeout(sales)).isEqualTo(Duration.ofMillis(1500));
            assertThat(connectTimeout(service)).isEqualTo(Duration.ofMillis(1500));
            assertThat(responseTimeout(sales)).isEqualTo(Duration.ofMillis(2500));
            assertThat(responseTimeout(service)).isEqualTo(Duration.ofMillis(2500));
        });
    }

    @Test
    void jdkRequestFactoryAppliesConnectAndResponseTimeouts() {
        ClientHttpRequestFactory factory = ExternalApiConfiguration.requestFactory(
                new ExternalApiProperties(Duration.ofSeconds(1), Duration.ofSeconds(2)));
        assertThat(factory).isInstanceOf(JdkClientHttpRequestFactory.class);
        assertThat(httpClient(factory).connectTimeout()).contains(Duration.ofSeconds(1));
        assertThat(readTimeout(factory)).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void missingSalesBaseUrlFailsStartup() {
        new ApplicationContextRunner()
                .withUserConfiguration(ExternalApiConfiguration.class, RestClientAutoConfiguration.class)
                .withPropertyValues(SERVICE_URL)
                .run(context -> assertThat(failureText(context.getStartupFailure()))
                        .contains("docviewer.sales.base-url"));
    }

    @Test
    void missingServiceBaseUrlFailsStartup() {
        new ApplicationContextRunner()
                .withUserConfiguration(ExternalApiConfiguration.class, RestClientAutoConfiguration.class)
                .withPropertyValues(SALES_URL)
                .run(context -> assertThat(failureText(context.getStartupFailure()))
                        .contains("docviewer.service.base-url"));
    }

    @Test
    void rejectsANonHttpBaseUrlAndANonPositiveTimeout() {
        runner.withPropertyValues("docviewer.sales.base-url=ftp://sales.test").run(context ->
                assertThat(failureText(context.getStartupFailure())).contains("docviewer.sales.base-url"));
        runner.withPropertyValues("docviewer.external.connect-timeout=0s").run(context ->
                assertThat(failureText(context.getStartupFailure())).contains("docviewer.external.connect-timeout"));
        runner.withPropertyValues("docviewer.external.response-timeout=-1s").run(context ->
                assertThat(failureText(context.getStartupFailure())).contains("docviewer.external.response-timeout"));
    }

    private static URI expanded(RestClient restClient, String path) {
        UriBuilderFactory factory = (UriBuilderFactory) field(restClient, "uriBuilderFactory");
        return factory.expand(path, Map.of("vin", "VIN"));
    }

    private static ClientHttpRequestFactory requestFactory(RestClient restClient) {
        return (ClientHttpRequestFactory) field(restClient, "clientRequestFactory");
    }

    private static Duration connectTimeout(RestClient restClient) {
        return httpClient(requestFactory(restClient)).connectTimeout().orElseThrow();
    }

    private static Duration responseTimeout(RestClient restClient) {
        return readTimeout(requestFactory(restClient));
    }

    private static HttpClient httpClient(ClientHttpRequestFactory factory) {
        return (HttpClient) field(factory, "httpClient");
    }

    private static Duration readTimeout(ClientHttpRequestFactory factory) {
        return (Duration) field(factory, "readTimeout");
    }

    private static Object field(Object target, String name) {
        Class<?> type = target.getClass();
        while (type != null) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException exception) {
                type = type.getSuperclass();
            } catch (IllegalAccessException exception) {
                throw new IllegalStateException(exception);
            }
        }
        throw new IllegalStateException("missing field " + name + " on " + target.getClass().getName());
    }

    private static String failureText(Throwable failure) {
        StringBuilder text = new StringBuilder();
        Throwable current = failure;
        while (current != null) {
            if (current.getMessage() != null) {
                text.append(current.getMessage()).append('\n');
            }
            current = current.getCause();
        }
        return text.toString();
    }
}
