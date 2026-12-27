package com.meterlatch.common;

/** A validated page request. Pages start at 0. */
public record Paging(int page, int size) {

    public static final int MAX_SIZE = 100;

    public Paging {
        if (page < 0) {
            throw ApiException.invalid("page must be 0 or more");
        }
        if (size < 1 || size > MAX_SIZE) {
            throw ApiException.invalid("size must be between 1 and " + MAX_SIZE);
        }
    }

    public long offset() {
        return (long) page * size;
    }
}
