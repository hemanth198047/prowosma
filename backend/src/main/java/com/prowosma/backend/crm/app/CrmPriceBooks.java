package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.core.*;
import com.prowosma.backend.crm.model.*;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.*;

/** Price books: managed with the same rights as products. A quote that names a book takes each product's price from it. */
@Service
public class CrmPriceBooks {
    static final Set<String> FIELDS = Set.of("name", "description", "currency", "active", "entries", "tags");
    static final int MAX_ENTRIES = 500;
    private final CrmStore store;
    private final CrmAudit audit;

    public CrmPriceBooks(CrmStore store, CrmAudit audit) { this.store = store; this.audit = audit; }

    public List<CrmPriceBook> list(CrmContext.Ctx ctx, boolean activeOnly) {
        ctx.require(CrmObject.PRODUCT, CrmAction.READ);
        Criteria c = Criteria.where("organizationId").is(ctx.org()).and("archived").is(false);
        if (activeOnly) c = c.and("active").is(true);
        return store.mongo().find(new Query(c).with(org.springframework.data.domain.Sort.by("name")).limit(200), CrmPriceBook.class);
    }

    public CrmPriceBook get(CrmContext.Ctx ctx, String id) { return store.load(CrmPriceBook.class, ctx, CrmObject.PRODUCT, CrmAction.READ, id, "price book"); }

    private void check(CrmContext.Ctx ctx, CrmPriceBook b) {
        if (b.getName() == null || b.getName().isBlank()) throw CrmException.invalid("Give the price book a name.");
        b.setName(b.getName().trim());
        b.setCurrency(b.getCurrency() == null ? "INR" : b.getCurrency().trim().toUpperCase(Locale.ROOT));
        if (!CrmMoney.validCurrency(b.getCurrency())) throw CrmException.invalid("\"" + b.getCurrency() + "\" isn't a currency code.");
        if (b.getEntries().size() > MAX_ENTRIES) throw CrmException.invalid("A price book holds up to " + MAX_ENTRIES + " prices.");
        Set<String> seen = new HashSet<>();
        for (CrmPriceBook.Entry e : b.getEntries()) {
            if (e.getProductId() == null || e.getProductId().isBlank()) throw CrmException.invalid("Every price needs a product.");
            if (!seen.add(e.getProductId())) throw CrmException.invalid("A product can appear once in a price book.");
            if (e.getUnitPrice() == null || e.getUnitPrice().signum() < 0) throw CrmException.invalid("Prices are zero or more.");
            CrmProduct p = store.loadForLink(CrmProduct.class, ctx, CrmObject.PRODUCT, e.getProductId(), "product");
            if (!p.getCurrency().equalsIgnoreCase(b.getCurrency())) throw CrmException.invalid("\"" + p.getName() + "\" is priced in " + p.getCurrency() + ", but this book is in " + b.getCurrency() + ".");
            e.setUnitPrice(CrmMoney.round(e.getUnitPrice(), b.getCurrency()));
        }
    }

    public CrmPriceBook create(CrmContext.Ctx ctx, Map<String, Object> body) {
        ctx.require(CrmObject.PRODUCT, CrmAction.CREATE);
        CrmPriceBook b = store.create(CrmPriceBook.class, body, FIELDS);
        check(ctx, b);
        CrmPriceBook saved = store.insert(b, ctx, CrmObject.PRODUCT);
        audit.record(ctx, "CREATE", "PRICE_BOOK", saved.getId(), Map.of("name", Arrays.asList(null, saved.getName())), null);
        return saved;
    }

    public CrmPriceBook update(CrmContext.Ctx ctx, String id, Map<String, Object> body) {
        CrmPriceBook b = store.load(CrmPriceBook.class, ctx, CrmObject.PRODUCT, CrmAction.UPDATE, id, "price book");
        Map<String, Object> changes = store.patch(b, body, FIELDS);
        check(ctx, b);
        CrmPriceBook saved = store.save(b, ctx, body.get("version") instanceof Number n ? n.longValue() : null);
        if (!changes.isEmpty()) audit.record(ctx, "UPDATE", "PRICE_BOOK", id, Map.of("fields", Arrays.asList(null, String.join(", ", changes.keySet()))), null);
        return saved;
    }

    /** The price a product sells at under a book, or its list price when the book has no entry. */
    public static BigDecimal priceFor(CrmPriceBook book, CrmProduct p) {
        if (book != null) for (CrmPriceBook.Entry e : book.getEntries()) if (p.getId() != null && p.getId().equals(e.getProductId())) return e.getUnitPrice();
        return p.getUnitPrice();
    }
}
