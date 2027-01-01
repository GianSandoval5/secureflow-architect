package pe.secureflow;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.*;

class KeycloakSessionsTests {
    private static final String PATH = "/realms/secureflow/account/sessions";
    private static final Jwt TOKEN = Jwt.withTokenValue("test-only")
        .header("typ", "JWT").subject("synthetic").build();
    private final AtomicReference<String> request = new AtomicReference<>();
    private HttpServer server;
    private KeycloakSessions client;

    @BeforeEach void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        client = new KeycloakSessions("http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterEach void stop() {
        server.stop(0);
    }

    private void reply(int status, String json, int delay) {
        server.createContext(PATH, exchange -> {
            try (exchange) {
                request.set(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " "
                    + exchange.getRequestHeaders().getFirst("Authorization"));
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
                var bytes = json.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, bytes.length > 0 ? bytes.length : -1);
                if (bytes.length > 0) exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
    }

    @Test void mapsUserSessionsAndOmitsIpAddresses() {
        reply(200, """
            [{"id":"session-local-01","browser":"Example","started":100,"lastAccess":110,
              "ipAddress":"127.0.0.1","current":true,"clients":[]}]
            """, 0);
        assertThat(client.active(TOKEN)).containsExactly(
            new KeycloakSessions.Entry("session-local-01", 100, 110, "Example"));
        assertThat(request.get()).isEqualTo("GET " + PATH + " Bearer test-only");
    }

    @Test void mapsSecondSessionWithoutCurrentFlag() {
        reply(200, """
            [{"id":"first","started":100,"lastAccess":110,"current":true},
             {"id":"other","started":200,"lastAccess":210}]
            """, 0);
        assertThat(client.active(TOKEN)).extracting(KeycloakSessions.Entry::id)
            .containsExactly("first", "other");
    }

    @Test void closesOnlyRequestedSession() {
        reply(204, "", 0);
        client.terminate(TOKEN, "session-local-02");
        assertThat(request.get()).isEqualTo("DELETE " + PATH + "/session-local-02 Bearer test-only");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "[{}]", "[null]", "[{\"id\":\" \"}]", "not-json"})
    void failsClosedOnInvalidResponse(String body) {
        reply(200, body, 0);
        assertStatus(503, () -> client.active(TOKEN));
    }

    @Test void treatsExpiredLoginAsUnauthorized() {
        reply(401, "{}", 0);
        assertStatus(401, () -> client.active(TOKEN));
    }

    @Test void staleTargetIsNotFound() {
        reply(404, "{}", 0);
        assertStatus(404, () -> client.terminate(TOKEN, "gone"));
    }

    @Test void upstreamOutageDoesNotExposeDetails() {
        reply(500, "provider details", 0);
        assertStatus(503, () -> client.terminate(TOKEN, "session-local-02"));
    }

    @Test void timeoutDoesNotAuthorizeRequests() {
        reply(200, "[]", 4500);
        assertStatus(503, () -> client.active(TOKEN));
    }

    private void assertStatus(int expected, Runnable work) {
        var exception = catchThrowableOfType(ResponseStatusException.class, work::run);
        assertThat(exception.getStatusCode().value()).isEqualTo(expected);
        assertThat(exception.getMessage()).doesNotContain("provider details", "test-only");
    }
}
