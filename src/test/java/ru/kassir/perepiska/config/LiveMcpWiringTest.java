package ru.kassir.perepiska.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import ru.kassir.perepiska.agent.ToolTrace;
import ru.kassir.perepiska.yookassa.YooKassaPort;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:livewire;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "kassir.yookassa-mode=live",
        "YOOKASSA_MCP_ENABLED=false",
        "GIGACHAT_API_KEY="
})
class LiveMcpWiringTest {

    @Autowired
    private YooKassaPort port;

    @Autowired
    private ToolTrace trace;

    @Test
    void liveModeReceivesTheMcpClientListBean() {
        trace.clear();
        assertEquals("live", port.mode());
        List<YooKassaPort.PaymentView> payments = port.listPayments(Instant.parse("2026-12-05T00:00:00Z"),
                Instant.parse("2026-12-05T21:00:00Z"));
        assertEquals(0, payments.size());
        assertEquals("get_payments", trace.list().getFirst().name());
    }

    @TestConfiguration
    static class Clients {

        @Bean
        List<McpSyncClient> mcpSyncClients() {
            McpSyncClient client = mock(McpSyncClient.class);
            when(client.isInitialized()).thenReturn(true);
            when(client.callTool(any())).thenReturn(new McpSchema.CallToolResult(
                    List.of(new McpSchema.TextContent("{\"items\":[]}")),
                    false,
                    null,
                    null));
            return List.of(client);
        }
    }
}
