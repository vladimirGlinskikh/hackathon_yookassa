package ru.kassir.perepiska.yookassa;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import ru.kassir.perepiska.domain.InvoiceDraft;

public interface YooKassaPort {

    String mode();

    InvoiceView createInvoice(InvoiceDraft draft);

    InvoiceView getInvoice(String id);

    PaymentView createPayment(BigDecimal amount, String currency, String description);

    PaymentView getPayment(String id);

    List<PaymentView> listPayments(Instant from, Instant to);

    RefundView getRefund(String id);

    List<RefundView> listRefunds(Instant from, Instant to);

    default boolean supportsLocalPay() {
        return false;
    }

    default void markPaid(String invoiceId) {
        throw new IllegalStateException("Оплата проходит на странице ЮKassa");
    }

    record InvoiceView(
            String id,
            String status,
            String url,
            BigDecimal amount,
            String currency,
            String description,
            String paymentStatus
    ) {
    }

    record PaymentView(
            String id,
            String status,
            BigDecimal amount,
            String currency,
            String description,
            String confirmationUrl,
            Instant createdAt
    ) {
    }

    record RefundView(
            String id,
            String paymentId,
            String status,
            BigDecimal amount,
            String currency,
            String description,
            Instant createdAt
    ) {
    }

    static Map<String, Object> amount(BigDecimal value, String currency) {
        return Map.of("value", value.setScale(2).toPlainString(), "currency", currency);
    }
}
