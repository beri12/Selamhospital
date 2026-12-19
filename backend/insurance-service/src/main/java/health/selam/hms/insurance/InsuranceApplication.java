package health.selam.hms.insurance;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = {"health.selam.hms.insurance", "health.selam.hms.common"})
@EntityScan(basePackages = {"health.selam.hms.insurance", "health.selam.hms.common"})
@EnableJpaRepositories(basePackages = {"health.selam.hms.insurance", "health.selam.hms.common"})
@EnableScheduling
public class InsuranceApplication {

    public static void main(String[] args) {
        SpringApplication.run(InsuranceApplication.class, args);
    }
}
