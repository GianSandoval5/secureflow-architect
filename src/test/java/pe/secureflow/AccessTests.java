package pe.secureflow;

import tools.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.mockito.ArgumentCaptor;
import java.nio.charset.StandardCharsets;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.kafka.core.KafkaTemplate;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
    "secureflow.identity.origin=https://sso.example.org", "secureflow.vault.enabled=false", "spring.sql.init.mode=always",
    "spring.datasource.url=jdbc:h2:mem:access;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa","spring.datasource.password=", "secureflow.events.enabled=false"
})
@AutoConfigureMockMvc
class AccessTests {
    @Test
    void browserGetsOnlyThePublicOrigin() throws Exception {
        mvc.perform(get("/auth/config")).andExpect(status().isOk())
            .andExpect(content().string("{\"keycloak\":\"https://sso.example.org\"}"))
            .andExpect(header().string("Content-Security-Policy",
                org.hamcrest.Matchers.containsString("connect-src 'self' https://sso.example.org;")));
        assertThat(new IdentityConfig("http://localhost:8180").origin()).isEqualTo("http://localhost:8180");
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://sso.example.org", "https://sso.example.org/path", "https://x@y",
        "https://sso.example.org?x=1", "https://sso.example.org#x", "https://sso.example.org; *", "https://"})
    void rejectInvalidOrigins(String origin) {
        assertThatThrownBy(() -> new IdentityConfig(origin)).isInstanceOf(IllegalArgumentException.class);
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired AuditTracing tracing;
    @Autowired OperationsMetrics operations;
    @Autowired io.micrometer.core.instrument.MeterRegistry meters;
    @Autowired AuditOutbox outbox;
    @Autowired AuditProjection projection;
    @MockitoBean StringRedisTemplate redis;
    @SuppressWarnings("unchecked")
    final ValueOperations<String,String> values = mock(ValueOperations.class);
    @SuppressWarnings("unchecked")
    final KafkaTemplate<String,String> kafka = mock(KafkaTemplate.class);
    private static final String EVENTS = "/api/security/events";
    @MockitoBean VaultPool vault;
    @MockitoBean Clock clock;
    @MockitoBean KeycloakSessions sessions;
    private static final String CURRENT = "test-session";
    private static final String OTHER = "second-session";
    private static final String SESSIONS = "/api/security/sessions";
    private static final String POLICY = "/api/security/policy";
    private static final String SUMMARY = "/api/security/summary";
    private static final KeycloakSessions.Entry SELF =
        new KeycloakSessions.Entry(CURRENT, 100, 110, "Chrome");
    private static final KeycloakSessions.Entry SECOND =
        new KeycloakSessions.Entry(OTHER, 200, 210, "Safari");

    private static final Instant NOW = Instant.parse("2026-05-09T13:00:00Z");
    private static final String REQUEST = "/api/requests";
    private static final String REPORT = "/api/reconciliation";
    private static final String AUDIT = "/api/audit";
    private static final String FORM = "{\"purpose\":\"Revisión de cierre\",\"minutes\":15}";

    private static Jwt.Builder claims(Jwt.Builder jwt, String sub, String... roles) {
        return jwt.claim("sid", CURRENT).subject(sub).claim("preferred_username", sub).claim("roles", List.of(roles))
            .claim("azp", "secureflow-web").expiresAt(Instant.now().plusSeconds(180));
    }

    private static RequestPostProcessor user(String sub, String... roles) {
        return jwt().jwt(j -> claims(j, sub, roles));
    }

    final RequestPostProcessor ana = user("ana", "sf-analyst", "sf-piura");
    final RequestPostProcessor bruno = user("bruno", "sf-reviewer", "sf-piura");
    final RequestPostProcessor carla = user("carla", "sf-auditor", "sf-piura");
    final RequestPostProcessor diego = user("diego", "sf-analyst", "sf-lima");

    @BeforeEach void reset() {
        db.update("DELETE FROM site_policy");
        db.update("INSERT INTO site_policy VALUES ('piura', FALSE, 60), ('lima', FALSE, 60)");
        db.update("DELETE FROM audit_totals");
        when(redis.opsForValue()).thenReturn(values);
        db.update("DELETE FROM audit_event");
        db.update("DELETE FROM access_request");
        when(clock.instant()).thenReturn(NOW);
        when(sessions.active(any())).thenReturn(List.of(SELF));
    }

    @Test void credentialStatusIsAuditorOnlyAndContainsNoSecrets() throws Exception {
        String path = "/api/security/credentials";
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).with(ana)).andExpect(status().isForbidden());
        mvc.perform(get(path).with(bruno)).andExpect(status().isForbidden());
        when(vault.status()).thenReturn(new VaultPool.Status(false, NOW, 2));
        var response = mvc.perform(get(path).with(carla)).andExpect(status().isOk())
            .andReturn().getResponse();
        assertThat(json.readTree(response.getContentAsByteArray())).isEqualTo(json.readTree("""
            {"healthy":false,"lastCheck":"2026-05-09T13:00:00Z","rotations":2}
            """));
    }

    private long create() throws Exception {
        var response = mvc.perform(post(REQUEST).with(ana).contentType("application/json").content(FORM))
            .andExpect(status().isCreated()).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray()).get("id").longValue();
    }

    private String decide(long id, String action) {
        return REQUEST + "/" + id + "/" + action;
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/me", REQUEST, AUDIT, REPORT, SESSIONS, SUMMARY, EVENTS, POLICY})
    void anonymousRejected(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
    }

    @Test void missingOrAmbiguousRoleOrSiteRejected() throws Exception {
        for (var principal : List.of(user("ana","sf-analyst"), user("ana","sf-piura"),
                user("ana","sf-piura","sf-lima","sf-analyst"),
                user("ana","sf-piura","sf-reviewer","sf-analyst"))) {
            mvc.perform(get("/api/me").with(principal)).andExpect(status().isForbidden());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"sub", "preferred_username", "roles", "exp", "azp"})
    void missingIdentityClaimIsForbidden(String key) {
        Jwt token = claims(Jwt.withTokenValue("fixture").header("alg", "none"),
            "ana", "sf-analyst", "sf-piura").claims(map -> map.remove(key)).build();
        assertThatThrownBy(() -> Actor.from(token))
            .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                failure -> assertThat(failure.getStatusCode().value()).isEqualTo(403));
    }

    @Test void wrongClientRejected() throws Exception {
        mvc.perform(get("/api/me").with(jwt().jwt(j -> claims(j, "ana","sf-analyst","sf-piura")
            .claim("azp","other-client")))).andExpect(status().isForbidden());
    }

    @Test void rolesAreSeparated() throws Exception {
        long id = create();
        for (var principal : List.of(bruno,carla)) {
            mvc.perform(post(REQUEST).with(principal).contentType("application/json").content(FORM))
                .andExpect(status().isForbidden());
            mvc.perform(get(REPORT).with(principal)).andExpect(status().isForbidden());
        }
        for (var principal : List.of(ana,carla)) {
            mvc.perform(post(decide(id,"APPROVE")).with(principal)).andExpect(status().isForbidden());
        }
        for (var principal : List.of(ana,bruno)) {
            mvc.perform(get(AUDIT).with(principal)).andExpect(status().isForbidden());
        }
    }

    @Test void filteredListsAndDecisions() throws Exception {
        long id = create();
        for (var principal : List.of(diego,user("otra","sf-analyst","sf-piura"))) {
            mvc.perform(get(REQUEST).with(principal)).andExpect(jsonPath("$.length()").value(0));
        }
        for (var principal : List.of(user("ana","sf-reviewer","sf-piura"),user("luz","sf-reviewer","sf-lima"))) {
            mvc.perform(post(decide(id,"APPROVE")).with(principal)).andExpect(status().isNotFound());
        }
        mvc.perform(get(AUDIT).with(user("lucia","sf-auditor","sf-lima")))
            .andExpect(jsonPath("$.length()").value(0));
    }

    @ParameterizedTest
    @ValueSource(strings={"{}", "{\"purpose\":\"         \",\"minutes\":15}",
        "{\"purpose\":\"Validar el cierre\",\"minutes\":16}",
        "{\"purpose\":\"Validar el cierre\",\"minutes\":30,\"site\":\"lima\"}"})
    void invalidForm(String input) throws Exception {
        mvc.perform(post(REQUEST).with(ana).contentType("application/json").content(input))
            .andExpect(status().isBadRequest());
    }

    @Test void policyUsesAuthenticatedSiteAndSessionCount() throws Exception {
        db.update("UPDATE site_policy SET suspended=true WHERE site='lima'");
        when(sessions.active(any())).thenReturn(List.of(SELF, SECOND));
        mvc.perform(get(POLICY + "?site=lima&sessionCount=1").with(ana))
            .andExpect(status().isOk()).andExpect(jsonPath("$.site").value("piura"))
            .andExpect(jsonPath("$.activeSessions").value(2))
            .andExpect(jsonPath("$.restriction").value("MULTIPLE_SESSIONS"))
            .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(OTHER))));
    }

    @Test void suspendedSiteDoesNotAffectOtherBranches() throws Exception {
        db.update("UPDATE site_policy SET suspended=true WHERE site='piura'");
        mvc.perform(post(REQUEST).with(ana).contentType("application/json").content(FORM))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("SITE_SUSPENDED"));
        mvc.perform(get(REQUEST).with(ana)).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get(AUDIT).with(carla)).andExpect(jsonPath("$[0].action").value("REQUEST_BLOCKED"));
        mvc.perform(post(REQUEST).with(diego).contentType("application/json").content(FORM))
            .andExpect(status().isCreated());
    }

    @Test void absentPolicyDeniesAccessButAllowsRejection() throws Exception {
        long id = create();
        db.update("DELETE FROM site_policy WHERE site='piura'");
        mvc.perform(get(POLICY).with(bruno)).andExpect(jsonPath("$.maxMinutes").value(0));
        mvc.perform(post(decide(id,"APPROVE")).with(bruno)).andExpect(status().isForbidden())
            .andExpect(header().string("X-Policy-Reason","NO_POLICY"));
        mvc.perform(get(AUDIT).with(carla)).andExpect(jsonPath("$[0].action").value("APPROVAL_BLOCKED"))
            .andExpect(jsonPath("$[0].policyReason").value("NO_POLICY"));
        mvc.perform(post(decide(id,"DENY")).with(bruno)).andExpect(status().isNoContent());
    }

    @Test void secondSessionBlocksExistingGrantAndLeavesTrace() throws Exception {
        long id = create();
        mvc.perform(post(decide(id,"APPROVE")).with(bruno)).andExpect(status().isNoContent());
        when(sessions.active(any())).thenReturn(List.of(SELF, SECOND));
        mvc.perform(get(REPORT).with(ana)).andExpect(status().isForbidden())
            .andExpect(jsonPath("$.reason").value("MULTIPLE_SESSIONS")).andExpect(jsonPath("$.batch").doesNotExist());
        mvc.perform(get(AUDIT).with(carla)).andExpect(jsonPath("$[0].action").value("BLOCKED"))
            .andExpect(jsonPath("$[0].requestId").value(id))
            .andExpect(jsonPath("$[0].policyReason").value("MULTIPLE_SESSIONS"));
        mvc.perform(delete(SESSIONS + "/" + OTHER).with(ana)).andExpect(status().isNoContent());
        when(sessions.active(any())).thenReturn(List.of(SELF));
        mvc.perform(get(REPORT).with(ana)).andExpect(status().isOk());
    }

    @Test void reviewerNeedsOneSessionToApproveButCanRevokeDuringSuspension() throws Exception {
        long id = create();
        when(sessions.active(any())).thenReturn(List.of(SELF, SECOND));
        mvc.perform(post(decide(id,"APPROVE")).with(bruno)).andExpect(status().isForbidden());
        when(sessions.active(any())).thenReturn(List.of(SELF));
        mvc.perform(post(decide(id,"APPROVE")).with(bruno)).andExpect(status().isNoContent());
        db.update("UPDATE site_policy SET suspended=true");
        mvc.perform(get(REPORT).with(ana)).andExpect(status().isForbidden());
        when(sessions.active(any())).thenReturn(List.of(SELF, SECOND));
        mvc.perform(post(decide(id,"REVOKE")).with(bruno)).andExpect(status().isNoContent());
        db.update("UPDATE site_policy SET suspended=false");
        when(sessions.active(any())).thenReturn(List.of(SELF));
        mvc.perform(get(REPORT).with(ana)).andExpect(status().isForbidden());
    }

    @Test void durationLimitIsReevaluatedOnEachOperation() throws Exception {
        String hour = FORM.replace("15","60");
        db.update("UPDATE site_policy SET max_minutes=30");
        mvc.perform(post(REQUEST).with(ana).contentType("application/json").content(hour))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("DURATION_LIMIT"));
        db.update("UPDATE site_policy SET max_minutes=60");
        String body = mvc.perform(post(REQUEST).with(ana).contentType("application/json").content(hour))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long id = json.readTree(body).get("id").longValue();
        db.update("UPDATE site_policy SET max_minutes=30");
        mvc.perform(post(decide(id,"APPROVE")).with(bruno)).andExpect(status().isForbidden());
        db.update("UPDATE site_policy SET max_minutes=60");
        mvc.perform(post(decide(id,"APPROVE")).with(bruno)).andExpect(status().isNoContent());
        mvc.perform(get(REPORT).with(ana)).andExpect(status().isOk());
        db.update("UPDATE site_policy SET max_minutes=15");
        mvc.perform(get(REPORT).with(ana)).andExpect(status().isForbidden())
            .andExpect(jsonPath("$.reason").value("DURATION_LIMIT"));
    }

    @Test void onlyOneOpenRequest() throws Exception {
        long id = create();
        mvc.perform(post(REQUEST).with(ana).contentType("application/json").content(FORM))
            .andExpect(status().isConflict());
        mvc.perform(post(decide(id,"DENY")).with(bruno)).andExpect(status().isNoContent());
        mvc.perform(post(decide(id,"APPROVE")).with(bruno)).andExpect(status().isConflict());
        assertThat(create()).isGreaterThan(id);
    }

    @Test void expiresAtDeadlineAndCanRequestAgain() throws Exception {
        long id = create();
        mvc.perform(post(decide(id,"APPROVE")).with(bruno)).andExpect(status().isNoContent());
        when(clock.instant()).thenReturn(NOW.plusSeconds(899));
        mvc.perform(get(REPORT).with(ana)).andExpect(status().isOk());
        when(clock.instant()).thenReturn(NOW.plusSeconds(900));
        mvc.perform(get(REPORT).with(ana)).andExpect(status().isForbidden());
        mvc.perform(get(REQUEST).with(ana)).andExpect(jsonPath("$[0].state").value("EXPIRED"));
        mvc.perform(post(decide(id,"REVOKE")).with(bruno)).andExpect(status().isConflict());
        assertThat(create()).isGreaterThan(id);
    }

    @Test void revocationAndAudit() throws Exception {
        long id = create();
        mvc.perform(get(REPORT).with(ana)).andExpect(status().isForbidden());
        mvc.perform(post(decide(id,"APPROVE")).with(bruno)).andExpect(status().isNoContent());
        mvc.perform(get(REPORT).with(ana)).andExpect(jsonPath("$.batch").value("SF-2048"));
        mvc.perform(get(REPORT).with(diego)).andExpect(status().isForbidden());
        mvc.perform(post(decide(id,"REVOKE")).with(bruno)).andExpect(status().isNoContent());
        mvc.perform(get(REPORT).with(ana)).andExpect(status().isForbidden());
        mvc.perform(get(AUDIT).with(carla)).andExpect(jsonPath("$.length()").value(6))
            .andExpect(jsonPath("$[0].action").value("BLOCKED"))
            .andExpect(jsonPath("$[1].action").value("REVOKED"))
            .andExpect(jsonPath("$[2].action").value("ACCESSED"))
            .andExpect(jsonPath("$[3].action").value("APPROVED"))
            .andExpect(jsonPath("$[4].action").value("BLOCKED"))
            .andExpect(jsonPath("$[5].action").value("REQUESTED"));
    }

    @Test void concurrentDecisionsHaveOneWinner() throws Exception {
        long id = create();
        try (var executor = Executors.newFixedThreadPool(2)) {
            var calls = Stream.of("APPROVE","DENY").map(action -> executor.submit(() ->
                mvc.perform(post(decide(id,action)).with(user("bruno","sf-reviewer","sf-piura")))
                   .andReturn().getResponse().getStatus())).toList();
            assertThat(List.of(calls.getFirst().get(), calls.getLast().get())).containsExactlyInAnyOrder(204,409);
            assertThat(db.queryForObject("SELECT count(*) FROM audit_event",Integer.class)).isEqualTo(2);
        }
    }

    @Test void ownSessionIsMarkedAndCannotBeClosedRemotely() throws Exception {
        when(sessions.active(any())).thenReturn(List.of(SELF, SECOND));
        mvc.perform(get(SESSIONS).with(ana)).andExpect(status().isOk())
            .andExpect(jsonPath("$[0].current").value(true))
            .andExpect(jsonPath("$[1].current").value(false))
            .andExpect(jsonPath("$[0].browser").value("Chrome"));
        mvc.perform(delete(SESSIONS + "/" + CURRENT).with(ana)).andExpect(status().isConflict());
        mvc.perform(delete(SESSIONS + "/" + UUID.randomUUID()).with(ana)).andExpect(status().isNotFound());
        verify(sessions, never()).terminate(any(), any());
    }

    @Test void remoteClosureRecordedWithoutSessionIdentifier() throws Exception {
        when(sessions.active(any())).thenReturn(List.of(SELF, SECOND));
        mvc.perform(delete(SESSIONS + "/" + OTHER).with(ana)).andExpect(status().isNoContent());
        verify(sessions).terminate(any(), eq(OTHER));
        mvc.perform(get(AUDIT).with(carla)).andExpect(jsonPath("$[0].action").value("REMOTE_LOGOUT"))
            .andExpect(jsonPath("$[0].actor").value("ana"));
        mvc.perform(get(SUMMARY).with(carla)).andExpect(jsonPath("$.closures").value(1));
    }

    @Test void staleSessionIsRejectedBeforeAction() throws Exception {
        when(sessions.active(any())).thenReturn(List.of(SECOND));
        mvc.perform(get(REPORT).with(ana)).andExpect(status().isUnauthorized());
        mvc.perform(get(AUDIT).with(carla)).andExpect(status().isUnauthorized());
        mvc.perform(get(SESSIONS).with(ana)).andExpect(status().isUnauthorized());
        assertThat(db.queryForObject("SELECT count(*) FROM audit_event", Integer.class)).isZero();
    }

    @Test void onlyAuditorMaySeeDashboard() throws Exception {
        for (var principal : List.of(ana,bruno)) {
            mvc.perform(get(SUMMARY).with(principal)).andExpect(status().isForbidden());
        }
    }

    @Test void rollingAlertsExpireAndAreScopedBySiteAndUser() throws Exception {
        for (var principal : List.of(ana,ana,diego,diego,diego,user("sol","sf-analyst","sf-piura"))) {
            mvc.perform(get(REPORT).with(principal)).andExpect(status().isForbidden());
        }
        mvc.perform(get(SUMMARY).with(carla)).andExpect(jsonPath("$.alerts.length()").value(0))
            .andExpect(jsonPath("$.blocked").value(3));
        mvc.perform(get(REPORT).with(ana)).andExpect(status().isForbidden());
        when(clock.instant()).thenReturn(NOW.plusSeconds(299));
        mvc.perform(get(SUMMARY).with(carla)).andExpect(jsonPath("$.alerts.length()").value(1))
            .andExpect(jsonPath("$.alerts[0].actor").value("ana"))
            .andExpect(jsonPath("$.alerts[0].attempts").value(3));
        when(clock.instant()).thenReturn(NOW.plusSeconds(300));
        mvc.perform(get(SUMMARY).with(carla)).andExpect(jsonPath("$.alerts.length()").value(0))
            .andExpect(jsonPath("$.blocked").value(4));
        when(clock.instant()).thenReturn(NOW.plusSeconds(86400));
        mvc.perform(get(SUMMARY).with(carla)).andExpect(jsonPath("$.blocked").value(0));
    }
    private AuditStream stream() {
        return new AuditStream(kafka, outbox, projection, tracing);
    }

    private long event() {
        return db.queryForObject("SELECT max(id) FROM audit_event", Long.class);
    }

    private ConsumerRecord<String,String> record(String site, String value) {
        return new ConsumerRecord<>(AuditStream.TOPIC, 0, 0L, site, value);
    }

    @Test void onlyAuditorCanSeeEventTotals() throws Exception {
        for (var principal : List.of(ana,bruno)) {
            mvc.perform(get(EVENTS).with(principal)).andExpect(status().isForbidden());
        }
        verifyNoInteractions(values);
    }

    @Test void operationsAreInternal() throws Exception {
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/prometheus").with(carla)).andExpect(status().isForbidden());
        mvc.perform(get("/actuator/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
    }

    @Test void gaugesReflectCommittedAuditOnly() throws Exception {
        when(vault.status()).thenReturn(new VaultPool.Status(true, NOW, 3));
        create();
        operations.refresh();
        assertThat(meters.get("secureflow.audit.pending").gauge().value()).isEqualTo(1);
        assertThat(meters.get("secureflow.vault.healthy").gauge().value()).isEqualTo(1);
        assertThat(meters.get("secureflow.vault.rotations").gauge().value()).isEqualTo(3);
        projection.apply("piura", event());
        projection.apply("piura", event());
        operations.refresh();
        assertThat(meters.get("secureflow.audit.pending").gauge().value()).isZero();
        assertThat(meters.get("secureflow.audit.processed").gauge().value()).isEqualTo(1);
        assertThat(meters.get("secureflow.audit.duplicates").gauge().value()).isEqualTo(1);
    }

    @Test void apiGeneratesItsOwnTraceAndNeverReturnsContextInAudit() throws Exception {
        String foreign = "00-12345678901234567890123456789012-1234567890123456-01";
        var response = mvc.perform(get(REPORT).header("traceparent", foreign).with(ana))
            .andExpect(status().isForbidden()).andReturn().getResponse();
        String trace = response.getHeader("X-Trace-Id");
        assertThat(trace).matches("[a-f0-9]{32}").isNotEqualTo(foreign.substring(3, 35));
        assertThat(outbox.ready().getFirst().parent()).startsWith("00-" + trace + "-");
        mvc.perform(get(AUDIT).with(carla)).andExpect(jsonPath("$[0].traceparent").doesNotExist());
    }

    @Test void acknowledgedDeliveryRetriesUntilProjected() throws Exception {
        create();
        var id = event();
        String parent = outbox.ready().getFirst().parent();
        when(kafka.send(any(ProducerRecord.class)))
            .thenReturn(CompletableFuture.completedFuture(null));
        stream().publish();
        var capture = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafka).send(capture.capture());
        var sent = capture.getValue();
        assertThat(sent.topic()).isEqualTo(AuditStream.TOPIC);
        assertThat(sent.key()).isEqualTo("piura");
        assertThat(sent.value()).isEqualTo(Long.toString(id));
        String context = new String(sent.headers().lastHeader("traceparent").value(), StandardCharsets.US_ASCII);
        assertThat(context).startsWith(parent.substring(0, 36)).isNotEqualTo(parent);
        assertThat(outbox.ready()).isEmpty();
        when(clock.instant()).thenReturn(NOW.plusSeconds(119));
        assertThat(outbox.claim(id)).isFalse();
        when(clock.instant()).thenReturn(NOW.plusSeconds(120));
        assertThat(outbox.ready()).containsExactly(new AuditOutbox.Ticket(id,"piura",parent));
        stream().consume(record("piura",Long.toString(id)));
        assertThat(outbox.claim(id)).isFalse();
        assertThat(outbox.ready()).isEmpty();
    }

    @Test void failedProducerLeavesOriginalEventForRetry() throws Exception {
        create();
        var id = event();
        when(kafka.send(any(ProducerRecord.class)))
            .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("offline")));
        stream().publish();
        assertThat(outbox.claim(id)).isFalse();
        when(clock.instant()).thenReturn(NOW.plusSeconds(10));
        assertThat(outbox.claim(id)).isTrue();
        mvc.perform(get(EVENTS).with(carla)).andExpect(jsonPath("$.status.retried").value(1))
            .andExpect(jsonPath("$.status.processed").value(0));
        mvc.perform(get(AUDIT).with(carla)).andExpect(jsonPath("$.length()").value(1));
    }

    @Test void invalidAndForeignTicketsCannotChangeProjection() throws Exception {
        create();
        var listener = stream();
        for (String value : new String[]{"not-an-id",null,"0","-1","9223372036854775807"}) {
            listener.consume(record("piura", value));
        }
        listener.consume(record("lima",Long.toString(event())));
        listener.consume(record(null,Long.toString(event())));
        mvc.perform(get(EVENTS).with(carla)).andExpect(jsonPath("$.status.total").value(1))
            .andExpect(jsonPath("$.status.processed").value(0))
            .andExpect(jsonPath("$.counters.length()").value(0));
    }

    @Test void redeliveryDoesNotDoubleCountEvenConcurrently() throws Exception {
        create();
        var listener = stream();
        var message = record("piura",Long.toString(event()));
        try (var pool = Executors.newFixedThreadPool(2)) {
            var left = pool.submit(() -> listener.consume(message));
            var right = pool.submit(() -> listener.consume(message));
            left.get();
            right.get();
        }
        mvc.perform(get(EVENTS).with(carla)).andExpect(jsonPath("$.status.processed").value(1))
            .andExpect(jsonPath("$.status.duplicates").value(1))
            .andExpect(jsonPath("$.counters[0].hits").value(1));
    }

    @Test void failedCounterWriteRollsBackProjectionMarker() throws Exception {
        create();
        long id = event();
        db.execute("ALTER TABLE audit_totals ADD CONSTRAINT test_failure CHECK (hits > 5)");
        try {
            assertThatThrownBy(() -> projection.apply("piura", id)).isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            db.execute("ALTER TABLE audit_totals DROP CONSTRAINT test_failure");
        }
        assertThat(outbox.ready()).hasSize(1);
        projection.apply("piura", id);
        mvc.perform(get(EVENTS).with(carla)).andExpect(jsonPath("$.status.processed").value(1));
    }

    @Test void cacheKeyChangesBySiteAndProjectionVersion() throws Exception {
        mvc.perform(get(REPORT).with(ana)).andExpect(status().isForbidden());
        projection.apply("piura",event());
        var key = "secureflow:v1:totals:piura:1";
        mvc.perform(get(EVENTS).with(carla)).andExpect(jsonPath("$.source").value("POSTGRES"));
        verify(values).set(eq(key), anyString(), eq(Duration.ofSeconds(60)));
        when(values.get(key)).thenReturn("[{\"action\":\"BLOCKED\",\"hits\":1}]");
        mvc.perform(get(EVENTS).with(carla)).andExpect(jsonPath("$.source").value("REDIS"));
        mvc.perform(get(EVENTS).with(user("audit","sf-auditor","sf-lima")))
            .andExpect(jsonPath("$.status.total").value(0)).andExpect(jsonPath("$.counters.length()").value(0));
        verify(values).get("secureflow:v1:totals:lima:0");
        mvc.perform(get(REPORT).with(ana)).andExpect(status().isForbidden());
        projection.apply("piura",event());
        mvc.perform(get(EVENTS).with(carla)).andExpect(jsonPath("$.counters[0].hits").value(2));
        verify(values).get("secureflow:v1:totals:piura:2");
    }

    @ParameterizedTest
    @ValueSource(strings={"not-json","null","[null]","[{\"action\":\"BLOCKED\",\"hits\":2}]"})
    void malformedCacheIsRebuilt(String data) throws Exception {
        create();
        projection.apply("piura",event());
        when(values.get(anyString())).thenReturn(data);
        mvc.perform(get(EVENTS).with(carla)).andExpect(jsonPath("$.source").value("POSTGRES"))
            .andExpect(jsonPath("$.counters[0].action").value("REQUESTED"));
    }

    @Test void cacheReadFailureFallsBackToPostgres() throws Exception {
        create();
        projection.apply("piura",event());
        when(values.get(anyString())).thenThrow(new RedisConnectionFailureException("offline"));
        mvc.perform(get(EVENTS).with(carla)).andExpect(jsonPath("$.source").value("FALLBACK"))
            .andExpect(jsonPath("$.counters[0].hits").value(1));
        verify(values,never()).set(anyString(),anyString(),any(Duration.class));
    }

    @Test void cacheWriteFailureDoesNotBreakReport() throws Exception {
        doThrow(new RedisConnectionFailureException("offline")).when(values)
            .set(anyString(),anyString(),any(Duration.class));
        mvc.perform(get(EVENTS).with(carla)).andExpect(status().isOk())
            .andExpect(jsonPath("$.source").value("FALLBACK"));
    }
}
