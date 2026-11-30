package com.zenika.thezaurus.util;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Literal, accent-insensitive search: every word must occur in the searchable fields. */
public final class TextSearch {
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern SPACES = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);

    private TextSearch() {}

    public static boolean matches(String query, String... fields) {
        return prepare(query).matches(fields);
    }

    public static Query prepare(String query) {
        String normalized = SPACES.matcher(normalize(query)).replaceAll(" ").trim();
        return new Query(normalized.isEmpty() ? new String[0] : SPACES.split(normalized));
    }

    public static final class Query {
        private final String[] words;

        private Query(String[] words) {
            this.words = words;
        }

        public boolean isEmpty() {
            return words.length == 0;
        }

        public List<String> terms() {
            return List.of(words);
        }

        public boolean matches(String... fields) {
            if (isEmpty()) return true;
            String text =
                    normalize(Arrays.stream(fields).filter(Objects::nonNull).collect(Collectors.joining(" ")));
            return Arrays.stream(words).allMatch(text::contains);
        }
    }

    public static boolean contains(String text, String value) {
        return normalize(text).contains(normalize(value.trim()));
    }

    public static boolean equals(String first, String second) {
        return normalize(first).trim().equals(normalize(second).trim());
    }

    /** Normalizes text with the same rules used by literal searches. */
    public static String normalize(String value) {
        return MARKS.matcher(Normalizer.normalize(value == null ? "" : value, Normalizer.Form.NFD))
                .replaceAll("")
                .toLowerCase(Locale.ROOT);
    }
}
