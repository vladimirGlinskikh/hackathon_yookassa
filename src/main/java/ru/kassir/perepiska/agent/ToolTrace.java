package ru.kassir.perepiska.agent;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

@Component
public class ToolTrace {

    public record Call(String name, String source, String summary) {
    }

    private final ThreadLocal<List<Call>> calls = ThreadLocal.withInitial(ArrayList::new);

    public void clear() {
        calls.get().clear();
    }

    public void add(String name, String source, String summary) {
        calls.get().add(new Call(name, source, summary));
    }

    public List<Call> list() {
        return List.copyOf(calls.get());
    }
}
