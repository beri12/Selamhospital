package health.selam.hms.radiology;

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
 * code, patient status, sex and age it would answer for each patient.
 */
final class PatientServiceStub {

    record Answer(int code, String status, String sex, Integer age, String extra) {}

    private final HttpServer server;
    private final Map<UUID, Answer> answers = new ConcurrentHashMap<>();

    PatientServiceStub() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/patients/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            UUID id = UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
            Answer a = answers.getOrDefault(id, new Answer(404, null, null, null, null));
            byte[] body = (a.code() == 200
                    ? "{\"success\":true,\"data\":{\"id\":\"" + id + "\",\"status\":\"" + a.status()
                      + "\",\"sex\":" + (a.sex() == null ? "null" : "\"" + a.sex() + "\"")
                      + ",\"ageYears\":" + a.age() + (a.extra() == null ? "" : "," + a.extra()) + "}}"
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

    UUID patient(String status, String sex, Integer age) {
        UUID id = UUID.randomUUID();
        answers.put(id, new Answer(200, status, sex, age, null));
        return id;
    }

    /** A patient with a name, a date of birth and a record number at the given facility. */
    UUID registered(String first, String last, String sex, String dateOfBirth, UUID facility, String mrn) {
        UUID id = UUID.randomUUID();
        String identifiers = mrn == null ? "[]"
                : "[{\"type\":\"MASTER\",\"value\":\"SLM-1\",\"facilityId\":null},"
                  + "{\"type\":\"MRN\",\"value\":\"" + mrn + "\",\"facilityId\":\"" + facility + "\"}]";
        answers.put(id, new Answer(200, "ACTIVE", sex, 40, "\"firstName\":\"" + first + "\",\"middleName\":null,"
                + "\"lastName\":\"" + last + "\",\"dateOfBirth\":\"" + dateOfBirth + "\",\"identifiers\":"
                + identifiers));
        return id;
    }

    UUID atAnotherBranch() {
        UUID id = UUID.randomUUID();
        answers.put(id, new Answer(403, null, null, null, null));
        return id;
    }
}
