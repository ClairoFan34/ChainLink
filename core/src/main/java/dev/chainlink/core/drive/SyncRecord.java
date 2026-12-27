package dev.chainlink.core.drive;

import dev.chainlink.core.world.WorldVersion;

import java.util.Map;

/**
 * What this computer knows about a world it syncs. Kept in the world's own folder.
 *
 * @param fileId  the world's file in Drive, empty before the first upload
 * @param synced  id of the version that this computer and Drive last had in common, empty before the first upload
 * @param version the version on this computer. Each time the world is opened here makes a new one
 */
public record SyncRecord(String fileId, String synced, WorldVersion version) {
    private static final String HEADER = "chainlink-sync 1";
    /** A computer that hasn't said the world is still open for this long has probably stopped. */
    static final long STILL_OPEN_MS = 12 * 60_000;

    /** Notes on the Drive file. */
    public static final String KIND = "chainlink", KIND_VALUE = "own-world", WORLD = "world", VERSION = "version",
            OPEN_BY = "openBy", OPEN_NAME = "openName", OPEN_AT = "openAt",
            /* Drive's own time also changes with the notes above. */
            UPLOADED_AT = "uploadedAt", UPLOADED_BY = "uploadedBy",
            /* The modpack it was last played in. */
            PACK = "pack", PACK_VERSION = "packVersion",
            /* The name of the folder it is saved in on the computer that uploaded it. */
            FOLDER = "folder";

    public enum Step {
        /** This computer has the newest version. */
        PLAY,
        /** Drive has a newer version, and nothing here would be lost. */
        DOWNLOAD,
        /** Played on two computers without syncing in between. The player has to choose. */
        CHOOSE
    }

    public enum Elsewhere {
        NO,
        /** Open on another computer right now. */
        OPEN,
        /** Another computer opened it and never uploaded what was played there. */
        UNFINISHED
    }

    /** @param computer the other computer's name, when there is one */
    public record Plan(Step step, Elsewhere elsewhere, String computer) {}

    public static SyncRecord first() {
        return new SyncRecord("", "", WorldVersion.first());
    }

    /** Whether this computer has something Drive doesn't. */
    public boolean changed() {
        return !version.id().equals(synced);
    }

    public SyncRecord opened() {
        return new SyncRecord(fileId, synced, version.next());
    }

    /** After an upload or download: both sides have {@code version}. */
    public static SyncRecord same(String fileId, WorldVersion version) {
        return new SyncRecord(fileId, version.id(), version);
    }

    /** What to do before playing, or before uploading. */
    public Plan plan(Map<String, String> notes, String myComputer, long now) {
        boolean theirs = !notes.getOrDefault(VERSION, "").equals(synced);
        Step step = !theirs ? Step.PLAY : changed() ? Step.CHOOSE : Step.DOWNLOAD;
        String by = notes.getOrDefault(OPEN_BY, "");
        if (by.isEmpty() || by.equals(myComputer)) return new Plan(step, Elsewhere.NO, "");
        long at;
        try {
            at = Long.parseLong(notes.getOrDefault(OPEN_AT, "0"));
        } catch (NumberFormatException e) {
            at = 0;
        }
        // A computer clock can be wrong either way, so a time far in the future doesn't count as open.
        boolean open = Math.abs(now - at) < STILL_OPEN_MS;
        return new Plan(step, open ? Elsewhere.OPEN : Elsewhere.UNFINISHED, notes.getOrDefault(OPEN_NAME, "?"));
    }

    public String encode() {
        return String.join("\n", HEADER, fileId, synced, version.encode()) + "\n";
    }

    /** @throws IllegalArgumentException when the text isn't a record */
    public static SyncRecord decode(String text) {
        String[] l = text.split("\n", -1);
        if (l.length != 5 || !l[0].equals(HEADER)) throw new IllegalArgumentException("Not a sync record");
        return new SyncRecord(l[1], l[2], WorldVersion.decode(l[3]));
    }
}
