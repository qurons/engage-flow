package uz.engageflow.platform.template;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Logic-free template text (FR-031, security doc section 6: safe rendering). The only construct is
 * a placeholder {@code {{ path }}} or {@code {{ path | default: "text" }}}; there are no loops,
 * conditions, method calls or expression evaluation, so a template can never execute code or reach
 * data outside the render context. Values are inserted as plain text with control characters removed.
 *
 * <p>Paths start with an allowed root: {@code customer.external_id}, {@code customer.locale} or
 * {@code attributes.<key>[.<key>...]} (the customer's attribute JSON).
 */
public final class TemplateText {

    public static final Set<String> ROOTS = Set.of("customer", "attributes");

    private static final Pattern PLACEHOLDER = Pattern.compile(
            "\\{\\{\\s*([a-z_][a-z0-9_]*(?:\\.[a-z0-9_]+)+)\\s*(?:\\|\\s*default:\\s*\"([^\"{}\\\\]{0,200})\"\\s*)?}}");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}&&[^\\n]]");

    public sealed interface Part permits Literal, Placeholder {
    }

    public record Literal(String text) implements Part {
    }

    public record Placeholder(String path, String fallback) implements Part {
    }

    public record Rendered(String text, List<String> missing) {
    }

    private final List<Part> parts;

    private TemplateText(List<Part> parts) {
        this.parts = List.copyOf(parts);
    }

    /** Parses and validates a body; throws {@link InvalidTemplateException} with a safe reason. */
    public static TemplateText parse(String body) {
        if (body == null || body.isBlank()) {
            throw new InvalidTemplateException("empty");
        }
        List<Part> parts = new ArrayList<>();
        Matcher m = PLACEHOLDER.matcher(body);
        int pos = 0;
        while (m.find()) {
            addLiteral(parts, body.substring(pos, m.start()));
            String path = m.group(1);
            if (!ROOTS.contains(path.substring(0, path.indexOf('.')))) {
                throw new InvalidTemplateException("unknown_variable_root");
            }
            parts.add(new Placeholder(path, m.group(2)));
            pos = m.end();
        }
        addLiteral(parts, body.substring(pos));
        return new TemplateText(parts);
    }

    private static void addLiteral(List<Part> parts, String text) {
        if (text.contains("{{") || text.contains("}}")) {
            throw new InvalidTemplateException("malformed_placeholder");
        }
        if (!text.isEmpty()) {
            parts.add(new Literal(text));
        }
    }

    public List<String> variables() {
        Set<String> vars = new LinkedHashSet<>();
        for (Part p : parts) {
            if (p instanceof Placeholder ph) {
                vars.add(ph.path());
            }
        }
        return List.copyOf(vars);
    }

    /**
     * Renders against a context of nested maps. A missing or non-scalar value uses the placeholder's
     * default; without a default it renders as empty text and is reported in {@code missing}.
     */
    public Rendered render(Map<String, ?> context) {
        StringBuilder out = new StringBuilder();
        List<String> missing = new ArrayList<>();
        for (Part p : parts) {
            switch (p) {
                case Literal l -> out.append(l.text());
                case Placeholder ph -> {
                    Optional<String> value = lookup(context, ph.path());
                    if (value.isPresent()) {
                        out.append(value.get());
                    } else if (ph.fallback() != null) {
                        out.append(ph.fallback());
                    } else {
                        missing.add(ph.path());
                    }
                }
            }
        }
        return new Rendered(out.toString(), List.copyOf(missing));
    }

    private static Optional<String> lookup(Map<String, ?> context, String path) {
        Object current = context;
        for (String key : path.split("\\.")) {
            if (!(current instanceof Map<?, ?> map)) {
                return Optional.empty();
            }
            current = map.get(key);
        }
        if (current instanceof String || current instanceof Number || current instanceof Boolean) {
            String text = CONTROL.matcher(current.toString()).replaceAll("");
            return text.isEmpty() ? Optional.empty() : Optional.of(text);
        }
        return Optional.empty();
    }

    public static final class InvalidTemplateException extends RuntimeException {
        private final String reason;

        public InvalidTemplateException(String reason) {
            super(reason);
            this.reason = reason;
        }

        public String reason() {
            return reason;
        }
    }
}
