package com.muletrace.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record Features(
        @JsonProperty("out_in_ratio_24h") double outInRatio,
        @JsonProperty("amount_in_ratio_24h") double amountInRatio,
        @JsonProperty("fan_out_24h") int fanOut,
        @JsonProperty("fan_in_24h") int fanIn,
        @JsonProperty("out_count_24h") int outCount,
        @JsonProperty("receiver_fan_in_24h") int receiverFanIn) {
}
