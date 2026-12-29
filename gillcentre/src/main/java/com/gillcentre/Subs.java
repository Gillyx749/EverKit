package com.gillcentre;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Finds .srt files that belong to a video: beside it, or in a Subs folder. English ones come first. */
final class Subs {
    static List<File> find(File video) {
        List<File> found = new ArrayList<>();
        File folder = video.getParentFile();
        String base = video.getName().replaceFirst("\\.[^.]+$", "").toLowerCase(Locale.ROOT);
        File[] beside = folder == null ? null : folder.listFiles();
        if (beside == null) return found;
        int videos = 0;
        for (File f : beside) if (isVideo(f.getName())) videos++;
        for (File f : beside) {
            String name = f.getName().toLowerCase(Locale.ROOT);
            if (f.isFile() && name.endsWith(".srt") && (videos == 1 || name.startsWith(base))) add(found, f);
            if (!f.isDirectory() || !name.startsWith("sub")) continue;
            File[] inside = f.listFiles();
            if (inside == null) continue;
            for (File g : inside) {
                String inner = g.getName().toLowerCase(Locale.ROOT);
                if (g.isDirectory() && inner.equals(base)) {
                    File[] own = g.listFiles();
                    if (own != null) for (File h : own) if (h.getName().toLowerCase(Locale.ROOT).endsWith(".srt")) add(found, h);
                } else if (g.isFile() && inner.endsWith(".srt") && (videos == 1 || inner.startsWith(base))) add(found, g);
            }
        }
        return found.size() > 8 ? found.subList(0, 8) : found;
    }

    private static void add(List<File> list, File f) {
        if (f.getName().toLowerCase(Locale.ROOT).matches(".*(^|[^a-z])(en|eng|english)([^a-z].*|$)")) list.add(0, f);
        else list.add(f);
    }

    static boolean isVideo(String name) {
        return name.toLowerCase(Locale.ROOT).matches(".*\\.(mkv|mp4|m4v|webm|avi|mov|ts)");
    }
}