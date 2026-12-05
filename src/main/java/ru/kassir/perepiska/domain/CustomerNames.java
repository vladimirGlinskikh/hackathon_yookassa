package ru.kassir.perepiska.domain;

import java.util.Locale;

public final class CustomerNames {

    private static final Locale RU = Locale.forLanguageTag("ru");

    private CustomerNames() {
    }

    public static String normalize(String raw) {
        return raw.trim().toLowerCase(RU).replace('ё', 'е').replaceAll("\\s+", " ");
    }

    /**
     * Дательный падеж из фразы продавца приводим к именительной форме,
     * чтобы один и тот же покупатель не выглядел как два разных.
     */
    public static String toNominative(String phrase) {
        String cleaned = phrase.trim().replaceFirst("(?iu)^для\\s+", "");
        String[] parts = cleaned.split("\\s+");
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (part.isBlank()) {
                continue;
            }
            if (!out.isEmpty()) {
                out.append(' ');
            }
            out.append(capitalize(inflect(part.toLowerCase(RU).replace('ё', 'е'))));
        }
        return out.toString();
    }

    static String inflect(String token) {
        if (token.endsWith("овой")) {
            return token.substring(0, token.length() - 4) + "ова";
        }
        if (token.endsWith("евой")) {
            return token.substring(0, token.length() - 4) + "ева";
        }
        if (token.endsWith("иной") && token.length() > 4) {
            return token.substring(0, token.length() - 4) + "ина";
        }
        if (token.endsWith("ову")) {
            return token.substring(0, token.length() - 3) + "ов";
        }
        if (token.endsWith("еву")) {
            return token.substring(0, token.length() - 3) + "ев";
        }
        if (token.endsWith("ину") && token.length() > 4) {
            return token.substring(0, token.length() - 3) + "ин";
        }
        if (token.endsWith("овне")) {
            return token.substring(0, token.length() - 4) + "овна";
        }
        if (token.endsWith("евне")) {
            return token.substring(0, token.length() - 4) + "евна";
        }
        if (token.endsWith("ичу")) {
            return token.substring(0, token.length() - 3) + "ич";
        }
        if (token.endsWith("ии") && token.length() > 3) {
            return token.substring(0, token.length() - 2) + "ия";
        }
        if (token.endsWith("ье")) {
            return token.substring(0, token.length() - 2) + "ья";
        }
        if (token.endsWith("ге")) {
            return token.substring(0, token.length() - 2) + "га";
        }
        if (token.endsWith("не")) {
            return token.substring(0, token.length() - 2) + "на";
        }
        if (token.endsWith("се")) {
            return token.substring(0, token.length() - 2) + "са";
        }
        if (token.endsWith("ею")) {
            return token.substring(0, token.length() - 2) + "ей";
        }
        if (token.endsWith("ию")) {
            return token.substring(0, token.length() - 2) + "ий";
        }
        if (token.endsWith("у") && token.length() > 3) {
            return token.substring(0, token.length() - 1);
        }
        return token;
    }

    private static String capitalize(String word) {
        if (word.isEmpty()) {
            return word;
        }
        return word.substring(0, 1).toUpperCase(RU) + word.substring(1);
    }
}
