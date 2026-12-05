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
import java.util.Set;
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

    private static final int DEFAULT_DUE_DAYS = 7;
    private static final Pattern ORDER_HEAD = Pattern.compile(
            "(?ius)^\\s*(?:для\\s+)?(.+?)\\s+сч[её]т(?=\\s|:|$)\\s*[:\\-—]?\\s*(.*)$");
    private static final Pattern DISCOUNT = Pattern.compile(
            "(?iu)скидк\\p{L}*\\s+(\\d+(?:[.,]\\d+)?)\\s*(?:%|процент\\p{L}*)");
    private static final Pattern DELIVERY = Pattern.compile(
            "(?iu)(?<![\\p{L}])доставк\\p{L}*\\s+(\\d+(?:[.,]\\d+)?)");
    private static final Pattern ORDER_NOTE = Pattern.compile(
            "(?iu)заказ\\p{L}*\\s+№?\\s*([0-9A-Za-zА-Яа-яЁё-]{1,32})");
    private static final Pattern DUE = Pattern.compile(
            "(?iu)(?:оплатить\\s+до|срок(?:\\s+оплаты)?\\s+до|срок(?:\\s+оплаты)?|(?<![\\p{L}])до)\\s+([^,.;]+)");
    private static final Pattern ITEM_QTY_PRICE = Pattern.compile(
            "(?iu)(\\d+(?:[.,]\\d+)?)\\s+([\\p{L}][\\p{L}\\s-]{0,40}?)\\s+(?:по\\s+цене|стоимостью|по|за)\\s+(\\d+(?:[.,]\\d+)?)");
    private static final Pattern ITEM_PRICE = Pattern.compile(
            "(?iu)([\\p{L}][\\p{L}\\s-]{0,40}?)\\s+(?:по\\s+цене|стоимостью|по|за)\\s+(\\d+(?:[.,]\\d+)?)");
    private static final Pattern ITEM_BARE_PRICE = Pattern.compile(
            "(?iu)(?:(\\d+)\\s+)?([\\p{L}][\\p{L}\\s-]{0,40}?)\\s+(\\d+(?:[.,]\\d+)?)\\s*(?:руб(?:л\\p{L}*)?|₽)");
    private static final Pattern SIMPLE_PAYMENT = Pattern.compile(
            "(?iu)ссылк\\p{L}*\\s+на\\s+оплату\\s+(\\d+(?:[.,]\\d+)?)(?:\\s*,?\\s*описани\\p{L}*\\s+(.+))?$");
    private static final Pattern STATUS_BODY = Pattern.compile(
            "(?iu)^(оплатил\\p{L}*\\??|статус\\b.*|не оплачен\\p{L}.*|какие оплат.*|платежи за сегодня.*|возврат.*)$");
    private static final Set<String> NOT_PERSON = Set.of(
            "какие", "какой", "какая", "покажи", "список", "ссылку", "ссылка", "возврат", "возвраты",
            "платежи", "оплаты", "статус", "счёт", "счет", "худи", "ботинки", "доставка", "скидка");

    private final Clock clock;
    private final ZoneId zone;
    private final String currency;

    public OrderParser(Clock clock, ZoneId zone, String currency) {
        this.clock = clock;
        this.zone = zone;
        this.currency = currency;
    }

    public boolean looksLikeOrder(String text) {
        return splitHead(normalizeSpaces(text)) != null;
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
        Head head = splitHead(source);
        if (head == null) {
            problems.add("Начните с покупателя и товара с ценой. Например: Владлену Миленкову ботинки за 5900.");
            return empty(problems);
        }
        String customer = CustomerNames.toNominative(head.customerRaw());
        if (customer.isBlank()) {
            problems.add("Не вижу имени покупателя.");
        }
        String body = head.body();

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
            duePhrase = due.group(1).trim().replaceAll("[.]+$", "");
            body = cut(body, due.start(), due.end());
        }

        RawLine delivery = null;
        Matcher deliveryMatcher = DELIVERY.matcher(body);
        if (deliveryMatcher.find()) {
            delivery = new RawLine("Доставка", 1, MoneyText.parse(deliveryMatcher.group(1)), LineKind.DELIVERY);
            body = cut(body, deliveryMatcher.start(), deliveryMatcher.end());
        }

        List<RawLine> lines = new ArrayList<>();
        body = collectItems(ITEM_QTY_PRICE, body, lines, problems, true);
        body = collectItems(ITEM_PRICE, body, lines, problems, false);
        collectItems(ITEM_BARE_PRICE, body, lines, problems, true);
        if (delivery != null) {
            lines.add(delivery);
        }
        if (lines.isEmpty()) {
            problems.add("Не вижу товар и цену. Напишите «ботинки за 5900» или «2 худи по 3500».");
        }

        LocalDate today = LocalDate.now(clock.withZone(zone));
        LocalDate dueDate = null;
        Instant expiresAt = null;
        if (duePhrase == null) {
            dueDate = today.plusDays(DEFAULT_DUE_DAYS);
            expiresAt = DueDateResolver.endOfDay(dueDate, zone);
        } else {
            Optional<LocalDate> resolved = DueDateResolver.resolve(duePhrase, clock, zone);
            if (resolved.isEmpty()) {
                problems.add("Не понял срок «" + duePhrase + "».");
            } else {
                dueDate = resolved.get();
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

    private record Head(String customerRaw, String body) {
    }

    private static Head splitHead(String source) {
        Matcher invoice = ORDER_HEAD.matcher(source);
        if (invoice.find()) {
            return new Head(invoice.group(1).trim(), invoice.group(2) == null ? "" : invoice.group(2).trim());
        }
        String[] tokens = source.split("\\s+");
        int nameWords = nameWordCount(tokens);
        if (nameWords == 0 || nameWords >= tokens.length) {
            return null;
        }
        String raw = String.join(" ", java.util.Arrays.copyOfRange(tokens, 0, nameWords));
        String rest = String.join(" ", java.util.Arrays.copyOfRange(tokens, nameWords, tokens.length));
        if (STATUS_BODY.matcher(rest).matches() || !personLike(raw)) {
            return null;
        }
        return new Head(raw, rest);
    }

    private static int nameWordCount(String[] tokens) {
        int count = 0;
        int limit = Math.min(tokens.length, 3);
        for (int i = 0; i < limit; i++) {
            String token = tokens[i];
            String lower = token.toLowerCase(Locale.forLanguageTag("ru")).replace('ё', 'е');
            if (!letterHyphen(token) || NOT_PERSON.contains(lower)) {
                break;
            }
            if (i == 2 && !patronymic(lower)) {
                break;
            }
            count++;
        }
        return count;
    }

    private static boolean letterHyphen(String token) {
        if (token.length() < 2) {
            return false;
        }
        for (int i = 0; i < token.length(); i++) {
            char ch = token.charAt(i);
            if (!Character.isLetter(ch) && ch != '-') {
                return false;
            }
        }
        return true;
    }

    private static boolean patronymic(String lower) {
        return lower.endsWith("ичу") || lower.endsWith("вне") || lower.endsWith("овичу") || lower.endsWith("евичу");
    }

    private static boolean personLike(String raw) {
        String[] parts = raw.split("\\s+");
        if (parts.length == 0 || parts.length > 3) {
            return false;
        }
        for (String part : parts) {
            if (part.length() < 2) {
                return false;
            }
            String lower = part.toLowerCase(Locale.forLanguageTag("ru")).replace('ё', 'е');
            if (NOT_PERSON.contains(lower)) {
                return false;
            }
            for (int i = 0; i < part.length(); i++) {
                char ch = part.charAt(i);
                if (!Character.isLetter(ch) && ch != '-') {
                    return false;
                }
            }
        }
        if (parts.length == 1) {
            String token = parts[0].toLowerCase(Locale.forLanguageTag("ru")).replace('ё', 'е');
            return token.endsWith("у") || token.endsWith("е") || token.endsWith("ой")
                    || token.endsWith("ии") || token.endsWith("ею") || token.endsWith("ию");
        }
        return true;
    }

    private String collectItems(Pattern pattern, String body, List<RawLine> lines, List<String> problems,
                                boolean quantityFirst) {
        Matcher items = pattern.matcher(body);
        List<int[]> spans = new ArrayList<>();
        while (items.find()) {
            String qtyRaw;
            String titleRaw;
            String priceRaw;
            if (quantityFirst) {
                qtyRaw = items.group(1);
                titleRaw = items.group(2);
                priceRaw = items.group(3);
            } else {
                qtyRaw = "1";
                titleRaw = items.group(1);
                priceRaw = items.group(2);
            }
            if (qtyRaw == null || qtyRaw.isBlank()) {
                qtyRaw = "1";
            }
            int quantity = MoneyText.parse(qtyRaw).intValue();
            if (quantity <= 0) {
                problems.add("Количество должно быть больше нуля.");
                spans.add(new int[] {items.start(), items.end()});
                continue;
            }
            String title = cleanTitle(titleRaw);
            if (title.isBlank() || title.equalsIgnoreCase("Доставка")) {
                continue;
            }
            lines.add(new RawLine(title, quantity, MoneyText.parse(priceRaw), LineKind.GOODS));
            spans.add(new int[] {items.start(), items.end()});
        }
        return cutSpans(body, spans);
    }

    private static String cleanTitle(String raw) {
        String title = raw.replaceAll("(?iu)^и\\s+", "").replaceAll("[,:;]+$", "").trim();
        return capitalize(title);
    }

    private static String cutSpans(String body, List<int[]> spans) {
        String result = body;
        for (int i = spans.size() - 1; i >= 0; i--) {
            result = cut(result, spans.get(i)[0], spans.get(i)[1]);
        }
        return result;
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
