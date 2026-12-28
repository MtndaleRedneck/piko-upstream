package app.morphe.extension.newx.translation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;

import org.junit.Test;

public class SecretFingerprintTest {
    @Test
    public void cacheIdentityTracksTheKeyWithoutContainingIt() {
        String first = SecretFingerprint.of("example-key-one");
        assertEquals(64, first.length());
        assertEquals(first, SecretFingerprint.of("example-key-one"));
        assertNotEquals(first, SecretFingerprint.of("example-key-two"));
        assertFalse(first.contains("example"));
    }
}
