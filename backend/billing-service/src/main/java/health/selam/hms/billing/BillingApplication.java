package health.selam.hms.billing;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = {"health.selam.hms.billing", "health.selam.hms.common"})
@EntityScan(basePackages = {"health.selam.hms.billing", "health.selam.hms.common"})
@EnableJpaRepositories(basePackages = {"health.selam.hms.billing", "health.selam.hms.common"})
@EnableScheduling
public class BillingApplication {

    /** Service dates, receipts and shifts read the clock from here, so a test can pin it. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    public static void main(String[] args) {
        SpringApplication.run(BillingApplication.class, args);
    }
}
