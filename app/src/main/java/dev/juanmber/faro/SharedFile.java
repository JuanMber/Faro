package dev.juanmber.faro;

import java.io.*;
import java.util.*;

final class SharedFile {
    interface Source { InputStream open() throws IOException; }

    final String name;
    final long size;
    final Source source;

    SharedFile(String name, long size, Source source) {
        String clean = name == null ? "" : name.replaceAll("[\\p{Cc}\\p{Cf}/\\\\:*?\"<>|]", "_").trim();
        if (clean.startsWith(".")) clean = "_" + clean;
        this.name = clean.isEmpty() ? "Archivo" : clean;
        this.size = size;
        this.source = source;
    }

    static String sizeText(long bytes) {
        if (bytes < 0) return "Tamaño desconocido";
        if (bytes < 1024) return bytes + " B";
        double amount = bytes;
        int i = 0;
        String[] units = {"B", "KB", "MB", "GB", "TB", "PB", "EB"};
        while (amount >= 1024 && i < units.length - 1) {
            amount /= 1024;
            i++;
        }
        return String.format(new Locale("es"), "%.1f %s", amount, units[i]);
    }

    static String countText(int count) {
        return count == 1 ? "1 archivo" : count + " archivos";
    }

    static String uniqueName(String name, Set<String> used) {
        int dot = name.lastIndexOf('.');
        if (dot <= 0) dot = name.length();
        String candidate = name;
        for (int n = 2; !used.add(candidate.toLowerCase(Locale.ROOT)); n++)
            candidate = name.substring(0, dot) + " (" + n + ")" + name.substring(dot);
        return candidate;
    }
}
