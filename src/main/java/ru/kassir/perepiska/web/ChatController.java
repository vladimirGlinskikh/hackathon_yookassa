package ru.kassir.perepiska.web;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.MediaType;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import org.springframework.web.servlet.view.RedirectView;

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
    public ChatResponse chat(@RequestBody ChatRequest request, HttpServletRequest http) {
        String message = request.message() == null ? "" : request.message().trim();
        ConversationBook.Conversation conversation = invoices.book().open(request.conversationId());
        boolean cancel = Confirmation.cancels(message);
        boolean force = !cancel && Confirmation.overrides(message);
        boolean confirm = !cancel && (force || Confirmation.confirms(message));
        invoices.beginTurn(conversation.id(), confirm);
        trace.clear();
        TurnContext.open(conversation.id(), confirm, force, origin(http));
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
    public String payPage(@PathVariable String id, HttpServletRequest http) {
        YooKassaPort port = invoices.port();
        var row = invoices.findIssued(id);
        if (row.isPresent()) {
            IssuedInvoice invoice = row.get();
            if (port.supportsLocalPay()) {
                return payHtml(invoice.externalId(), invoice.description(), invoice.amount(), invoice.status(), true);
            }
            return livePayHtml(id, invoice, invoices.checkoutUrl(invoice), origin(http));
        }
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

    @PostMapping("/pay/{id}")
    public RedirectView pay(@PathVariable String id) {
        if (!invoices.port().supportsLocalPay()) {
            return new RedirectView("/paid/" + id, true);
        }
        invoices.port().markPaid(id);
        return new RedirectView("/paid/" + id, true);
    }

    @GetMapping("/paid/{id}")
    public RedirectView paidReturn(@PathVariable String id) {
        invoices.paidInfo(id);
        return new RedirectView("/?paid=" + id, true);
    }

    @GetMapping(value = "/api/paid/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public PaidResponse paidStatus(@PathVariable String id) {
        Optional<IssuedInvoice> row = invoices.paidInfo(id);
        if (row.isEmpty()) {
            return new PaidResponse(id, "missing", "", "", false);
        }
        IssuedInvoice invoice = row.get();
        boolean ok = InvoiceService.paid(invoice.status(), invoice.paymentStatus());
        return new PaidResponse(invoice.externalId(), invoice.status(), MoneyText.rubles(invoice.amount()),
                invoice.description(), ok);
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

    private String livePayHtml(String id, IssuedInvoice invoice, String checkout, String origin) {
        String sum = MoneyText.rubles(invoice.amount());
        boolean paid = "succeeded".equals(invoice.status()) || "succeeded".equals(invoice.paymentStatus());
        if (paid) {
            return payHtml(id, invoice.description(), invoice.amount(), "succeeded", false);
        }
        String yoo = checkout == null ? "" : checkout;
        String back = origin.replaceAll("/$", "") + "/paid/" + id;
        if (!yoo.isBlank()) {
            String sep = yoo.contains("?") ? "&" : "?";
            yoo = yoo + sep + "return_url=" + java.net.URLEncoder.encode(back, java.nio.charset.StandardCharsets.UTF_8);
        }
        return "<!DOCTYPE html>\n"
                + "<html lang=\"ru\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n"
                + "<title>Оплата " + esc(id) + "</title>\n"
                + "<link rel=\"stylesheet\" href=\"/app.css\"></head>\n"
                + "<body class=\"pay\"><main>\n"
                + "<p class=\"eyebrow\">" + esc(shop.shopName()) + "</p>\n"
                + "<h1>" + esc(invoice.description()) + "</h1>\n"
                + "<p class=\"sum\">" + esc(sum) + "</p>\n"
                + "<p class=\"state\">ЮKassa откроется в новой вкладке. Эта страница останется здесь и покажет успех после оплаты.</p>\n"
                + "<p><a class=\"link\" id=\"go\" href=\"" + esc(yoo) + "\" target=\"_blank\" rel=\"opener\">Оплатить в ЮKassa</a></p>\n"
                + "<p><a href=\"/paid/" + esc(id) + "\">Вернуться на сайт</a></p>\n"
                + "<script>\n"
                + "const go = document.getElementById(\"go\");\n"
                + "if (go && go.href) { window.open(go.href, \"yookassa-pay\"); }\n"
                + "async function tick() {\n"
                + "  try {\n"
                + "    const data = await fetch(\"/api/paid/" + esc(id) + "\").then((r) => r.json());\n"
                + "    if (data.paid) { location.replace(\"/paid/" + esc(id) + "\"); return; }\n"
                + "  } catch (e) {}\n"
                + "  setTimeout(tick, 2000);\n"
                + "}\n"
                + "tick();\n"
                + "</script>\n"
                + "</main></body></html>\n";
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
                <p><a href="/paid/%s">Вернуться на сайт</a></p>
                </main></body></html>
                """.formatted(esc(id), esc(shop.shopName()), esc(description), esc(sum), esc(id), esc(state), action, esc(id));
    }

    private String origin(HttpServletRequest request) {
        String configured = shop.publicUrl();
        if (configured != null && !configured.isBlank()) {
            return configured.replaceAll("/$", "");
        }
        return ServletUriComponentsBuilder.fromRequest(request).replacePath(null).replaceQuery(null).build().toUriString();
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

    public record PaidResponse(String id, String status, String amount, String description, boolean paid) {
    }
}
