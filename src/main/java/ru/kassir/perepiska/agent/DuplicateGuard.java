package ru.kassir.perepiska.agent;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

import ru.kassir.perepiska.domain.CustomerNames;
import ru.kassir.perepiska.domain.InvoiceDraft;
import ru.kassir.perepiska.domain.MoneyText;
import ru.kassir.perepiska.ledger.InvoiceLedger;
import ru.kassir.perepiska.ledger.IssuedInvoice;
import ru.kassir.perepiska.yookassa.YooKassaPort;

public final class DuplicateGuard {

    public record Hit(String source, String summary) {
    }

    public record Report(List<Hit> hits, String paymentsNote) {
        public boolean blocked() {
            return !hits.isEmpty();
        }
    }

    private final InvoiceLedger ledger;
    private final YooKassaPort port;
    private final ZoneId zone;

    public DuplicateGuard(InvoiceLedger ledger, YooKassaPort port, ZoneId zone) {
        this.ledger = ledger;
        this.port = port;
        this.zone = zone;
    }

    public Report find(InvoiceDraft draft, Instant now) {
        ZonedDateTime start = LocalDate.ofInstant(now, zone).atStartOfDay(zone);
        Instant from = start.toInstant();
        Instant to = start.plusDays(1).minusNanos(1).toInstant();
        List<Hit> hits = new ArrayList<>();
        for (IssuedInvoice row : ledger.since(from)) {
            if (!row.customerNormalized().equals(draft.customerNormalized())) {
                continue;
            }
            if (row.amount().compareTo(draft.amount()) != 0 || "canceled".equals(row.status())) {
                continue;
            }
            hits.add(new Hit("ledger", row.customerDisplay() + ", " + MoneyText.rubles(row.amount())
                    + ", " + row.kind().toLowerCase() + " " + row.externalId()));
        }
        String note;
        try {
            var payments = port.listPayments(from, to);
            note = "Платежей за сегодня в ЮKassa: " + payments.size() + ".";
            for (var payment : payments) {
                if (payment.amount().compareTo(draft.amount()) != 0) {
                    continue;
                }
                if (!describes(payment.description(), draft.customerNormalized())) {
                    continue;
                }
                hits.add(new Hit("payment", "Платёж " + payment.id() + " на " + MoneyText.rubles(payment.amount())
                        + ", «" + payment.description() + "»"));
            }
        } catch (RuntimeException ex) {
            note = "Журнал проверен. Список платежей ЮKassa сейчас недоступен: " + ex.getMessage();
        }
        return new Report(List.copyOf(hits), note);
    }

    static boolean describes(String description, String customerNormalized) {
        if (description == null || description.isBlank() || customerNormalized.isBlank()) {
            return false;
        }
        return CustomerNames.normalize(description).contains(customerNormalized);
    }
}
