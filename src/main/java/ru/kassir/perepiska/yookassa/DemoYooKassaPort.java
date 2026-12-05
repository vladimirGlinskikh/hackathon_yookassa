package ru.kassir.perepiska.yookassa;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import ru.kassir.perepiska.agent.ToolTrace;
import ru.kassir.perepiska.domain.InvoiceDraft;
import ru.kassir.perepiska.domain.MoneyText;

public final class DemoYooKassaPort implements YooKassaPort {

    private final ToolTrace trace;
    private final Clock clock;
    private final Map<String, InvoiceView> invoices = new ConcurrentHashMap<>();
    private final Map<String, PaymentView> payments = new ConcurrentHashMap<>();
    private final Map<String, RefundView> refunds = new ConcurrentHashMap<>();
    private final AtomicInteger invoiceCalls = new AtomicInteger();

    public DemoYooKassaPort(ToolTrace trace, Clock clock) {
        this.trace = trace;
        this.clock = clock;
    }

    @Override
    public String mode() {
        return "demo";
    }

    @Override
    public boolean supportsLocalPay() {
        return true;
    }

    public int createInvoiceCalls() {
        return invoiceCalls.get();
    }

    public void seedPayment(BigDecimal amount, String description) {
        String id = "pay-" + UUID.randomUUID().toString().substring(0, 8);
        payments.put(id, new PaymentView(id, "succeeded", amount.setScale(2), "RUB", description, null, Instant.now(clock)));
    }

    @Override
    public InvoiceView createInvoice(InvoiceDraft draft) {
        invoiceCalls.incrementAndGet();
        String id = "demo-" + UUID.randomUUID().toString().substring(0, 8);
        InvoiceView view = new InvoiceView(id, "pending", "/pay/" + id, draft.amount(), draft.currency(),
                draft.description(), null);
        invoices.put(id, view);
        trace.add("create_invoice", "mcp-demo", "Счёт " + id + " на " + MoneyText.rubles(draft.amount()));
        return view;
    }

    @Override
    public InvoiceView getInvoice(String id) {
        InvoiceView view = invoices.get(id);
        if (view == null) {
            throw new IllegalArgumentException("Счёт " + id + " не найден");
        }
        trace.add("get_invoice", "mcp-demo", id + " → " + view.status());
        return view;
    }

    @Override
    public void markPaid(String invoiceId) {
        InvoiceView current = invoices.get(invoiceId);
        if (current == null) {
            throw new IllegalArgumentException("Счёт " + invoiceId + " не найден");
        }
        String paymentId = "pay-" + invoiceId;
        payments.put(paymentId, new PaymentView(paymentId, "succeeded", current.amount(), current.currency(),
                current.description(), current.url(), Instant.now(clock)));
        invoices.put(invoiceId, new InvoiceView(current.id(), "succeeded", current.url(), current.amount(),
                current.currency(), current.description(), "succeeded"));
    }

    @Override
    public PaymentView createPayment(BigDecimal amount, String currency, String description) {
        String id = "pay-" + UUID.randomUUID().toString().substring(0, 8);
        PaymentView view = new PaymentView(id, "pending", amount.setScale(2), currency, description,
                "/pay/" + id, Instant.now(clock));
        payments.put(id, view);
        trace.add("create_payment", "mcp-demo", id + " на " + MoneyText.rubles(amount));
        return view;
    }

    @Override
    public PaymentView getPayment(String id) {
        PaymentView view = payments.get(id);
        if (view == null) {
            throw new IllegalArgumentException("Платёж " + id + " не найден");
        }
        trace.add("get_payment", "mcp-demo", id + " → " + view.status());
        return view;
    }

    @Override
    public List<PaymentView> listPayments(Instant from, Instant to) {
        List<PaymentView> found = payments.values().stream()
                .filter(payment -> !payment.createdAt().isBefore(from) && !payment.createdAt().isAfter(to))
                .toList();
        trace.add("get_payments_list", "mcp-demo", "Платежей за период: " + found.size());
        return found;
    }

    @Override
    public RefundView getRefund(String id) {
        RefundView view = refunds.get(id);
        if (view == null) {
            throw new IllegalArgumentException("Возврат " + id + " не найден");
        }
        trace.add("get_refund", "mcp-demo", id + " → " + view.status());
        return view;
    }

    @Override
    public List<RefundView> listRefunds(Instant from, Instant to) {
        List<RefundView> found = new ArrayList<>(refunds.values());
        trace.add("get_refunds_list", "mcp-demo", "Возвратов за период: " + found.size());
        return found.stream()
                .filter(refund -> !refund.createdAt().isBefore(from) && !refund.createdAt().isAfter(to))
                .toList();
    }

    public Map<String, InvoiceView> invoices() {
        return invoices;
    }
}
