package health.selam.hms.clinical;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Stands in for the patient service's GET /api/v1/patients/{id}: the status
 * code, patient status and age it would answer for each patient.
 */
final class PatientServiceStub {

    record Answer(int code, String status, Integer age) {}

    private final HttpServer server;
    private final Map<UUID, Answer> answers = new ConcurrentHashMap<>();
    volatile String lastAuthorization;
    volatile boolean down;

    PatientServiceStub() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/patients/", exchange -> {
            lastAuthorization = exchange.getRequestHeaders().getFirst("Authorization");
            if (down) {
                exchange.sendResponseHeaders(502, -1);
                exchange.close();
                return;
            }
            String path = exchange.getRequestURI().getPath();
            UUID id = UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
            Answer a = answers.getOrDefault(id, new Answer(404, null, null));
            byte[] body = (a.code() == 200
                    ? "{\"success\":true,\"data\":{\"id\":\"" + id + "\",\"status\":\"" + a.status()
                      + "\",\"sex\":\"FEMALE\",\"ageYears\":" + a.age() + "}}"
                    : "{\"success\":false}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(a.code(), body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    UUID patient(String status, Integer age) {
        UUID id = UUID.randomUUID();
        answers.put(id, new Answer(200, status, age));
        return id;
    }

    UUID atAnotherBranch() {
        UUID id = UUID.randomUUID();
        answers.put(id, new Answer(403, null, null));
        return id;
    }
}
