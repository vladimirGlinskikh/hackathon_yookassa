package ru.kassir.perepiska.web;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.http.MediaType;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseBody;

import ru.kassir.perepiska.agent.ConversationBook;
import ru.kassir.perepiska.agent.InvoiceService;
import ru.kassir.perepiska.agent.KassirBrain;
import ru.kassir.perepiska.agent.ToolTrace;
import ru.kassir.perepiska.agent.TurnContext;
import ru.kassir.perepiska.config.ShopProperties;
import ru.kassir.perepiska.domain.Confirmation;
import ru.kassir.perepiska.domain.InvoiceDraft;
import ru.kassir.perepiska.domain.MoneyText;
import ru.kassir.perepiska.ledger.IssuedInvoice;
import ru.kassir.perepiska.yookassa.YooKassaPort;

@Controller
public class ChatController {

    private final KassirBrain brain;
    private final InvoiceService invoices;
    private final ToolTrace trace;
    private final ShopProperties shop;

    public ChatController(KassirBrain brain, InvoiceService invoices, ToolTrace trace, ShopProperties shop) {
        this.brain = brain;
        this.invoices = invoices;
        this.trace = trace;
        this.shop = shop;
    }

    @GetMapping(value = "/api/shop", produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public ShopResponse shop() {
        return new ShopResponse(shop.shopName(), invoices.port().mode(), brain.name(),
                "GigaChat-2-Max".equals(brain.name()), shop.timezone());
    }

    @PostMapping(value = "/api/chat", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public ChatResponse chat(@RequestBody ChatRequest request) {
        String message = request.message() == null ? "" : request.message().trim();
        ConversationBook.Conversation conversation = invoices.book().open(request.conversationId());
        boolean cancel = Confirmation.cancels(message);
        boolean force = !cancel && Confirmation.overrides(message);
        boolean confirm = !cancel && (force || Confirmation.confirms(message));
        invoices.beginTurn(conversation.id(), confirm);
        trace.clear();
        TurnContext.open(conversation.id(), confirm, force);
        try {
            String reply;
            try {
                reply = brain.reply(conversation.id(), message, confirm, force);
            } catch (RuntimeException ex) {
                reply = "Не получилось. " + ex.getMessage();
            }
            ConversationBook.Conversation current = invoices.book().open(conversation.id());
            return new ChatResponse(
                    current.id(),
                    reply,
                    brain.name(),
                    shop.shopName(),
                    invoices.port().mode(),
                    draftOf(current.draft(), current.duplicates()),
                    invoiceOf(invoices.fresh(current.lastInvoice())),
                    trace.list()
            );
        } finally {
            TurnContext.close();
        }
    }

    @GetMapping(value = "/pay/{id}", produces = MediaType.TEXT_HTML_VALUE)
    @ResponseBody
    public String payPage(@PathVariable String id) {
        YooKassaPort port = invoices.port();
        try {
            YooKassaPort.InvoiceView invoice = port.getInvoice(id);
            return payHtml(invoice.id(), invoice.description(), invoice.amount(), invoice.status(), port.supportsLocalPay());
        } catch (RuntimeException invoiceMiss) {
            try {
                YooKassaPort.PaymentView payment = port.getPayment(id);
                return payHtml(payment.id(), payment.description(), payment.amount(), payment.status(), port.supportsLocalPay());
            } catch (RuntimeException paymentMiss) {
                return payHtml(id, "Счёт не найден", null, "missing", false);
            }
        }
    }

    @PostMapping(value = "/pay/{id}", produces = MediaType.TEXT_HTML_VALUE)
    @ResponseBody
    public String pay(@PathVariable String id) {
        if (!invoices.port().supportsLocalPay()) {
            return payHtml(id, "Оплата на стороне ЮKassa", null, "live", false);
        }
        invoices.port().markPaid(id);
        return payPage(id);
    }

    private static DraftResponse draftOf(InvoiceDraft draft, List<ru.kassir.perepiska.agent.DuplicateGuard.Hit> hits) {
        if (draft == null) {
            return null;
        }
        List<LineResponse> lines = draft.lines().stream()
                .map(line -> new LineResponse(line.title(), line.quantity(), MoneyText.rubles(line.unitPrice()),
                        MoneyText.rubles(line.discountUnit()), MoneyText.rubles(line.lineTotal())))
                .toList();
        List<String> duplicates = hits.stream().map(ru.kassir.perepiska.agent.DuplicateGuard.Hit::summary).toList();
        return new DraftResponse(draft.customerDisplay(), MoneyText.rubles(draft.amount()), draft.dueDate().toString(),
                draft.description(), lines, duplicates);
    }

    private static InvoiceResponse invoiceOf(IssuedInvoice invoice) {
        if (invoice == null) {
            return null;
        }
        return new InvoiceResponse(invoice.externalId(), invoice.url(), invoice.status(),
                MoneyText.rubles(invoice.amount()), invoice.customerDisplay());
    }

    private String payHtml(String id, String description, BigDecimal amount, String status, boolean canPay) {
        String sum = amount == null ? "" : MoneyText.rubles(amount);
        boolean paid = "succeeded".equals(status);
        String action = canPay && !paid && !"missing".equals(status)
                ? "<form method=\"post\"><button type=\"submit\">Оплатить</button></form>"
                : "";
        String state = switch (status) {
            case "succeeded" -> "Оплачено";
            case "pending" -> "Ждёт оплаты";
            case "missing" -> "Не найден";
            default -> status;
        };
        return """
                <!DOCTYPE html>
                <html lang="ru"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
                <title>Счёт %s</title>
                <link rel="stylesheet" href="/app.css"></head>
                <body class="pay"><main>
                <p class="eyebrow">%s</p>
                <h1>%s</h1>
                <p class="sum">%s</p>
                <p>%s</p>
                <p class="state">%s</p>
                %s
                <p><a href="/">Вернуться к кассиру</a></p>
                </main></body></html>
                """.formatted(esc(id), esc(shop.shopName()), esc(description), esc(sum), esc(id), esc(state), action);
    }

    private static String esc(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    public record ChatRequest(String conversationId, String message) {
    }

    public record ShopResponse(String shopName, String mode, String brain, boolean gigachat, String timezone) {
    }

    public record LineResponse(String title, int quantity, String unitPrice, String discountUnit, String lineTotal) {
    }

    public record DraftResponse(String customer, String amount, String dueDate, String description,
                                List<LineResponse> lines, List<String> duplicates) {
    }

    public record InvoiceResponse(String id, String url, String status, String amount, String customer) {
    }

    public record ChatResponse(String conversationId, String reply, String brain, String shopName, String mode,
                               DraftResponse draft, InvoiceResponse invoice, List<ToolTrace.Call> tools) {
    }
}
