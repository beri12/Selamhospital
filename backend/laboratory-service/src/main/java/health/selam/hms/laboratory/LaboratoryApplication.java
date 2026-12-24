package health.selam.hms.laboratory;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = {"health.selam.hms.laboratory", "health.selam.hms.common"})
@EntityScan(basePackages = {"health.selam.hms.laboratory", "health.selam.hms.common"})
@EnableJpaRepositories(basePackages = {"health.selam.hms.laboratory", "health.selam.hms.common"},
        considerNestedRepositories = true)
@EnableScheduling
public class LaboratoryApplication {

    /** Barcode days and result times read the clock from here, so a test can pin it. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    public static void main(String[] args) {
        SpringApplication.run(LaboratoryApplication.class, args);
    }
}
