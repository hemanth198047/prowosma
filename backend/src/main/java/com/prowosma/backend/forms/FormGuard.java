package com.prowosma.backend.forms;

import com.prowosma.backend.ops.OpsException;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.UUID;

/**
 * Abuse limits for public forms, kept in MongoDB so they hold across several server instances. Rate limits count requests per form and client address in fixed windows.
 * A protected form also needs a single-use challenge that was issued when the form was opened at least {@code minFillMs} earlier, which stops simple scripts that post straight to the endpoint.
 * This is not a CAPTCHA: a CAPTCHA provider needs keys the project doesn't have yet.
 */
@Component
public class FormGuard {
    private final MongoTemplate mongo; private final long minFillMs; private final int perIp, perForm;

    public FormGuard(MongoTemplate mongo, @Value("${app.forms.min-fill-ms:2000}") long minFillMs, @Value("${app.forms.rate.per-ip-10min:20}") int perIp, @Value("${app.forms.rate.per-form-hour:500}") int perForm) {
        this.mongo = mongo; this.minFillMs = minFillMs; this.perIp = perIp; this.perForm = perForm;
    }

    private long bump(String id, Date expireAt) {
        Document d = mongo.findAndModify(Query.query(Criteria.where("_id").is(id)), new Update().inc("n", 1).setOnInsert("expireAt", expireAt), FindAndModifyOptions.options().upsert(true).returnNew(true), Document.class, "frm_rate");
        return ((Number) d.get("n")).longValue();
    }

    /** Counts one request. Refuses with 429 when the client or the whole form has had too many lately. */
    public void rate(String scope, String formId, String ip) {
        long now = System.currentTimeMillis();
        long w10 = now / 600_000, wh = now / 3_600_000;
        if (ip != null && bump(scope + "|" + formId + "|" + ip + "|" + w10, new Date((w10 + 2) * 600_000)) > perIp) throw new OpsException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many attempts. Wait a few minutes and try again.");
        if (bump(scope + "|" + formId + "|" + wh, new Date((wh + 2) * 3_600_000)) > perForm) throw new OpsException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "This form is receiving too many submissions right now. Try again later.");
    }

    public String issue(String formId) {
        String id = UUID.randomUUID().toString().replace("-", "");
        mongo.insert(new Document("_id", id).append("formId", formId).append("createdAt", new Date()).append("expireAt", new Date(System.currentTimeMillis() + 24 * 3_600_000L)), "frm_challenges");
        return id;
    }

    /** Checks that a challenge belongs to this form, is unused and old enough. It is not used up, so a person who corrects a mistake can submit again. */
    public void check(String formId, String token) {
        if (token == null || token.isBlank()) throw new OpsException(HttpStatus.BAD_REQUEST, "CHALLENGE_REQUIRED", "Reload the form and try again.");
        Document d = mongo.findOne(Query.query(Criteria.where("_id").is(token).and("formId").is(formId)), Document.class, "frm_challenges");
        if (d == null) throw new OpsException(HttpStatus.BAD_REQUEST, "CHALLENGE_INVALID", "Reload the form and try again.");
        if (System.currentTimeMillis() - ((Date) d.get("createdAt")).getTime() < minFillMs) throw new OpsException(HttpStatus.TOO_MANY_REQUESTS, "TOO_FAST", "That was very quick. Please check your answers and submit again.");
    }

    /** Uses the challenge up, once the answers have passed their checks. */
    public void use(String token) {
        if (mongo.remove(Query.query(Criteria.where("_id").is(token)), "frm_challenges").getDeletedCount() != 1) throw new OpsException(HttpStatus.BAD_REQUEST, "CHALLENGE_INVALID", "Reload the form and try again.");
    }
}
