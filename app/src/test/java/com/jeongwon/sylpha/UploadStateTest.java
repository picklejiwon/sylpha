package com.jeongwon.sylpha;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** upload_state.json 매니페스트 모델 단위 테스트 (순수 자바). */
public class UploadStateTest {

    private static final String DAY = "2026-12-28";
    private static final String FILE = "161005_120_opus.ogg";
    private static final String SHA = "abcdef0123456789";

    @Test
    public void emptyState_reportsNothingUploaded() {
        UploadState s = new UploadState();
        assertFalse(s.isUploaded("webdav", DAY, FILE, 100, SHA));
        assertEquals(0, s.countFor("webdav"));
        assertEquals(0, s.totalCount());
    }

    @Test
    public void markUploaded_thenMatchesBySizeAndHash() {
        UploadState s = new UploadState();
        s.markUploaded("webdav", DAY, FILE, 1234, SHA, 1000L);
        assertTrue(s.isUploaded("webdav", DAY, FILE, 1234, SHA));
        assertTrue("해시는 대소문자 무시", s.isUploaded("webdav", DAY, FILE, 1234, SHA.toUpperCase()));
        assertFalse("크기가 바뀌면 다시 올려야 한다", s.isUploaded("webdav", DAY, FILE, 1235, SHA));
        assertFalse("해시가 바뀌면 다시 올려야 한다", s.isUploaded("webdav", DAY, FILE, 1234, "different"));
        assertFalse("다른 대상에는 기록되지 않는다", s.isUploaded("http", DAY, FILE, 1234, SHA));
        assertFalse("다른 날짜는 별개", s.isUploaded("webdav", "2026-12-27", FILE, 1234, SHA));
        assertEquals(1, s.countFor("webdav"));
    }

    @Test
    public void removeUploaded_clearsEntry() {
        UploadState s = new UploadState();
        s.markUploaded("http", DAY, FILE, 50, SHA, 1L);
        s.removeUploaded("http", DAY, FILE);
        assertFalse(s.isUploaded("http", DAY, FILE, 50, SHA));
        assertEquals(0, s.countFor("http"));
    }

    @Test
    public void jsonRoundTrip() {
        UploadState s = new UploadState();
        s.markUploaded("webdav", DAY, "index.jsonl", 100, SHA, 111L);
        s.markUploaded("webdav", DAY, FILE, 2000, "ff00", 222L);
        s.markUploaded("http", DAY, FILE, 2000, "ff00", 333L);

        String json = s.toJson().toString();
        UploadState q = UploadState.fromJson(json);
        assertTrue(q.isUploaded("webdav", DAY, "index.jsonl", 100, SHA));
        assertTrue(q.isUploaded("webdav", DAY, FILE, 2000, "ff00"));
        assertTrue(q.isUploaded("http", DAY, FILE, 2000, "ff00"));
        assertFalse(q.isUploaded("http", DAY, "index.jsonl", 100, SHA));
        assertEquals(2, q.countFor("webdav"));
        assertEquals(1, q.countFor("http"));
        assertEquals(3, q.totalCount());
        assertEquals(UploadState.VERSION, s.toJson().optInt("version"));
    }

    @Test
    public void corruptedJson_isToleratedAsEmpty() {
        assertEquals(0, UploadState.fromJson("not json").totalCount());
        assertEquals(0, UploadState.fromJson("").totalCount());
        assertEquals(0, UploadState.fromJson((String) null).totalCount());
        assertEquals(0, UploadState.fromJson("{\"version\":1}").totalCount());
        // 항목 하나가 이상해도 나머지는 읽는다
        String mixed = "{\"version\":1,\"targets\":{\"webdav\":{\"2026-12-28/a.ogg\":{\"size\":5,\"sha256\":\"aa\"},\"broken\":42}}}";
        UploadState s = UploadState.fromJson(mixed);
        assertTrue(s.isUploaded("webdav", "2026-12-28", "a.ogg", 5, "aa"));
    }
}
