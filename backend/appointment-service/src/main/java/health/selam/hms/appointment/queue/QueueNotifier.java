package health.selam.hms.appointment.queue;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Tells open queue screens that a queue changed, so they read it again. The
 * message carries no patient detail, only which queue changed: a screen that
 * receives it fetches the board through the same authorised API as before.
 *
 * Subscribers are held in this instance's memory. With more than one instance
 * of the service, a screen hears only changes made through the instance it is
 * connected to; it also re-reads the board every thirty seconds, so it is
 * never more than that behind. Fanning out between instances (through Redis or
 * the selam.queue topic) is not built yet.
 */
@Component
public class QueueNotifier {

    private static final Logger log = LoggerFactory.getLogger(QueueNotifier.class);
    private static final Duration LIFETIME = Duration.ofMinutes(30);

    private final Map<String, List<SseEmitter>> subscribers = new ConcurrentHashMap<>();

    public SseEmitter subscribe(UUID facilityId, UUID departmentId) {
        SseEmitter emitter = new SseEmitter(LIFETIME.toMillis());
        String key = key(facilityId, departmentId);
        List<SseEmitter> list = subscribers.computeIfAbsent(key, k -> new CopyOnWriteArrayList<>());
        list.add(emitter);
        Runnable remove = () -> list.remove(emitter);
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(e -> remove.run());
        try {
            emitter.send(SseEmitter.event().name("ready").data("{}", MediaType.APPLICATION_JSON));
        } catch (IOException e) {
            remove.run();
        }
        return emitter;
    }

    /** Sends once the current transaction commits, so a screen never reads a change that was rolled back. */
    public void changed(UUID facilityId, UUID departmentId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send(facilityId, departmentId);
                }
            });
        } else {
            send(facilityId, departmentId);
        }
    }

    /**
     * Proxies close idle connections; a comment every ten seconds keeps them
     * open. The gateway's response timeout is fifteen seconds between reads.
     */
    @Scheduled(fixedDelay = 10_000)
    void heartbeat() {
        subscribers.forEach((key, list) -> list.forEach(e -> {
            try {
                e.send(SseEmitter.event().comment("keep-alive"));
            } catch (IOException | IllegalStateException ex) {
                list.remove(e);
            }
        }));
    }

    int subscriberCount(UUID facilityId, UUID departmentId) {
        return subscribers.getOrDefault(key(facilityId, departmentId), List.of()).size();
    }

    private void send(UUID facilityId, UUID departmentId) {
        List<SseEmitter> list = subscribers.getOrDefault(key(facilityId, departmentId), List.of());
        for (SseEmitter e : list) {
            try {
                e.send(SseEmitter.event().name("queue")
                        .data("{\"departmentId\":\"" + departmentId + "\"}", MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException ex) {
                list.remove(e);
                log.debug("Queue subscriber gone: {}", ex.getMessage());
            }
        }
    }

    private static String key(UUID facilityId, UUID departmentId) {
        return facilityId + "/" + departmentId;
    }
}
