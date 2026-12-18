package uz.engageflow.platform.webhook;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import uz.engageflow.platform.support.Validation;

/**
 * SSRF protection for customer-supplied webhook URLs (security doc section 6). Only https URLs on
 * port 443 or 8443 without credentials; every resolved address must be public. Checked when the
 * endpoint is saved and again before every delivery (the DNS answer can change).
 *
 * <p>{@code engageflow.webhooks.allow-private-targets=true} lifts the address and scheme checks for
 * local development and tests only.
 */
@Component
public class UrlGuard {

    private final boolean allowPrivate;

    public UrlGuard(@Value("${engageflow.webhooks.allow-private-targets:false}") boolean allowPrivate) {
        this.allowPrivate = allowPrivate;
    }

    /** Validates syntax and policy; returns the normalized URI. */
    public URI validate(String url, String field) {
        URI uri;
        try {
            uri = new URI(url == null ? "" : url.strip());
        } catch (URISyntaxException e) {
            throw Validation.invalid(field, "invalid_format");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawFragment() != null) {
            throw Validation.invalid(field, "invalid_format");
        }
        if (allowPrivate) {
            if (!scheme.equals("https") && !scheme.equals("http")) {
                throw Validation.invalid(field, "https_required");
            }
            return uri;
        }
        if (!scheme.equals("https")) {
            throw Validation.invalid(field, "https_required");
        }
        if (uri.getPort() != -1 && uri.getPort() != 443 && uri.getPort() != 8443) {
            throw Validation.invalid(field, "port_not_allowed");
        }
        requirePublic(uri.getHost(), field);
        return uri;
    }

    /** Re-check at send time; returns false instead of throwing. */
    public boolean isAllowed(URI uri) {
        try {
            validate(uri.toString(), "url");
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static void requirePublic(String host, String field) {
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            throw Validation.invalid(field, "host_not_resolvable");
        }
        for (InetAddress a : addresses) {
            if (!isPublic(a)) {
                throw Validation.invalid(field, "private_address_not_allowed");
            }
        }
    }

    static boolean isPublic(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress()
                || a.isMulticastAddress()) {
            return false;
        }
        byte[] b = a.getAddress();
        if (b.length == 4) {
            int first = b[0] & 0xFF;
            int second = b[1] & 0xFF;
            return !(first == 0 || (first == 100 && second >= 64 && second <= 127) // CGNAT
                    || (first == 192 && second == 0 && (b[2] & 0xFF) == 0)        // IETF protocol assignments
                    || (first == 198 && (second == 18 || second == 19))           // benchmarking
                    || first >= 224);
        }
        if (a instanceof Inet6Address) {
            int first = b[0] & 0xFF;
            if ((first & 0xFE) == 0xFC) { // unique local fc00::/7
                return false;
            }
            boolean v4Mapped = true;
            for (int i = 0; i < 10; i++) {
                v4Mapped &= b[i] == 0;
            }
            if (v4Mapped && (b[10] & 0xFF) == 0xFF && (b[11] & 0xFF) == 0xFF) {
                try {
                    return isPublic(InetAddress.getByAddress(new byte[] {b[12], b[13], b[14], b[15]}));
                } catch (UnknownHostException e) {
                    return false;
                }
            }
        }
        return true;
    }
}
