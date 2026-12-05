package ru.kassir.perepiska.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

public final class MoneyText {

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private MoneyText() {
    }

    public static BigDecimal parse(String raw) {
        String cleaned = raw.trim().replace(" ", "").replace('\u00A0', ' ').replace(" ", "").replace(',', '.');
        return new BigDecimal(cleaned).setScale(2, RoundingMode.HALF_UP);
    }

    public static BigDecimal discount(BigDecimal unitPrice, BigDecimal percent) {
        if (percent.signum() == 0) {
            return unitPrice.setScale(2, RoundingMode.HALF_UP);
        }
        BigDecimal factor = HUNDRED.subtract(percent).divide(HUNDRED);
        return unitPrice.multiply(factor).setScale(2, RoundingMode.HALF_UP);
    }

    public static String plain(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    public static String rubles(BigDecimal value) {
        DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(Locale.forLanguageTag("ru-RU"));
        DecimalFormat format = new DecimalFormat("#,##0.00", symbols);
        return format.format(value.setScale(2, RoundingMode.HALF_UP)) + " ₽";
    }
}
