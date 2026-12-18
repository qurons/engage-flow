package uz.engageflow.platform.template;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

class TemplateTextTest {

    @Test
    void rendersPlaceholdersDefaultsAndReportsMissing() {
        TemplateText t = TemplateText.parse(
                "Salom {{ attributes.first_name | default: \"mijoz\" }}! Buyurtma {{attributes.order.id}}, {{ customer.external_id }}");
        assertThat(t.variables()).containsExactly("attributes.first_name", "attributes.order.id", "customer.external_id");

        TemplateText.Rendered r = t.render(Map.of(
                "customer", Map.of("external_id", "c-1"),
                "attributes", Map.of("order", Map.of("id", 1001))));
        assertThat(r.text()).isEqualTo("Salom mijoz! Buyurtma 1001, c-1");
        assertThat(r.missing()).isEmpty();

        TemplateText.Rendered missing = t.render(Map.of());
        assertThat(missing.text()).isEqualTo("Salom mijoz! Buyurtma , ");
        assertThat(missing.missing()).containsExactly("attributes.order.id", "customer.external_id");
    }

    @Test
    void valuesAreInsertedAsPlainTextNeverReEvaluated() {
        TemplateText t = TemplateText.parse("Hi {{attributes.name}}");
        Map<String, Object> ctx = Map.of("attributes", Map.of("name", "{{customer.external_id}}\u0007\u0000"));
        assertThat(t.render(ctx).text()).isEqualTo("Hi {{customer.external_id}}");
    }

    @Test
    void objectsAndListsAreNotDumped() {
        TemplateText t = TemplateText.parse("X{{attributes.address}}");
        TemplateText.Rendered r = t.render(Map.of("attributes", Map.of("address", Map.of("city", "Tashkent"))));
        assertThat(r.text()).isEqualTo("X");
        assertThat(r.missing()).containsExactly("attributes.address");
    }

    @Test
    void rejectsMalformedOrUnsafeTemplates() {
        assertThatThrownBy(() -> TemplateText.parse("Hi {{ name }}")).hasMessage("malformed_placeholder");
        assertThatThrownBy(() -> TemplateText.parse("Hi {{attributes.x")).hasMessage("malformed_placeholder");
        assertThatThrownBy(() -> TemplateText.parse("Hi {{ system.env.secret }}")).hasMessage("unknown_variable_root");
        assertThatThrownBy(() -> TemplateText.parse("{{ attributes.x.getClass() }}")).hasMessage("malformed_placeholder");
        assertThatThrownBy(() -> TemplateText.parse("  ")).hasMessage("empty");
    }
}
