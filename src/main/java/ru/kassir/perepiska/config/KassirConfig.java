package ru.kassir.perepiska.config;

import java.time.Clock;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.customizer.McpSyncHttpClientRequestCustomizer;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import ru.kassir.perepiska.agent.ConversationBook;
import ru.kassir.perepiska.agent.GigaChatBrain;
import ru.kassir.perepiska.agent.InvoiceService;
import ru.kassir.perepiska.agent.KassirBrain;
import ru.kassir.perepiska.agent.KassirTools;
import ru.kassir.perepiska.agent.RulesBrain;
import ru.kassir.perepiska.agent.ToolTrace;
import ru.kassir.perepiska.domain.OrderParser;
import ru.kassir.perepiska.ledger.InvoiceLedger;
import ru.kassir.perepiska.yookassa.DemoYooKassaPort;
import ru.kassir.perepiska.yookassa.McpYooKassaPort;
import ru.kassir.perepiska.yookassa.YooKassaPort;

@Configuration
@EnableConfigurationProperties(ShopProperties.class)
public class KassirConfig {

    @Bean
    Clock clock(ShopProperties shop) {
        return Clock.system(ZoneId.of(shop.timezone()));
    }

    @Bean
    OrderParser orderParser(Clock clock, ShopProperties shop) {
        return new OrderParser(clock, ZoneId.of(shop.timezone()), shop.currency());
    }

    @Bean
    ConversationBook conversationBook() {
        return new ConversationBook();
    }

    @Bean
    YooKassaPort yooKassaPort(ShopProperties shop, ToolTrace trace, Clock clock,
                              ObjectProvider<List<McpSyncClient>> clientLists, ApplicationContext context) {
        if (shop.live()) {
            List<McpSyncClient> list = mcpClients(clientLists, context);
            if (list.isEmpty()) {
                throw new IllegalStateException(
                        "Режим live, а клиент MCP ЮKassa не создан. Нужны YOOKASSA_MCP_ENABLED=true и токен.");
            }
            return new McpYooKassaPort(list, trace, JsonMapper.builder().build());
        }
        return new DemoYooKassaPort(trace, clock);
    }

    /**
     * Автоконфигурация Spring AI кладёт клиентов в один бин {@code List<McpSyncClient>},
     * а не в отдельные бины. Поиск по {@code McpSyncClient} поэтому всегда пустой.
     */
    private static List<McpSyncClient> mcpClients(ObjectProvider<List<McpSyncClient>> clientLists,
                                                  ApplicationContext context) {
        List<McpSyncClient> list = new ArrayList<>();
        clientLists.orderedStream().forEach(list::addAll);
        if (list.isEmpty() && context.containsBean("mcpSyncClients")) {
            Object bean = context.getBean("mcpSyncClients");
            if (bean instanceof List<?> raw) {
                for (Object item : raw) {
                    if (item instanceof McpSyncClient client) {
                        list.add(client);
                    }
                }
            }
        }
        return list;
    }

    @Bean
    McpSyncHttpClientRequestCustomizer yooKassaAuthorization(@Value("${YOOKASSA_MCP_TOKEN:}") String token) {
        return (builder, method, uri, body, context) -> {
            if (token != null && !token.isBlank()) {
                builder.header("Authorization", "Bearer " + token.trim());
            }
        };
    }

    @Bean
    InvoiceService invoiceService(OrderParser parser, InvoiceLedger ledger, YooKassaPort port, ConversationBook book,
                                  Clock clock, ShopProperties shop) {
        return new InvoiceService(parser, ledger, port, book, clock, ZoneId.of(shop.timezone()));
    }

    @Bean
    KassirBrain kassirBrain(InvoiceService invoices, KassirTools tools, ShopProperties shop,
                             ObjectProvider<ChatClient.Builder> builders,
                             @Value("${spring.ai.gigachat.auth.bearer.api-key:}") String apiKey) {
        if (apiKey == null || apiKey.isBlank()) {
            return new RulesBrain(invoices);
        }
        ChatClient.Builder builder = builders.getIfAvailable();
        if (builder == null) {
            return new RulesBrain(invoices);
        }
        return new GigaChatBrain(builder, tools, invoices, shop.shopName());
    }
}
