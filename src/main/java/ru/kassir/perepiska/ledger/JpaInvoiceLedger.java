package ru.kassir.perepiska.ledger;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class JpaInvoiceLedger implements InvoiceLedger {

    private final IssuedInvoiceRepository repository;

    public JpaInvoiceLedger(IssuedInvoiceRepository repository) {
        this.repository = repository;
    }

    @Override
    @Transactional
    public void save(IssuedInvoice invoice) {
        repository.save(IssuedInvoiceEntity.from(invoice));
    }

    @Override
    @Transactional(readOnly = true)
    public List<IssuedInvoice> since(Instant fromInclusive) {
        return repository.findByCreatedAtGreaterThanEqualOrderByCreatedAtAsc(fromInclusive).stream()
                .map(IssuedInvoiceEntity::toRecord)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<IssuedInvoice> all() {
        return repository.findAllByOrderByCreatedAtAsc().stream().map(IssuedInvoiceEntity::toRecord).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<IssuedInvoice> findById(String id) {
        return repository.findById(id).map(IssuedInvoiceEntity::toRecord);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<IssuedInvoice> findByExternalId(String externalId) {
        return repository.findByExternalId(externalId).map(IssuedInvoiceEntity::toRecord);
    }

    @Override
    @Transactional
    public void updateStatus(String externalId, String status, String paymentStatus) {
        repository.findByExternalId(externalId).ifPresent(entity -> entity.applyStatus(status, paymentStatus));
    }
}
