package com.greeklish.keyboard;

import android.content.Context;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * English autocorrect and spell check from the 25k most common English words (assets/english.tsv,
 * sorted by how often they appear in English subtitles). A word not in the list is compared with
 * the words 1 letter away (2 for long words); common words win. Adds the apostrophe (dont -> don't)
 * and writes I as a capital.
 */
public final class EnglishSpeller {
    private static EnglishSpeller shared;

    /** One copy per process, shared by the keyboard and the spell checker. */
    public static synchronized EnglishSpeller get(Context ctx) {
        if (shared == null) shared = new EnglishSpeller(ctx.getApplicationContext());
        return shared;
    }

    private final Map<String, Integer> rank = new HashMap<>();  // word -> 0 for the most common

    private EnglishSpeller(Context ctx) {
        this(Autocorrect.openAsset(ctx, "english.tsv"));
    }

    /** From an english.tsv reader (also used by the PC test). */
    EnglishSpeller(java.io.Reader source) {
        try (BufferedReader r = new BufferedReader(source)) {
            String line;
            int i = 0;
            while ((line = r.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (tab > 0) rank.put(line.substring(0, tab), i++);
            }
        } catch (Exception ignored) {
        }
    }

    public boolean ready() {
        return !rank.isEmpty();
    }

    /** Chat words that are not in the subtitle word list but are not typos either. */
    private static final Set<String> SLANG = new HashSet<>(java.util.Arrays.asList(
            "lol", "lmao", "lmfao", "rofl", "omg", "btw", "idk", "idc", "thx", "pls", "plz", "ur", "u", "ty", "np",
            "brb", "wtf", "tbh", "imo", "imho", "irl", "dm", "dms", "ok", "okay", "k", "kk", "haha", "hahaha", "hehe",
            "xd", "gg", "bro", "sis", "fyi", "asap", "gonna", "wanna", "gotta", "kinda", "sorta", "ya", "yep", "nope",
            "smh", "fr", "ngl", "ikr", "ig", "rn", "af", "tho", "cuz", "bc", "msg", "pic", "pics", "vid", "app", "apps",
            "email", "emails", "online", "wifi", "insta", "tiktok", "youtube", "google", "whatsapp", "viber", "gym"));

    /** Fixes a spell checker cannot find one letter away. */
    private static final Map<String, String> SPECIAL = new HashMap<>();

    static {
        SPECIAL.put("alot", "a lot");
        SPECIAL.put("i", "I");
    }

    /** True if the word is a known English word (or has no letters to check). */
    public boolean isWord(String word) {
        String w = word.toLowerCase(Locale.ROOT);
        if (!hasLetters(w) || SLANG.contains(w)) return true;
        return rank.containsKey(w) && SPECIAL.get(w) == null && apostropheFix(w) == null;
    }

    /** The corrected word, or null if it is fine or nothing is close enough to be sure. */
    public String correct(String word) {
        String lower = word.toLowerCase(Locale.ROOT);
        if (!hasLetters(lower) || SLANG.contains(lower)) return null;
        String special = SPECIAL.get(lower);
        if (special != null) return special.equals(word) ? null : matchCase(word, special);
        if (lower.startsWith("i'") && rank.containsKey(lower)) return word.charAt(0) == 'I' ? null : "I" + word.substring(1);
        String apo = apostropheFix(lower);
        if (apo != null) return matchCase(word, apo);
        if (rank.containsKey(lower) || lower.length() < 2) return null;
        List<String> s = suggest(word, 1, true);
        return s.isEmpty() ? null : s.get(0);
    }

    /** "dont" -> "don't", "im" -> "i'm": the same word with an apostrophe, when that form is far more common. */
    private String apostropheFix(String lower) {
        Integer have = rank.get(lower);
        if (have == null || lower.length() < 2) return null;
        String best = null;
        int bestRank = Integer.MAX_VALUE;
        for (int i = 1; i < lower.length(); i++) {
            String v = lower.substring(0, i) + "'" + lower.substring(i);
            Integer r = rank.get(v);
            if (r != null && r < bestRank) {
                bestRank = r;
                best = v;
            }
        }
        // Zipf: a word's count is about 1 / (rank + 1), so "20x as common" is "20x better rank".
        return best != null && (have + 1) >= 20L * (bestRank + 1) ? best : null;
    }

    /** Up to n spelling suggestions, best first, in the same case as the typed word. */
    public List<String> suggest(String word, int n) {
        List<String> out = new ArrayList<>();
        String lower = word.toLowerCase(Locale.ROOT);
        String first = SPECIAL.get(lower);
        if (first == null) first = apostropheFix(lower);
        if (first != null) out.add(matchCase(word, first));
        for (String s : suggest(word, n + 1, false)) {
            if (out.size() >= n) break;
            if (!out.contains(s)) out.add(s);
        }
        return out;
    }

    private List<String> suggest(String word, int n, boolean sureOnly) {
        String lower = word.toLowerCase(Locale.ROOT);
        Map<String, Double> one = edits(lower);
        Map<String, Double> cost = new HashMap<>();
        for (Map.Entry<String, Double> e : one.entrySet()) {
            Integer r = rank.get(e.getKey());
            if (r != null) cost.merge(e.getKey(), e.getValue() - 0.5 * Math.log10(1e6 / (r + 1)), Math::min);
        }
        // 2 letters off: only for long words, and only towards common words
        if (lower.length() >= 6 && (cost.isEmpty() || !sureOnly)) {
            for (Map.Entry<String, Double> e : one.entrySet()) {
                for (Map.Entry<String, Double> e2 : edits(e.getKey()).entrySet()) {
                    Integer r = rank.get(e2.getKey());
                    if (r != null && r < 8000 && !cost.containsKey(e2.getKey())) {
                        cost.merge(e2.getKey(), e.getValue() + e2.getValue() - 0.5 * Math.log10(1e6 / (r + 1)), Math::min);
                    }
                }
            }
        }
        cost.remove(lower);
        List<String> out = new ArrayList<>(cost.keySet());
        out.sort((a, b) -> Double.compare(cost.get(a), cost.get(b)));
        if (sureOnly && out.size() > 1) {
            // Two equally good fixes: only correct when one clearly wins.
            if (cost.get(out.get(1)) - cost.get(out.get(0)) < 0.25) return new ArrayList<>();
        }
        List<String> result = new ArrayList<>();
        for (String s : out) {
            if (result.size() >= n) break;
            result.add(matchCase(word, s));
        }
        return result;
    }

    private static final String LETTERS = "abcdefghijklmnopqrstuvwxyz'";
    private static final String[] ROWS = {"qwertyuiop", "asdfghjkl", "zxcvbnm"};

    /** True if the two letters are next to each other on the keyboard (likely fat-finger typo). */
    private static boolean near(char a, char b) {
        for (int r = 0; r < ROWS.length; r++) {
            int i = ROWS[r].indexOf(a);
            if (i < 0) continue;
            for (int r2 = Math.max(0, r - 1); r2 <= Math.min(ROWS.length - 1, r + 1); r2++) {
                int j = ROWS[r2].indexOf(b);
                if (j >= 0 && Math.abs(i - j) <= 1) return true;
            }
        }
        return false;
    }

    /**
     * All strings one edit away with how likely that typo is: swapped letters (recieve) and a
     * neighbouring key are the most common, then a doubled or dropped double letter, then anything.
     */
    private static Map<String, Double> edits(String w) {
        Map<String, Double> out = new HashMap<>();
        for (int i = 0; i <= w.length(); i++) {
            String a = w.substring(0, i), b = w.substring(i);
            if (!b.isEmpty()) {
                boolean dup = (i > 0 && w.charAt(i - 1) == b.charAt(0)) || (b.length() > 1 && b.charAt(1) == b.charAt(0));
                out.merge(a + b.substring(1), dup ? 0.8 : 1.0, Math::min);  // delete
            }
            if (b.length() > 1) out.merge(a + b.charAt(1) + b.charAt(0) + b.substring(2), 0.75, Math::min);  // swap
            for (int k = 0; k < LETTERS.length(); k++) {
                char c = LETTERS.charAt(k);
                if (!b.isEmpty() && c != b.charAt(0)) {
                    out.merge(a + c + b.substring(1), near(c, b.charAt(0)) ? 0.85 : 1.0, Math::min);  // replace
                }
                boolean dup = (i > 0 && w.charAt(i - 1) == c) || (!b.isEmpty() && b.charAt(0) == c);
                out.merge(a + c + b, dup ? 0.8 : 1.0, Math::min);  // insert
            }
        }
        out.remove(w);
        return out;
    }

    private static String matchCase(String typed, String fix) {
        if (fix.equals("i") || fix.startsWith("i'")) fix = "I" + fix.substring(1);
        if (typed.length() > 1 && typed.equals(typed.toUpperCase(Locale.ROOT))) return fix.toUpperCase(Locale.ROOT);
        if (Character.isUpperCase(typed.charAt(0))) return fix.substring(0, 1).toUpperCase(Locale.ROOT) + fix.substring(1);
        return fix;
    }

    private static boolean hasLetters(String w) {
        for (int i = 0; i < w.length(); i++) if (Character.isLetter(w.charAt(i))) return true;
        return false;
    }
}
