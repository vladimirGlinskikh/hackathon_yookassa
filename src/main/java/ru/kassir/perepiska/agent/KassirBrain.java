package ru.kassir.perepiska.agent;

public interface KassirBrain {

    String name();

    String reply(String conversationId, String userText, boolean confirm, boolean force);
}
