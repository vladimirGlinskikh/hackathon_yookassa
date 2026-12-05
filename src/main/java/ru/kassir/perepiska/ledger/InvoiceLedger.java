package ru.kassir.perepiska.ledger;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface InvoiceLedger {

    void save(IssuedInvoice invoice);

    List<IssuedInvoice> since(Instant fromInclusive);

    List<IssuedInvoice> all();

    Optional<IssuedInvoice> findById(String id);

    Optional<IssuedInvoice> findByExternalId(String externalId);

    void updateStatus(String externalId, String status, String paymentStatus);
}
