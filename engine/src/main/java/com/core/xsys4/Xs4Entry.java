package com.core.xsys4;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Locale;

/** Resolves a System4 entry without allowing the selected file outside the game directory. */
public final class Xs4Entry {
    private static final String[] INI_NAMES = {"System40.ini", "AliceStart.ini"};

    private Xs4Entry() {}

    public static boolean isEntryName(String name) {
        if (name == null || name.contains("/") || name.contains("\\")) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".ini") || (lower.endsWith(".ain") && !lower.equals("system39.ain"));
    }

    public static boolean isAinHeader(byte[] head) {
        if (head == null || head.length < 8) return false;
        if (head[0] == 'A' && head[1] == 'I' && head[2] == '2') {
            for (int i = 3; i < 8; i++) if (head[i] != 0) return false;
            return true;
        }
        // libsys4 ain_is_encrypted checks VERS and the high three bytes of the version
        // after applying its fixed keystream. Skip the variable version byte at offset 4.
        return (head[0] & 255) == 0x7e && (head[1] & 255) == 0xf5
                && (head[2] & 255) == 0x02 && (head[3] & 255) == 0xba
                && (head[5] & 255) == 0xcf && (head[6] & 255) == 0x93 && (head[7] & 255) == 0x5b;
    }

    public static File resolve(File root, String selectedName) {
        if (selectedName != null && !selectedName.isEmpty()) {
            if (!isEntryName(selectedName)) return null;
            File entry = containedFile(root, new File(root, selectedName));
            return entry != null && (!isAinName(entry.getName()) || hasAinHeader(entry)) ? entry : null;
        }
        File[] files = root.listFiles();
        if (files == null) return null;
        File ini = resolveStandardIni(root, files);
        if (ini != null) return ini;
        File singleAin = null;
        for (File file : files) {
            if (!isEntryName(file.getName()) || !isAinName(file.getName())) continue;
            File entry = containedFile(root, file);
            if (entry == null || !hasAinHeader(entry)) continue;
            if (singleAin != null) return null;
            singleAin = entry;
        }
        return singleAin;
    }

    public static File resolveStandardIni(File root) {
        File[] files = root.listFiles();
        return files == null ? null : resolveStandardIni(root, files);
    }

    private static File resolveStandardIni(File root, File[] files) {
        for (String name : INI_NAMES) {
            File exact = containedFile(root, new File(root, name));
            if (exact != null) return exact;
            for (File file : files) {
                if (file.getName().equalsIgnoreCase(name)) {
                    File entry = containedFile(root, file);
                    if (entry != null) return entry;
                }
            }
        }
        return null;
    }

    private static boolean isAinName(String name) {
        return name.toLowerCase(Locale.ROOT).endsWith(".ain");
    }

    private static boolean hasAinHeader(File file) {
        try (DataInputStream input = new DataInputStream(new FileInputStream(file))) {
            byte[] header = new byte[8];
            input.readFully(header);
            return isAinHeader(header);
        } catch (IOException e) {
            return false;
        }
    }

    private static File containedFile(File root, File file) {
        try {
            File canonical = file.getCanonicalFile();
            return root.getCanonicalFile().equals(canonical.getParentFile())
                    && isEntryName(canonical.getName()) && canonical.isFile() && canonical.canRead()
                    ? canonical : null;
        } catch (IOException e) {
            return null;
        }
    }
}
