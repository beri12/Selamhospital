package health.selam.hms.laboratory.service;

import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

/**
 * Sample barcodes. The date is in the barcode so that a tube found on a bench
 * can be dated without a lookup, and a check digit catches a mistyped number
 * when the scanner fails and a technician enters it by hand.
 */
@Component
public class BarcodeGenerator {

    private final AtomicLong counter = new AtomicLong(System.currentTimeMillis() % 100000);

    public String next(String facilityPrefix) {
        LocalDate today = LocalDate.now();
        long sequence = counter.incrementAndGet() % 100000;
        String body = "%s%02d%02d%05d".formatted(
                facilityPrefix, today.getMonthValue(), today.getDayOfMonth(), sequence);
        return body + checkDigit(body);
    }

    /** Modulo 10 weighted check digit, the same scheme used by the label printer. */
    static int checkDigit(String body) {
        int sum = 0;
        boolean doubling = true;
        for (int i = body.length() - 1; i >= 0; i--) {
            char c = body.charAt(i);
            int value = Character.isDigit(c) ? c - '0' : (c - 'A' + 10) % 10;
            if (doubling) {
                value *= 2;
                if (value > 9) {
                    value -= 9;
                }
            }
            sum += value;
            doubling = !doubling;
        }
        return (10 - (sum % 10)) % 10;
    }

    public static boolean isValid(String barcode) {
        if (barcode == null || barcode.length() < 2) {
            return false;
        }
        String body = barcode.substring(0, barcode.length() - 1);
        char last = barcode.charAt(barcode.length() - 1);
        return Character.isDigit(last) && checkDigit(body) == (last - '0');
    }
}
