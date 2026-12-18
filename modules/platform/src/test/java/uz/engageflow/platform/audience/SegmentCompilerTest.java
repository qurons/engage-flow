package uz.engageflow.platform.audience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import uz.engageflow.kernel.ApplicationException;

class SegmentCompilerTest {

    private final JsonMapper json = JsonMapper.builder().build();
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-18T10:00:00Z"), ZoneOffset.UTC);

    private SegmentCompiler.Compiled compile(Map<String, Object> def) {
        return SegmentCompiler.compile(def, json, clock);
    }

    @Test
    void emptyDefinitionMatchesEveryone() {
        assertThat(compile(Map.of()).sql()).isEqualTo("TRUE");
        assertThat(compile(Map.of("match", "all", "conditions", List.of())).sql()).isEqualTo("TRUE");
    }

    @Test
    void userValuesOnlyBecomeBindParameters() {
        String evil = "x'); DROP TABLE customers; --";
        SegmentCompiler.Compiled c = compile(Map.of("match", "any", "conditions", List.of(
                Map.of("field", "attributes.city", "op", "eq", "value", evil),
                Map.of("field", "tag", "op", "has", "value", evil),
                Map.of("match", "all", "conditions", List.of(
                        Map.of("field", "attributes.orders", "op", "gte", "value", 3),
                        Map.of("field", "event", "op", "performed", "value", "order.created", "within_days", 30)))
        )));
        assertThat(c.sql()).doesNotContain("DROP").contains(" OR ").contains(" AND ").contains("::numeric END) >= :seg_");
        assertThat(c.params().values()).contains("{\"city\":\"x'); DROP TABLE customers; --\"}", evil);
    }

    @Test
    void rejectsUnknownFieldsOperatorsAndKeys() {
        assertInvalid(Map.of("conditions", List.of(Map.of("field", "password", "op", "eq", "value", "x"))),
                "definition.conditions[0].field");
        assertInvalid(Map.of("conditions", List.of(Map.of("field", "attributes.city", "op", "like", "value", "x"))),
                "definition.conditions[0].op");
        assertInvalid(Map.of("conditions", List.of(Map.of("field", "attributes.a-b", "op", "eq", "value", "x"))),
                "definition.conditions[0].field");
        assertInvalid(Map.of("conditions", List.of(Map.of("field", "attributes.n", "op", "gt", "value", "5"))),
                "definition.conditions[0].value");
        assertInvalid(Map.of("match", "xor"), "definition.match");
        assertInvalid(Map.of("sql", "1=1"), "definition");
        assertInvalid(Map.of("conditions", List.of(Map.of("field", "event", "op", "performed", "value", "a.b",
                "within_days", 999))), "definition.conditions[0].within_days");
    }

    @Test
    void limitsDepth() {
        Map<String, Object> deep = Map.of("conditions", List.of(Map.of("match", "all", "conditions", List.of(
                Map.of("match", "all", "conditions", List.of(Map.of("match", "all", "conditions", List.of())))))));
        assertInvalid(deep, "definition.conditions[0].conditions[0].conditions[0]");
    }

    private void assertInvalid(Map<String, Object> def, String field) {
        assertThatThrownBy(() -> compile(def))
                .isInstanceOf(ApplicationException.class)
                .satisfies(e -> assertThat(((ApplicationException) e).details().get(0).field()).isEqualTo(field));
    }
}
