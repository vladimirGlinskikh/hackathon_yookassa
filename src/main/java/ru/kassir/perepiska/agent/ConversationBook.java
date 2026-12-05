package ru.kassir.perepiska.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import ru.kassir.perepiska.domain.InvoiceDraft;
import ru.kassir.perepiska.ledger.IssuedInvoice;

public final class ConversationBook {

    public static final class Conversation {
        private final String id;
        private InvoiceDraft draft;
        private List<DuplicateGuard.Hit> duplicates = List.of();
        private String paymentsNote = "";
        private IssuedInvoice lastInvoice;
        private String issuedFingerprint;
        private boolean armed;
        private boolean issuedThisTurn;
        private boolean issueAttemptedThisTurn;
        private String issueMessageThisTurn;
        private final List<String[]> history = new ArrayList<>();

        private Conversation(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }

        public synchronized InvoiceDraft draft() {
            return draft;
        }

        public synchronized List<DuplicateGuard.Hit> duplicates() {
            return duplicates;
        }

        public synchronized String paymentsNote() {
            return paymentsNote;
        }

        public synchronized IssuedInvoice lastInvoice() {
            return lastInvoice;
        }

        public synchronized boolean armed() {
            return armed;
        }

        public synchronized boolean issuedThisTurn() {
            return issuedThisTurn;
        }

        public synchronized boolean issueAttemptedThisTurn() {
            return issueAttemptedThisTurn;
        }

        public synchronized String issueMessageThisTurn() {
            return issueMessageThisTurn;
        }

        public synchronized String issuedFingerprint() {
            return issuedFingerprint;
        }

        synchronized void remember(InvoiceDraft draft, List<DuplicateGuard.Hit> duplicates, String paymentsNote) {
            this.draft = draft;
            this.duplicates = duplicates;
            this.paymentsNote = paymentsNote;
        }

        synchronized void arm(boolean armed) {
            this.armed = armed;
        }

        synchronized void beginTurn() {
            this.issuedThisTurn = false;
            this.issueAttemptedThisTurn = false;
            this.issueMessageThisTurn = null;
        }

        synchronized void noteIssueAttempt(String message) {
            this.issueAttemptedThisTurn = true;
            this.issueMessageThisTurn = message;
        }

        synchronized void issued(IssuedInvoice invoice, String fingerprint) {
            this.lastInvoice = invoice;
            this.issuedFingerprint = fingerprint;
            this.issuedThisTurn = true;
            this.draft = null;
        }

        synchronized void clearDraft() {
            this.draft = null;
            this.duplicates = List.of();
            this.paymentsNote = "";
        }

        synchronized void addHistory(String role, String text) {
            history.add(new String[] {role, text});
            while (history.size() > 12) {
                history.removeFirst();
            }
        }

        synchronized List<String[]> history() {
            return List.copyOf(history);
        }
    }

    private final ConcurrentHashMap<String, Conversation> conversations = new ConcurrentHashMap<>();

    public Conversation open(String id) {
        String key = id == null || id.isBlank() ? UUID.randomUUID().toString() : id;
        return conversations.computeIfAbsent(key, Conversation::new);
    }
}
