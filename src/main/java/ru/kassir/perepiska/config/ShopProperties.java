package ru.kassir.perepiska.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "kassir")
public class ShopProperties {

    private String shopName = "Мастерская «Север»";
    private String timezone = "Europe/Moscow";
    private String currency = "RUB";
    /**
     * demo — локальная страница оплаты. live — MCP ЮKassa.
     */
    private String yookassaMode = "demo";
    /**
     * Публичный адрес для кнопки «Вернуться на сайт» после оплаты ЮKassa.
     * Пустой — берём адрес из текущего запроса.
     */
    private String publicUrl = "";

    public String shopName() {
        return shopName;
    }

    public void setShopName(String shopName) {
        this.shopName = shopName;
    }

    public String timezone() {
        return timezone;
    }

    public void setTimezone(String timezone) {
        this.timezone = timezone;
    }

    public String currency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public String yookassaMode() {
        return yookassaMode;
    }

    public void setYookassaMode(String yookassaMode) {
        this.yookassaMode = yookassaMode;
    }

    public boolean live() {
        return "live".equalsIgnoreCase(yookassaMode);
    }

    public String publicUrl() {
        return publicUrl;
    }

    public void setPublicUrl(String publicUrl) {
        this.publicUrl = publicUrl;
    }
}
