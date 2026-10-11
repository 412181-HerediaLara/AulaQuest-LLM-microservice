package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.Locale;

/**
 * Split rule between calibration and golden sets (D-8): the same message,
 * or a near copy, must not live in both. One implementation for the CI gate
 * and for the corpus admin API.
 */
public final class CorpusOverlap {

    /** Shortest message in which a one-word swap still counts as a variant. */
    private static final int MIN_WORDS_FOR_VARIANT = 3;

    private CorpusOverlap() {
    }

    /**
     * Tells whether two messages are the same or differ in one word.
     *
     * @param practice message of the calibration set
     * @param exam message of the golden set
     * @return true when {@code exam} is a copy or a one-word variant
     */
    public static boolean overlaps(String practice, String exam) {
        String[] a = normalize(practice).split(" ");
        String[] b = normalize(exam).split(" ");
        // ponytail: word-by-word heuristic; a swap counts from 3 words up
        // ("callate, forro" vs "chupala, forro" is half the message).
        // Upgrade to token similarity if variants slip by.
        boolean copy = Arrays.equals(a, b);
        boolean variant = a.length >= MIN_WORDS_FOR_VARIANT
                && a.length == b.length && differingWords(a, b) <= 1;
        return copy || variant;
    }

    /**
     * Lowercase, no accents, no punctuation, single spaces.
     *
     * @param text message as written
     * @return the normalized message
     */
    public static String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    private static int differingWords(String[] a, String... b) {
        int diff = 0;
        for (int i = 0; i < a.length; i++) {
            diff += a[i].equals(b[i]) ? 0 : 1;
        }
        return diff;
    }
}
