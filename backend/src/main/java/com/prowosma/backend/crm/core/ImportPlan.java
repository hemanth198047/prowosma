package com.prowosma.backend.crm.core;

import java.util.*;

/** Maps CSV headers to record fields and checks each row before anything is written. Pure. */
public final class ImportPlan {
    private ImportPlan() {}

    /** Fields each kind can import, and the header names (lower-cased, spaces/underscores removed) that map to them. */
    private static final Map<String, Map<String, String>> ALIASES = Map.of(
            "companies", aliases("name:name,company,companyname,organisation,organization", "website:website,url,site", "industry:industry,sector", "phone:phone,telephone,mobile", "type:type"),
            "contacts", aliases("firstName:firstname,first,givenname", "lastName:lastname,last,surname,familyname", "emails:email,emailaddress,mail", "phones:phone,telephone,mobile", "jobTitle:jobtitle,title,designation,role"),
            "leads", aliases("firstName:firstname,first,givenname", "lastName:lastname,last,surname,familyname", "email:email,emailaddress,mail", "phone:phone,telephone,mobile", "companyName:company,companyname,organisation,organization", "jobTitle:jobtitle,title,designation", "source:source,leadsource", "website:website,url"));

    private static Map<String, String> aliases(String... defs) {
        Map<String, String> m = new HashMap<>();
        for (String d : defs) { String[] kv = d.split(":"); for (String a : kv[1].split(",")) m.put(a, kv[0]); }
        return m;
    }

    public static boolean supports(String kind) { return ALIASES.containsKey(kind); }

    public static String norm(String h) { return h == null ? "" : h.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", ""); }

    public record Mapping(Map<Integer, String> columnToField, List<String> unmappedHeaders) {}

    public static Mapping map(String kind, List<String> headers) {
        Map<String, String> al = ALIASES.get(kind);
        Map<Integer, String> m = new LinkedHashMap<>();
        List<String> unmapped = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (int i = 0; i < headers.size(); i++) {
            String f = al.get(norm(headers.get(i)));
            if (f != null && used.add(f)) m.put(i, f); else unmapped.add(headers.get(i));
        }
        return new Mapping(m, unmapped);
    }

    /** The record body for a row, with list fields as arrays. Blank cells are left out. */
    public static Map<String, Object> body(Mapping mapping, List<String> row) {
        Map<String, Object> b = new LinkedHashMap<>();
        for (var e : mapping.columnToField().entrySet()) {
            String v = e.getKey() < row.size() ? row.get(e.getKey()).trim() : "";
            if (v.isEmpty()) continue;
            b.put(e.getValue(), e.getValue().equals("emails") || e.getValue().equals("phones") ? List.of(v) : v);
        }
        return b;
    }

    /** Problems that make a row unusable, in plain words. */
    public static List<String> rowProblems(String kind, Map<String, Object> b) {
        List<String> p = new ArrayList<>();
        switch (kind) {
            case "companies" -> { if (blank(b.get("name"))) p.add("name is empty"); }
            case "contacts" -> {
                if (blank(b.get("firstName")) && blank(b.get("lastName"))) p.add("no name");
                for (Object e : list(b.get("emails"))) if (!CrmNormalize.validEmail(CrmNormalize.email(String.valueOf(e)))) p.add("\"" + e + "\" isn't a valid email");
                for (Object e : list(b.get("phones"))) if (!CrmNormalize.validPhone(String.valueOf(e))) p.add("\"" + e + "\" isn't a valid phone number");
            }
            case "leads" -> {
                if (blank(b.get("firstName")) && blank(b.get("lastName")) && blank(b.get("companyName"))) p.add("no name or company");
                if (blank(b.get("email")) && blank(b.get("phone"))) p.add("needs an email or a phone number");
                if (!blank(b.get("email")) && !CrmNormalize.validEmail(CrmNormalize.email(String.valueOf(b.get("email"))))) p.add("\"" + b.get("email") + "\" isn't a valid email");
                if (!blank(b.get("phone")) && !CrmNormalize.validPhone(String.valueOf(b.get("phone")))) p.add("\"" + b.get("phone") + "\" isn't a valid phone number");
            }
            default -> p.add("unsupported kind");
        }
        return p;
    }

    private static boolean blank(Object o) { return o == null || String.valueOf(o).isBlank(); }
    private static List<?> list(Object o) { return o instanceof List<?> l ? l : List.of(); }
}
