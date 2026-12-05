package ru.kassir.perepiska.ledger;

import java.math.BigDecimal;
import java.time.Instant;

public record IssuedInvoice(
        String id,
        String externalId,
        String kind,
        String customerDisplay,
        String customerNormalized,
        BigDecimal amount,
        String currency,
        String description,
        String url,
        String status,
        String paymentStatus,
        Instant createdAt,
        boolean duplicateOverridden,
        String linesText
) {
}
