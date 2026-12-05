package ru.kassir.perepiska;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.Test;

import ru.kassir.perepiska.agent.ConversationBook;
import ru.kassir.perepiska.agent.InvoiceService;
import ru.kassir.perepiska.agent.RulesBrain;
import ru.kassir.perepiska.domain.InvoiceDraft;
import ru.kassir.perepiska.domain.OrderParser;
import ru.kassir.perepiska.ledger.MemoryInvoiceLedger;
import ru.kassir.perepiska.yookassa.YooKassaPort;

class InvoiceForbiddenFallbackTest {

    private static final String MARINA = "Марине Ивановой счёт: 2 худи по 3500 и доставка 500, скидка 10%, оплатить до пятницы, в описании заказ 184";
    private static final ZoneId ZONE = ZoneId.of("Europe/Moscow");

    @Test
    void forbiddenInvoiceBecomesPaymentLinkOfTheSameAmount() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-05T09:00:00Z"), ZONE);
        ForbidInvoicePort port = new ForbidInvoicePort();
        InvoiceService invoices = new InvoiceService(
                new OrderParser(clock, ZONE, "RUB"),
                new MemoryInvoiceLedger(),
                port,
                new ConversationBook(),
                clock,
                ZONE
        );
        RulesBrain brain = new RulesBrain(invoices);
        String id = "shop";

        invoices.beginTurn(id, false);
        brain.reply(id, MARINA, false, false);
        invoices.beginTurn(id, true);
        String issued = brain.reply(id, "Подтверждаю, выставляй счёт", true, false);

        assertEquals(1, port.invoiceCalls);
        assertEquals(1, port.paymentCalls);
        assertEquals(new BigDecimal("6800.00"), port.paidAmount);
        assertTrue(issued.contains("счёт не выставила"), issued);
        assertTrue(issued.contains("https://yookassa.example/pay"), issued);
    }

    @Test
    void utilityShopRefusalIsSaidOnceAndDoesNotCallYooKassaAgain() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-05T09:00:00Z"), ZONE);
        UtilityShopPort port = new UtilityShopPort();
        InvoiceService invoices = new InvoiceService(
                new OrderParser(clock, ZONE, "RUB"),
                new MemoryInvoiceLedger(),
                port,
                new ConversationBook(),
                clock,
                ZONE
        );
        RulesBrain brain = new RulesBrain(invoices);
        String id = "shop";

        invoices.beginTurn(id, false);
        brain.reply(id, MARINA, false, false);
        invoices.beginTurn(id, true);
        String first = brain.reply(id, "Подтверждаю, выставляй счёт", true, false);
        String second = invoices.issue(id, false).message();

        assertEquals(1, port.invoiceCalls);
        assertEquals(1, port.paymentCalls);
        assertEquals(first, second);
        assertTrue(first.contains("ГИС ЖКХ"), first);
        assertTrue(first.contains("менеджер ЮKassa"), first);
        assertTrue(!first.contains("Contact the Support"), first);
        assertTrue(!first.contains("invalid_request"), first);
    }

    private static final class ForbidInvoicePort implements YooKassaPort {
        private int invoiceCalls;
        private int paymentCalls;
        private BigDecimal paidAmount;

        @Override
        public String mode() {
            return "live";
        }

        @Override
        public InvoiceView createInvoice(InvoiceDraft draft) {
            invoiceCalls++;
            throw new IllegalStateException("ЮKassa отклонила create_invoice: forbidden Transaction forbidden");
        }

        @Override
        public InvoiceView getInvoice(String id) {
            throw new IllegalStateException("нет счёта");
        }

        @Override
        public PaymentView createPayment(BigDecimal amount, String currency, String description) {
            paymentCalls++;
            paidAmount = amount;
            return new PaymentView("pay-1", "pending", amount, currency, description, "https://yookassa.example/pay", Instant.EPOCH);
        }

        @Override
        public PaymentView getPayment(String id) {
            throw new IllegalStateException("нет платежа");
        }

        @Override
        public List<PaymentView> listPayments(Instant from, Instant to) {
            return List.of();
        }

        @Override
        public RefundView getRefund(String id) {
            throw new IllegalStateException("нет возврата");
        }

        @Override
        public List<RefundView> listRefunds(Instant from, Instant to) {
            return List.of();
        }
    }

    private static final class UtilityShopPort implements YooKassaPort {
        private int invoiceCalls;
        private int paymentCalls;

        @Override
        public String mode() {
            return "live";
        }

        @Override
        public InvoiceView createInvoice(InvoiceDraft draft) {
            invoiceCalls++;
            throw new IllegalStateException("ЮKassa отклонила create_invoice: forbidden Unspecified error. Transaction forbidden. Contact the Support Service");
        }

        @Override
        public InvoiceView getInvoice(String id) {
            throw new IllegalStateException("нет счёта");
        }

        @Override
        public PaymentView createPayment(BigDecimal amount, String currency, String description) {
            paymentCalls++;
            throw new IllegalStateException("ЮKassa отклонила create_payment: invalid_request Не указано платежное поручение для передачи в ГИС ЖКХ payment_orders");
        }

        @Override
        public PaymentView getPayment(String id) {
            throw new IllegalStateException("нет платежа");
        }

        @Override
        public List<PaymentView> listPayments(Instant from, Instant to) {
            return List.of();
        }

        @Override
        public RefundView getRefund(String id) {
            throw new IllegalStateException("нет возврата");
        }

        @Override
        public List<RefundView> listRefunds(Instant from, Instant to) {
            return List.of();
        }
    }
}
