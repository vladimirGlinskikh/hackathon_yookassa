package ru.kassir.perepiska.agent;

import java.util.Locale;

import ru.kassir.perepiska.domain.Confirmation;

public final class RulesBrain implements KassirBrain {

    private final InvoiceService invoices;

    public RulesBrain(InvoiceService invoices) {
        this.invoices = invoices;
    }

    @Override
    public String name() {
        return "Резервный разбор";
    }

    @Override
    public String reply(String conversationId, String userText, boolean confirm, boolean force) {
        String text = userText.trim();
        ConversationBook.Conversation conversation = invoices.book().open(conversationId);
        if (Confirmation.cancels(text) && conversation.draft() != null) {
            return invoices.cancel(conversationId);
        }
        if (confirm || force) {
            if (conversation.draft() == null) {
                return "Черновика нет. Сначала опишите заказ.";
            }
            return invoices.issue(conversationId, force).message();
        }
        if (invoices.parser().looksLikeOrder(text)) {
            InvoiceService.ProposeResult proposed = invoices.propose(conversationId, text);
            if (!proposed.ok()) {
                return String.join(" ", proposed.problems());
            }
            return ReplyText.draft(proposed.draft(), proposed.report(), invoices.zone());
        }
        var simple = invoices.parser().simplePayment(text);
        if (simple.isPresent()) {
            if (!confirm) {
                return "Могу сделать ссылку на " + ru.kassir.perepiska.domain.MoneyText.rubles(simple.get().amount())
                        + " без корзины. Напишите «Подтверждаю, выставляй счёт».";
            }
            return invoices.simplePayment(conversationId, simple.get().amount(), simple.get().description(), true);
        }
        String lower = text.toLowerCase(Locale.forLanguageTag("ru")).replace('ё', 'е');
        if (lower.contains("возврат")) {
            return invoices.refundsToday();
        }
        if (lower.contains("какие оплат") || lower.contains("платежи за сегодня") || lower.contains("оплаты за сегодня")) {
            return invoices.paymentsToday();
        }
        if (lower.contains("оплат") || lower.contains("статус") || lower.contains("не оплачен")) {
            var rows = invoices.refresh(text);
            String title = rows.isEmpty() ? "По этому покупателю счетов не нашёл." : "Статус счетов:";
            return ReplyText.status(title, rows);
        }
        return """
                Я кассир магазина. Напишите заказ обычным языком.
                Пример: Марине Ивановой счёт: 2 худи по 3500 и доставка 500, скидка 10%, оплатить до пятницы, в описании заказ 184.
                Потом подтвердите черновик. Спросить статус: «Марина оплатила?».
                """.trim();
    }
}
