package com.nowplaying;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses LRC lyrics: line timestamps [mm:ss.xx], plus the optional "enhanced LRC" word timestamps <mm:ss.xx>.
 * Also answers the timing questions the renderer asks. Pure Java, so it is unit-tested outside Minecraft.
 */
public final class LrcParser {
    private LrcParser() {}

    /** One word: starts at start ms and covers chars [from, to) of the line text. */
    public record Word(long start, int from, int to) {}

    /** One lyric line. words is empty when the provider only has line-level timing. */
    public record Line(long start, String text, List<Word> words) {
        public boolean wordLevel() {
            return !words.isEmpty();
        }
    }

    private static final Pattern TIME = Pattern.compile("\\[(\\d{1,3}):(\\d{1,2}(?:[.:]\\d{1,3})?)\\]");
    private static final Pattern WORD = Pattern.compile("<(\\d{1,3}):(\\d{1,2}(?:[.:]\\d{1,3})?)>");

    public static List<Line> parse(String lrc) {
        List<Line> out = new ArrayList<>();
        if (lrc == null) return out;
        for (String raw : lrc.split("\\r?\\n")) {
            Matcher m = TIME.matcher(raw);
            List<Long> times = new ArrayList<>();
            int end = 0;
            while (m.find() && m.start() == end) {   // a line can carry several leading timestamps
                times.add(ms(m.group(1), m.group(2)));
                end = m.end();
            }
            if (times.isEmpty()) continue;           // metadata like [ar:...] or untimed text
            Line body = words(raw.substring(end));
            for (long t : times) {
                // word times are absolute, so repeated lines can share them
                out.add(new Line(t, body.text(), body.words()));
            }
        }
        out.sort(Comparator.comparingLong(Line::start));
        return out;
    }

    /** Plain (unsynced) lyrics as text lines. */
    public static List<String> plain(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        for (String s : text.split("\\r?\\n")) out.add(s.strip());
        return out;
    }

    static Line words(String s) {
        Matcher m = WORD.matcher(s);
        StringBuilder text = new StringBuilder();
        List<long[]> marks = new ArrayList<>();   // {time ms, char index in text}
        int last = 0;
        while (m.find()) {
            text.append(s, last, m.start());
            marks.add(new long[]{ms(m.group(1), m.group(2)), text.length()});
            last = m.end();
        }
        text.append(s.substring(last));

        String full = text.toString();
        int lead = 0;
        while (lead < full.length() && Character.isWhitespace(full.charAt(lead))) lead++;
        String t = full.substring(lead).stripTrailing();

        List<Word> ws = new ArrayList<>();
        for (int i = 0; i < marks.size(); i++) {
            int from = clamp((int) marks.get(i)[1] - lead, 0, t.length());
            int to = i + 1 < marks.size() ? clamp((int) marks.get(i + 1)[1] - lead, from, t.length()) : t.length();
            while (from < to && t.charAt(from) == ' ') from++;
            while (to > from && t.charAt(to - 1) == ' ') to--;
            if (to > from) ws.add(new Word(marks.get(i)[0], from, to));
        }
        return new Line(0, t, ws);
    }

    /** Index of the line playing at pos ms, or -1 before the first line. */
    public static int indexAt(List<Line> lines, long pos) {
        int lo = 0, hi = lines.size() - 1, ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (lines.get(mid).start() <= pos) { ans = mid; lo = mid + 1; }
            else hi = mid - 1;
        }
        return ans;
    }

    /** When line i ends: the next line's start, otherwise the song end (or 6 s after it starts). */
    public static long lineEnd(List<Line> lines, int i, long songDurationMs) {
        if (i + 1 < lines.size()) return lines.get(i + 1).start();
        long s = lines.get(i).start();
        return songDurationMs > s ? songDurationMs : s + 6000;
    }

    /**
     * How many characters of the line have been sung at pos (fractional inside the current word).
     * Only meaningful for word-level lines; returns -1 for line-level lines so callers never fake it.
     */
    public static float sungChars(Line line, long lineEnd, long pos) {
        List<Word> ws = line.words();
        if (ws.isEmpty()) return -1f;
        float covered = 0f;
        for (int i = 0; i < ws.size(); i++) {
            Word w = ws.get(i);
            if (pos < w.start()) break;
            long end = i + 1 < ws.size() ? ws.get(i + 1).start() : Math.max(lineEnd, w.start() + 1);
            if (pos >= end) { covered = w.to(); continue; }
            float f = (pos - w.start()) / (float) Math.max(1, end - w.start());
            covered = w.from() + (w.to() - w.from()) * Math.min(1f, f);
            break;
        }
        return covered;
    }

    /** Greedy word wrap by character count; returns [start, end) ranges into text. */
    public static List<int[]> wrap(String text, int maxChars) {
        List<int[]> rows = new ArrayList<>();
        int start = 0, n = text.length();
        while (start < n) {
            while (start < n && text.charAt(start) == ' ') start++;
            if (start >= n) break;
            int end = Math.min(n, start + maxChars);
            if (end < n) {
                int sp = text.lastIndexOf(' ', end);
                if (sp > start) end = sp;
            }
            int e = end;
            while (e > start && text.charAt(e - 1) == ' ') e--;
            rows.add(new int[]{start, e});
            start = end;
        }
        return rows;
    }

    static long ms(String min, String sec) {
        double s = Double.parseDouble(sec.replace(':', '.'));
        return Math.round((Integer.parseInt(min) * 60 + s) * 1000);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
