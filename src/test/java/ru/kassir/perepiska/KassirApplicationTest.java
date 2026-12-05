package ru.kassir.perepiska;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:kassirtest;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "kassir.yookassa-mode=demo",
        "YOOKASSA_MCP_ENABLED=false",
        "GIGACHAT_API_KEY="
})
class KassirApplicationTest {

    @LocalServerPort
    private int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void chatPageAndMarinaDraft() throws Exception {
        HttpResponse<String> page = http.send(HttpRequest.newBuilder(URI.create(url("/"))).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, page.statusCode());
        assertTrue(page.body().contains("Кассир в переписке"));

        HttpResponse<String> shop = http.send(HttpRequest.newBuilder(URI.create(url("/api/shop"))).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, shop.statusCode());
        assertTrue(shop.body().contains("\"mode\":\"demo\""));
        assertTrue(shop.body().contains("\"gigachat\":false"));

        HttpRequest chat = HttpRequest.newBuilder(URI.create(url("/api/chat")))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""
                        {"message":"Марине Ивановой счёт: 2 худи по 3500 и доставка 500, скидка 10%, оплатить до пятницы, в описании заказ 184"}
                        """))
                .build();
        HttpResponse<String> draft = http.send(chat, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, draft.statusCode());
        assertTrue(draft.body().contains("Марина Иванова"));
        assertTrue(draft.body().contains("get_payments"));
        assertTrue(draft.body().contains("800"));

        String conversationId = draft.body().replaceAll("(?s).*\"conversationId\":\"([^\"]+)\".*", "$1");
        HttpRequest confirm = HttpRequest.newBuilder(URI.create(url("/api/chat")))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"conversationId\":\"" + conversationId + "\",\"message\":\"Подтверждаю, выставляй счёт\"}"))
                .build();
        HttpResponse<String> issued = http.send(confirm, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, issued.statusCode());
        String payUrl = issued.body().replaceAll("(?s).*(/pay/demo-[^\"]+).*", "$1");
        assertTrue(payUrl.startsWith("/pay/demo-"), issued.body());
        String invoiceId = payUrl.substring("/pay/".length());

        HttpClient redirects = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build();
        HttpResponse<String> afterPay = redirects.send(
                HttpRequest.newBuilder(URI.create(url("/pay/" + invoiceId)))
                        .POST(HttpRequest.BodyPublishers.noBody())
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, afterPay.statusCode());
        assertTrue(afterPay.uri().toString().contains("paid=" + invoiceId), afterPay.uri().toString());
        assertTrue(afterPay.body().contains("paid-banner"), afterPay.body());

        HttpResponse<String> status = http.send(HttpRequest.newBuilder(URI.create(url("/api/paid/" + invoiceId))).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, status.statusCode());
        assertTrue(status.body().contains("\"paid\":true"), status.body());
        assertTrue(status.body().contains("succeeded"), status.body());
    }

    private String url(String path) {
        return "http://127.0.0.1:" + port + path;
    }
}
