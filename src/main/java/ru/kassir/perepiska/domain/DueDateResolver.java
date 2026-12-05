package ru.kassir.perepiska.domain;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DueDateResolver {

    private static final Locale RU = Locale.forLanguageTag("ru");
    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
            .withZone(java.time.ZoneOffset.UTC);

    private static final Map<String, DayOfWeek> WEEKDAYS = Map.ofEntries(
            Map.entry("понедельник", DayOfWeek.MONDAY),
            Map.entry("понедельника", DayOfWeek.MONDAY),
            Map.entry("вторник", DayOfWeek.TUESDAY),
            Map.entry("вторника", DayOfWeek.TUESDAY),
            Map.entry("среда", DayOfWeek.WEDNESDAY),
            Map.entry("среду", DayOfWeek.WEDNESDAY),
            Map.entry("среды", DayOfWeek.WEDNESDAY),
            Map.entry("четверг", DayOfWeek.THURSDAY),
            Map.entry("четверга", DayOfWeek.THURSDAY),
            Map.entry("пятница", DayOfWeek.FRIDAY),
            Map.entry("пятницу", DayOfWeek.FRIDAY),
            Map.entry("пятницы", DayOfWeek.FRIDAY),
            Map.entry("суббота", DayOfWeek.SATURDAY),
            Map.entry("субботу", DayOfWeek.SATURDAY),
            Map.entry("субботы", DayOfWeek.SATURDAY),
            Map.entry("воскресенье", DayOfWeek.SUNDAY),
            Map.entry("воскресенья", DayOfWeek.SUNDAY)
    );

    private static final Map<String, Integer> MONTHS = Map.ofEntries(
            Map.entry("января", 1),
            Map.entry("февраля", 2),
            Map.entry("марта", 3),
            Map.entry("апреля", 4),
            Map.entry("мая", 5),
            Map.entry("июня", 6),
            Map.entry("июля", 7),
            Map.entry("августа", 8),
            Map.entry("сентября", 9),
            Map.entry("октября", 10),
            Map.entry("ноября", 11),
            Map.entry("декабря", 12)
    );

    private DueDateResolver() {
    }

    public static Optional<LocalDate> resolve(String phrase, Clock clock, ZoneId zone) {
        if (phrase == null || phrase.isBlank()) {
            return Optional.empty();
        }
        String p = phrase.toLowerCase(RU).replace('ё', 'е').trim().replaceFirst("^до\\s+", "");
        LocalDate today = LocalDate.now(clock.withZone(zone));
        if (p.equals("сегодня")) {
            return Optional.of(today);
        }
        if (p.equals("завтра")) {
            return Optional.of(today.plusDays(1));
        }
        if (p.equals("послезавтра")) {
            return Optional.of(today.plusDays(2));
        }
        Matcher inDays = Pattern.compile("через\\s+(\\d+)\\s+д").matcher(p);
        if (inDays.find()) {
            return Optional.of(today.plusDays(Integer.parseInt(inDays.group(1))));
        }
        Matcher numeric = Pattern.compile("(\\d{1,2})[.](\\d{1,2})(?:[.](\\d{2,4}))?").matcher(p);
        if (numeric.find()) {
            int day = Integer.parseInt(numeric.group(1));
            int month = Integer.parseInt(numeric.group(2));
            int year = numeric.group(3) == null ? today.getYear() : Integer.parseInt(numeric.group(3));
            if (year < 100) {
                year += 2000;
            }
            LocalDate date = LocalDate.of(year, month, day);
            if (numeric.group(3) == null && date.isBefore(today)) {
                date = date.plusYears(1);
            }
            return Optional.of(date);
        }
        Matcher named = Pattern.compile("(\\d{1,2})\\s+([а-я]+)(?:\\s+(\\d{4}))?").matcher(p);
        if (named.find() && MONTHS.containsKey(named.group(2))) {
            int day = Integer.parseInt(named.group(1));
            int month = MONTHS.get(named.group(2));
            int year = named.group(3) == null ? today.getYear() : Integer.parseInt(named.group(3));
            LocalDate date = LocalDate.of(year, month, day);
            if (named.group(3) == null && date.isBefore(today)) {
                date = date.plusYears(1);
            }
            return Optional.of(date);
        }
        DayOfWeek weekday = WEEKDAYS.get(p);
        if (weekday == null) {
            return Optional.empty();
        }
        int add = (weekday.getValue() - today.getDayOfWeek().getValue() + 7) % 7;
        return Optional.of(today.plusDays(add));
    }

    public static Instant endOfDay(LocalDate date, ZoneId zone) {
        ZonedDateTime end = date.atTime(23, 59, 59).atZone(zone);
        return end.toInstant().truncatedTo(ChronoUnit.SECONDS);
    }

    public static String isoUtc(Instant instant) {
        return ISO.format(instant);
    }
}
