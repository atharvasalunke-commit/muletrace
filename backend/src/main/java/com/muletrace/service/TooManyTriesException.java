package com.muletrace.service;

public class TooManyTriesException extends RuntimeException {

    public TooManyTriesException(String problem, long minutes) {
        super(problem + " Try again in " + minutes + (minutes == 1 ? " minute" : " minutes"));
    }
}
