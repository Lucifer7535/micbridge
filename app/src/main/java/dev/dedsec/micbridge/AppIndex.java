package dev.dedsec.micbridge;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Installed, launchable apps with fuzzy name matching for voice commands.
 *
 * Names come straight from the package manager (what the launcher shows), so a
 * newly sideloaded app can be opened by voice without any setup. Matching
 * normalises to lower-case letters and digits first, which collapses ASR
 * artefacts like "smart tube" into the label "SmartTube".
 */
final class AppIndex {

    static final class App {
        final String pkg;
        final String label;
        final String key;
        final String pkgKey;

        App(String pkg, String label) {
            this.pkg = pkg;
            this.label = label;
            this.key = normalize(label);
            this.pkgKey = normalize(pkg);
        }
    }

    /** Below this score a phrase is not treated as an app name. */
    private static final double MIN_SCORE = 0.78;

    /** Two candidates closer than this are considered ambiguous. */
    private static final double MIN_MARGIN = 0.04;

    /** Exact matches are always accepted when this close to 1.0. */
    private static final double CERTAIN = 0.97;

    private static List<App> cache;
    private static long cacheAt;

    private AppIndex() {}

    /**
     * Cached for a minute. Enumerated here rather than through
     * {@link Rules#apps(Context)} because that one loads an icon for every
     * row: this runs on the service's main thread right after a transcript,
     * and decoding ~40 drawables would be a visible delay before the launch.
     */
    static synchronized List<App> all(Context c) {
        long now = System.currentTimeMillis();
        if (cache != null && now - cacheAt < 60000L) return cache;

        List<App> out = new ArrayList<>();
        PackageManager pm = c.getPackageManager();
        String self = c.getPackageName();
        Set<String> seen = new HashSet<>();
        String[] cats = {
                Intent.CATEGORY_LEANBACK_LAUNCHER,
                Intent.CATEGORY_LAUNCHER,
        };
        for (int k = 0; k < cats.length; k++) {
            List<ResolveInfo> ris = null;
            try {
                Intent i = new Intent(Intent.ACTION_MAIN).addCategory(cats[k]);
                ris = pm.queryIntentActivities(i, 0);
            } catch (Throwable ignored) {
            }
            if (ris == null) continue;
            for (int i = 0; i < ris.size(); i++) {
                ResolveInfo ri = ris.get(i);
                if (ri == null || ri.activityInfo == null) continue;
                String pkg = ri.activityInfo.packageName;
                if (pkg == null || pkg.equals(self)
                        || MicA11yService.JIO_VA.equals(pkg)) continue;
                if (!seen.add(pkg)) continue;
                String label = null;
                try {
                    CharSequence lab = ri.loadLabel(pm);
                    label = lab == null ? null : lab.toString().trim();
                } catch (Throwable ignored) {
                }
                if (label == null || label.isEmpty()) label = pkg;
                App app = new App(pkg, label);
                if (!app.key.isEmpty()) out.add(app);
            }
        }
        cache = out;
        cacheAt = now;
        return out;
    }

    /** What a spoken name matched. */
    static final int FOUND = 0;
    static final int AMBIGUOUS = 1;
    static final int NONE = 2;

    static final class Match {
        final int state;
        final App app;

        Match(int state, App app) {
            this.state = state;
            this.app = app;
        }
    }

    /** Best match for a spoken app name, or null when nothing is close enough. */
    static App resolve(Context c, String spoken) {
        return resolveIn(all(c), spoken);
    }

    /** Convenience wrapper: the app when there is one clear winner. */
    static App resolveIn(List<App> apps, String spoken) {
        Match m = matchIn(apps, spoken);
        return m.state == FOUND ? m.app : null;
    }

    static Match match(Context c, String spoken) {
        return matchIn(all(c), spoken);
    }

    /** Testable core: same matching over an explicit list. */
    static Match matchIn(List<App> apps, String spoken) {
        String q = normalize(spoken);
        if (q.length() < 2) return new Match(NONE, null);

        List<Hit> hits = new ArrayList<>();
        for (int i = 0; i < apps.size(); i++) {
            App a = apps.get(i);
            double raw = score(q, a);
            if (raw >= MIN_SCORE - 0.001) {
                // Shorter labels win ties: "YouTube" over "YouTube Music".
                double adj = raw - 0.001 * Math.min(a.label.length(), 30);
                hits.add(new Hit(a, raw, adj));
            }
        }
        if (hits.isEmpty()) return new Match(NONE, null);

        Collections.sort(hits, new Comparator<Hit>() {
            @Override
            public int compare(Hit a, Hit b) {
                if (b.adj != a.adj) return b.adj > a.adj ? 1 : -1;
                return a.app.label.compareToIgnoreCase(b.app.label);
            }
        });

        Hit best = hits.get(0);
        if (best.raw < MIN_SCORE) return new Match(NONE, null);
        if (best.raw < CERTAIN && hits.size() > 1
                && best.raw - hits.get(1).raw < MIN_MARGIN) {
            return new Match(AMBIGUOUS, best.app);
        }
        if (best.raw >= 0.999 && hits.size() > 1) {
            // Two installed apps can share a label (this box has both the
            // AOSP and the vendor "Settings"). Prefer the platform app
            // instead of dropping "open settings" as ambiguous.
            for (int i = 1; i < hits.size(); i++) {
                Hit h = hits.get(i);
                if (h.raw < 0.999) break;
                if (isPlatform(best.app.pkg) && !isPlatform(h.app.pkg)) break;
                if (!isPlatform(best.app.pkg) && isPlatform(h.app.pkg)) {
                    best = h;
                    break;
                }
            }
        }
        return new Match(FOUND, best.app);
    }

    private static boolean isPlatform(String pkg) {
        return pkg != null && (pkg.equals("android") || pkg.startsWith("com.android."));
    }

    private static final class Hit {
        final App app;
        final double raw;
        final double adj;

        Hit(App app, double raw, double adj) {
            this.app = app;
            this.raw = raw;
            this.adj = adj;
        }
    }

    private static double score(String q, App a) {
        String key = a.key;
        if (key.equals(q)) return 1.0;
        if (a.pkgKey.equals(q)) return 0.97;

        // "smarttube" vs "smarttubetv", "youtube" vs "youtubetv"
        if (q.length() >= 3 && key.length() >= 3
                && (key.startsWith(q) || q.startsWith(key))) {
            int diff = Math.abs(key.length() - q.length());
            if (diff <= Math.max(4, key.length() / 2)) return 0.93;
        }
        if (q.length() >= 4 && key.contains(q)) return 0.9;
        if (key.length() >= 4 && q.contains(key)) return 0.88;

        // Compare both as heard and phonetically. The recogniser often swaps
        // s/z, so "tisan tube" must still reach TizenTube.
        double plain = ratio(q, key);
        double phon = ratio(phonetic(q), phonetic(key));
        return Math.max(plain, phon);
    }

    private static double ratio(String a, String b) {
        int max = Math.max(a.length(), b.length());
        if (max == 0) return 1.0;
        return 1.0 - ((double) levenshtein(a, b)) / max;
    }

    /**
     * Folds consonant pairs the recogniser confuses on this box: s/z
     * ("tisan"/"tizen"), c/k/q, ph/f, v/w and x/ks. Vowels are left alone so
     * real names stay distinguishable.
     */
    static String phonetic(String s) {
        if (s == null) return "";
        String l = s.toLowerCase(Locale.US);
        StringBuilder b = new StringBuilder(l.length());
        for (int i = 0; i < l.length(); i++) {
            char ch = l.charAt(i);
            char next = i + 1 < l.length() ? l.charAt(i + 1) : 0;
            if (ch == 'p' && next == 'h') {
                b.append('f');
                i++;
                continue;
            }
            switch (ch) {
                case 'z': ch = 's'; break;
                case 'c':
                case 'q': ch = 'k'; break;
                case 'w': ch = 'v'; break;
                case 'x': b.append("ks"); continue;
                default: break;
            }
            if ((ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')) b.append(ch);
        }
        return b.toString();
    }

    /** Number words the recogniser spells out where the label has a digit. */
    private static final String[] NUM_WORDS = {
            "zero", "one", "two", "three", "four", "five",
            "six", "seven", "eight", "nine", "ten",
    };
    private static final String[] NUM_DIGITS = {
            "0", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10",
    };

    /** Lower-case letters and digits only, so spacing/punctuation disappears. */
    static String normalize(String s) {
        if (s == null) return "";
        String l = foldDigits(s.toLowerCase(Locale.US));
        StringBuilder b = new StringBuilder(l.length());
        for (int i = 0; i < l.length(); i++) {
            char ch = l.charAt(i);
            if ((ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')) {
                b.append(ch);
            }
        }
        return b.toString();
    }

    /** "zee five" -> "zee5", so a spelled-out digit still finds ZEE5. */
    private static String foldDigits(String l) {
        StringBuilder out = new StringBuilder(l.length());
        int i = 0;
        while (i < l.length()) {
            boolean matched = false;
            if (i == 0 || !Character.isLetterOrDigit(l.charAt(i - 1))) {
                for (int k = 0; k < NUM_WORDS.length; k++) {
                    String w = NUM_WORDS[k];
                    int end = i + w.length();
                    if (l.startsWith(w, i) && (end >= l.length()
                            || !Character.isLetterOrDigit(l.charAt(end)))) {
                        out.append(NUM_DIGITS[k]);
                        i = end;
                        matched = true;
                        break;
                    }
                }
            }
            if (!matched) {
                out.append(l.charAt(i));
                i++;
            }
        }
        return out.toString();
    }

    static int levenshtein(String a, String b) {
        int n = a.length();
        int m = b.length();
        if (n == 0) return m;
        if (m == 0) return n;
        int[] prev = new int[m + 1];
        int[] cur = new int[m + 1];
        for (int j = 0; j <= m; j++) prev[j] = j;
        for (int i = 1; i <= n; i++) {
            cur[0] = i;
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= m; j++) {
                int cost = ca == b.charAt(j - 1) ? 0 : 1;
                int del = prev[j] + 1;
                int ins = cur[j - 1] + 1;
                int sub = prev[j - 1] + cost;
                int v = del < ins ? del : ins;
                if (sub < v) v = sub;
                cur[j] = v;
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[m];
    }
}
