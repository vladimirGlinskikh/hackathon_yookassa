package ru.kassir.perepiska.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.logging.DeferredLogFactory;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;

/**
 * Читает {@code .env} из рабочей папки до разбора {@code application.yml}.
 * Файл только читается. Пустое значение в файле не затирает уже заданную переменную окружения.
 * Непустое значение из файла важнее переменной процесса: пустой {@code source .env} в оболочке
 * больше не прячет ключ, который потом вписали в файл.
 */
public class DotenvLoader implements EnvironmentPostProcessor {

    static final String SOURCE_NAME = "dotenv";

    private final Log log;

    public DotenvLoader() {
        this(LogFactory.getLog(DotenvLoader.class));
    }

    public DotenvLoader(DeferredLogFactory logFactory) {
        this(logFactory.getLog(DotenvLoader.class));
    }

    private DotenvLoader(Log log) {
        this.log = log;
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        load(environment, Path.of(System.getProperty("user.dir", ".")).resolve(".env"), this.log);
    }

    static void load(ConfigurableEnvironment environment, Path path) {
        load(environment, path, LogFactory.getLog(DotenvLoader.class));
    }

    private static void load(ConfigurableEnvironment environment, Path path, Log log) {
        if (!Files.isRegularFile(path)) {
            return;
        }
        Map<String, Object> values = parse(read(path));
        if (values.isEmpty()) {
            return;
        }
        MapPropertySource source = new MapPropertySource(SOURCE_NAME, values);
        MutablePropertySources sources = environment.getPropertySources();
        if (sources.contains(SOURCE_NAME)) {
            sources.replace(SOURCE_NAME, source);
        } else if (sources.contains("systemProperties")) {
            sources.addBefore("systemProperties", source);
        } else if (sources.contains("systemEnvironment")) {
            sources.addBefore("systemEnvironment", source);
        } else {
            sources.addLast(source);
        }
        log.info("Настройки прочитаны из " + path.toAbsolutePath() + ", значений: " + values.size() + ". Файл не изменён");
    }

    static Map<String, Object> parse(List<String> lines) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (String raw : lines) {
            String line = raw.startsWith("\uFEFF") ? raw.substring(1) : raw;
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (line.startsWith("export ")) {
                line = line.substring("export ".length()).trim();
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = line.substring(0, eq).trim();
            String value = unquote(line.substring(eq + 1).trim());
            if (key.isEmpty() || value.isBlank()) {
                continue;
            }
            values.put(key, value);
        }
        return values;
    }

    private static List<String> read(Path path) {
        try {
            return Files.readAllLines(path, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("Не удалось прочитать " + path.toAbsolutePath(), ex);
        }
    }

    private static String unquote(String value) {
        if (value.length() >= 2) {
            char first = value.charAt(0);
            char last = value.charAt(value.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return value.substring(1, value.length() - 1);
            }
        }
        return value;
    }
}
