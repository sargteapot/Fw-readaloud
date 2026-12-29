package nz.co.fordwalls.readaloud;

/** Keeps every character and never divides a UTF-16 surrogate pair. */
final class SpeechChunks {
    static int end(String text, int start, int max) {
        if (start < 0 || start > text.length() || max < 2) throw new IllegalArgumentException();
        int limit = Math.min(text.length(), start + max);
        if (limit == text.length()) return limit;
        if (Character.isHighSurrogate(text.charAt(limit - 1)) && Character.isLowSurrogate(text.charAt(limit))) limit--;
        for (int i = limit; i > start + max / 3; i--) {
            char c = text.charAt(i - 1);
            if (c == '\n' || ((c == '.' || c == '!' || c == '?') && Character.isWhitespace(text.charAt(i)))) return i;
        }
        for (int i = limit; i > start + max / 3; i--) if (Character.isWhitespace(text.charAt(i - 1))) return i;
        return limit;
    }
}
