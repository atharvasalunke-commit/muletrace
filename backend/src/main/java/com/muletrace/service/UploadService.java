package com.muletrace.service;

import com.muletrace.dto.TransferRequest;
import com.muletrace.entity.TransactionType;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Puts an uploaded file on the dashboard: it replaces the demo data, then every payment goes
 * through the same steps as a live transfer. A reset brings the sample data back.
 */
@Service
public class UploadService {

    /** Each payment is saved and scored one by one, so fewer than the analysis allows. */
    static final int MAX_ROWS = 500;
    /** Uploaded accounts are numbered from here, above every seed account. */
    static final long FIRST_ID = 1000;
    private static final BigDecimal MAX_BALANCE = new BigDecimal("1000000000000");

    private final SimulatorService simulator;
    private final TransferService transfers;
    private final TransferWorker worker;
    private final JdbcClient jdbc;

    public UploadService(SimulatorService simulator, TransferService transfers, TransferWorker worker,
            JdbcClient jdbc) {
        this.simulator = simulator;
        this.transfers = transfers;
        this.worker = worker;
        this.jdbc = jdbc;
    }

    public int load(String csv) {
        AnalysisService.Parsed file = AnalysisService.parse(csv);
        if (file.rows().size() > MAX_ROWS) {
            throw new BadRequestException("The dashboard takes at most " + MAX_ROWS + " payments");
        }
        // the file has no balances: each account starts with just enough to make its payments
        Map<Long, BigDecimal> running = new HashMap<>();
        Map<Long, BigDecimal> opening = new HashMap<>();
        for (AnalysisService.Row row : file.rows()) {
            BigDecimal left = running.merge(row.from(), row.amount().negate(), BigDecimal::add);
            opening.merge(row.from(), left.negate().max(BigDecimal.ZERO), BigDecimal::max);
            if (row.to() != null) {
                running.merge(row.to(), row.amount(), BigDecimal::add);
            }
        }
        if (opening.values().stream().anyMatch(b -> b.compareTo(MAX_BALANCE) > 0)) {
            throw new BadRequestException("The amounts are too large");
        }

        simulator.reset();
        return worker.run(() -> {
            for (int i = 0; i < file.names().size(); i++) {
                jdbc.sql("INSERT INTO accounts (id, holder_name, balance) VALUES (?, ?, ?)")
                        .params(FIRST_ID + i, file.names().get(i),
                                opening.getOrDefault(i + 1L, BigDecimal.ZERO))
                        .update();
            }
            for (AnalysisService.Row row : file.rows()) {
                Long to = row.to() == null ? null : FIRST_ID + row.to() - 1;
                transfers.process(new TransferRequest(FIRST_ID + row.from() - 1, to, row.amount(),
                        to == null ? TransactionType.WITHDRAWAL : TransactionType.TRANSFER));
            }
            return file.rows().size();
        });
    }
}
