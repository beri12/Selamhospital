package health.selam.hms.bff.client;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;

/**
 * One client per domain service.
 *
 * Timeouts are short on purpose. A mobile screen that waits eight seconds for
 * one of five services has already failed the user, so a slow service is
 * dropped from the response and the screen says which part is missing.
 */
@Configuration
public class DomainClients {

    private WebClient build(String baseUrl, Duration timeout) {
        HttpClient http = HttpClient.create()
                .responseTimeout(timeout)
                .option(io.netty.channel.ChannelOption.CONNECT_TIMEOUT_MILLIS, 2000);
        return WebClient.builder()
                .baseUrl(baseUrl)
                .clientConnector(new ReactorClientHttpConnector(http))
                .build();
    }

    @Bean
    public WebClient patientClient(@Value("${selam.services.patient:http://patient-service:8082}") String url) {
        return build(url, Duration.ofSeconds(3));
    }

    @Bean
    public WebClient appointmentClient(@Value("${selam.services.appointment:http://appointment-service:8083}") String url) {
        return build(url, Duration.ofSeconds(3));
    }

    @Bean
    public WebClient clinicalClient(@Value("${selam.services.clinical:http://clinical-service:8084}") String url) {
        return build(url, Duration.ofSeconds(3));
    }

    @Bean
    public WebClient laboratoryClient(@Value("${selam.services.laboratory:http://laboratory-service:8085}") String url) {
        return build(url, Duration.ofSeconds(3));
    }

    @Bean
    public WebClient billingClient(@Value("${selam.services.billing:http://billing-service:8087}") String url) {
        return build(url, Duration.ofSeconds(3));
    }
}
