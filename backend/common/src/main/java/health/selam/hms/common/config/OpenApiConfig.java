package health.selam.hms.common.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI selamOpenApi(@Value("${spring.application.name:selam-service}") String name) {
        return new OpenAPI().info(new Info()
                .title("Selam HMS, " + name)
                .version("v1")
                .description("Part of the Selam Hospital Management System.")
                .license(new License().name("Proprietary")));
    }
}
