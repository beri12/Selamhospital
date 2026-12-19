package health.selam.hms.bff;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The backend for frontends that the Flutter applications talk to.
 *
 * It owns no data and no clinical rules. Its whole job is to turn the several
 * calls a mobile screen would otherwise make into one, and to trim the payload
 * to what a phone on a ward connection can afford.
 */
@SpringBootApplication(scanBasePackages = {"health.selam.hms.bff", "health.selam.hms.common"})
public class MobileBffApplication {

    public static void main(String[] args) {
        SpringApplication.run(MobileBffApplication.class, args);
    }
}
