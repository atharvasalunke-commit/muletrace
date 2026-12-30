package com.muletrace.entity;

import java.io.Serializable;

public record CaseAccountId(Long caseId, Long accountId) implements Serializable {
}
