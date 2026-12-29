package nz.co.fordwalls.readaloud;
import org.junit.Test;
import static org.junit.Assert.*;
public class SpeechChunksTest {
    @Test public void longPassageRoundTripsWithoutBreakingUnicode() {
        String text = ("A long sentence with emoji 🚛 and words.\nAnother sentence! ").repeat(800);
        StringBuilder rebuilt = new StringBuilder();
        for (int start = 0; start < text.length();) {
            int end = SpeechChunks.end(text, start, 137);
            assertTrue(end > start && end - start <= 137);
            assertFalse(Character.isHighSurrogate(text.charAt(end - 1)));
            rebuilt.append(text, start, end); start = end;
        }
        assertEquals(text, rebuilt.toString());
    }
    @Test public void prefersSentenceBoundary() {
        assertEquals(15, SpeechChunks.end("First sentence. Then more words to finish.", 0, 24));
    }
    @Test public void veryLongUnbrokenTextStillAdvances() {
        String text = "x".repeat(10000);
        assertEquals(1200, SpeechChunks.end(text, 0, 1200));
        assertEquals(10000, SpeechChunks.end(text, 9600, 1200));
    }
    @Test public void emptyAndSurrogateBoundary() {
        assertEquals(0, SpeechChunks.end("", 0, 20));
        assertEquals(2, SpeechChunks.end("xx🚛xx", 0, 3));
    }
}
