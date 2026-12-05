package ru.kassir.perepiska.agent;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import ru.kassir.perepiska.domain.InvoiceDraft;
import ru.kassir.perepiska.domain.MoneyText;
import ru.kassir.perepiska.ledger.IssuedInvoice;
import ru.kassir.perepiska.yookassa.YooKassaPort;

public final class ReplyText {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.forLanguageTag("ru"));

    private ReplyText() {
    }

    public static String draft(InvoiceDraft draft, DuplicateGuard.Report report, ZoneId zone) {
        StringBuilder out = new StringBuilder();
        out.append("Черновик для ").append(draft.customerDisplay()).append(".\n");
        for (InvoiceDraft.Line line : draft.lines()) {
            out.append(line.title()).append(" — ").append(line.quantity()).append(" × ")
                    .append(MoneyText.rubles(line.unitPrice()));
            if (line.discountUnit().compareTo(line.unitPrice()) != 0) {
                out.append(", со скидкой → ").append(MoneyText.rubles(line.discountUnit()));
            }
            out.append('\n');
        }
        if (draft.discountPercent().signum() > 0) {
            String scope = "ALL".equals(draft.discountScope()) ? "на всё" : "на товары, доставка без скидки";
            out.append("Скидка ").append(draft.discountPercent().stripTrailingZeros().toPlainString())
                    .append("% (").append(scope).append(").\n");
        }
        out.append("Итого: ").append(MoneyText.rubles(draft.amount())).append(".\n");
        out.append("Оплатить до ").append(DAY.format(draft.dueDate())).append(", 23:59.\n");
        out.append("В описании счёта: ").append(draft.description()).append(".\n");
        out.append(report.paymentsNote()).append('\n');
        if (report.blocked()) {
            out.append("Счёт не создаю. Сегодня этому покупателю уже выставляли ту же сумму:\n");
            for (DuplicateGuard.Hit hit : report.hits()) {
                out.append("— ").append(hit.summary()).append('\n');
            }
            out.append("Если это новый заказ, напишите «Всё равно выстави счёт».");
        } else {
            out.append("Такой суммы этому покупателю сегодня ещё не было. Ссылку не отправлял. ")
                    .append("Напишите «Подтверждаю, выставляй счёт».");
        }
        return out.toString().trim();
    }

    public static String issued(YooKassaPort.InvoiceView view, boolean demo) {
        String link = view.url() == null ? "ссылка не пришла" : view.url();
        String where = demo
                ? "Покупатель открывает ссылку. Сейчас это демо-страница на этом сервисе, в боевом режиме здесь адрес ЮKassa."
                : "Покупатель открывает ссылку ЮKassa и платит сам.";
        return "Счёт " + view.id() + " на " + MoneyText.rubles(view.amount()) + " выставлен.\n"
                + "Ссылка: " + link + "\n" + where;
    }

    public static String paymentLink(YooKassaPort.PaymentView view, boolean demo) {
        String link = view.confirmationUrl() == null ? "ссылка не пришла" : view.confirmationUrl();
        return "Ссылка на оплату " + view.id() + " на " + MoneyText.rubles(view.amount()) + ".\n" + link
                + (demo ? "\nДемо-страница, не ЮKassa." : "\nСтраница оплаты ЮKassa.");
    }

    public static String status(String title, java.util.List<IssuedInvoice> rows) {
        if (rows.isEmpty()) {
            return title + "\nСчетов не нашёл.";
        }
        StringBuilder out = new StringBuilder(title).append('\n');
        int open = 0;
        for (IssuedInvoice row : rows) {
            String state = state(row);
            if ("pending".equals(row.status())) {
                open++;
            }
            out.append("— ").append(row.externalId()).append(", ").append(row.customerDisplay())
                    .append(", ").append(MoneyText.rubles(row.amount())).append(": ").append(state);
            if (row.url() != null && "pending".equals(row.status())) {
                out.append(", ссылка ").append(row.url());
            }
            out.append('\n');
        }
        out.append(open == 0 ? "Неоплаченных нет." : "Не оплачено: " + open + ".");
        return out.toString().trim();
    }

    public static String state(IssuedInvoice row) {
        if ("succeeded".equals(row.status()) || "succeeded".equals(row.paymentStatus())) {
            return "оплачен";
        }
        if ("canceled".equals(row.status())) {
            return "отменён";
        }
        return "не оплачен";
    }
}
