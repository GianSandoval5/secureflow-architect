package pe.secureflow;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class VaultTests {
    @TempDir Path dir;
    private HttpServer server;
    private Path login;
    private VaultClient vault;
    private String data = """
        {"data":{"username":"sf_runtime","password":"first"}}
        """;
    private String auth = """
        {"auth":{"client_token":"one-use"}}
        """;
    private final Clock clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);

    @BeforeEach void start() throws Exception {
        login = Files.writeString(dir.resolve("identity"), "valid");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/auth/approle/login", exchange -> {
            boolean ok = exchange.getRequestMethod().equals("POST") &&
                new String(exchange.getRequestBody().readAllBytes()).equals("valid");
            byte[] body = (ok ? auth : "private upstream details").getBytes();
            exchange.sendResponseHeaders(ok ? 200 : 403, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/v1/database/static-creds/secureflow", exchange -> {
            boolean ok = exchange.getRequestMethod().equals("GET")
                && "one-use".equals(exchange.getRequestHeaders().getFirst("X-Vault-Token"));
            byte[] body = data.getBytes();
            exchange.sendResponseHeaders(ok ? 200 : 403, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        vault = new VaultClient(URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
            login.toString(), new ObjectMapper());
    }

    @AfterEach void stop() {
        server.stop(0);
    }

    private VaultPool pool(VaultClient client) {
        return new VaultPool(client, clock, "jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
    }

    @Test void bootstrapRequiresVaultAndRereadsIdentity() throws Exception {
        Files.writeString(login, "rejected");
        assertThatThrownBy(() -> pool(vault).dataSource()).isInstanceOf(IllegalStateException.class)
            .hasMessage("Vault credential unavailable").hasNoCause();
        Files.writeString(login, "valid");
        assertThat(vault.password()).isEqualTo("first");
        Files.delete(login);
        assertThatThrownBy(vault::password).isInstanceOf(IllegalStateException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"auth\":{\"client_token\":\" \"}}", "not-json"})
    void refusesInvalidLogin(String response) {
        auth = response;
        assertThatThrownBy(vault::password).hasMessage("Vault credential unavailable").hasNoCause();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "not-json",
        "{\"data\":{\"username\":\"admin\",\"password\":\"secret\"}}",
        "{\"data\":{\"username\":\"sf_runtime\",\"password\":\" \"}}"})
    void refusesWrongUserAndMalformedCredentials(String response) {
        data = response;
        assertThatThrownBy(vault::password).hasMessage("Vault credential unavailable").hasNoCause();
    }

    @Test void keepsOpenTransactionsAndUsesNewPasswordForFreshConnections() throws Exception {
        VaultClient client = mock(VaultClient.class);
        when(client.password()).thenReturn("first", "first", "wrong", "next", "next");
        VaultPool rotation = pool(client);
        try (var source = rotation.dataSource(); var held = source.getConnection()) {
            rotation.refresh();
            assertThat(rotation.status()).isEqualTo(new VaultPool.Status(true, Instant.EPOCH, 0));
            rotation.refresh();
            assertThat(rotation.status().healthy()).isFalse();
            assertThat(source.getPassword()).isEqualTo("first");
            try (var change = held.createStatement()) {
                change.execute("ALTER USER sf_runtime SET PASSWORD 'next'");
            }
            rotation.refresh();
            assertThat(held.isValid(1)).isTrue();
            try (var fresh = source.getConnection()) {
                assertThat(fresh.isValid(1)).isTrue();
            }
            rotation.refresh();
            assertThat(source.getPassword()).isEqualTo("next");
            assertThat(rotation.status()).isEqualTo(new VaultPool.Status(true, Instant.EPOCH, 1));
        }
    }

    @Test void outagePreservesLastWorkingPool() throws Exception {
        VaultPool rotation = pool(vault);
        try (var source = rotation.dataSource()) {
            server.stop(0);
            rotation.refresh();
            rotation.refresh();
            assertThat(rotation.status()).isEqualTo(new VaultPool.Status(false, Instant.EPOCH, 0));
            try (var db = source.getConnection()) {
                assertThat(db.isValid(1)).isTrue();
            }
        }
    }
}
