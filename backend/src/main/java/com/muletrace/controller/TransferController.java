package com.muletrace.controller;

import com.muletrace.dto.TransactionResponse;
import com.muletrace.dto.TransferRequest;
import com.muletrace.service.SpaceService;
import com.muletrace.service.TransferService;
import jakarta.validation.Valid;
import java.security.Principal;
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
    private final SpaceService spaces;

    public TransferController(TransferService transfers,
            SpaceService spaces) {
        this.spaces = spaces;
        this.transfers = transfers;
    }

    @PostMapping("/transfers")
    public TransactionResponse transfer(@Valid @RequestBody TransferRequest request,
            @RequestHeader(name = "Idempotency-Key", required = false) String key, Principal user) {
        return transfers.transfer(request, key, spaces.of(user));
    }

    @GetMapping("/transactions")
    public List<TransactionResponse> transactions(@RequestParam(defaultValue = "0") long afterId, Principal user) {
        return transfers.after(afterId, spaces.of(user));
    }
}
