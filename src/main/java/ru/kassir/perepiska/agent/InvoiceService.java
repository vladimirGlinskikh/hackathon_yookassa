package ru.kassir.perepiska.agent;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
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
        if (conversation.issueAttemptedThisTurn()) {
            return new IssueResult(false, conversation.issueMessageThisTurn(), null);
        }
        String paidId = newPaidId();
        YooKassaPort.InvoiceView view;
        try {
            view = port.createInvoice(draft);
        } catch (RuntimeException ex) {
            if (invoiceForbidden(ex)) {
                return paymentInsteadOfInvoice(conversation, draft, force, ex, paidId);
            }
            return failed(conversation, "Счёт не создан. " + ex.getMessage());
        }
        IssuedInvoice saved = save(paidId, "INVOICE", draft.customerDisplay(), draft.customerNormalized(), view.id(),
                view.amount(), view.currency(), view.description(), customerPayUrl(paidId, view.url()), view.status(),
                view.paymentStatus(), force && !conversation.duplicates().isEmpty(), linesText(draft));
        conversation.issued(saved, draft.fingerprint());
        YooKassaPort.InvoiceView publicView = new YooKassaPort.InvoiceView(
                view.id(), view.status(), saved.url(), view.amount(), view.currency(), view.description(),
                view.paymentStatus());
        return new IssueResult(true, ReplyText.issued(publicView, port.supportsLocalPay()), publicView);
    }

    /**
     * Часть магазинов принимает платежи через MCP, а счета запрещает: ответ
     * «Transaction forbidden». Ссылка на оплату той же суммы всё равно нужна продавцу.
     */
    private IssueResult paymentInsteadOfInvoice(ConversationBook.Conversation conversation, InvoiceDraft draft,
                                                 boolean force, RuntimeException invoiceError, String paidId) {
        YooKassaPort.PaymentView payment;
        try {
            payment = port.createPayment(draft.amount(), draft.currency(), draft.description());
        } catch (RuntimeException payError) {
            return failed(conversation, paymentRefusal(payError));
        }
        IssuedInvoice saved = save(paidId, "PAYMENT", draft.customerDisplay(), draft.customerNormalized(), payment.id(),
                payment.amount(), payment.currency(), payment.description(),
                customerPayUrl(paidId, payment.confirmationUrl()),
                payment.status(), payment.status(), force && !conversation.duplicates().isEmpty(), linesText(draft));
        conversation.issued(saved, draft.fingerprint());
        YooKassaPort.PaymentView publicPay = new YooKassaPort.PaymentView(
                payment.id(), payment.status(), payment.amount(), payment.currency(), payment.description(),
                saved.url(), payment.createdAt());
        String message = "ЮKassa счёт не выставила: " + invoiceError.getMessage()
                + "\nВместо страницы счёта создана ссылка на оплату той же суммы. Корзина и срок на ней не появятся.\n"
                + ReplyText.paymentLink(publicPay, port.supportsLocalPay());
        return new IssueResult(true, message, null);
    }

    private IssueResult failed(ConversationBook.Conversation conversation, String message) {
        conversation.noteIssueAttempt(message);
        return new IssueResult(false, message, null);
    }

    /**
     * Магазин ЖКХ требует объект payment_order в каждом платеже. MCP ЮKassa его не принимает,
     * документация прямо исключает MCP из оплаты ЖКУ. Чужие реквизиты подставлять нельзя.
     */
    private static String paymentRefusal(RuntimeException payError) {
        String pay = payError.getMessage() == null ? "" : payError.getMessage().toLowerCase(java.util.Locale.ROOT);
        if (pay.contains("payment_order") || pay.contains("гис жкх") || pay.contains("платежн") || pay.contains("платёжн")) {
            return "Счёт этому магазину ЮKassa не выставляет: создание счетов запрещено. "
                    + "Ссылку на оплату той же суммы тоже не создал: магазин ждёт платежное поручение для ГИС ЖКХ, "
                    + "а MCP ЮKassa такое поручение не передаёт. "
                    + "Обычные платежи без поручения и счета включает менеджер ЮKassa.";
        }
        return "Счёт не создан: ЮKassa запретила счета. Ссылку на оплату тоже не создал. " + payError.getMessage();
    }

    private static boolean invoiceForbidden(RuntimeException ex) {
        String text = ex.getMessage() == null ? "" : ex.getMessage().toLowerCase(java.util.Locale.ROOT);
        return text.contains("forbidden");
    }

    public String cancel(String conversationId) {
        book.open(conversationId).clearDraft();
        return "Черновик отменил. Счёт в ЮKassa не создавался.";
    }

    public List<IssuedInvoice> refresh(String customerQuery) {
        List<IssuedInvoice> rows = select(customerQuery);
        for (IssuedInvoice row : rows) {
            refreshOne(row);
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
        List<YooKassaPort.RefundView> refunds;
        try {
            refunds = port.listRefunds(start.toInstant(), start.plusDays(1).toInstant());
        } catch (RuntimeException ex) {
            return "Список возвратов ЮKassa не отдала: " + ex.getMessage()
                    + " Создать возврат через MCP всё равно нельзя.";
        }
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
        String paidId = newPaidId();
        YooKassaPort.PaymentView view = port.createPayment(amount, portCurrency(), description);
        IssuedInvoice saved = save(paidId, "PAYMENT", "", "", view.id(), view.amount(), view.currency(),
                view.description(), customerPayUrl(paidId, view.confirmationUrl()), view.status(), view.status(),
                false, "");
        book.open(conversationId).issued(saved, "payment|" + view.id());
        YooKassaPort.PaymentView publicPay = new YooKassaPort.PaymentView(
                view.id(), view.status(), view.amount(), view.currency(), view.description(), saved.url(),
                view.createdAt());
        return ReplyText.paymentLink(publicPay, port.supportsLocalPay());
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

    public Optional<IssuedInvoice> findIssued(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        return ledger.findById(id).or(() -> ledger.findByExternalId(id));
    }

    public Optional<IssuedInvoice> paidInfo(String id) {
        Optional<IssuedInvoice> row = findIssued(id);
        row.ifPresent(this::refreshOne);
        return findIssued(id);
    }

    private void refreshOne(IssuedInvoice row) {
        try {
            if ("INVOICE".equals(row.kind())) {
                YooKassaPort.InvoiceView fresh = port.getInvoice(row.externalId());
                String status = paid(fresh.status(), fresh.paymentStatus()) ? "succeeded" : fresh.status();
                ledger.updateStatus(row.externalId(), status, fresh.paymentStatus());
                if (paid(status, fresh.paymentStatus())) {
                    return;
                }
            } else if ("PAYMENT".equals(row.kind())) {
                YooKassaPort.PaymentView fresh = port.getPayment(row.externalId());
                ledger.updateStatus(row.externalId(), fresh.status(), fresh.status());
                if (paid(fresh.status())) {
                    return;
                }
            }
        } catch (RuntimeException ignored) {
            // Статус в журнале остаётся прежним, ниже сверка со списком платежей.
        }
        matchSucceededPayment(row);
    }

    private void matchSucceededPayment(IssuedInvoice row) {
        try {
            ZonedDateTime start = LocalDate.now(clock.withZone(zone)).atStartOfDay(zone);
            for (YooKassaPort.PaymentView payment : port.listPayments(start.toInstant(), start.plusDays(1).toInstant())) {
                if (!paid(payment.status())) {
                    continue;
                }
                boolean sameId = row.externalId().equals(payment.id());
                boolean sameAmount = payment.amount().compareTo(row.amount()) == 0;
                boolean sameDescription = payment.description() != null && payment.description().equals(row.description());
                if (sameId || (sameAmount && sameDescription)) {
                    ledger.updateStatus(row.externalId(), "succeeded", payment.status());
                    return;
                }
            }
        } catch (RuntimeException ignored) {
            // Список платежей недоступен, ход не блокируется.
        }
    }

    public static boolean paid(String... statuses) {
        for (String status : statuses) {
            if ("succeeded".equals(status) || "waiting_for_capture".equals(status)) {
                return true;
            }
        }
        return false;
    }

    public String checkoutUrl(IssuedInvoice row) {
        if (port.supportsLocalPay()) {
            return row.url();
        }
        try {
            if ("INVOICE".equals(row.kind())) {
                String url = port.getInvoice(row.externalId()).url();
                if (url != null && !url.isBlank()) {
                    return url;
                }
            }
        } catch (RuntimeException ignored) {
            // Счёт могли заменить ссылкой на платёж.
        }
        try {
            String url = port.getPayment(row.externalId()).confirmationUrl();
            if (url != null && !url.isBlank()) {
                return url;
            }
        } catch (RuntimeException ignored) {
            // Оставим сохранённую ссылку.
        }
        return row.url();
    }

    private String customerPayUrl(String localId, String fallbackUrl) {
        if (port.supportsLocalPay()) {
            return fallbackUrl;
        }
        String origin = TurnContext.origin();
        if (origin == null || origin.isBlank() || localId == null || localId.isBlank()) {
            return fallbackUrl;
        }
        return origin.replaceAll("/$", "") + "/pay/" + localId;
    }

    private static String newPaidId() {
        String paidId = UUID.randomUUID().toString();
        TurnContext.setPaidId(paidId);
        return paidId;
    }

    private IssuedInvoice save(String localId, String kind, String customer, String normalized, String externalId,
                               BigDecimal amount, String currency, String description, String url, String status,
                               String paymentStatus, boolean overridden, String linesText) {
        String id = localId == null || localId.isBlank() ? UUID.randomUUID().toString() : localId;
        IssuedInvoice invoice = new IssuedInvoice(id, externalId, kind, customer, normalized,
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
