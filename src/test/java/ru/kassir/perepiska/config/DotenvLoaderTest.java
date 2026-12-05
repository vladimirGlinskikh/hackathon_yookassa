package ru.kassir.perepiska.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.support.SpringFactoriesLoader;
import org.springframework.mock.env.MockEnvironment;

class DotenvLoaderTest {

    @Test
    void fileValueBeatsEmptyProcessVariableAndBlankLineDoesNotEraseIt() throws Exception {
        Path dir = Files.createTempDirectory("kassir-dotenv");
        Files.writeString(dir.resolve(".env"), """
                # комментарий
                export SHOP_NAME="Мастерская «Север»"
                GIGACHAT_API_KEY="key-from-file"
                YOOKASSA_MCP_TOKEN=
                YOOKASSA_MODE=live
                NOTE=a=b
                без-равно
                """);

        Map<String, Object> process = new LinkedHashMap<>();
        process.put("GIGACHAT_API_KEY", "");
        process.put("YOOKASSA_MCP_TOKEN", "из-оболочки");
        ConfigurableEnvironment environment = new MockEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("commandLineArgs", Map.of("SHOP_NAME", "из-команды")));
        environment.getPropertySources().addLast(new MapPropertySource("systemProperties", Map.of()));
        environment.getPropertySources().addLast(new MapPropertySource("systemEnvironment", process));

        DotenvLoader.load(environment, dir.resolve(".env"));

        assertEquals("из-команды", environment.getProperty("SHOP_NAME"));
        assertEquals("key-from-file", environment.getProperty("GIGACHAT_API_KEY"));
        assertEquals("из-оболочки", environment.getProperty("YOOKASSA_MCP_TOKEN"));
        assertEquals("live", environment.getProperty("YOOKASSA_MODE"));
        assertEquals("a=b", environment.getProperty("NOTE"));
        assertEquals("Мастерская «Север»", DotenvLoader.parse(Files.readAllLines(dir.resolve(".env"))).get("SHOP_NAME"));
    }

    @Test
    void missingFileLeavesEnvironmentAlone() {
        ConfigurableEnvironment environment = new StandardEnvironment();
        DotenvLoader.load(environment, Path.of("нет-такого-файла.env"));
        assertNull(environment.getPropertySources().get(DotenvLoader.SOURCE_NAME));
    }

    @Test
    void springLoadsTheFileFromTheWorkingDirectory() throws Exception {
        boolean registered = SpringFactoriesLoader.loadFactoryNames(EnvironmentPostProcessor.class,
                        DotenvLoader.class.getClassLoader())
                .contains(DotenvLoader.class.getName());
        assertTrue(registered);

        Path dir = Files.createTempDirectory("kassir-wd");
        Files.writeString(dir.resolve(".env"), "GIGACHAT_API_KEY=from-working-dir\n");
        String previous = System.getProperty("user.dir");
        System.setProperty("user.dir", dir.toAbsolutePath().toString());
        try {
            ConfigurableEnvironment environment = new StandardEnvironment();
            new DotenvLoader().postProcessEnvironment(environment, new SpringApplication());
            assertEquals("from-working-dir", environment.getProperty("GIGACHAT_API_KEY"));
        } finally {
            if (previous == null) {
                System.clearProperty("user.dir");
            } else {
                System.setProperty("user.dir", previous);
            }
        }
    }
}
