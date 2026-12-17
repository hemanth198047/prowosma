package com.prowosma.backend.crm.core;

import java.util.*;

/** Groups records that look like the same real-world thing (shared key or shared domain/email), transitively. Pure. */
public final class DuplicateFinder {
    private DuplicateFinder() {}

    public record Item(String id, String label, List<String> keys) {}

    /** Any two items sharing at least one non-blank key end up in the same group; only groups of two or more are returned. */
    public static List<List<Item>> groups(List<Item> items) {
        Map<String, Integer> parent = new HashMap<>();
        for (int i = 0; i < items.size(); i++) parent.put(String.valueOf(i), i);
        int[] p = new int[items.size()];
        for (int i = 0; i < p.length; i++) p[i] = i;
        Map<String, Integer> firstWith = new HashMap<>();
        for (int i = 0; i < items.size(); i++)
            for (String k : items.get(i).keys()) {
                if (k == null || k.isBlank()) continue;
                Integer j = firstWith.putIfAbsent(k, i);
                if (j != null) union(p, i, j);
            }
        Map<Integer, List<Item>> by = new LinkedHashMap<>();
        for (int i = 0; i < items.size(); i++) by.computeIfAbsent(find(p, i), k -> new ArrayList<>()).add(items.get(i));
        return by.values().stream().filter(g -> g.size() > 1).toList();
    }

    private static int find(int[] p, int x) { while (p[x] != x) { p[x] = p[p[x]]; x = p[x]; } return x; }
    private static void union(int[] p, int a, int b) { p[find(p, a)] = find(p, b); }
}
