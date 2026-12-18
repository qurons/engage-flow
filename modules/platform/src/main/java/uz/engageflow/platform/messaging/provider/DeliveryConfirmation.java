package uz.engageflow.platform.messaging.provider;

/** How a channel learns that a message reached the recipient (SRS section 4, last paragraph). */
public enum DeliveryConfirmation {
    /** Provider sends delivery receipts later; ACCEPTED_BY_PROVIDER waits for one. */
    VIA_RECEIPT,
    /** The successful submit response itself confirms delivery to the recipient's chat (Telegram). */
    ON_SUBMIT,
    /** No delivery signal at all; the message stays ACCEPTED_BY_PROVIDER. */
    NONE
}
