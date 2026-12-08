package com.vattima.lego.inventory.service.exception;

/**
 * A change to a catalog entry or its pictures that the catalog's rules refuse: a key already taken, a change
 * to one of LEGO's own entries or pictures, a picture the entry already holds. Answered with 409.
 */
public class CatalogEntryRuleException extends LegoDataServiceException {
    public CatalogEntryRuleException(String message) {
        super(message);
    }
}
