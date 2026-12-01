package com.keyloop.operate.docviewer.infrastructure.config;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.ClientHttpRequestFactorySettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.URI;

/**
 * Two independent RestClient beans for the Sales and Service mocks.
 * The JDK request factory applies the connect timeout on {@code HttpClient}
 * and the response timeout through {@code JdkClientHttpRequestFactory#setReadTimeout}.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({
        ExternalApiProperties.class,
        SalesApiProperties.class,
        ServiceApiProperties.class
})
public class ExternalApiConfiguration {

    @Bean(name = "salesRestClient")
    RestClient salesRestClient(
            ObjectProvider<RestClient.Builder> builders,
            SalesApiProperties sales,
            ExternalApiProperties external) {
        return client(builders, sales.baseUrl(), external);
    }

    @Bean(name = "serviceRestClient")
    RestClient serviceRestClient(
            ObjectProvider<RestClient.Builder> builders,
            ServiceApiProperties service,
            ExternalApiProperties external) {
        return client(builders, service.baseUrl(), external);
    }

    static ClientHttpRequestFactory requestFactory(ExternalApiProperties properties) {
        return ClientHttpRequestFactoryBuilder.jdk().build(
                ClientHttpRequestFactorySettings.defaults()
                        .withTimeouts(properties.connectTimeout(), properties.responseTimeout()));
    }

    private static RestClient client(
            ObjectProvider<RestClient.Builder> builders,
            URI baseUrl,
            ExternalApiProperties properties) {
        return builders.getObject()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory(properties))
                .build();
    }
}
