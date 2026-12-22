package com.ahmtcnmn.agent.config;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Manager'a giden HTTPS istemcisi. Manager'ın sertifikası self-signed olduğu için JDK'nın varsayılan
 * truststore'u ona güvenmez; yalnız "manager" SSL bundle'ındaki sertifikaya güvenilir (spring.ssl.bundle.pem.manager).
 * Hostname de doğrulanır: sertifika CN=localhost olduğundan base-url localhost olmalı (ters SSH tüneli zaten öyle).
 */
@Configuration
public class RestClientConfig {

    @Value("${manager.base-url}")
    private String managerBaseUrl;

    @Bean
    public RestClient restClient(SslBundles sslBundles) {
        HttpClient httpClient = HttpClient.newBuilder()
            .sslContext(sslBundles.getBundle("manager").createSslContext())
            .connectTimeout(Duration.ofSeconds(10))
            .build();

        // Okuma zaman aşımı: decision stream long-polling'de Manager isteği en fazla 25 sn bekletir (Madde 16.5).
        // Eskiden sınırsızdı; Manager yanıt vermeden asılı kalırsa görevler sonsuza kadar bekliyordu.
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(40));

        return RestClient.builder()
            .baseUrl(managerBaseUrl)
            .requestFactory(requestFactory)
            .build();
    }
}
