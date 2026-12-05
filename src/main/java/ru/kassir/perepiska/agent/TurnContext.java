package ru.kassir.perepiska.agent;

public final class TurnContext {

    public record Turn(String conversationId, boolean confirmed, boolean force, String origin, String paidId) {
    }

    private static final ThreadLocal<Turn> CURRENT = new ThreadLocal<>();

    private TurnContext() {
    }

    public static void open(String conversationId, boolean confirmed, boolean force, String origin) {
        CURRENT.set(new Turn(conversationId, confirmed, force, origin, null));
    }

    public static void setPaidId(String paidId) {
        Turn turn = CURRENT.get();
        if (turn != null) {
            CURRENT.set(new Turn(turn.conversationId(), turn.confirmed(), turn.force(), turn.origin(), paidId));
        }
    }

    public static String origin() {
        Turn turn = CURRENT.get();
        return turn == null ? null : turn.origin();
    }

    public static String paidId() {
        Turn turn = CURRENT.get();
        return turn == null ? null : turn.paidId();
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
