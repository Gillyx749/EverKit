package com.gillcentre;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Works out what to send the AI so several characters can talk to each other, and tidies what comes back. Plain Java, so it can be tested on a PC. */
final class Talk {
    static final class Bot {
        final String name, personality;
        Bot(String name, String personality) { this.name = name; this.personality = personality; }
    }
    static final class Line {
        final String who, text; // who is empty for the person holding the phone
        Line(String who, String text) { this.who = who; this.text = text; }
    }

    static final String USER = "The human";
    static final String[] LENGTHS = {"Quick", "Normal", "Long"};
    private static final String[] SIZES = {"one short sentence", "two or three sentences", "a full paragraph of five or six sentences"};
    static final int[] TOKENS = {60, 130, 280};

    private Talk() {}

    /** The same for every character, so the engine only has to read it once. */
    static String scene(List<Bot> cast, String topic, int length) {
        StringBuilder s = new StringBuilder("You write a natural, flowing conversation between these characters:\n");
        for (Bot b : cast) s.append("- ").append(b.name).append(": ").append(b.personality.trim()).append('\n');
        s.append(topic.trim().isEmpty() ? "They can talk about anything.\n" : "They are talking about: " + topic.trim() + "\n");
        return s.append("A human may join in. When they do, answer them. Each time, write only the next message, for the character you're asked for, in ").append(SIZES[length])
                .append(". Stay strongly in that character's voice. React to what was just said, then add something new: a fresh point, a story, a joke or a question. Never repeat what's already been said. Don't write names, stage directions or quotation marks.").toString();
    }

    /**
     * The conversation so far, ending with whose turn it is. Only the end changes from one turn to the next, which saves the engine re-reading the rest.
     * When it gets too long, the start is dropped several lines at a time for the same reason.
     */
    static String turn(List<Line> lines, String next, int room) {
        int from = 0;
        while (from < lines.size() - 1 && size(lines, from) > room) from += 6;
        from = Math.min(from, Math.max(0, lines.size() - 1));
        StringBuilder s = new StringBuilder("The conversation so far:\n\n");
        for (int i = from; i < lines.size(); i++) s.append(name(lines.get(i))).append(": ").append(lines.get(i).text.replaceAll("\\s*\\n\\s*", " ")).append("\n\n");
        if (lines.isEmpty()) return "The conversation is just starting. Write " + next + "'s opening message.";
        boolean asked = !lines.isEmpty() && lines.get(lines.size() - 1).who.isEmpty();
        return s.append("Write ").append(next).append(asked ? "'s reply to what the human just said." : "'s next message.").toString();
    }

    private static String name(Line l) { return l.who.isEmpty() ? USER : l.who; }
    private static int size(List<Line> lines, int from) {
        int n = 0;
        for (int i = from; i < lines.size(); i++) n += lines.get(i).text.length() + name(lines.get(i)).length() + 4;
        return n;
    }

    /** Whoever comes after the last character to speak, or whoever the human just named. */
    static int next(List<Bot> cast, List<Line> lines) {
        int last = -1;
        for (int i = lines.size() - 1; i >= 0 && last < 0; i--) for (int b = 0; b < cast.size(); b++) if (cast.get(b).name.equals(lines.get(i).who)) { last = b; break; }
        if (!lines.isEmpty() && lines.get(lines.size() - 1).who.isEmpty()) {
            String said = lines.get(lines.size() - 1).text;
            for (int b = 0; b < cast.size(); b++) if (Pattern.compile("(?iu)(?<![\\p{L}\\p{N}])" + Pattern.quote(cast.get(b).name) + "(?![\\p{L}\\p{N}])").matcher(said).find()) return b;
        }
        return (last + 1) % cast.size();
    }

    /** Models sometimes add the name, quote marks, or carry on as somebody else. */
    static String clean(String text, String name, List<Bot> cast) {
        String t = text.trim().replaceFirst("(?iu)^[*_]*" + Pattern.quote(name) + "[*_]*\\s*:[*_]*\\s*", "");
        List<String> names = new ArrayList<>();
        for (Bot b : cast) names.add(Pattern.quote(b.name));
        names.add(Pattern.quote(USER));
        Matcher m = Pattern.compile("(?iu)\\n\\s*[*_]*(" + String.join("|", names) + ")[*_]*\\s*:").matcher(t);
        if (m.find()) t = t.substring(0, m.start());
        t = t.trim();
        if (t.length() > 1 && "\"\u201c".indexOf(t.charAt(0)) >= 0 && "\"\u201d".indexOf(t.charAt(t.length() - 1)) >= 0 && t.substring(1, t.length() - 1).indexOf('"') < 0) t = t.substring(1, t.length() - 1).trim();
        return t;
    }

    /** Cuts an answer that ran out of room back to its last whole sentence. */
    static String whole(String text) {
        Matcher m = Pattern.compile("[.!?\u2026][\"\u201d')*]*(?=\\s|$)").matcher(text);
        int end = -1;
        while (m.find()) end = m.end();
        return end > text.length() / 3 ? text.substring(0, end) : text;
    }
}
