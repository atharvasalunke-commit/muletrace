package com.muletrace.controller;

import com.muletrace.dto.TransactionResponse;
import com.muletrace.dto.TransferRequest;
import com.muletrace.service.TransferService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class TransferController {

    private final TransferService transfers;

    public TransferController(TransferService transfers) {
        this.transfers = transfers;
    }

    @PostMapping("/transfers")
    public TransactionResponse transfer(
            @Valid @RequestBody TransferRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        return transfers.transfer(request, idempotencyKey);
    }

    @GetMapping("/transactions")
    public List<TransactionResponse> transactions(@RequestParam(defaultValue = "0") long afterId) {
        return transfers.after(afterId);
    }
}
