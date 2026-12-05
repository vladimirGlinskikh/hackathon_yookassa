package ru.kassir.perepiska.domain;

import java.util.Locale;

public final class Confirmation {

    private static final Locale RU = Locale.forLanguageTag("ru");

    private Confirmation() {
    }

    public static boolean confirms(String text) {
        String n = norm(text);
        if (n.equals("да") || n.equals("ок") || n.equals("окей") || n.equals("хорошо")
                || n.equals("выставляй") || n.equals("выстави") || n.equals("подтверждаю")) {
            return true;
        }
        return n.contains("подтверждаю") || n.contains("выставляй счет") || n.contains("выстави счет");
    }

    public static boolean overrides(String text) {
        String n = norm(text);
        return n.contains("все равно") || n.contains("несмотря на дубль");
    }

    public static boolean cancels(String text) {
        String n = norm(text);
        return n.equals("отмена") || n.equals("не надо") || n.equals("отмени") || n.contains("отмени счет");
    }

    public static String norm(String text) {
        return text.toLowerCase(RU).replace('ё', 'е').replaceAll("[!?.,]", " ").replaceAll("\\s+", " ").trim();
    }
}
