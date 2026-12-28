package com.jeongwon.sylpha;

/**
 * 의미론적 버전 비교 (예: v0.2.0 · 0.2.1 · 1.0.0-beta.1).
 * 순수 자바 — Android 의존 없음(단위 테스트 대상).
 */
public final class SemVer implements Comparable<SemVer> {

    public final int major;
    public final int minor;
    public final int patch;
    /** 프리릴리스 식별자(예: "beta.1"). 없으면 빈 문자열. */
    public final String preRelease;

    public SemVer(int major, int minor, int patch, String preRelease) {
        this.major = major;
        this.minor = minor;
        this.patch = patch;
        this.preRelease = preRelease == null ? "" : preRelease;
    }

    /**
     * 문자열 파싱. 앞의 v/V, 뒤의 +build 메타데이터는 무시한다.
     * major는 숫자여야 하며, minor·patch는 생략 시 0으로 본다. 해석할 수 없으면 null.
     */
    public static SemVer parse(String text) {
        if (text == null) return null;
        String s = text.trim();
        if (s.isEmpty()) return null;
        if (s.charAt(0) == 'v' || s.charAt(0) == 'V') s = s.substring(1);
        if (s.isEmpty()) return null;
        int plus = s.indexOf('+');
        if (plus >= 0) s = s.substring(0, plus);
        String pre = "";
        int dash = s.indexOf('-');
        if (dash >= 0) {
            pre = s.substring(dash + 1);
            s = s.substring(0, dash);
        }
        String[] parts = s.split("\\.", -1);
        if (parts.length == 0 || parts.length > 3) return null;
        int[] nums = new int[]{0, 0, 0};
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i];
            if (p.isEmpty() || p.length() > 9) return null;
            for (int k = 0; k < p.length(); k++) {
                if (!Character.isDigit(p.charAt(k))) return null;
            }
            try {
                nums[i] = Integer.parseInt(p);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return new SemVer(nums[0], nums[1], nums[2], pre);
    }

    @Override
    public int compareTo(SemVer o) {
        int c = Integer.compare(major, o.major);
        if (c != 0) return c;
        c = Integer.compare(minor, o.minor);
        if (c != 0) return c;
        c = Integer.compare(patch, o.patch);
        if (c != 0) return c;
        boolean aPre = preRelease != null && !preRelease.isEmpty();
        boolean bPre = o.preRelease != null && !o.preRelease.isEmpty();
        if (!aPre && !bPre) return 0;
        if (aPre && !bPre) return -1; // 프리릴리스는 같은 코어의 정식 버전보다 낮다
        if (!aPre && bPre) return 1;
        return comparePre(preRelease, o.preRelease);
    }

    private static int comparePre(String a, String b) {
        String[] pa = a.split("\\.", -1);
        String[] pb = b.split("\\.", -1);
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            String x = i < pa.length ? pa[i] : "";
            String y = i < pb.length ? pb[i] : "";
            if (x.equals(y)) continue;
            if (x.isEmpty()) return -1;
            if (y.isEmpty()) return 1;
            boolean xn = isNumeric(x);
            boolean yn = isNumeric(y);
            if (xn && yn) {
                int c = Long.compare(parseLongSafe(x), parseLongSafe(y));
                if (c != 0) return c;
            } else if (xn) {
                return -1;
            } else if (yn) {
                return 1;
            } else {
                int c = x.compareTo(y);
                if (c != 0) return c;
            }
        }
        return 0;
    }

    private static boolean isNumeric(String s) {
        if (s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return true;
    }

    private static long parseLongSafe(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return Long.MAX_VALUE;
        }
    }

    /** a가 b보다 새 버전이면 양수, 같으면 0, 낮으면 음수. 해석 불가능한 값은 0.0.0으로 간주. */
    public static int compareVersions(String a, String b) {
        SemVer va = parse(a);
        SemVer vb = parse(b);
        if (va == null) va = new SemVer(0, 0, 0, "");
        if (vb == null) vb = new SemVer(0, 0, 0, "");
        return va.compareTo(vb);
    }

    /** candidate가 current보다 새 버전인가. */
    public static boolean isNewer(String candidate, String current) {
        if (candidate == null || candidate.trim().isEmpty()) return false;
        if (parse(candidate) == null) return false;
        return compareVersions(candidate, current) > 0;
    }
}
