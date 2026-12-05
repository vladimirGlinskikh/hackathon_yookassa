package ru.kassir.perepiska.agent;

public final class TurnContext {

    public record Turn(String conversationId, boolean confirmed, boolean force) {
    }

    private static final ThreadLocal<Turn> CURRENT = new ThreadLocal<>();

    private TurnContext() {
    }

    public static void open(String conversationId, boolean confirmed, boolean force) {
        CURRENT.set(new Turn(conversationId, confirmed, force));
    }

    public static Turn get() {
        Turn turn = CURRENT.get();
        if (turn == null) {
            throw new IllegalStateException("Нет текущего хода кассира");
        }
        return turn;
    }

    public static void close() {
        CURRENT.remove();
    }
}
