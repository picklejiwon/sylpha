package com.jeongwon.sylpha;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 의미론적 버전 비교 단위 테스트 (순수 자바). */
public class SemVerTest {

    @Test
    public void patchBumpIsNewer() {
        assertTrue(SemVer.isNewer("v0.2.1", "0.2.0"));
        assertTrue(SemVer.isNewer("0.2.0", "v0.2.1") == false);
        assertTrue(SemVer.compareVersions("v0.2.1", "v0.2.0") > 0);
        assertTrue(SemVer.compareVersions("v0.2.0", "v0.2.1") < 0);
    }

    @Test
    public void minorAndMajorBeatLowerParts() {
        assertTrue(SemVer.isNewer("v0.3.0", "v0.2.9"));
        assertTrue(SemVer.isNewer("v1.0.0", "v0.99.99"));
        assertTrue(SemVer.isNewer("v1.0.1", "v0.2.0"));
    }

    @Test
    public void equalVersionsWithPrefixAndSpaces() {
        assertEquals(0, SemVer.compareVersions(" v0.2.0 ", "0.2.0"));
        assertFalse(SemVer.isNewer("v0.2.0", "0.2.0"));
        assertFalse(SemVer.isNewer("0.1.9", "0.2.0"));
    }

    @Test
    public void numericNotLexical() {
        // 문자열 비교라면 "0.10.0" < "0.9.9"가 되지만 숫자 비교로는 0.10.0이 높다
        assertTrue(SemVer.isNewer("0.10.0", "0.9.9"));
        assertTrue(SemVer.isNewer("1.10.0", "1.9.0"));
    }

    @Test
    public void twoPartAndBuildMetadata() {
        assertEquals(0, SemVer.compareVersions("v1.2", "1.2.0"));
        assertEquals(0, SemVer.compareVersions("0.2.0+20261228", "0.2.0"));
        assertNotNull(SemVer.parse("v2"));
        assertEquals(2, SemVer.parse("v2").major);
    }

    @Test
    public void prereleaseIsLowerThanRelease() {
        assertTrue(SemVer.isNewer("v0.2.0", "v0.2.0-beta.1"));
        assertFalse(SemVer.isNewer("v0.2.0-beta.1", "v0.2.0"));
        assertTrue(SemVer.isNewer("v0.2.0-beta.2", "v0.2.0-beta.1"));
        assertTrue(SemVer.isNewer("v0.2.0-rc.1", "v0.2.0-beta.9"));
    }

    @Test
    public void invalidInputsAreNotNewer() {
        assertNull(SemVer.parse(""));
        assertNull(SemVer.parse("abc"));
        assertNull(SemVer.parse("v1.x.0"));
        assertNull(SemVer.parse(null));
        assertFalse(SemVer.isNewer("", "0.2.0"));
        assertFalse(SemVer.isNewer("not-a-version", "0.2.0"));
        // 현재 버전이 이상해도 후보가 유효하고 0.0.0보다 크면 새 버전으로 본다
        assertTrue(SemVer.isNewer("v0.2.1", "garbage"));
    }
}
