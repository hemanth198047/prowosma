package com.prowosma.backend.ops;

import com.fasterxml.jackson.databind.JsonNode;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** LCD-010: formulas that read other objects (links, several links, totals over related records), chains and cycles, who may see the result, limits, layouts and preview. */
class LowCodeRelationsApiTest extends OpsApiTestBase {
    static final String L = "/api/lowcode";
    static final String DEF = """
        {"objects":[
         {"key":"customer","label":"Customer","fields":[{"key":"name","type":"TEXT","required":true},{"key":"creditLimit","type":"NUMBER"},{"key":"region","type":"TEXT"}]},
         {"key":"product","label":"Product","fields":[{"key":"name","type":"TEXT"},{"key":"price","type":"NUMBER"}]},
         {"key":"sales_order","label":"Order","fields":[
           {"key":"ref","type":"TEXT"},{"key":"customer","type":"LOOKUP","lookup":"customer"},{"key":"amount","type":"NUMBER"},
           {"key":"limit","type":"FORMULA","formula":"{customer.creditLimit}"},
           {"key":"over","type":"FORMULA","formula":"{amount} > {customer.creditLimit}"},
           {"key":"region","type":"FORMULA","formula":"{customer.region}"},
           {"key":"total","type":"FORMULA","formula":"sumOf('line','sales_order','amount')"},
           {"key":"lines","type":"FORMULA","formula":"countOf('line','sales_order')"},
           {"key":"average","type":"FORMULA","formula":"avgOf('line','sales_order','amount')"},
           {"key":"biggest","type":"FORMULA","formula":"maxOf('line','sales_order','amount')"}],
          "rules":[{"expr":"isEmpty({customer}) || {amount} <= {customer.creditLimit}","message":"Over the customer's credit limit."}]},
         {"key":"line","label":"Line","fields":[
           {"key":"sales_order","type":"LOOKUP","lookup":"sales_order"},{"key":"product","type":"LOOKUP","lookup":"product"},{"key":"qty","type":"NUMBER"},
           {"key":"amount","type":"FORMULA","resultType":"NUMBER","formula":"{qty} * {product.price}"},
           {"key":"custRegion","type":"FORMULA","formula":"{sales_order.customer.region}"}]}],
         "dashboards":[]}
        """;

    @BeforeEach void clean() { for (String c : new String[]{"lc_apps", "lc_versions", "lc_records", "lc_uniq", "lc_notifications"}) mongoTemplate.remove(new Query(), c); }

    String app(String def) throws Exception {
        String id = owner(post(L + "/apps"), "{\"name\":\"Sales\"}", 201).get("id").asText();
        owner(put(L + "/apps/" + id + "/draft"), "{\"definition\":" + def + "}", 200);
        return id;
    }
    String live(String def) throws Exception { String id = app(def); owner(post(L + "/apps/" + id + "/publish-request"), null, 200); admin(post(L + "/apps/" + id + "/publish-approve"), null, 200); return id; }
    String sb(String id, String obj, String body) throws Exception { return owner(post(L + "/apps/" + id + "/records/" + obj + "?env=SANDBOX"), body, 201).get("id").asText(); }
    JsonNode one(String id, String obj, String rid) throws Exception { for (JsonNode r : owner(get(L + "/apps/" + id + "/records/" + obj + "?env=SANDBOX"), null, 200)) if (r.get("id").asText().equals(rid)) return r.get("data"); throw new AssertionError("not listed"); }
    String bad(String def) throws Exception { String id = owner(post(L + "/apps"), "{\"name\":\"X\"}", 201).get("id").asText(); return code(owner(put(L + "/apps/" + id + "/draft"), "{\"definition\":" + def + "}", 400)); }
    String msg(String def) throws Exception { String id = owner(post(L + "/apps"), "{\"name\":\"X\"}", 201).get("id").asText(); return owner(put(L + "/apps/" + id + "/draft"), "{\"definition\":" + def + "}", 400).get("message").asText(); }

    @Test void aFormulaReadsFieldsOfLinkedRecordsAcrossSeveralLinksAndTotalsRelatedRecordsAndAlwaysShowsCurrentValues() throws Exception {
        String id = app(DEF);
        String c = sb(id, "customer", "{\"name\":\"Acme\",\"creditLimit\":\"1000\",\"region\":\"North\"}");
        String p = sb(id, "product", "{\"name\":\"Pen\",\"price\":\"25\"}");
        String o = sb(id, "sales_order", "{\"ref\":\"O-1\",\"customer\":\"" + c + "\",\"amount\":\"400\"}");
        sb(id, "line", "{\"sales_order\":\"" + o + "\",\"product\":\"" + p + "\",\"qty\":\"2\"}");
        String l2 = sb(id, "line", "{\"sales_order\":\"" + o + "\",\"product\":\"" + p + "\",\"qty\":\"4\"}");
        JsonNode d = one(id, "sales_order", o);
        assertThat(d.get("limit").asText()).isEqualTo("1000");
        assertThat(d.get("over").asBoolean()).isFalse();
        assertThat(d.get("region").asText()).isEqualTo("North");
        assertThat(d.get("total").asText()).as("a total over formulas that read another object").isEqualTo("150");
        assertThat(d.get("lines").asText()).isEqualTo("2");
        assertThat(d.get("average").asText()).isEqualTo("75");
        assertThat(d.get("biggest").asText()).isEqualTo("100");
        assertThat(one(id, "line", l2).get("custRegion").asText()).as("two links: line to order to customer").isEqualTo("North");
        // the other records change; nothing is stale
        owner(put(L + "/apps/" + id + "/record/" + p + "?env=SANDBOX"), "{\"price\":\"50\"}", 200);
        owner(put(L + "/apps/" + id + "/record/" + c + "?env=SANDBOX"), "{\"creditLimit\":\"300\",\"region\":\"South\"}", 200);
        d = one(id, "sales_order", o);
        assertThat(d.get("total").asText()).isEqualTo("300");
        assertThat(d.get("limit").asText()).isEqualTo("300");
        assertThat(d.get("over").asBoolean()).isTrue();
        assertThat(d.get("region").asText()).isEqualTo("South");
        // an order with nothing linked or related is simply empty or zero
        String o2 = sb(id, "sales_order", "{\"ref\":\"O-2\"}");
        d = one(id, "sales_order", o2);
        assertThat(d.get("lines").asText()).isEqualTo("0");
        assertThat(d.get("total").asText()).isEqualTo("0");
        assertThat(d.has("limit")).isFalse();
        assertThat(d.has("average")).isFalse();
    }

    @Test void aRuleCanUseAnotherObjectAndRefusesWhatBreaksIt() throws Exception {
        String id = app(DEF);
        String c = sb(id, "customer", "{\"name\":\"Acme\",\"creditLimit\":\"1000\"}");
        JsonNode r = owner(post(L + "/apps/" + id + "/records/sales_order?env=SANDBOX"), "{\"customer\":\"" + c + "\",\"amount\":\"5000\"}", 400);
        assertThat(code(r)).isEqualTo("RULE_FAILED");
        assertThat(r.get("message").asText()).isEqualTo("Over the customer's credit limit.");
        sb(id, "sales_order", "{\"customer\":\"" + c + "\",\"amount\":\"900\"}");
        sb(id, "sales_order", "{\"amount\":\"900000\"}"); // no customer: the rule allows it
    }

    @Test void definitionsThatReadOtherObjectsAreCheckedInFull() throws Exception {
        String base = DEF;
        assertThat(bad(base.replace("\"formula\":\"{customer.creditLimit}\"", "\"formula\":\"{customer.nothing}\""))).isEqualTo("INVALID_EXPRESSION");
        assertThat(msg(base.replace("{customer.region}\"}", "{amount.region}\"}"))).contains("not a link");
        assertThat(msg(base.replace("{sales_order.customer.region}", "{sales_order.customer.nothing}"))).contains("no field");
        assertThat(msg(base.replace("{customer.region}\"}", "{customer.region.x}\"}"))).as("a field that is not a link cannot be followed").contains("not a link");
        assertThat(msg(base.replace("sumOf('line','sales_order','amount')", "sumOf('ghost','sales_order','amount')"))).contains("doesn't exist");
        assertThat(msg(base.replace("sumOf('line','sales_order','amount')", "sumOf('line','product','amount')"))).as("the link must point back here").contains("must be a LOOKUP field that points to");
        assertThat(msg(base.replace("countOf('line','sales_order')", "countOf('line','sales_order','amount')"))).contains("countOf takes only");
        assertThat(msg(base.replace("avgOf('line','sales_order','amount')", "avgOf('line','sales_order')"))).contains("needs a field");
        // too many links
        String deep = base.replace("{sales_order.customer.region}", "{sales_order.customer.region.a.b}");
        assertThat(bad(deep)).isEqualTo("INVALID_EXPRESSION");
        // reading other objects is for formulas and rules only
        assertThat(msg(base.replace("{\"key\":\"ref\",\"type\":\"TEXT\"}", "{\"key\":\"ref\",\"type\":\"TEXT\",\"showIf\":\"{customer.region} == 'North'\"}"))).contains("only allowed in formula fields");
        // no code can be smuggled in through the new syntax
        assertThat(bad(base.replace("sumOf('line','sales_order','amount')", "system('x')"))).isEqualTo("INVALID_EXPRESSION");
    }

    @Test void formulasThatDependOnThemselvesOrChainTooDeepAreRefused() throws Exception {
        String loop = """
            {"objects":[
             {"key":"alpha","label":"A","fields":[{"key":"link","type":"LOOKUP","lookup":"beta"},{"key":"x","type":"FORMULA","formula":"{link.y} + 1"}]},
             {"key":"beta","label":"B","fields":[{"key":"link","type":"LOOKUP","lookup":"alpha"},{"key":"y","type":"FORMULA","formula":"{link.x} + 1"}]}],"dashboards":[]}
            """;
        assertThat(msg(loop)).contains("circular");
        String self = """
            {"objects":[{"key":"alpha","label":"A","fields":[{"key":"link","type":"LOOKUP","lookup":"alpha"},{"key":"x","type":"FORMULA","formula":"{link.x} + 1"}]}],"dashboards":[]}
            """;
        assertThat(msg(self)).contains("circular");
        // a chain of five formulas, each reading the next, is too deep; four is allowed
        assertThat(msg(chain(0))).contains("chains through more than");
        String ok = app(chain(1));
        String r5 = sb(ok, "o5", "{\"v\":\"10\"}");
        String r4 = sb(ok, "o4", "{\"nx\":\"" + r5 + "\"}"), r3 = sb(ok, "o3", "{\"nx\":\"" + r4 + "\"}"), r2 = sb(ok, "o2", "{\"nx\":\"" + r3 + "\"}"), r1 = sb(ok, "o1", "{\"nx\":\"" + r2 + "\"}");
        assertThat(one(ok, "o1", r1).get("f").asText()).as("four formulas deep, each adding one to the next").isEqualTo("14");
        owner(put(L + "/apps/" + ok + "/record/" + r5 + "?env=SANDBOX"), "{\"v\":\"20\"}", 200);
        assertThat(one(ok, "o1", r1).get("f").asText()).isEqualTo("24");
    }

    private static String chain(int from) {
        StringBuilder sb = new StringBuilder("{\"objects\":[");
        for (int i = from; i < 6; i++) {
            sb.append(i > from ? "," : "").append("{\"key\":\"o").append(i).append("\",\"label\":\"O").append(i).append("\",\"fields\":[{\"key\":\"v\",\"type\":\"NUMBER\"}");
            if (i < 5) sb.append(",{\"key\":\"nx\",\"type\":\"LOOKUP\",\"lookup\":\"o").append(i + 1).append("\"},{\"key\":\"f\",\"type\":\"FORMULA\",\"formula\":\"").append(i < 4 ? "{nx.f} + 1" : "{nx.v} + 1").append("\"}");
            sb.append("]}");
        }
        return sb.append("],\"dashboards\":[]}").toString();
    }

    @Test void whatIsReadFromObjectsAPlainMemberCannotReadStaysHiddenFromThem() throws Exception {
        String def = """
            {"objects":[
             {"key":"secret","label":"Secret","readRoles":"MANAGER","fields":[{"key":"label","type":"TEXT"},{"key":"rate","type":"NUMBER"}]},
             {"key":"deal","label":"Deal","fields":[{"key":"name","type":"TEXT"},{"key":"ref","type":"LOOKUP","lookup":"secret"},{"key":"rate","type":"FORMULA","formula":"{ref.rate}"},{"key":"double","type":"FORMULA","formula":"{name} + '!'"}]}],"dashboards":[]}
            """;
        String id = live(def);
        String s = owner(post(L + "/apps/" + id + "/records/secret?env=LIVE"), "{\"label\":\"R\",\"rate\":\"77.5\"}", 201).get("id").asText();
        member(post(L + "/apps/" + id + "/records/deal?env=LIVE"), "{\"name\":\"D1\",\"ref\":\"" + s + "\"}", 201);
        JsonNode asMember = member(get(L + "/apps/" + id + "/records/deal?env=LIVE"), null, 200).get(0).get("data");
        assertThat(asMember.has("rate")).as("derived from something a member can't read").isFalse();
        assertThat(asMember.get("double").asText()).as("a formula over the record's own fields is unaffected").isEqualTo("D1!");
        JsonNode asManager = owner(get(L + "/apps/" + id + "/records/deal?env=LIVE"), null, 200).get(0).get("data");
        assertThat(asManager.get("rate").asText()).isEqualTo("77.5");
        assertThat(member(get(L + "/apps/" + id + "/records/deal?env=LIVE&q=77.5"), null, 200)).as("search does not reach hidden values").isEmpty();
        assertThat(owner(get(L + "/apps/" + id + "/records/deal?env=LIVE&q=77.5"), null, 200)).hasSize(1);
    }

    @Test void aLinkCannotBeUsedToReachRecordsOfAnotherObjectOrAnotherWorkspace() throws Exception {
        String id = app(DEF);
        String c = sb(id, "customer", "{\"name\":\"Acme\",\"creditLimit\":\"1000\",\"region\":\"North\"}");
        String p = sb(id, "product", "{\"name\":\"Pen\",\"price\":\"25\"}");
        String o = sb(id, "sales_order", "{\"ref\":\"O-1\"}");
        // a stored link that points at a record of the wrong object (as if the data had been tampered with)
        mongoTemplate.getCollection("lc_records").insertOne(new Document("_id", "tampered").append("organizationId", mongoTemplate.getCollection("lc_records").find(new Document("_id", p)).first().getString("organizationId")).append("appId", id).append("env", "SANDBOX").append("objectKey", "line")
            .append("approvalStatus", "NONE").append("rev", 0).append("data", new Document("sales_order", o).append("product", c).append("qty", new org.bson.types.Decimal128(new java.math.BigDecimal("2")))));
        assertThat(one(id, "line", "tampered").has("amount")).as("the customer record is not a product").isFalse();
        // and a record that belongs to another workspace
        mongoTemplate.getCollection("lc_records").insertOne(new Document("_id", "foreign").append("organizationId", "someone-elses-workspace").append("appId", id).append("env", "SANDBOX").append("objectKey", "product").append("data", new Document("price", new org.bson.types.Decimal128(new java.math.BigDecimal("999")))));
        mongoTemplate.getCollection("lc_records").insertOne(new Document("_id", "tampered2").append("organizationId", mongoTemplate.getCollection("lc_records").find(new Document("_id", p)).first().getString("organizationId")).append("appId", id).append("env", "SANDBOX").append("objectKey", "line")
            .append("approvalStatus", "NONE").append("rev", 0).append("data", new Document("sales_order", o).append("product", "foreign").append("qty", new org.bson.types.Decimal128(new java.math.BigDecimal("2")))));
        assertThat(one(id, "line", "tampered2").has("amount")).isFalse();
    }

    @Test void tooManyRelatedRecordsToAddUpIsRefusedClearly() throws Exception {
        String id = app(DEF);
        String o = sb(id, "sales_order", "{\"ref\":\"Big\"}");
        String org = mongoTemplate.getCollection("lc_records").find(new Document("_id", o)).first().getString("organizationId");
        List<Document> many = new ArrayList<>();
        for (int i = 0; i < LcRelationsLimit.CHILDREN + 1; i++) many.add(new Document("_id", "k" + i).append("organizationId", org).append("appId", id).append("env", "SANDBOX").append("objectKey", "line").append("approvalStatus", "NONE").append("data", new Document("sales_order", o)));
        mongoTemplate.getCollection("lc_records").insertMany(many);
        assertThat(code(owner(get(L + "/apps/" + id + "/records/sales_order?env=SANDBOX"), null, 409))).isEqualTo("TOO_MUCH_TO_CALCULATE");
    }

    @Test void layoutsArrangeFieldsInSectionsAndAreChecked() throws Exception {
        String good = DEF.replace("{\"key\":\"customer\",\"label\":\"Customer\",\"fields\"", "{\"key\":\"customer\",\"label\":\"Customer\",\"layout\":{\"sections\":[{\"title\":\"Who\",\"columns\":2,\"fields\":[\"name\",\"region\"]},{\"title\":\"Money\",\"columns\":1,\"fields\":[\"creditLimit\"]}]},\"fields\"");
        String id = app(good);
        assertThat(owner(get(L + "/apps/" + id + "/definition?env=SANDBOX"), null, 200).toString()).contains("\"Who\"").contains("creditLimit");
        String head = "{\"key\":\"customer\",\"label\":\"Customer\",\"layout\":";
        String tail = ",\"fields\"";
        String target = "{\"key\":\"customer\",\"label\":\"Customer\",\"fields\"";
        assertThat(msg(DEF.replace(target, head + "{\"sections\":[{\"title\":\"A\",\"fields\":[\"ghost\"]}]}" + tail))).contains("doesn't exist");
        assertThat(msg(DEF.replace(target, head + "{\"sections\":[{\"title\":\"A\",\"fields\":[\"name\"]},{\"title\":\"B\",\"fields\":[\"name\"]}]}" + tail))).contains("placed twice");
        assertThat(msg(DEF.replace(target, head + "{\"sections\":[{\"title\":\"A\",\"columns\":4,\"fields\":[\"name\"]}]}" + tail))).contains("1, 2 or 3 columns");
        StringBuilder many = new StringBuilder("{\"sections\":[");
        for (int i = 0; i < 13; i++) many.append(i > 0 ? "," : "").append("{\"title\":\"S").append(i).append("\",\"fields\":[]}");
        many.append("]}");
        assertThat(msg(DEF.replace(target, head + many + tail))).contains("at most 12");
    }

    @Test void aManagerCanPreviewAFormulaAgainstARealSandboxRecordBeforeSavingIt() throws Exception {
        String id = app(DEF);
        String c = sb(id, "customer", "{\"name\":\"Acme\",\"creditLimit\":\"1000\"}");
        String o = sb(id, "sales_order", "{\"customer\":\"" + c + "\",\"amount\":\"10\"}");
        JsonNode r = owner(post(L + "/apps/" + id + "/preview-formula"), "{\"object\":\"sales_order\",\"recordId\":\"" + o + "\",\"expr\":\"{customer.creditLimit} * 2 + {amount}\"}", 200);
        assertThat(r.get("result").asText()).isEqualTo("2010");
        assertThat(r.get("reads").asInt()).isPositive();
        assertThat(code(owner(post(L + "/apps/" + id + "/preview-formula"), "{\"object\":\"sales_order\",\"expr\":\"{customer.nothing}\"}", 400))).isEqualTo("INVALID_EXPRESSION");
        assertThat(owner(post(L + "/apps/" + id + "/preview-formula"), "{\"object\":\"sales_order\",\"recordId\":\"" + o + "\",\"expr\":\"countOf('line','sales_order')\"}", 200).get("result").asText()).isEqualTo("0");
        member(post(L + "/apps/" + id + "/preview-formula"), "{\"object\":\"sales_order\",\"expr\":\"1\"}", 403);
        // the plain formula tester also accepts values for linked fields
        assertThat(owner(post(L + "/try-expression"), "{\"expr\":\"{customer.creditLimit} + 1\",\"values\":{\"customer.creditLimit\":5}}", 200).toString()).contains("6");
    }


    @Test void aFormulaBuiltOnAnotherDerivedFormulaIsAlsoCurrentAndAlsoHiddenWhenItsSourceIs() throws Exception {
        String def = DEF.replace("{\"key\":\"biggest\",\"type\":\"FORMULA\",\"formula\":\"maxOf('line','sales_order','amount')\"}",
            "{\"key\":\"biggest\",\"type\":\"FORMULA\",\"formula\":\"maxOf('line','sales_order','amount')\"},{\"key\":\"tax\",\"type\":\"FORMULA\",\"formula\":\"{total} * 0.18\"}");
        String id = app(def);
        String p = sb(id, "product", "{\"name\":\"Pen\",\"price\":\"100\"}");
        String o = sb(id, "sales_order", "{\"ref\":\"O-1\"}");
        assertThat(one(id, "sales_order", o).get("tax").asText()).isEqualTo("0");
        sb(id, "line", "{\"sales_order\":\"" + o + "\",\"product\":\"" + p + "\",\"qty\":\"2\"}");
        assertThat(one(id, "sales_order", o).get("tax").asText()).as("a total of 200 later, the stored copy would still say 0").isEqualTo("36");
        // another object reading that formula gets the current value too
        String d2 = """
            {"objects":[{"key":"hidden_src","label":"S","readRoles":"MANAGER","fields":[{"key":"rate","type":"NUMBER"}]},
             {"key":"deal","label":"Deal","fields":[{"key":"src","type":"LOOKUP","lookup":"hidden_src"},{"key":"rate","type":"FORMULA","formula":"{src.rate}"},{"key":"twice","type":"FORMULA","formula":"{rate} * 2"},{"key":"plain","type":"FORMULA","formula":"1 + 1"}]}],"dashboards":[]}
            """;
        String live = live(d2);
        String s = owner(post(L + "/apps/" + live + "/records/hidden_src?env=LIVE"), "{\"rate\":\"21\"}", 201).get("id").asText();
        member(post(L + "/apps/" + live + "/records/deal?env=LIVE"), "{\"src\":\"" + s + "\"}", 201);
        JsonNode m = member(get(L + "/apps/" + live + "/records/deal?env=LIVE"), null, 200).get(0).get("data");
        assertThat(m.has("rate")).isFalse();
        assertThat(m.has("twice")).as("built on a hidden value, so hidden too").isFalse();
        assertThat(m.get("plain").asText()).isEqualTo("2");
        assertThat(owner(get(L + "/apps/" + live + "/records/deal?env=LIVE"), null, 200).get(0).get("data").get("twice").asText()).isEqualTo("42");
        assertThat(member(get(L + "/apps/" + live + "/records/deal?env=LIVE&q=42"), null, 200)).isEmpty();
    }

    @Test void aCycleThroughAPlainFormulaIsStillACycleAndHiddenValuesCannotBeCopiedOutByRulesOrNotifications() throws Exception {
        String loop = """
            {"objects":[
             {"key":"alpha","label":"A","fields":[{"key":"link","type":"LOOKUP","lookup":"beta"},{"key":"x","type":"FORMULA","formula":"{link.z} + 1"}]},
             {"key":"beta","label":"B","fields":[{"key":"link","type":"LOOKUP","lookup":"alpha"},{"key":"y","type":"FORMULA","formula":"{link.x} + 1"},{"key":"z","type":"FORMULA","formula":"{y} * 2"}]}],"dashboards":[]}
            """;
        assertThat(msg(loop)).contains("circular");
        String copy = """
            {"objects":[{"key":"hidden_src","label":"S","readRoles":"MANAGER","fields":[{"key":"rate","type":"NUMBER"}]},
             {"key":"deal","label":"Deal","fields":[{"key":"src","type":"LOOKUP","lookup":"hidden_src"},{"key":"open_copy","type":"NUMBER"},{"key":"mgr_copy","type":"NUMBER","managerOnly":true}],
              "businessRules":[{"when":"true","set":{"open_copy":"{src.rate}"}}]}],"dashboards":[]}
            """;
        assertThat(msg(copy)).contains("can't copy a value");
        String ok = copy.replace("\"open_copy\":\"{src.rate}\"", "\"mgr_copy\":\"{src.rate}\"");
        app(ok);
        String note = """
            {"objects":[{"key":"hidden_src","label":"S","readRoles":"MANAGER","fields":[{"key":"rate","type":"NUMBER"}]},
             {"key":"deal","label":"Deal","fields":[{"key":"src","type":"LOOKUP","lookup":"hidden_src"},{"key":"mail","type":"TEXT"},{"key":"rate","type":"FORMULA","formula":"{src.rate}"}],
              "notifications":[{"when":"true","to":"mail","message":"The rate is {rate}"}]}],"dashboards":[]}
            """;
        assertThat(msg(note)).contains("can't include 'rate'");
    }

    @Test void formulaResultsHaveATypeAndTotalsNeedNumbers() throws Exception {
        assertThat(msg(DEF.replace("sumOf('line','sales_order','amount')", "sumOf('line','sales_order','sales_order')"))).contains("needs a number");
        assertThat(msg(DEF.replace("\"resultType\":\"NUMBER\"", "\"resultType\":\"NUMBER\"").replace("{\"key\":\"amount\",\"type\":\"FORMULA\",\"resultType\":\"NUMBER\"", "{\"key\":\"amount\",\"type\":\"FORMULA\""))).as("a total over a formula that doesn't say it is a number").contains("needs a number");
        assertThat(bad("{\"objects\":[{\"key\":\"thing\",\"label\":\"T\",\"fields\":[{\"key\":\"n\",\"type\":\"NUMBER\"},{\"key\":\"f\",\"type\":\"FORMULA\",\"resultType\":\"BANANA\",\"formula\":\"{n}\"}]}],\"dashboards\":[]}")).isEqualTo("INVALID_FIELD");
        assertThat(bad(DEF.replace("{\"key\":\"ref\",\"type\":\"TEXT\"}", "{\"key\":\"ref\",\"type\":\"TEXT\",\"resultType\":\"NUMBER\"}"))).as("only for formula fields").isEqualTo("INVALID_FIELD");
        String typed = """
            {"objects":[{"key":"thing","label":"T","fields":[{"key":"n","type":"NUMBER"},{"key":"label","type":"TEXT"},
              {"key":"asNumber","type":"FORMULA","resultType":"NUMBER","formula":"{label}"},
              {"key":"asText","type":"FORMULA","resultType":"TEXT","formula":"{n} + 1"},
              {"key":"asBool","type":"FORMULA","resultType":"BOOL","formula":"{n}"},
              {"key":"asDate","type":"FORMULA","resultType":"DATE","formula":"{label}"}]}],"dashboards":[]}
            """;
        String id = app(typed);
        String r = sb(id, "thing", "{\"n\":\"4\",\"label\":\"12\"}");
        JsonNode d = one(id, "thing", r);
        assertThat(d.get("asNumber").asText()).isEqualTo("12");
        assertThat(d.get("asText").asText()).isEqualTo("5");
        assertThat(d.get("asText").isTextual()).isTrue();
        assertThat(d.has("asBool")).as("4 is not true or false").isFalse();
        assertThat(d.has("asDate")).as("12 is not a date").isFalse();
        String r2 = sb(id, "thing", "{\"n\":\"1\",\"label\":\"2026-12-31\"}");
        assertThat(one(id, "thing", r2).get("asDate").asText()).isEqualTo("2026-12-31");
        assertThat(one(id, "thing", r2).has("asNumber")).as("a date is not a number").isFalse();
    }

    static final class LcRelationsLimit { static final int CHILDREN = 5000; }
}
