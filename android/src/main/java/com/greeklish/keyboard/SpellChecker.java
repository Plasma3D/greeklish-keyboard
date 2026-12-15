package com.greeklish.keyboard;

import android.service.textservice.SpellCheckerService;
import android.view.textservice.SuggestionsInfo;
import android.view.textservice.TextInfo;

import java.util.List;

/**
 * System spell checker: apps underline Greek and English words that are not in the keyboard's
 * dictionaries, and offer its corrections. Turn it on in Settings > System > Languages > Spell checker.
 * Words you taught the keyboard ("Your words") count as correct. Works fully offline.
 */
public final class SpellChecker extends SpellCheckerService {
    @Override
    public Session createSession() {
        return new Checker();
    }

    private final class Checker extends Session {
        private LearnedWords learned;

        @Override
        public void onCreate() {
            learned = new LearnedWords(SpellChecker.this);
        }

        @Override
        public SuggestionsInfo onGetSuggestions(TextInfo info, int limit) {
            String w = trim(info.getText());
            boolean greek = false, latin = false;
            for (int i = 0; i < w.length(); i++) {
                char c = w.charAt(i);
                if (Character.isDigit(c)) return ok();  // 2nd, 8a, phone numbers
                if ((c >= 'Ͱ' && c <= 'Ͽ') || (c >= 'ἀ' && c <= '῿')) greek = true;
                else if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) latin = true;
            }
            if (w.length() < 2 || greek == latin) return ok();  // no letters, or mixed scripts
            learned.reload();
            if (learned.get(w) != null) return ok();
            List<String> suggestions;
            if (greek) {
                Autocorrect a = Autocorrect.get(SpellChecker.this);
                if (!a.ready() || a.isWord(w)) return ok();
                suggestions = a.suggestGreek(w, Math.max(1, Math.min(limit, 5)));
            } else {
                EnglishSpeller s = EnglishSpeller.get(SpellChecker.this);
                if (!s.ready() || s.isWord(w)) return ok();
                suggestions = s.suggest(w, Math.max(1, Math.min(limit, 5)));
            }
            int flags = SuggestionsInfo.RESULT_ATTR_LOOKS_LIKE_TYPO;
            if (!suggestions.isEmpty()) flags |= SuggestionsInfo.RESULT_ATTR_HAS_RECOMMENDED_SUGGESTIONS;
            return new SuggestionsInfo(flags, suggestions.toArray(new String[0]));
        }

        private SuggestionsInfo ok() {
            return new SuggestionsInfo(SuggestionsInfo.RESULT_ATTR_IN_THE_DICTIONARY, new String[0]);
        }
    }

    /** The word without quotes or punctuation around it. */
    private static String trim(String s) {
        int a = 0, b = s.length();
        while (a < b && !Character.isLetterOrDigit(s.charAt(a))) a++;
        while (b > a && !Character.isLetterOrDigit(s.charAt(b - 1))) b--;
        return s.substring(a, b);
    }
}
