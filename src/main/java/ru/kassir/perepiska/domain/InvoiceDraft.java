package ru.kassir.perepiska.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record InvoiceDraft(
        String customerDisplay,
        String customerNormalized,
        List<Line> lines,
        BigDecimal discountPercent,
        String discountScope,
        BigDecimal amount,
        String currency,
        LocalDate dueDate,
        Instant expiresAt,
        String description,
        String orderNote
) {
    public record Line(
            String title,
            int quantity,
            BigDecimal unitPrice,
            BigDecimal discountUnit,
            BigDecimal lineTotal,
            String kind
    ) {
    }

    public String fingerprint() {
        return customerNormalized + "|" + MoneyText.plain(amount) + "|" + description + "|" + dueDate;
    }
}
