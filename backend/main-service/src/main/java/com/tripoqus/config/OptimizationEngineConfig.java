
package com.tripoqus.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;

@Configuration
public class OptimizationEngineConfig {

        @Bean
        public RestClient optimizationRestClient(
                        @Value("${optimization.base-url}") String baseUrl,

                        @Value("${optimization.connect-timeout}") Duration connectTimeout,

                        @Value("${optimization.read-timeout}") Duration readTimeout) {

                return buildClient(
                                baseUrl,
                                connectTimeout,
                                readTimeout);
        }

        @Bean
        public RestClient discoveryRestClient(
                        @Value("${optimization.base-url}") String baseUrl,

                        @Value("${optimization.connect-timeout}") Duration connectTimeout,

                        @Value("${optimization.discovery-read-timeout}") Duration readTimeout) {

                return buildClient(
                                baseUrl,
                                connectTimeout,
                                readTimeout);
        }

        private RestClient buildClient(
                        String baseUrl,
                        Duration connectTimeout,
                        Duration readTimeout) {

                SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();

                requestFactory.setConnectTimeout(connectTimeout);
                requestFactory.setReadTimeout(readTimeout);

                return RestClient.builder()
                                .baseUrl(baseUrl)
                                .requestFactory(requestFactory)
                                .build();
        }

        @Bean
        public RestClient routeRestClient(
                        @Value("${optimization.base-url}") String baseUrl,

                        @Value("${optimization.connect-timeout}") Duration connectTimeout,

                        @Value("${optimization.route-read-timeout}") Duration readTimeout) {

                return buildClient(
                                baseUrl,
                                connectTimeout,
                                readTimeout);
        }
}
