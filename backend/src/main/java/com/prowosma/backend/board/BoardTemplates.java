package com.prowosma.backend.board;

import org.bson.Document;

import java.util.*;

/** Starter layouts. Each returns plain element documents (no ids assigned yet except for links between them, which use the local key "k"). */
final class BoardTemplates {
    private BoardTemplates() {}

    static final List<String[]> LIST = List.of(new String[]{"BLANK", "Blank board"}, new String[]{"MINDMAP", "Mind map"}, new String[]{"FLOWCHART", "Flowchart"}, new String[]{"ORGCHART", "Organisation chart"},
            new String[]{"JOURNEY", "Customer journey map"}, new String[]{"ARCHITECTURE", "Architecture diagram"}, new String[]{"PROCESS", "Process diagram"}, new String[]{"RETRO", "Retrospective"});

    private static Document el(String k, String type, double x, double y, double w, double h, String text, String color) {
        return new Document("k", k).append("type", type).append("x", x).append("y", y).append("w", w).append("h", h).append("text", text).append("color", color);
    }
    private static Document shape(String k, String shape, double x, double y, String text) { return el(k, "SHAPE", x, y, 160, 70, text, "#e0e7ff").append("shape", shape); }
    private static Document link(String from, String to, String label) { return new Document("type", "CONNECTOR").append("fromK", from).append("toK", to).append("text", label).append("color", "#475569"); }

    static List<Document> build(String id) {
        List<Document> out = new ArrayList<>();
        switch (id) {
            case "MINDMAP" -> {
                out.add(shape("c", "ELLIPSE", 400, 300, "Main idea"));
                String[] names = {"Branch 1", "Branch 2", "Branch 3", "Branch 4"}; double[][] pos = {{100, 120}, {700, 120}, {100, 480}, {700, 480}};
                for (int i = 0; i < 4; i++) { out.add(shape("b" + i, "RECT", pos[i][0], pos[i][1], names[i])); out.add(link("c", "b" + i, null)); }
            }
            case "FLOWCHART", "PROCESS" -> {
                out.add(shape("s", "ELLIPSE", 300, 40, "Start")); out.add(shape("a", "RECT", 300, 180, "Step")); out.add(shape("d", "DIAMOND", 300, 320, "Decision?")); out.add(shape("y", "RECT", 100, 480, "If yes")); out.add(shape("n", "RECT", 500, 480, "If no")); out.add(shape("e", "ELLIPSE", 300, 620, "End"));
                out.add(link("s", "a", null)); out.add(link("a", "d", null)); out.add(link("d", "y", "Yes")); out.add(link("d", "n", "No")); out.add(link("y", "e", null)); out.add(link("n", "e", null));
            }
            case "ORGCHART" -> {
                out.add(shape("h", "RECT", 400, 40, "Head")); out.add(shape("m1", "RECT", 150, 220, "Manager")); out.add(shape("m2", "RECT", 650, 220, "Manager"));
                for (int i = 0; i < 4; i++) { out.add(shape("t" + i, "RECT", 50 + i * 250, 420, "Team member")); out.add(link(i < 2 ? "m1" : "m2", "t" + i, null)); }
                out.add(link("h", "m1", null)); out.add(link("h", "m2", null));
            }
            case "JOURNEY" -> {
                String[] stages = {"Awareness", "Consideration", "Purchase", "Use", "Support"};
                for (int i = 0; i < stages.length; i++) {
                    out.add(el("f" + i, "FRAME", 30 + i * 260, 40, 240, 520, stages[i], "#f1f5f9"));
                    out.add(el("a" + i, "STICKY", 50 + i * 260, 110, 200, 110, "What does the customer do?", "#fef08a"));
                    out.add(el("b" + i, "STICKY", 50 + i * 260, 260, 200, 110, "What do they feel?", "#fbcfe8"));
                    out.add(el("c" + i, "STICKY", 50 + i * 260, 410, 200, 110, "Opportunity", "#bbf7d0"));
                }
            }
            case "ARCHITECTURE" -> {
                out.add(shape("u", "RECT", 80, 60, "Users")); out.add(shape("w", "RECT", 80, 240, "Web app")); out.add(shape("a", "RECT", 380, 240, "API")); out.add(shape("d", "RECT", 680, 240, "Database")); out.add(shape("x", "RECT", 380, 420, "External service"));
                out.add(link("u", "w", null)); out.add(link("w", "a", null)); out.add(link("a", "d", null)); out.add(link("a", "x", null));
            }
            case "RETRO" -> {
                String[] cols = {"Went well", "To improve", "Actions"}; String[] colors = {"#bbf7d0", "#fecaca", "#bfdbfe"};
                for (int i = 0; i < 3; i++) { out.add(el("f" + i, "FRAME", 30 + i * 340, 40, 320, 520, cols[i], "#f8fafc")); out.add(el("s" + i, "STICKY", 60 + i * 340, 110, 200, 100, "Add a note", colors[i])); }
            }
            default -> {}
        }
        return out;
    }
}
