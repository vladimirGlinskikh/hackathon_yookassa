package ru.kassir.perepiska.yookassa;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import ru.kassir.perepiska.agent.ToolTrace;
import ru.kassir.perepiska.agent.TurnContext;
import ru.kassir.perepiska.domain.DueDateResolver;
import ru.kassir.perepiska.domain.InvoiceDraft;
import ru.kassir.perepiska.domain.MoneyText;

public final class McpYooKassaPort implements YooKassaPort {

    private final List<McpSyncClient> clients;
    private final ToolTrace trace;
    private final JsonMapper json;

    public McpYooKassaPort(List<McpSyncClient> clients, ToolTrace trace, JsonMapper json) {
        this.clients = clients;
        this.trace = trace;
        this.json = json;
    }

    @Override
    public String mode() {
        return "live";
    }

    @Override
    public InvoiceView createInvoice(InvoiceDraft draft) {
        List<Map<String, Object>> cart = new ArrayList<>();
        for (InvoiceDraft.Line line : draft.lines()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("description", line.title());
            item.put("quantity", line.quantity());
            item.put("price", YooKassaPort.amount(line.unitPrice(), draft.currency()));
            if (line.discountUnit().compareTo(line.unitPrice()) != 0) {
                item.put("discount_price", YooKassaPort.amount(line.discountUnit(), draft.currency()));
            }
            cart.add(item);
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("amount", YooKassaPort.amount(draft.amount(), draft.currency()));
        args.put("expires_at", DueDateResolver.isoUtc(draft.expiresAt()));
        args.put("cart", cart);
        args.put("description", draft.description());
        putReturnUrl(args);
        JsonNode node = call("create_invoice", args);
        return invoice(node);
    }

    @Override
    public InvoiceView getInvoice(String id) {
        return invoice(call("get_invoice", Map.of("id", id)));
    }

    @Override
    public PaymentView createPayment(BigDecimal amount, String currency, String description) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("amount", YooKassaPort.amount(amount, currency));
        args.put("description", description);
        putReturnUrl(args);
        return payment(call("create_payment", args), Instant.now());
    }

    @Override
    public PaymentView getPayment(String id) {
        return payment(call("get_payment", Map.of("id", id)), null);
    }

    @Override
    public List<PaymentView> listPayments(Instant from, Instant to) {
        JsonNode node = call("get_payments", Map.of(
                "created_at_gte", DueDateResolver.isoUtc(from),
                "created_at_lte", DueDateResolver.isoUtc(to),
                "limit", 100
        ));
        List<PaymentView> views = new ArrayList<>();
        for (JsonNode item : items(node)) {
            views.add(payment(item, parseInstant(item.path("created_at").asText(null))));
        }
        trace.add("get_payments", "mcp", "Платежей в ответе: " + views.size());
        return views;
    }

    @Override
    public RefundView getRefund(String id) {
        return refund(call("get_refund", Map.of("id", id)));
    }

    @Override
    public List<RefundView> listRefunds(Instant from, Instant to) {
        JsonNode node = call("get_refunds", Map.of(
                "created_at_gte", DueDateResolver.isoUtc(from),
                "created_at_lte", DueDateResolver.isoUtc(to),
                "limit", 100
        ));
        List<RefundView> views = new ArrayList<>();
        for (JsonNode item : items(node)) {
            views.add(refund(item));
        }
        trace.add("get_refunds", "mcp", "Возвратов в ответе: " + views.size());
        return views;
    }

    private static void putReturnUrl(Map<String, Object> args) {
        String origin = TurnContext.origin();
        String paidId = TurnContext.paidId();
        if (origin == null || origin.isBlank() || paidId == null || paidId.isBlank()) {
            return;
        }
        args.put("return_url", origin.replaceAll("/$", "") + "/paid/" + paidId);
    }

    private JsonNode call(String name, Map<String, Object> arguments) {
        if (clients == null || clients.isEmpty()) {
            throw new IllegalStateException("MCP-клиент ЮKassa не подключён. Проверьте YOOKASSA_MCP_ENABLED и токен.");
        }
        McpSyncClient client = clients.getFirst();
        if (!client.isInitialized()) {
            client.initialize();
        }
        McpSchema.CallToolResult result = client.callTool(new McpSchema.CallToolRequest(name, arguments));
        String text = textOf(result);
        if (Boolean.TRUE.equals(result.isError())) {
            trace.add(name, "mcp", "Ошибка: " + shorten(text));
            throw new IllegalStateException("ЮKassa отклонила " + name + ": " + shorten(text));
        }
        JsonNode node = result.structuredContent() != null
                ? json.valueToTree(result.structuredContent())
                : read(text);
        if (!name.startsWith("get_") || name.equals("get_invoice") || name.equals("get_payment") || name.equals("get_refund")) {
            if (!name.equals("get_payments") && !name.equals("get_refunds")) {
                trace.add(name, "mcp", shorten(text));
            }
        }
        return node;
    }

    private JsonNode read(String text) {
        try {
            return json.readTree(text);
        } catch (JacksonException ex) {
            throw new IllegalStateException("ЮKassa вернула не JSON: " + shorten(text), ex);
        }
    }

    private static String textOf(McpSchema.CallToolResult result) {
        StringBuilder out = new StringBuilder();
        if (result.content() != null) {
            for (McpSchema.Content content : result.content()) {
                if (content instanceof McpSchema.TextContent text) {
                    if (!out.isEmpty()) {
                        out.append('\n');
                    }
                    out.append(text.text());
                }
            }
        }
        return out.toString();
    }

    private static List<JsonNode> items(JsonNode node) {
        JsonNode items = node.path("items");
        if (!items.isArray()) {
            return List.of();
        }
        List<JsonNode> list = new ArrayList<>();
        items.forEach(list::add);
        return list;
    }

    private static InvoiceView invoice(JsonNode node) {
        String paymentStatus = node.path("payment_details").path("status").asText(null);
        if (paymentStatus != null && paymentStatus.isBlank()) {
            paymentStatus = null;
        }
        return new InvoiceView(
                node.path("id").asText(),
                node.path("status").asText(),
                node.path("url").asText(null),
                money(node.path("amount")),
                node.path("amount").path("currency").asText("RUB"),
                node.path("description").asText(""),
                paymentStatus
        );
    }

    private static PaymentView payment(JsonNode node, Instant createdAt) {
        Instant when = createdAt != null ? createdAt : parseInstant(node.path("created_at").asText(null));
        return new PaymentView(
                node.path("id").asText(),
                node.path("status").asText(),
                money(node.path("amount")),
                node.path("amount").path("currency").asText("RUB"),
                node.path("description").asText(""),
                node.path("confirmation_url").asText(null),
                when == null ? Instant.EPOCH : when
        );
    }

    private static RefundView refund(JsonNode node) {
        Instant createdAt = parseInstant(node.path("created_at").asText(null));
        return new RefundView(
                node.path("id").asText(),
                node.path("payment_id").asText(""),
                node.path("status").asText(),
                money(node.path("amount")),
                node.path("amount").path("currency").asText("RUB"),
                node.path("description").asText(""),
                createdAt == null ? Instant.EPOCH : createdAt
        );
    }

    private static BigDecimal money(JsonNode amount) {
        String value = amount.path("value").asText("0");
        return MoneyText.parse(value);
    }

    private static Instant parseInstant(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return Instant.parse(raw.endsWith("Z") || raw.contains("+") ? raw : raw + "Z");
    }

    private static String shorten(String text) {
        String one = text.replaceAll("\\s+", " ").trim();
        return one.length() <= 180 ? one : one.substring(0, 180) + "…";
    }
}
