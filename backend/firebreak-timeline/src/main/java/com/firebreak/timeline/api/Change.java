package com.firebreak.timeline.api;

/** A field of a patch: either left alone, or set to a value (null clears a nullable field). */
public record Change<T>(boolean present, T value) {

    private static final Change<?> UNCHANGED = new Change<>(false, null);

    @SuppressWarnings("unchecked")
    public static <T> Change<T> unchanged() {
        return (Change<T>) UNCHANGED;
    }

    public static <T> Change<T> to(T value) {
        return new Change<>(true, value);
    }
}
