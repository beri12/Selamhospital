package health.selam.hms.clinical;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = {"health.selam.hms.clinical", "health.selam.hms.common"})
@EntityScan(basePackages = {"health.selam.hms.clinical", "health.selam.hms.common"})
@EnableJpaRepositories(basePackages = {"health.selam.hms.clinical", "health.selam.hms.common"})
@EnableScheduling
public class ClinicalApplication {

    public static void main(String[] args) {
        SpringApplication.run(ClinicalApplication.class, args);
    }
}
