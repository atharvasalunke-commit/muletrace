package com.muletrace.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.muletrace.dto.CsvParseResponse;
import com.muletrace.entity.TransactionType;
import org.junit.jupiter.api.Test;

class CsvLlmServiceTest {

    private final CsvLlmService service = new CsvLlmService("", "gemini-2.5-flash");

    @Test
    void convertsPlainEnglishScenarioToCanonicalCsv() {
        String text = "Victim sends ₹50,000 to C. C sends 8k each to M1, M2, M3, M4. M1 withdraws 8000.";
        CsvParseResponse res = service.parse(text);

        assertThat(res.source()).isEqualTo("fallback-parser");
        assertThat(res.csv()).startsWith("id,from_id,to_id,amount,type\n");
        assertThat(res.transfers()).hasSize(6);
        assertThat(res.transfers().get(0).from()).isEqualTo(1L);
        assertThat(res.transfers().get(0).to()).isEqualTo(2L);
        assertThat(res.transfers().get(0).amount()).isEqualByComparingTo("50000");
        assertThat(res.transfers().get(5).type()).isEqualTo(TransactionType.WITHDRAWAL);
        assertThat(res.transfers().get(5).to()).isNull();
    }

    @Test
    void normalizesRawCsvInput() {
        String raw = """
                id,from_id,to_id,amount,type
                tx1,1,2,50000,TRANSFER
                tx2,2,3,8000,TRANSFER
                tx3,3,,8000,WITHDRAWAL
                """;
        CsvParseResponse res = service.parse(raw);

        assertThat(res.transfers()).hasSize(3);
        assertThat(res.csv()).isEqualTo(
                "id,from_id,to_id,amount,type\n"
                        + "tx1,1,2,50000,TRANSFER\n"
                        + "tx2,2,3,8000,TRANSFER\n"
                        + "tx3,3,,8000,WITHDRAWAL");
    }
}
