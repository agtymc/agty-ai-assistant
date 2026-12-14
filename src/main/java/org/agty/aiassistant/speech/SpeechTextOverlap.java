package org.agty.aiassistant.speech;

import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Pattern;

/** Removes repeated words only when the audio explicitly contains an overlapping window. */
public final class SpeechTextOverlap {
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}_]+");
    private record Word(String text, int end) { }
    private SpeechTextOverlap() { }
    public static String trim(String committed, String next) {
        var before = words(committed); var after = words(next);
        for (int count = Math.min(20, Math.min(before.size(), after.size())); count > 0; count--) {
            boolean matches = true;
            for (int i = 0; i < count; i++) {
                if (!before.get(before.size() - count + i).text().equals(after.get(i).text())) { matches = false; break; }
            }
            if (matches) return next.substring(after.get(count - 1).end()).replaceFirst("^[\\s,.!?;:—-]+", "");
        }
        return next;
    }
    private static ArrayList<Word> words(String text) {
        var result = new ArrayList<Word>(); var matcher = WORD.matcher(text);
        while (matcher.find()) result.add(new Word(matcher.group().toLowerCase(Locale.ROOT).replace('ё', 'е'), matcher.end()));
        return result;
    }
}
