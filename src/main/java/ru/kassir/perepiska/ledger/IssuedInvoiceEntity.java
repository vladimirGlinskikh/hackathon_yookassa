package ru.kassir.perepiska.ledger;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "issued_invoice")
public class IssuedInvoiceEntity {

    @Id
    private String id;
    private String externalId;
    private String kind;
    private String customerDisplay;
    private String customerNormalized;
    @Column(precision = 12, scale = 2)
    private BigDecimal amount;
    private String currency;
    private String description;
    private String url;
    private String status;
    private String paymentStatus;
    private Instant createdAt;
    private boolean duplicateOverridden;
    @Column(length = 2000)
    private String linesText;

    public IssuedInvoice toRecord() {
        return new IssuedInvoice(id, externalId, kind, customerDisplay, customerNormalized, amount, currency,
                description, url, status, paymentStatus, createdAt, duplicateOverridden, linesText);
    }

    public static IssuedInvoiceEntity from(IssuedInvoice invoice) {
        IssuedInvoiceEntity entity = new IssuedInvoiceEntity();
        entity.id = invoice.id();
        entity.externalId = invoice.externalId();
        entity.kind = invoice.kind();
        entity.customerDisplay = invoice.customerDisplay();
        entity.customerNormalized = invoice.customerNormalized();
        entity.amount = invoice.amount();
        entity.currency = invoice.currency();
        entity.description = invoice.description();
        entity.url = invoice.url();
        entity.status = invoice.status();
        entity.paymentStatus = invoice.paymentStatus();
        entity.createdAt = invoice.createdAt();
        entity.duplicateOverridden = invoice.duplicateOverridden();
        entity.linesText = invoice.linesText();
        return entity;
    }

    public void applyStatus(String status, String paymentStatus) {
        this.status = status;
        this.paymentStatus = paymentStatus;
    }
}
