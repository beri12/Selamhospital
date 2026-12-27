package health.selam.hms.laboratory.analysers;

import health.selam.hms.laboratory.analysers.AnalyserMessage.Unreadable;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * The two doors analysers knock on: HL7 v2 over MLLP, and ASTM E1394 inside
 * E1381 frames over TCP. Each is closed unless given a port. Neither protocol
 * encrypts or signs in, so the ports belong on the laboratory's own network.
 *
 * <p>A message is acknowledged only once it is committed. An analyser that
 * hears nothing, or a refusal, sends it again, and a repeat is kept once.
 */
@Component
public class AnalyserListener implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(AnalyserListener.class);
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);
    private static final int LARGEST_MESSAGE = 2 * 1024 * 1024;
    private static final int MOST_CONNECTIONS = 64;
    private static final int STX = 0x02;
    private static final int ETX = 0x03;
    private static final int EOT = 0x04;
    private static final int ENQ = 0x05;
    private static final int ACK = 0x06;
    private static final int NAK = 0x15;
    private static final int ETB = 0x17;
    private static final int VT = 0x0B;
    private static final int FS = 0x1C;
    private static final int CR = 0x0D;

    private interface Conversation {
        void hold(String remote, InputStream in, OutputStream out) throws IOException;
    }

    private final AnalyserIntake intake;
    private final Clock clock;
    private final String bind;
    private final int hl7Port;
    private final int astmPort;
    private final Duration idle;
    private final Set<Socket> open = ConcurrentHashMap.newKeySet();
    private final List<ServerSocket> doors = new ArrayList<>();
    private volatile boolean running;
    private volatile int hl7Bound = -1;
    private volatile int astmBound = -1;

    public AnalyserListener(AnalyserIntake intake, Clock clock,
                            @Value("${selam.analysers.bind-address:0.0.0.0}") String bind,
                            @Value("${selam.analysers.hl7-port:-1}") int hl7Port,
                            @Value("${selam.analysers.astm-port:-1}") int astmPort,
                            @Value("${selam.analysers.idle-timeout:10m}") Duration idle) {
        this.intake = intake;
        this.clock = clock;
        this.bind = bind;
        this.hl7Port = hl7Port;
        this.astmPort = astmPort;
        this.idle = idle;
    }

    @Override
    public synchronized void start() {
        running = true;
        hl7Bound = listen("HL7", hl7Port, this::hl7);
        astmBound = listen("ASTM", astmPort, this::astm);
    }

    @Override
    public synchronized void stop() {
        running = false;
        doors.forEach(AnalyserListener::close);
        doors.clear();
        open.forEach(AnalyserListener::close);
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** The port HL7 is heard on, or -1. */
    public int hl7Port() {
        return hl7Bound;
    }

    /** The port ASTM is heard on, or -1. */
    public int astmPort() {
        return astmBound;
    }

    private int listen(String name, int port, Conversation conversation) {
        if (port < 0) {
            return -1;
        }
        try {
            ServerSocket door = new ServerSocket();
            doors.add(door);
            door.bind(new InetSocketAddress(bind, port));
            Thread.ofPlatform().daemon().name("analysers-" + name).start(() -> welcome(name, door, conversation));
            log.info("Listening for {} analysers on {}:{}", name, bind, door.getLocalPort());
            return door.getLocalPort();
        } catch (IOException e) {
            stop();
            throw new UncheckedIOException("Cannot listen for " + name + " analysers on " + bind + ":" + port, e);
        }
    }

    private void welcome(String name, ServerSocket door, Conversation conversation) {
        while (running) {
            Socket socket;
            try {
                socket = door.accept();
            } catch (IOException e) {
                if (running) {
                    log.warn("The {} analyser port failed to accept a connection: {}", name, e.getMessage());
                    pause();
                }
                continue;
            }
            if (open.size() >= MOST_CONNECTIONS) {
                log.warn("Turned away {}: {} analyser connections are already open", socket.getInetAddress(), open.size());
                close(socket);
                continue;
            }
            open.add(socket);
            Thread.ofVirtual().name("analyser-" + name).start(() -> serve(name, socket, conversation));
        }
    }

    private void serve(String name, Socket socket, Conversation conversation) {
        String remote = socket.getInetAddress().getHostAddress();
        try (socket) {
            socket.setSoTimeout((int) idle.toMillis());
            socket.setTcpNoDelay(true);
            conversation.hold(remote, new BufferedInputStream(socket.getInputStream()), socket.getOutputStream());
        } catch (EOFException | SocketTimeoutException e) {
            log.debug("{} analyser at {} went quiet", name, remote);
        } catch (IOException e) {
            if (running) {
                log.info("{} analyser at {} disconnected: {}", name, remote, e.getMessage());
            }
        } finally {
            open.remove(socket);
        }
    }

    // HL7: <VT> message <FS><CR>, answered with an ACK message in the same wrapping.

    private void hl7(String remote, InputStream in, OutputStream out) throws IOException {
        while (true) {
            int b = in.read();
            if (b < 0) {
                return;
            }
            if (b != VT) {
                continue;
            }
            ByteArrayOutputStream message = new ByteArrayOutputStream();
            while ((b = must(in)) != FS) {
                message.write(b);
                limit(message.size());
            }
            byte[] answer = answerHl7(remote, message.toByteArray()).getBytes(StandardCharsets.UTF_8);
            ByteArrayOutputStream wrapped = new ByteArrayOutputStream();
            wrapped.write(VT);
            wrapped.writeBytes(answer);
            wrapped.write(FS);
            wrapped.write(CR);
            out.write(wrapped.toByteArray());
            out.flush();
        }
    }

    private String answerHl7(String remote, byte[] raw) throws IOException {
        String text = AnalyserMessage.decode(raw);
        Hl7Results.Header h;
        try {
            h = Hl7Results.header(text);
        } catch (Unreadable e) {
            // There is no control id to answer to; hanging up is the only reply.
            throw new IOException("sent something that is not HL7: " + e.getMessage());
        }
        String code = "AA";
        String said = null;
        try {
            AnalyserMessage m = Hl7Results.parse(text);
            intake.keep("HL7_V2", remote, raw, m);
        } catch (Unreadable e) {
            code = "AR";
            said = e.getMessage();
            log.warn("Refused an HL7 message from {}: {}", remote, said);
        } catch (RuntimeException e) {
            code = "AE";
            said = "Could not be stored; send it again";
            log.error("An HL7 message from {} could not be stored", remote, e);
        }
        return Hl7Results.acknowledge(h, code, said, UUID.randomUUID().toString().replace("-", "").substring(0, 20),
                STAMP.format(clock.instant()));
    }

    // ASTM: <ENQ>, then frames each answered <ACK> or <NAK>, then <EOT>.
    // Nothing answers the EOT, so the message is committed before its last frame is acknowledged.

    private void astm(String remote, InputStream in, OutputStream out) throws IOException {
        while (true) {
            int b = in.read();
            if (b < 0) {
                return;
            }
            if (b == ENQ) {
                answer(out, ACK);
                astmTransmission(remote, in, out);
            }
        }
    }

    private void astmTransmission(String remote, InputStream in, OutputStream out) throws IOException {
        ByteArrayOutputStream text = new ByteArrayOutputStream();
        int expected = 1;
        int accepted = -1;
        while (true) {
            int b = must(in);
            if (b == EOT) {
                return;
            }
            if (b == ENQ) {
                text.reset();
                expected = 1;
                accepted = -1;
                answer(out, ACK);
                continue;
            }
            if (b != STX) {
                continue;
            }
            ByteArrayOutputStream frame = new ByteArrayOutputStream();
            int sum = 0;
            int end;
            while (true) {
                b = must(in);
                sum += b;
                if (b == ETX || b == ETB) {
                    end = b;
                    break;
                }
                frame.write(b);
                limit(text.size() + frame.size());
            }
            String checksum = "" + (char) must(in) + (char) must(in);
            byte[] body = frame.toByteArray();
            int number = body.length == 0 ? -1 : body[0] - '0';
            if (!checksum.equalsIgnoreCase("%02X".formatted(sum & 0xFF)) || number < 0 || number > 7) {
                answer(out, NAK);
                continue;
            }
            if (number == accepted) {
                answer(out, ACK); // our last ACK was lost, so the frame came again
                continue;
            }
            if (number != expected) {
                answer(out, NAK);
                continue;
            }
            byte[] whole = concat(text.toByteArray(), body);
            if (end == ETX && AstmResults.complete(AnalyserMessage.decode(whole))) {
                if (!keepAstm(remote, whole)) {
                    answer(out, NAK);
                    continue;
                }
                text.reset();
            } else {
                text.write(body, 1, body.length - 1);
            }
            accepted = number;
            expected = (number + 1) % 8;
            answer(out, ACK);
        }
    }

    private boolean keepAstm(String remote, byte[] raw) {
        try {
            AnalyserMessage m = AstmResults.parse(AnalyserMessage.decode(raw));
            intake.keep("ASTM", remote, raw, m);
            return true;
        } catch (Unreadable e) {
            log.warn("Refused an ASTM message from {}: {}", remote, e.getMessage());
        } catch (RuntimeException e) {
            log.error("An ASTM message from {} could not be stored", remote, e);
        }
        return false;
    }

    /** The text so far, and a frame without its number. */
    private static byte[] concat(byte[] text, byte[] frame) {
        byte[] whole = new byte[text.length + frame.length - 1];
        System.arraycopy(text, 0, whole, 0, text.length);
        System.arraycopy(frame, 1, whole, text.length, frame.length - 1);
        return whole;
    }

    private static void answer(OutputStream out, int b) throws IOException {
        out.write(b);
        out.flush();
    }

    private static int must(InputStream in) throws IOException {
        int b = in.read();
        if (b < 0) {
            throw new EOFException();
        }
        return b;
    }

    private static void limit(int size) throws IOException {
        if (size > LARGEST_MESSAGE) {
            throw new IOException("sent a message larger than " + LARGEST_MESSAGE + " bytes");
        }
    }

    private static void close(java.io.Closeable c) {
        try {
            c.close();
        } catch (IOException e) {
            log.debug("Closing failed", e);
        }
    }

    private static void pause() {
        try {
            Thread.sleep(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
