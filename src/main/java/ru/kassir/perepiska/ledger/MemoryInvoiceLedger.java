package ru.kassir.perepiska.ledger;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

public final class MemoryInvoiceLedger implements InvoiceLedger {

    private final CopyOnWriteArrayList<IssuedInvoice> rows = new CopyOnWriteArrayList<>();

    @Override
    public void save(IssuedInvoice invoice) {
        rows.add(invoice);
    }

    @Override
    public List<IssuedInvoice> since(Instant fromInclusive) {
        return rows.stream().filter(row -> !row.createdAt().isBefore(fromInclusive)).toList();
    }

    @Override
    public List<IssuedInvoice> all() {
        return List.copyOf(rows);
    }

    @Override
    public Optional<IssuedInvoice> findById(String id) {
        return rows.stream().filter(row -> row.id().equals(id)).findFirst();
    }

    @Override
    public Optional<IssuedInvoice> findByExternalId(String externalId) {
        return rows.stream().filter(row -> row.externalId().equals(externalId)).findFirst();
    }

    @Override
    public void updateStatus(String externalId, String status, String paymentStatus) {
        for (int i = 0; i < rows.size(); i++) {
            IssuedInvoice row = rows.get(i);
            if (row.externalId().equals(externalId)) {
                rows.set(i, new IssuedInvoice(
                        row.id(), row.externalId(), row.kind(), row.customerDisplay(), row.customerNormalized(),
                        row.amount(), row.currency(), row.description(), row.url(),
                        status, paymentStatus, row.createdAt(), row.duplicateOverridden(), row.linesText()
                ));
            }
        }
    }
}
