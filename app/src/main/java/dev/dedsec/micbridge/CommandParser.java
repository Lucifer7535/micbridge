package dev.dedsec.micbridge;

import java.util.Locale;

/**
 * Turns a recogniser transcript into an "open &lt;app&gt;" command.
 *
 * Deliberately a strict grammar: only an explicit open/launch verb followed by
 * something that looks like an app name is treated as a command. Everything
 * else returns null and keeps the stock behaviour (the text is typed into the
 * foreground app as a search query).
 *
 * The parser does not know about installed packages: {@link AppIndex} decides
 * whether the remainder of the sentence really names an app.
 */
final class CommandParser {

    private static final String[] OPEN_VERBS = {
            "open", "launch", "start", "run", "go to", "switch to", "take me to"
    };

    /**
     * Second half of a chained command, e.g.
     * "open youtube and search lofi beats".
     */
    private static final String[] CHAIN_VERBS = {
            "search", "play", "find", "look for", "watch"
    };

    static final class Command {
        /** What the user called the app, e.g. "smart tube". */
        final String appText;
        /** Optional query for "open &lt;app&gt; and search &lt;query&gt;", else null. */
        final String extraText;

        Command(String appText, String extraText) {
            this.appText = appText;
            this.extraText = extraText;
        }
    }

    private CommandParser() {}

    static Command parse(String raw) {
        String s = clean(raw);
        if (s.length() < 3) return null;

        String lower = s.toLowerCase(Locale.US);
        String rest = null;
        for (int i = 0; i < OPEN_VERBS.length; i++) {
            String v = OPEN_VERBS[i];
            // "open" on its own is still a command attempt: it must not be
            // typed into the app when the recogniser cut the name off.
            if (lower.equals(v)) return new Command("", null);
            if (lower.startsWith(v + " ")) {
                rest = s.substring(v.length() + 1).trim();
                break;
            }
        }
        if (rest == null || rest.length() < 2) return null;

        String extra = null;
        int and = indexOfIgnoreCase(rest, " and ");
        if (and > 0) {
            String head = rest.substring(0, and).trim();
            String tail = rest.substring(and + 5).trim();
            String tl = tail.toLowerCase(Locale.US);
            for (int i = 0; i < CHAIN_VERBS.length; i++) {
                String v = CHAIN_VERBS[i];
                if (tl.startsWith(v + " ") && tail.length() > v.length() + 2) {
                    extra = tail.substring(v.length() + 1).trim();
                    rest = head;
                    break;
                }
            }
        }

        rest = stripArticle(rest);
        if (rest.length() < 2) return null;

        // "open the smarttube app"
        String rl = rest.toLowerCase(Locale.US);
        if (rl.endsWith(" app") && rest.length() > 6) {
            rest = rest.substring(0, rest.length() - 4).trim();
        }
        if (rest.length() < 2) return null;

        if (extra != null) {
            extra = clean(extra);
            if (extra.isEmpty()) extra = null;
        }
        return new Command(rest, extra);
    }

    /**
     * True when the transcript plainly stops mid-phrase, e.g. the recogniser
     * has delivered "open smart tube and search" but the query after it is
     * still coming. Such a text must not be treated as final.
     */
    static boolean looksIncomplete(String raw) {
        String s = clean(raw).toLowerCase(Locale.US);
        boolean command = false;
        for (int i = 0; i < OPEN_VERBS.length; i++) {
            String v = OPEN_VERBS[i];
            if (s.equals(v) || s.startsWith(v + " ")) {
                command = true;
                break;
            }
        }
        if (!command) return false;
        if (s.endsWith(" and")) return true;
        for (int i = 0; i < CHAIN_VERBS.length; i++) {
            // "… and search" / "… and look for" with no query yet.
            if (s.endsWith(" " + CHAIN_VERBS[i])) return true;
        }
        return false;
    }

    /** Collapses whitespace and trims quotes/punctuation the ASR likes to add. */
    private static String clean(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        s = s.replace('\u2019', '\'')
                .replace('\u2018', '\'')
                .replace('\u201c', '"')
                .replace('\u201d', '"');
        s = s.replaceAll("\\s+", " ");
        while (s.length() > 0 && ".,!?;:\"'".indexOf(s.charAt(s.length() - 1)) >= 0) {
            s = s.substring(0, s.length() - 1).trim();
        }
        while (s.length() > 0 && "\"'".indexOf(s.charAt(0)) >= 0) {
            s = s.substring(1).trim();
        }
        return s;
    }

    private static String stripArticle(String s) {
        String l = s.toLowerCase(Locale.US);
        if (l.startsWith("the ")) return s.substring(4).trim();
        return s;
    }

    private static int indexOfIgnoreCase(String hay, String needle) {
        int n = hay.length();
        int m = needle.length();
        for (int i = 0; i + m <= n; i++) {
            if (hay.regionMatches(true, i, needle, 0, m)) return i;
        }
        return -1;
    }
}
