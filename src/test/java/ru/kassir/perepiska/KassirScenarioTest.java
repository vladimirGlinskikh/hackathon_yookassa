package ru.kassir.perepiska;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;

import ru.kassir.perepiska.agent.ConversationBook;
import ru.kassir.perepiska.agent.InvoiceService;
import ru.kassir.perepiska.agent.RulesBrain;
import ru.kassir.perepiska.agent.ToolTrace;
import ru.kassir.perepiska.domain.Confirmation;
import ru.kassir.perepiska.domain.CustomerNames;
import ru.kassir.perepiska.domain.MoneyText;
import ru.kassir.perepiska.domain.OrderParser;
import ru.kassir.perepiska.ledger.MemoryInvoiceLedger;
import ru.kassir.perepiska.yookassa.DemoYooKassaPort;

class KassirScenarioTest {

    private static final String MARINA = "Марине Ивановой счёт: 2 худи по 3500 и доставка 500, скидка 10%, оплатить до пятницы, в описании заказ 184";
    private static final ZoneId ZONE = ZoneId.of("Europe/Moscow");

    @Test
    void marinaDraftWaitsForConfirmationAndCatchesTheSameAmountToday() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-05T09:00:00Z"), ZONE);
        ToolTrace trace = new ToolTrace();
        DemoYooKassaPort port = new DemoYooKassaPort(trace, clock);
        InvoiceService invoices = new InvoiceService(
                new OrderParser(clock, ZONE, "RUB"),
                new MemoryInvoiceLedger(),
                port,
                new ConversationBook(),
                clock,
                ZONE
        );
        RulesBrain brain = new RulesBrain(invoices);
        String id = "demo";

        String draft = turn(invoices, brain, trace, id, MARINA);
        assertTrue(draft.contains("Марина Иванова"), draft);
        assertTrue(draft.contains(MoneyText.rubles(new BigDecimal("6800.00"))));
        assertTrue(draft.contains("11 декабря 2026"));
        assertTrue(draft.contains("заказ 184"));
        assertTrue(trace.list().stream().anyMatch(call -> call.name().equals("get_payments")));
        assertEquals(0, port.createInvoiceCalls());

        String issued = turn(invoices, brain, trace, id, "Подтверждаю, выставляй счёт");
        assertTrue(issued.contains("/pay/"));
        assertEquals(1, port.createInvoiceCalls());
        assertTrue(trace.list().stream().anyMatch(call -> call.name().equals("create_invoice")));
        String invoiceId = issued.replaceAll("(?s).*Ссылка: (/pay/\\S+).*", "$1").substring("/pay/".length());

        port.markPaid(invoiceId);
        String status = turn(invoices, brain, trace, id, "Марина оплатила?");
        assertTrue(status.contains("оплачен"));
        assertTrue(trace.list().stream().anyMatch(call -> call.name().equals("get_invoice")));

        String duplicate = turn(invoices, brain, trace, id, MARINA);
        assertTrue(duplicate.contains("Счёт не создаю"));
        assertEquals(1, port.createInvoiceCalls());

        String forced = turn(invoices, brain, trace, id, "Всё равно выстави счёт");
        assertTrue(forced.contains("выставлен"));
        assertEquals(2, port.createInvoiceCalls());
    }

    @Test
    void namesAndExternalPaymentAreTheSameCustomer() {
        assertEquals("Марина Иванова", CustomerNames.toNominative("Марине Ивановой"));
        assertEquals("Анна Смирнова", CustomerNames.toNominative("Анне Смирновой"));
        assertEquals("Иван Петров", CustomerNames.toNominative("Ивану Петрову"));
        assertEquals("Сергей", CustomerNames.toNominative("Сергею"));

        Clock clock = Clock.fixed(Instant.parse("2026-12-05T09:00:00Z"), ZONE);
        ToolTrace trace = new ToolTrace();
        DemoYooKassaPort port = new DemoYooKassaPort(trace, clock);
        port.seedPayment(new BigDecimal("1000.00"), "Марина Иванова, заказ 9");
        InvoiceService invoices = new InvoiceService(
                new OrderParser(clock, ZONE, "RUB"),
                new MemoryInvoiceLedger(),
                port,
                new ConversationBook(),
                clock,
                ZONE
        );
        String reply = turn(invoices, new RulesBrain(invoices), trace, "other",
                "Марине Ивановой счёт: 1 худи по 1000, оплатить до пятницы");
        assertTrue(reply.contains("Счёт не создаю"));
        assertEquals(0, port.createInvoiceCalls());
        assertTrue(Confirmation.confirms("Подтверждаю, выставляй счёт"));
    }

    @Test
    void naturalPhraseWithoutTemplateBecomesDraft() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-05T09:00:00Z"), ZONE);
        ToolTrace trace = new ToolTrace();
        DemoYooKassaPort port = new DemoYooKassaPort(trace, clock);
        InvoiceService invoices = new InvoiceService(
                new OrderParser(clock, ZONE, "RUB"),
                new MemoryInvoiceLedger(),
                port,
                new ConversationBook(),
                clock,
                ZONE
        );
        String draft = turn(invoices, new RulesBrain(invoices), trace, "vladlen",
                "Владлену Миленкову ботинки за 5900, оплатить до пятницы");
        assertTrue(draft.contains("Владлен Миленков"), draft);
        assertTrue(draft.contains("Ботинки"), draft);
        assertTrue(draft.contains(MoneyText.rubles(new BigDecimal("5900.00"))), draft);
        assertTrue(draft.contains("11 декабря 2026"), draft);
        assertEquals(0, port.createInvoiceCalls());
    }

    private static String turn(InvoiceService invoices, RulesBrain brain, ToolTrace trace, String id, String message) {
        boolean force = Confirmation.overrides(message);
        boolean confirm = !Confirmation.cancels(message) && (force || Confirmation.confirms(message));
        invoices.beginTurn(id, confirm);
        trace.clear();
        return brain.reply(id, message, confirm, force);
    }
}
