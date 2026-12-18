package uz.engageflow.platform.outbox;

/**
 * Consumer of one outbox event type. Handlers run inside the publishing transaction (in a
 * savepoint), so their database writes commit together with the "published" mark. They must be
 * idempotent: a row can be delivered again after a crash between handling and commit.
 */
public interface OutboxHandler {

    String eventType();

    void handle(OutboxRecord record);
}
