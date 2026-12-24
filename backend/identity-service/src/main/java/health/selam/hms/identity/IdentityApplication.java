package health.selam.hms.identity;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = {"health.selam.hms.identity", "health.selam.hms.common"})
@EntityScan(basePackages = {"health.selam.hms.identity", "health.selam.hms.common"})
@EnableJpaRepositories(basePackages = {"health.selam.hms.identity", "health.selam.hms.common"},
        considerNestedRepositories = true)
@EnableScheduling
public class IdentityApplication {

    public static void main(String[] args) {
        SpringApplication.run(IdentityApplication.class, args);
    }
}
