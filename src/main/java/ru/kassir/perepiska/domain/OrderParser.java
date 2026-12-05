package ru.kassir.perepiska.domain;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class OrderParser {

    public enum DiscountScope {
        GOODS, ALL
    }

    public enum LineKind {
        GOODS, DELIVERY
    }

    public record RawLine(String title, int quantity, BigDecimal unitPrice, LineKind kind) {
    }

    public record ParsedOrder(
            String customerDisplay,
            String customerNormalized,
            List<RawLine> lines,
            BigDecimal discountPercent,
            DiscountScope discountScope,
            LocalDate dueDate,
            Instant expiresAt,
            String orderNote,
            String description,
            List<String> problems
    ) {
        public boolean complete() {
            return problems.isEmpty();
        }
    }

    private static final Pattern ORDER_HEAD = Pattern.compile(
            "(?ius)^\\s*(.+?)\\s+сч[её]т(?=\\s|:|$)\\s*[:\\-—]?\\s*(.*)$");
    private static final Pattern DISCOUNT = Pattern.compile(
            "(?iu)скидк\\p{L}*\\s+(\\d+(?:[.,]\\d+)?)\\s*(?:%|процент\\p{L}*)");
    private static final Pattern DELIVERY = Pattern.compile(
            "(?iu)(?<![\\p{L}])доставк\\p{L}*\\s+(\\d+(?:[.,]\\d+)?)");
    private static final Pattern ORDER_NOTE = Pattern.compile(
            "(?iu)заказ\\p{L}*\\s+№?\\s*([0-9A-Za-zА-Яа-яЁё-]{1,32})");
    private static final Pattern DUE = Pattern.compile(
            "(?iu)оплатить\\s+до\\s+([^,.;]+)");
    private static final Pattern ITEM = Pattern.compile(
            "(?iu)(\\d+(?:[.,]\\d+)?)\\s+([\\p{L}][^\\d,]{0,60}?)\\s+по\\s+(\\d+(?:[.,]\\d+)?)");
    private static final Pattern SIMPLE_PAYMENT = Pattern.compile(
            "(?iu)ссылк\\p{L}*\\s+на\\s+оплату\\s+(\\d+(?:[.,]\\d+)?)(?:\\s*,?\\s*описани\\p{L}*\\s+(.+))?$");

    private final Clock clock;
    private final ZoneId zone;
    private final String currency;

    public OrderParser(Clock clock, ZoneId zone, String currency) {
        this.clock = clock;
        this.zone = zone;
        this.currency = currency;
    }

    public boolean looksLikeOrder(String text) {
        return ORDER_HEAD.matcher(normalizeSpaces(text)).find();
    }

    public Optional<SimplePayment> simplePayment(String text) {
        Matcher matcher = SIMPLE_PAYMENT.matcher(text.trim());
        if (!matcher.find()) {
            return Optional.empty();
        }
        String description = matcher.group(2) == null ? "Оплата" : matcher.group(2).trim();
        if (description.length() > 128) {
            description = description.substring(0, 128);
        }
        return Optional.of(new SimplePayment(MoneyText.parse(matcher.group(1)), currency, description));
    }

    public ParsedOrder parse(String text) {
        List<String> problems = new ArrayList<>();
        String source = normalizeSpaces(text);
        Matcher head = ORDER_HEAD.matcher(source);
        if (!head.find()) {
            problems.add("Начните с покупателя и слова «счёт». Например: Марине Ивановой счёт: 2 худи по 3500.");
            return empty(problems);
        }
        String customer = CustomerNames.toNominative(head.group(1));
        if (customer.isBlank()) {
            problems.add("Не вижу имени покупателя.");
        }
        String body = head.group(2) == null ? "" : head.group(2);

        BigDecimal discount = BigDecimal.ZERO;
        DiscountScope scope = DiscountScope.GOODS;
        Matcher discountMatcher = DISCOUNT.matcher(body);
        if (discountMatcher.find()) {
            discount = MoneyText.parse(discountMatcher.group(1));
            String window = body.substring(Math.max(0, discountMatcher.start() - 12), Math.min(body.length(), discountMatcher.end() + 16));
            if (window.toLowerCase(Locale.forLanguageTag("ru")).replace('ё', 'е').contains("на все")
                    || window.contains("на весь")) {
                scope = DiscountScope.ALL;
            }
            if (discount.signum() < 0 || discount.compareTo(new BigDecimal("100")) > 0) {
                problems.add("Скидка должна быть от 0 до 100%.");
            }
            body = cut(body, discountMatcher.start(), discountMatcher.end());
        }

        String orderNote = null;
        Matcher note = ORDER_NOTE.matcher(body);
        if (note.find()) {
            orderNote = note.group(1);
            body = cut(body, note.start(), note.end());
        }
        body = body.replaceAll("(?iu)в описании", " ");

        String duePhrase = null;
        Matcher due = DUE.matcher(body);
        if (due.find()) {
            duePhrase = due.group(1).trim();
            body = cut(body, due.start(), due.end());
        }

        RawLine delivery = null;
        Matcher deliveryMatcher = DELIVERY.matcher(body);
        if (deliveryMatcher.find()) {
            delivery = new RawLine("Доставка", 1, MoneyText.parse(deliveryMatcher.group(1)), LineKind.DELIVERY);
            body = cut(body, deliveryMatcher.start(), deliveryMatcher.end());
        }

        List<RawLine> lines = new ArrayList<>();
        Matcher items = ITEM.matcher(body);
        while (items.find()) {
            int quantity = MoneyText.parse(items.group(1)).intValue();
            if (quantity <= 0) {
                problems.add("Количество должно быть больше нуля.");
            }
            String title = capitalize(items.group(2).replaceAll("(?iu)^и\\s+", "").trim());
            lines.add(new RawLine(title, quantity, MoneyText.parse(items.group(3)), LineKind.GOODS));
        }
        if (delivery != null) {
            lines.add(delivery);
        }
        if (lines.isEmpty()) {
            problems.add("Не вижу позиций. Нужна форма «2 худи по 3500».");
        }

        LocalDate dueDate = null;
        Instant expiresAt = null;
        if (duePhrase == null) {
            problems.add("Не вижу срок. Добавьте «оплатить до пятницы» или дату.");
        } else {
            Optional<LocalDate> resolved = DueDateResolver.resolve(duePhrase, clock, zone);
            if (resolved.isEmpty()) {
                problems.add("Не понял срок «" + duePhrase + "».");
            } else {
                dueDate = resolved.get();
                LocalDate today = LocalDate.now(clock.withZone(zone));
                if (dueDate.isBefore(today)) {
                    problems.add("Срок оплаты уже прошёл.");
                } else if (dueDate.isAfter(today.plusDays(30))) {
                    problems.add("Счёт ЮKassa действует не дольше 30 дней.");
                } else {
                    expiresAt = DueDateResolver.endOfDay(dueDate, zone);
                }
            }
        }

        String description = null;
        if (!customer.isBlank()) {
            description = orderNote == null || orderNote.isBlank() ? customer : customer + ", заказ " + orderNote;
            if (description.length() > 128) {
                description = description.substring(0, 128);
            }
        }

        return new ParsedOrder(
                customer,
                customer.isBlank() ? "" : CustomerNames.normalize(customer),
                List.copyOf(lines),
                discount,
                scope,
                dueDate,
                expiresAt,
                orderNote,
                description,
                List.copyOf(problems)
        );
    }

    private ParsedOrder empty(List<String> problems) {
        return new ParsedOrder("", "", List.of(), BigDecimal.ZERO, DiscountScope.GOODS,
                null, null, null, null, List.copyOf(problems));
    }

    private static String normalizeSpaces(String text) {
        return text.replace('\u00A0', ' ').replaceAll("(?<=\\d)[ \\u00A0](?=\\d{3}\\b)", "").trim();
    }

    private static String cut(String body, int start, int end) {
        return (body.substring(0, start) + " " + body.substring(end)).replaceAll("\\s+", " ");
    }

    private static String capitalize(String word) {
        if (word.isBlank()) {
            return word;
        }
        return word.substring(0, 1).toUpperCase(Locale.forLanguageTag("ru")) + word.substring(1);
    }

    public record SimplePayment(BigDecimal amount, String currency, String description) {
    }
}
