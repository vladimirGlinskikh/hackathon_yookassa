package ru.kassir.perepiska.agent;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.support.ToolCallbacks;

public final class GigaChatBrain implements KassirBrain {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy, EEEE", Locale.forLanguageTag("ru"));

    private final ChatClient client;
    private final InvoiceService invoices;
    private final RulesBrain fallback;
    private final String shopName;

    public GigaChatBrain(ChatClient.Builder builder, KassirTools tools, InvoiceService invoices, String shopName) {
        this.client = builder.defaultToolCallbacks(ToolCallbacks.from(tools)).build();
        this.invoices = invoices;
        this.fallback = new RulesBrain(invoices);
        this.shopName = shopName;
    }

    @Override
    public String name() {
        return "GigaChat-2-Max";
    }

    @Override
    public String reply(String conversationId, String userText, boolean confirm, boolean force) {
        ConversationBook.Conversation conversation = invoices.book().open(conversationId);
        try {
            String reply = client.prompt()
                    .system(system(conversation, confirm, force))
                    .messages(history(conversation))
                    .user(userText)
                    .call()
                    .content();
            reply = complete(conversationId, userText, confirm, force, reply);
            conversation.addHistory("user", userText);
            conversation.addHistory("assistant", reply);
            return reply;
        } catch (RuntimeException ex) {
            String reserved = fallback.reply(conversationId, userText, confirm, force);
            return reserved + "\n\nGigaChat на этом ходе не ответил, сработал резервный разбор.";
        }
    }

    private String complete(String conversationId, String userText, boolean confirm, boolean force, String reply) {
        ConversationBook.Conversation conversation = invoices.book().open(conversationId);
        if (reply == null) {
            reply = "";
        }
        if (invoices.parser().looksLikeOrder(userText) && conversation.draft() == null && !conversation.issuedThisTurn()) {
            String reserved = fallback.reply(conversationId, userText, false, false);
            if (!reply.contains("Черновик") && !reply.contains("Не хватает") && !reply.contains("Не вижу")) {
                reply = reserved;
            }
        }
        conversation = invoices.book().open(conversationId);
        if ((confirm || force) && conversation.draft() != null && !conversation.issuedThisTurn()) {
            if (conversation.issueAttemptedThisTurn()) {
                reply = conversation.issueMessageThisTurn();
            } else {
                InvoiceService.IssueResult issued = invoices.issue(conversationId, force);
                if (!issued.ok()) {
                    reply = issued.message();
                } else if (issued.invoice() == null || issued.invoice().url() == null
                        || !reply.contains(issued.invoice().url())) {
                    reply = reply.isBlank() ? issued.message() : reply + "\n\n" + issued.message();
                }
            }
        }
        return reply == null ? "" : reply.trim();
    }

    private String system(ConversationBook.Conversation conversation, boolean confirm, boolean force) {
        String today = DAY.format(LocalDate.now(invoices.zone()));
        String draft = conversation.draft() == null
                ? "Черновика нет."
                : "Черновик есть: " + conversation.draft().customerDisplay() + ", "
                + conversation.draft().amount() + " " + conversation.draft().currency()
                + ". Дублей: " + conversation.duplicates().size() + ".";
        return """
                Ты кассир магазина «%s». Продавец пишет обычным языком.
                Суммы считает только инструмент. Не выдумывай суммы, сроки и ссылки.
                propose_from_text разбирает заказ и сам проверяет, не было ли сегодня той же суммы этому покупателю. Счёт он не создаёт.
                issue_current_draft и create_simple_payment вызывай только если в этом сообщении продавец подтвердил, и только один раз. Если инструмент отказал, выведи его текст как есть и не обещай ссылку.
                list_open_invoices, list_payments_today, get_payment, list_refunds_today, get_refund — для вопросов про оплату и возвраты.
                Возврат создать нельзя.
                Покупатель платит сам по ссылке.
                Сегодня: %s.
                %s
                Подтверждение в этом сообщении: %s. Разрешение выставить несмотря на дубль: %s.
                """.formatted(shopName, today, draft, confirm ? "да" : "нет", force ? "да" : "нет");
    }

    private List<Message> history(ConversationBook.Conversation conversation) {
        List<Message> messages = new ArrayList<>();
        for (String[] turn : conversation.history()) {
            if ("assistant".equals(turn[0])) {
                messages.add(new AssistantMessage(turn[1]));
            } else {
                messages.add(new UserMessage(turn[1]));
            }
        }
        return messages;
    }
}
