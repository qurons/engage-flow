package uz.engageflow.platform.support;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/** One page of results plus the cursor for the next page (null when this is the last page). */
public record Page<T>(List<T> items, String nextCursor) {

    /** Builds a page from a query that fetched {@code limit + 1} rows. */
    public static <T> Page<T> of(List<T> fetched, int limit, Function<T, UUID> idOf) {
        if (fetched.size() <= limit) {
            return new Page<>(List.copyOf(fetched), null);
        }
        List<T> items = List.copyOf(fetched.subList(0, limit));
        return new Page<>(items, Cursor.encode(idOf.apply(items.get(limit - 1))));
    }

    public <R> Page<R> map(Function<T, R> f) {
        return new Page<>(items.stream().map(f).toList(), nextCursor);
    }
}
