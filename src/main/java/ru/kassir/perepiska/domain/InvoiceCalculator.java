package ru.kassir.perepiska.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

public final class InvoiceCalculator {

    private InvoiceCalculator() {
    }

    /**
     * Скидка по умолчанию на товары. Доставка остаётся полной, если продавец не сказал «скидка на всё».
     * Считаем в копейках до отправки в ЮKassa: модель суммы не выбирает.
     */
    public static InvoiceDraft price(OrderParser.ParsedOrder order, String currency) {
        List<InvoiceDraft.Line> lines = new ArrayList<>();
        BigDecimal amount = BigDecimal.ZERO.setScale(2);
        for (OrderParser.RawLine raw : order.lines()) {
            boolean discounted = order.discountScope() == OrderParser.DiscountScope.ALL
                    || raw.kind() == OrderParser.LineKind.GOODS;
            BigDecimal unit = discounted
                    ? MoneyText.discount(raw.unitPrice(), order.discountPercent())
                    : raw.unitPrice().setScale(2);
            BigDecimal lineTotal = unit.multiply(BigDecimal.valueOf(raw.quantity())).setScale(2);
            amount = amount.add(lineTotal);
            lines.add(new InvoiceDraft.Line(
                    raw.title(),
                    raw.quantity(),
                    raw.unitPrice().setScale(2),
                    unit,
                    lineTotal,
                    raw.kind().name()
            ));
        }
        return new InvoiceDraft(
                order.customerDisplay(),
                order.customerNormalized(),
                List.copyOf(lines),
                order.discountPercent(),
                order.discountScope().name(),
                amount,
                currency,
                order.dueDate(),
                order.expiresAt(),
                order.description(),
                order.orderNote()
        );
    }
}
