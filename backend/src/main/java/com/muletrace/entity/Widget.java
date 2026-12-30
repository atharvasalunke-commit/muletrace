package com.muletrace.entity;

public enum Widget {
    SUMMARY, OPEN_CASES, MY_ACTIVITY, LIVE_ACTIVITY, MY_RELEASES;

    /** Staff cannot release, so they have no releases to show. */
    public boolean allowedFor(UserRole role) {
        return this != MY_RELEASES || role == UserRole.SECURITY;
    }
}
