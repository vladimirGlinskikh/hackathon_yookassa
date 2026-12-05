package ru.kassir.perepiska.agent;

import java.math.BigDecimal;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import ru.kassir.perepiska.domain.MoneyText;

@Component
public class KassirTools {

    private final InvoiceService invoices;

    public KassirTools(InvoiceService invoices) {
        this.invoices = invoices;
    }

    @Tool(name = "propose_from_text", description = "Разобрать текст заказа продавца, посчитать сумму и проверить дубль за сегодня. Счёт не создаёт.")
    public String proposeFromText(@ToolParam(description = "Текст заказа как написал продавец, без пересказа") String orderText) {
        InvoiceService.ProposeResult result = invoices.propose(TurnContext.get().conversationId(), orderText);
        if (!result.ok()) {
            return "Не хватает данных: " + String.join(" ", result.problems());
        }
        return ReplyText.draft(result.draft(), result.report(), invoices.zone());
    }

    @Tool(name = "issue_current_draft", description = "Выставить текущий черновик счётом в ЮKassa. Вызывай только после явного подтверждения продавца.")
    public String issueCurrentDraft() {
        TurnContext.Turn turn = TurnContext.get();
        InvoiceService.IssueResult result = invoices.issue(turn.conversationId(), turn.force());
        return result.message();
    }

    @Tool(name = "create_simple_payment", description = "Создать разовую ссылку на оплату без корзины. Только после подтверждения продавца.")
    public String createSimplePayment(
            @ToolParam(description = "Сумма в рублях, например 1500.00") String amount,
            @ToolParam(description = "Описание платежа, до 128 символов") String description) {
        TurnContext.Turn turn = TurnContext.get();
        if (!turn.confirmed()) {
            return "Ссылку не создал: продавец ещё не подтвердил.";
        }
        BigDecimal value = MoneyText.parse(amount);
        String text = description == null ? "" : description.trim();
        if (text.length() > 128) {
            text = text.substring(0, 128);
        }
        return invoices.simplePayment(turn.conversationId(), value, text, true);
    }

    @Tool(name = "list_open_invoices", description = "Статус счетов покупателя. Спросит ЮKassa и скажет, что оплачено и что нет.")
    public String listOpenInvoices(@ToolParam(description = "Имя покупателя или пустая строка для всех") String customer) {
        var rows = invoices.refresh(customer == null ? "" : customer);
        return ReplyText.status("Статус счетов:", rows);
    }

    @Tool(name = "list_payments_today", description = "Список платежей ЮKassa за сегодня.")
    public String listPaymentsToday() {
        return invoices.paymentsToday();
    }

    @Tool(name = "list_refunds_today", description = "Список возвратов ЮKassa за сегодня. Создать возврат нельзя.")
    public String listRefundsToday() {
        return invoices.refundsToday();
    }

    @Tool(name = "get_payment", description = "Один платёж ЮKassa по идентификатору.")
    public String getPayment(@ToolParam(description = "Идентификатор платежа") String id) {
        var payment = invoices.port().getPayment(id);
        return payment.id() + ": " + payment.status() + ", " + MoneyText.rubles(payment.amount());
    }

    @Tool(name = "get_refund", description = "Один возврат ЮKassa по идентификатору.")
    public String getRefund(@ToolParam(description = "Идентификатор возврата") String id) {
        var refund = invoices.port().getRefund(id);
        return refund.id() + ": " + refund.status() + ", " + MoneyText.rubles(refund.amount());
    }
}
