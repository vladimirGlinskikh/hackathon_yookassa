package ru.kassir.perepiska.ledger;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface IssuedInvoiceRepository extends JpaRepository<IssuedInvoiceEntity, String> {

    List<IssuedInvoiceEntity> findByCreatedAtGreaterThanEqualOrderByCreatedAtAsc(Instant fromInclusive);

    List<IssuedInvoiceEntity> findAllByOrderByCreatedAtAsc();

    Optional<IssuedInvoiceEntity> findByExternalId(String externalId);
}
