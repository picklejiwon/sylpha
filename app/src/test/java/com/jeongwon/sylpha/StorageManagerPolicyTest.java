package com.jeongwon.sylpha;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * v0.2.4: SAF 저장 버그 수정 정책 단위 테스트.
 *  - .jsonl/.json MIME (공급자가 .txt 접미사를 붙이지 않게)
 *  - 공급자가 이름을 바꾼 파일(index.jsonl.txt 등) 찾기 규칙
 *  - 복사 바이트 수 검증 정책 (DocumentFile.length() == 0 캐시 지연으로 파일을 지우지 않는다)
 */
public class StorageManagerPolicyTest {

    @Test
    public void jsonAndJsonlUseOctetStreamSoProviderKeepsName() {
        assertEquals("application/octet-stream", StorageManager.mimeFor("index.jsonl"));
        assertEquals("application/octet-stream", StorageManager.mimeFor("daily_stats.json"));
        assertEquals("application/octet-stream", StorageManager.mimeFor("NOTES.JSONL"));
    }

    @Test
    public void audioMimeTypesStayAndUnknownFallsBackToOctetStream() {
        assertEquals("audio/ogg", StorageManager.mimeFor("161005_120.ogg"));
        assertEquals("audio/mp4", StorageManager.mimeFor("161005_120.m4a"));
        assertEquals("application/octet-stream", StorageManager.mimeFor(null));
        assertEquals("application/octet-stream", StorageManager.mimeFor("mystery.bin"));
    }

    @Test
    public void safNameVariantRecognizesProviderRenamedFiles() {
        assertTrue(StorageManager.isSafNameVariant("index.jsonl", "index.jsonl"));
        assertTrue(StorageManager.isSafNameVariant("index.jsonl", "index.jsonl.txt"));
        assertTrue(StorageManager.isSafNameVariant("daily_stats.json", "daily_stats.json.txt"));
        assertTrue(StorageManager.isSafNameVariant("161005_120.ogg", "161005_120.ogg.oga"));
        assertFalse(StorageManager.isSafNameVariant("index.jsonl", "index.json"));
        assertFalse(StorageManager.isSafNameVariant("index.jsonl", "other.jsonl.txt"));
        assertFalse(StorageManager.isSafNameVariant(null, "index.jsonl"));
    }

    @Test
    public void copyAcceptedWhenCopiedBytesMatchEvenIfProviderReportsZero() {
        // v0.2.3 버그: 공급자 length()가 0을 돌려줘 방금 복사한 파일을 삭제했다.
        assertTrue(StorageManager.isCopySizeAcceptable(1234, 1234, 0));
        assertTrue(StorageManager.isCopySizeAcceptable(1234, 1234, -1));
        assertTrue(StorageManager.isCopySizeAcceptable(1234, 1234, 1234));
    }

    @Test
    public void copyRejectedWhenCopiedBytesShortOrProviderReportsDifferentPositiveSize() {
        assertFalse(StorageManager.isCopySizeAcceptable(1234, 1000, 0));
        assertFalse(StorageManager.isCopySizeAcceptable(1234, 1000, 1000));
        assertFalse(StorageManager.isCopySizeAcceptable(1234, 1234, 999));
    }
}
