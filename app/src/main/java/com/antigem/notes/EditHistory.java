package com.antigem.notes;

import java.util.ArrayDeque;

final class EditHistory {
    private static final int LIMIT = 80;
    private final ArrayDeque<Snapshot> undo = new ArrayDeque<>();
    private final ArrayDeque<Snapshot> redo = new ArrayDeque<>();

    void record(Snapshot before) {
        if (undo.isEmpty() || !undo.peekLast().sameText(before)) {
            undo.addLast(before);
            if (undo.size() > LIMIT) undo.removeFirst();
        }
        redo.clear();
    }

    Snapshot undo(Snapshot current) {
        if (undo.isEmpty()) return null;
        redo.addLast(current);
        return undo.removeLast();
    }

    Snapshot redo(Snapshot current) {
        if (redo.isEmpty()) return null;
        undo.addLast(current);
        return redo.removeLast();
    }

    boolean canUndo() { return !undo.isEmpty(); }
    boolean canRedo() { return !redo.isEmpty(); }

    static final class Snapshot {
        final String title;
        final String body;
        final boolean titleFocused;
        final int selection;

        Snapshot(String title, String body, boolean titleFocused, int selection) {
            this.title = title;
            this.body = body;
            this.titleFocused = titleFocused;
            this.selection = selection;
        }

        boolean sameText(Snapshot other) {
            return title.equals(other.title) && body.equals(other.body);
        }
    }
}
