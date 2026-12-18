package uz.engageflow.api.events;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;
import uz.engageflow.api.web.ApiEnvelope;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.event.EventAccepted;
import uz.engageflow.platform.event.EventIngestionService;
import uz.engageflow.platform.event.EventQueryService;
import uz.engageflow.platform.event.EventRecord;
import uz.engageflow.platform.event.EventRequest;
import uz.engageflow.platform.support.Validation;

/** {@code POST /v1/events} (API spec section 5): 202 after durable acceptance, not after delivery. */
@RestController
public class EventsController {

    public static final String REPLAY_HEADER = "Idempotent-Replayed";

    private final EventIngestionService ingestion;
    private final EventQueryService query;
    private final JsonMapper json;

    public EventsController(EventIngestionService ingestion, EventQueryService query, JsonMapper json) {
        this.ingestion = ingestion;
        this.query = query;
        this.json = json;
    }

    /** {@code GET /v1/events?customer_id=&event_name=}, newest first, cursor-paginated. */
    @GetMapping("/v1/events")
    public ApiEnvelope.Success<List<Map<String, Object>>> list(TenantPrincipal principal,
                                                                @RequestParam(required = false) String customer_id,
                                                                @RequestParam(required = false) String event_name,
                                                                @RequestParam(required = false) String cursor,
                                                                @RequestParam(required = false) Integer limit) {
        return ApiEnvelope.page(query.list(principal,
                customer_id == null ? null : PublicIds.parse("cus", customer_id), event_name, cursor,
                Validation.limit(limit)), this::toDto);
    }

    private Map<String, Object> toDto(EventRecord e) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", PublicIds.format("evt", e.id()));
        row.put("event_id", e.eventKey());
        row.put("event_name", e.eventName());
        row.put("customer_id", e.customerId() == null ? null : PublicIds.format("cus", e.customerId()));
        row.put("external_customer_id", e.externalCustomerId());
        row.put("occurred_at", e.occurredAt().toString());
        row.put("received_at", e.receivedAt().toString());
        row.put("properties", json.readTree(e.propertiesJson()));
        return row;
    }

    public record EventBody(String event_id, String event_name, String external_customer_id, String occurred_at,
                            Map<String, Object> properties) {
    }

    @PostMapping(path = "/v1/events", consumes = "application/json")
    public ResponseEntity<ApiEnvelope.Success<Map<String, Object>>> ingest(
            TenantPrincipal principal,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody EventBody body) {
        EventAccepted result = ingestion.ingest(principal, idempotencyKey, new EventRequest(
                body.event_id(), body.event_name(), body.external_customer_id(), parseTime(body.occurred_at()),
                body.properties()));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", result.id());
        data.put("event_key", result.eventKey());
        data.put("status", result.status());
        data.put("duplicate", result.duplicate());
        data.put("received_at", result.receivedAt().toString());
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .header(REPLAY_HEADER, Boolean.toString(result.replayed()))
                .body(ApiEnvelope.of(data));
    }

    private static Instant parseTime(String value) {
        if (value == null) {
            return null;
        }
        try {
            return java.time.OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException e) {
            throw Validation.invalid("occurred_at", "invalid_format");
        }
    }
}
