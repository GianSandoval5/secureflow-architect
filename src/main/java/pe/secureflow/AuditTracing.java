package pe.secureflow;

import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.propagation.TextMapGetter;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
class AuditTracing extends OncePerRequestFilter {
    static final String HEADER = "traceparent";
    private static final W3CTraceContextPropagator W3C = W3CTraceContextPropagator.getInstance();
    private static final TextMapGetter<String> GETTER = new TextMapGetter<>() {
        public Iterable<String> keys(String value) { return List.of(HEADER); }
        public String get(String value, String key) { return HEADER.equals(key) ? value : null; }
    };
    private final SdkTracerProvider provider;
    private final Tracer tracer;

    AuditTracing(@Value("${secureflow.traces.url:}") String endpoint) {
        var builder = SdkTracerProvider.builder().setResource(Resource.create(
            Attributes.of(AttributeKey.stringKey("service.name"), "secureflow")));
        if (!endpoint.isBlank()) {
            var exporter = OtlpHttpSpanExporter.builder().setEndpoint(endpoint)
                .setTimeout(Duration.ofSeconds(2)).build();
            builder.addSpanProcessor(BatchSpanProcessor.builder(exporter)
                .setScheduleDelay(Duration.ofSeconds(1)).setMaxQueueSize(1024).build());
        } else {
            // Keep local W3C propagation active even when there is no remote collector.
            builder.addSpanProcessor(SimpleSpanProcessor.create(SpanExporter.composite()));
        }
        provider = builder.build();
        tracer = provider.get("pe.secureflow.audit");
    }

    @PreDestroy void shutdown() {
        provider.close();
    }

    // Only internally generated trace context crosses the HTTP boundary. Never export
    // request URIs, query strings, baggage, JWT claims, SQL or exception messages.
    @Override protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        Span span = tracer.spanBuilder("api.request").setNoParent().setSpanKind(SpanKind.SERVER).startSpan();
        response.setHeader("X-Trace-Id", span.getSpanContext().getTraceId());
        try (var ignored = span.makeCurrent()) {
            chain.doFilter(request, response);
            span.setAttribute("http.response.status_code", (long) response.getStatus());
            if (response.getStatus() >= 500) span.setStatus(StatusCode.ERROR);
        } catch (IOException | ServletException | RuntimeException failure) {
            span.setStatus(StatusCode.ERROR);
            throw failure;
        } finally {
            span.end();
        }
    }

    static String current() {
        Map<String, String> carrier = new java.util.HashMap<>();
        W3C.inject(Context.current(), carrier, Map::put);
        return carrier.get(HEADER);
    }

    Span start(String name, SpanKind kind, String parent) {
        Context context = parent == null || parent.length() != 55 ? Context.root()
            : W3C.extract(Context.root(), parent, GETTER);
        return tracer.spanBuilder(name).setSpanKind(kind).setParent(context).startSpan();
    }
}
