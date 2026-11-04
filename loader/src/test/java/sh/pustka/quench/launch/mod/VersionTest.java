package sh.pustka.quench.launch.mod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class VersionTest {

    private static Version v(String text) {
        return Version.parse(text);
    }

    private static boolean in(String range, String version) {
        return VersionRange.parse(range).contains(v(version));
    }

    @Test
    void numbersCompareOneByOneWithMissingOnesAsZero() {
        assertTrue(v("1.10.0").compareTo(v("1.9.9")) > 0);
        assertEquals(0, v("26.3").compareTo(v("26.3.0")));
    }

    @Test
    void preReleasesSortBeforeTheirRelease() {
        assertTrue(v("0.1.0-SNAPSHOT").compareTo(v("0.1.0")) < 0);
        assertTrue(v("1.0.0-beta.2").compareTo(v("1.0.0-beta.10")) < 0);
        assertTrue(v("1.0.0-alpha").compareTo(v("1.0.0-beta")) < 0);
        assertEquals(0, v("1.0.0+build.5").compareTo(v("1.0.0")));
    }

    @Test
    void rejectsNonVersions() {
        assertNull(v("dev"));
        assertNull(v("1..2"));
        assertNull(v(""));
    }

    @Test
    void wildcardsMatchTheirPrefixIncludingPreReleases() {
        assertTrue(in("26.3.x", "26.3"));
        assertTrue(in("26.3.x", "26.3.1"));
        assertFalse(in("26.3.x", "26.4"));
        assertTrue(in("0.1.x", "0.1.0-SNAPSHOT"));
        assertTrue(in("1.x", "1.9.3"));
        assertTrue(in("*", "0.0.1"));
    }

    @Test
    void comparisonsFollowVersionOrder() {
        assertTrue(in(">=0.1.0", "0.2.0"));
        assertFalse(in(">=0.1.0", "0.1.0-SNAPSHOT"));
        assertTrue(in(">=25", "25"));
        assertTrue(in("<2", "1.9"));
        assertTrue(in("1.4.2", "1.4.2"));
        assertFalse(in("1.4.2", "1.4.3"));
    }

    @Test
    void caretAndTildeKeepTheMajorOrMinorVersion() {
        assertTrue(in("^1.2.0", "1.9.0"));
        assertFalse(in("^1.2.0", "2.0.0"));
        assertTrue(in("~1.2.0", "1.2.7"));
        assertFalse(in("~1.2.0", "1.3.0"));
    }

    @Test
    void spacesMeanAndBarsMeanOr() {
        assertTrue(in(">=1.0 <2.0", "1.5"));
        assertFalse(in(">=1.0 <2.0", "2.0"));
        assertTrue(in("1.x || 3.x", "3.1"));
        assertFalse(in("1.x || 3.x", "2.0"));
    }

    @Test
    void rejectsUnreadableRanges() {
        assertNull(VersionRange.parse("newest"));
        assertNull(VersionRange.parse(">=abc"));
        assertNull(VersionRange.parse(""));
    }
}
