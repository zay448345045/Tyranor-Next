package com.core.xsys4;

import java.io.File;
import java.util.Locale;

/** Validates font overrides before passing them to xsystem4. */
public final class Xs4Fonts {
    private static final String[] FONT_EXTENSIONS = { ".ttf", ".ttc", ".otf", ".otc" };

    private Xs4Fonts() {}

    static String explicitEncoding(String raw) {
        if (raw == null) return null;
        String value = raw.trim().toLowerCase(Locale.ROOT);
        return "gbk".equals(value) || "sjis".equals(value) ? value : null;
    }

    static String argument(String path, int index) {
        if (path == null || path.trim().isEmpty()) return null;
        File file = new File(path.trim());
        if (!file.isAbsolute() || !file.isFile() || !file.canRead()) return null;
        String lower = file.getName().toLowerCase(Locale.ROOT);
        for (String extension : FONT_EXTENSIONS) {
            if (!lower.endsWith(extension)) continue;
            if (index >= 0 && index <= 65535 && (extension.equals(".ttc") || extension.equals(".otc"))) {
                return file.getPath() + ":" + index;
            }
            return file.getPath();
        }
        return null;
    }

    static String fnlArgument(String path) {
        if (path == null) return null;
        File file = new File(path);
        return file.isAbsolute() && file.isFile() && file.canRead()
                && file.getName().toLowerCase(Locale.ROOT).endsWith(".fnl") ? file.getPath() : null;
    }
}
