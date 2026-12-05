package ru.kassir.perepiska.agent;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import ru.kassir.perepiska.domain.InvoiceCalculator;
import ru.kassir.perepiska.domain.InvoiceDraft;
import ru.kassir.perepiska.domain.MoneyText;
import ru.kassir.perepiska.domain.OrderParser;
import ru.kassir.perepiska.ledger.InvoiceLedger;
import ru.kassir.perepiska.ledger.IssuedInvoice;
import ru.kassir.perepiska.yookassa.YooKassaPort;

public class InvoiceService {

    public record ProposeResult(InvoiceDraft draft, DuplicateGuard.Report report, List<String> problems) {
        public boolean ok() {
            return problems.isEmpty() && draft != null;
        }
    }

    public record IssueResult(boolean ok, String message, YooKassaPort.InvoiceView invoice) {
    }

    private final OrderParser parser;
    private final InvoiceLedger ledger;
    private final YooKassaPort port;
    private final DuplicateGuard guard;
    private final ConversationBook book;
    private final Clock clock;
    private final ZoneId zone;

    public InvoiceService(OrderParser parser, InvoiceLedger ledger, YooKassaPort port, ConversationBook book, Clock clock, ZoneId zone) {
        this.parser = parser;
        this.ledger = ledger;
        this.port = port;
        this.guard = new DuplicateGuard(ledger, port, zone);
        this.book = book;
        this.clock = clock;
        this.zone = zone;
    }

    public ConversationBook book() {
        return book;
    }

    public YooKassaPort port() {
        return port;
    }

    public IssuedInvoice fresh(IssuedInvoice snapshot) {
        if (snapshot == null) {
            return null;
        }
        return ledger.findByExternalId(snapshot.externalId()).orElse(snapshot);
    }

    public OrderParser parser() {
        return parser;
    }

    public ZoneId zone() {
        return zone;
    }

    public void beginTurn(String conversationId, boolean armed) {
        ConversationBook.Conversation conversation = book.open(conversationId);
        conversation.beginTurn();
        conversation.arm(armed);
    }

    public ProposeResult propose(String conversationId, String orderText) {
        OrderParser.ParsedOrder parsed = parser.parse(orderText);
        if (!parsed.complete()) {
            return new ProposeResult(null, null, parsed.problems());
        }
        InvoiceDraft draft = InvoiceCalculator.price(parsed, portCurrency());
        DuplicateGuard.Report report = guard.find(draft, Instant.now(clock));
        book.open(conversationId).remember(draft, report.hits(), report.paymentsNote());
        return new ProposeResult(draft, report, List.of());
    }

    public IssueResult issue(String conversationId, boolean force) {
        ConversationBook.Conversation conversation = book.open(conversationId);
        InvoiceDraft draft = conversation.draft();
        if (draft == null) {
            return new IssueResult(false, "Черновика нет. Сначала опишите заказ.", null);
        }
        if (!conversation.armed()) {
            return new IssueResult(false, "Нет подтверждения продавца. Счёт не создан.", null);
        }
        if (!conversation.duplicates().isEmpty() && !force) {
            return new IssueResult(false, ReplyText.draft(draft, new DuplicateGuard.Report(conversation.duplicates(), conversation.paymentsNote()), zone), null);
        }
        if (conversation.issuedThisTurn() && draft.fingerprint().equals(conversation.issuedFingerprint())
                && conversation.lastInvoice() != null) {
            IssuedInvoice existing = conversation.lastInvoice();
            return new IssueResult(true, "Этот черновик уже выставлен: " + existing.externalId(),
                    new YooKassaPort.InvoiceView(existing.externalId(), existing.status(), existing.url(),
                            existing.amount(), existing.currency(), existing.description(), existing.paymentStatus()));
        }
        YooKassaPort.InvoiceView view = port.createInvoice(draft);
        IssuedInvoice saved = save("INVOICE", draft.customerDisplay(), draft.customerNormalized(), view.id(),
                view.amount(), view.currency(), view.description(), view.url(), view.status(), view.paymentStatus(),
                force && !conversation.duplicates().isEmpty(), linesText(draft));
        conversation.issued(saved, draft.fingerprint());
        return new IssueResult(true, ReplyText.issued(view, port.supportsLocalPay()), view);
    }

    public String cancel(String conversationId) {
        book.open(conversationId).clearDraft();
        return "Черновик отменил. Счёт в ЮKassa не создавался.";
    }

    public List<IssuedInvoice> refresh(String customerQuery) {
        List<IssuedInvoice> rows = select(customerQuery);
        for (IssuedInvoice row : rows) {
            try {
                if ("INVOICE".equals(row.kind())) {
                    YooKassaPort.InvoiceView fresh = port.getInvoice(row.externalId());
                    String status = fresh.paymentStatus() != null && "succeeded".equals(fresh.paymentStatus())
                            ? "succeeded" : fresh.status();
                    ledger.updateStatus(row.externalId(), status, fresh.paymentStatus());
                } else if ("PAYMENT".equals(row.kind())) {
                    YooKassaPort.PaymentView fresh = port.getPayment(row.externalId());
                    ledger.updateStatus(row.externalId(), fresh.status(), fresh.status());
                }
            } catch (RuntimeException ignored) {
                // Статус в журнале остаётся прежним, продавец видит последнюю известную цифру.
            }
        }
        return select(customerQuery);
    }

    public String paymentsToday() {
        ZonedDateTime start = LocalDate.now(clock.withZone(zone)).atStartOfDay(zone);
        List<YooKassaPort.PaymentView> payments = port.listPayments(start.toInstant(), start.plusDays(1).toInstant());
        if (payments.isEmpty()) {
            return "За сегодня платежей в ЮKassa нет.";
        }
        StringBuilder out = new StringBuilder("Платежи за сегодня:\n");
        for (YooKassaPort.PaymentView payment : payments) {
            out.append("— ").append(payment.id()).append(", ").append(MoneyText.rubles(payment.amount()))
                    .append(", ").append(payment.status());
            if (payment.description() != null && !payment.description().isBlank()) {
                out.append(", ").append(payment.description());
            }
            out.append('\n');
        }
        return out.toString().trim();
    }

    public String refundsToday() {
        ZonedDateTime start = LocalDate.now(clock.withZone(zone)).atStartOfDay(zone);
        List<YooKassaPort.RefundView> refunds = port.listRefunds(start.toInstant(), start.plusDays(1).toInstant());
        if (refunds.isEmpty()) {
            return "За сегодня возвратов нет. Создать возврат через MCP ЮKassa нельзя: сервер только показывает уже сделанные.";
        }
        StringBuilder out = new StringBuilder("Возвраты за сегодня:\n");
        for (YooKassaPort.RefundView refund : refunds) {
            out.append("— ").append(refund.id()).append(", платёж ").append(refund.paymentId())
                    .append(", ").append(MoneyText.rubles(refund.amount())).append(", ").append(refund.status()).append('\n');
        }
        return out.toString().trim();
    }

    public String simplePayment(String conversationId, BigDecimal amount, String description, boolean armed) {
        if (!armed) {
            return "Ссылку не создал: нужно явное подтверждение.";
        }
        YooKassaPort.PaymentView view = port.createPayment(amount, portCurrency(), description);
        IssuedInvoice saved = save("PAYMENT", "", "", view.id(), view.amount(), view.currency(),
                view.description(), view.confirmationUrl(), view.status(), view.status(), false, "");
        book.open(conversationId).issued(saved, "payment|" + view.id());
        return ReplyText.paymentLink(view, port.supportsLocalPay());
    }

    private List<IssuedInvoice> select(String customerQuery) {
        if (customerQuery == null || customerQuery.isBlank()) {
            return ledger.all();
        }
        String query = ru.kassir.perepiska.domain.CustomerNames.normalize(customerQuery);
        List<IssuedInvoice> found = new ArrayList<>();
        for (IssuedInvoice row : ledger.all()) {
            String name = row.customerNormalized();
            if (name == null || name.isBlank()) {
                continue;
            }
            String first = name.split(" ")[0];
            String last = name.substring(name.lastIndexOf(' ') + 1);
            if (query.contains(name) || name.contains(query) || query.contains(first) || query.contains(last)) {
                found.add(row);
            }
        }
        return found;
    }

    private IssuedInvoice save(String kind, String customer, String normalized, String externalId, BigDecimal amount,
                               String currency, String description, String url, String status, String paymentStatus,
                               boolean overridden, String linesText) {
        IssuedInvoice invoice = new IssuedInvoice(UUID.randomUUID().toString(), externalId, kind, customer, normalized,
                amount, currency, description, url, status, paymentStatus, Instant.now(clock), overridden, linesText);
        ledger.save(invoice);
        return invoice;
    }

    private String portCurrency() {
        return "RUB";
    }

    static String linesText(InvoiceDraft draft) {
        StringBuilder out = new StringBuilder();
        for (InvoiceDraft.Line line : draft.lines()) {
            if (!out.isEmpty()) {
                out.append(';');
            }
            out.append(line.title()).append('|').append(line.quantity()).append('|')
                    .append(MoneyText.plain(line.unitPrice())).append('|')
                    .append(MoneyText.plain(line.discountUnit())).append('|').append(line.kind());
        }
        return out.toString();
    }
}
