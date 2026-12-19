package health.selam.hms.laboratory;

import org.springframework.boot.SpringApplication;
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

    public static void main(String[] args) {
        SpringApplication.run(LaboratoryApplication.class, args);
    }
}
