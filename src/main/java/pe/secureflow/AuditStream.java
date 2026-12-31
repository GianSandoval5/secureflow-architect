package pe.secureflow;

import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import java.nio.charset.StandardCharsets;
import org.apache.kafka.clients.producer.ProducerRecord;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.KafkaException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.backoff.FixedBackOff;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "secureflow.events.enabled", matchIfMissing = true)
class AuditStream {
    static final String TOPIC = "secureflow.audit.v1";
    private static final Logger log = LoggerFactory.getLogger(AuditStream.class);
    private final KafkaTemplate<String, String> kafka;
    private final AuditOutbox outbox;
    private final AuditProjection projection;
    private final AuditTracing tracing;

    AuditStream(KafkaTemplate<String, String> kafka, AuditOutbox outbox, AuditProjection projection, AuditTracing tracing) {
        this.tracing = tracing;
        this.kafka = kafka;
        this.outbox = outbox;
        this.projection = projection;
    }

    @Bean
    static DefaultErrorHandler retryProjection() {
        return new DefaultErrorHandler(new FixedBackOff(1500, FixedBackOff.UNLIMITED_ATTEMPTS));
    }

    @Scheduled(fixedDelay = 750)
    void publish() {
        for (var ticket : outbox.ready()) {
            if (!outbox.claim(ticket.id())) continue;
            var span = tracing.start("audit.publish", SpanKind.PRODUCER, ticket.parent());
            try (var scope = span.makeCurrent()) {
                var message = new ProducerRecord<>(TOPIC, ticket.site(), Long.toString(ticket.id()));
                message.headers().add(AuditTracing.HEADER, AuditTracing.current().getBytes(StandardCharsets.US_ASCII));
                kafka.send(message).get(5, TimeUnit.SECONDS);
                outbox.published(ticket.id());
            } catch (InterruptedException stop) {
                span.setStatus(StatusCode.ERROR);
                Thread.currentThread().interrupt();
                return;
            } catch (ExecutionException | TimeoutException | KafkaException | org.springframework.kafka.KafkaException retry) {
                span.setStatus(StatusCode.ERROR);
                log.warn("Kafka delivery deferred for audit event {} ({})",
                    ticket.id(), retry.getClass().getSimpleName());
                return;
            } finally {
                span.end();
            }
        }
    }

    @KafkaListener(topics = TOPIC)
    void consume(ConsumerRecord<String, String> message) {
        long id;
        try {
            id = Long.parseLong(message.value());
        } catch (NumberFormatException badId) {
            log.warn("Ignoring invalid audit ID at partition {} offset {}", message.partition(), message.offset());
            return;
        }
        if (id <= 0 || message.key() == null) return;
        var header = message.headers().lastHeader(AuditTracing.HEADER);
        String parent = header != null && header.value() != null && header.value().length == 55
            ? new String(header.value(), StandardCharsets.US_ASCII) : null;
        var span = tracing.start("audit.project", SpanKind.CONSUMER, parent);
        try (var scope = span.makeCurrent()) {
            projection.apply(message.key(), id);
        } catch (RuntimeException failure) {
            span.setStatus(StatusCode.ERROR);
            throw failure;
        } finally {
            span.end();
        }
    }
}
