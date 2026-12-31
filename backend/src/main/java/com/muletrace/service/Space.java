package com.muletrace.service;

/**
 * One separate set of data: a block of 10000 account and case numbers. Money never moves between
 * spaces, and nobody can read another user's. In every space the sample accounts are 1 to 44 and
 * uploaded ones start at 1000, both counted from the start of the block.
 */
public record Space(long start) {

    static final long SIZE = 10_000;
    /** Shared by the two built-in demo users, so that security can release what staff can see. */
    public static final Space SHARED = new Space(0);

    /** The space an account or a case belongs to. */
    public static Space of(long id) {
        return new Space(id / SIZE * SIZE);
    }

    /** What people see: every user's first case is case 1. */
    public static long number(long id) {
        return id % SIZE;
    }

    public long id(long number) {
        return start + number;
    }

    public long end() {
        return start + SIZE - 1;
    }

    public boolean contains(long id) {
        return id >= start && id <= end();
    }
}
