package uz.engageflow.platform.messaging.provider;

import java.util.List;
import uz.engageflow.platform.messaging.Channel;

/**
 * Channel adapter SPI (SDD section 5). Adapters only translate and classify; retries, state and
 * consent belong to messaging. Implementations must never log recipients, bodies or secrets.
 */
public interface ChannelProvider {

    /** Stable provider name stored on attempts and in provider_accounts.provider, e.g. "telegram_bot". */
    String name();

    Channel channel();

    DeliveryConfirmation deliveryConfirmation();

    /** Submits one message. Must not throw for provider errors: classify them in the result. */
    SubmissionResult submit(OutboundMessage message, ProviderAccount account);

    /**
     * Authenticates and parses a receipt webhook. Throws ApplicationException
     * AUTHENTICATION_REQUIRED for a bad signature/token and VALIDATION_ERROR for a malformed body.
     */
    default List<ProviderReceipt> parseReceipts(ReceiptRequest request) {
        throw new UnsupportedOperationException(name() + " has no delivery receipts");
    }

    default boolean supportsReceipts() {
        return deliveryConfirmation() == DeliveryConfirmation.VIA_RECEIPT;
    }
}
