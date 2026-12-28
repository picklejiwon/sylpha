package com.jeongwon.sylpha;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;

/**
 * 한 구간(segment)을 하나의 파일로 인코딩·먹싱한다. NDK 없이 Android 표준 MediaCodec/MediaMuxer만 사용.
 *
 * 1순위: Opus(audio/opus) + Ogg(.ogg)  — MediaCodec Opus 인코더 + MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG (API 29+)
 * 2순위: AAC-LC(audio/mp4a-latm) + MP4(.m4a) — 위 어느 단계라도 실패하면 자동 대체
 *
 * 입력은 16kHz · 모노 · PCM16(short) 20ms 프레임(320샘플)을 그대로 넣는다.
 */
public class AudioSegmentEncoder {

    public static final String CODEC_OPUS = "opus";
    public static final String CODEC_AAC = "aac";
    public static final int SAMPLE_RATE = 16000;
    public static final int CHANNEL_COUNT = 1;
    public static final int BYTES_PER_SAMPLE = 2;

    private final File file;
    private final String codecKey;
    private final String mime;
    private final int bitrateBps;
    private final MediaCodec codec;
    private final MediaMuxer muxer;
    private final MediaCodec.BufferInfo bufferInfo = new MediaCodec.BufferInfo();

    private int trackIndex = -1;
    private boolean muxerStarted = false;
    private boolean inputDone = false;
    private boolean outputDone = false;
    private boolean released = false;
    private long samplesFed = 0;

    private AudioSegmentEncoder(File file, String codecKey, String mime, int bitrateBps, MediaCodec codec, MediaMuxer muxer) {
        this.file = file;
        this.codecKey = codecKey;
        this.mime = mime;
        this.bitrateBps = bitrateBps;
        this.codec = codec;
        this.muxer = muxer;
    }

    /**
     * 새 구간 인코더를 연다. preferOpus면 Opus(Ogg)를 먼저 시도하고,
     * 인코더 생성·configure·start·muxer 생성 중 어느 단계라도 실패하면 AAC-LC(m4a)로 대체한다.
     */
    public static AudioSegmentEncoder open(File dir, String baseName, int bitrateBps, boolean preferOpus) throws IOException {
        Exception first = null;
        if (preferOpus) {
            try {
                return openFormat(dir, baseName, CODEC_OPUS, bitrateBps);
            } catch (Exception e) {
                first = e;
            }
        }
        try {
            return openFormat(dir, baseName, CODEC_AAC, bitrateBps);
        } catch (Exception e) {
            IOException io = new IOException(codecNameFor(preferOpus ? CODEC_OPUS : CODEC_AAC) + " 인코더 초기화 실패: " + e.getMessage());
            if (first != null) io.addSuppressed(first);
            io.addSuppressed(e);
            throw io;
        }
    }

    private static String codecNameFor(String codecKey) {
        return CODEC_OPUS.equals(codecKey) ? "Opus/Ogg" : "AAC-LC/MP4";
    }

    private static AudioSegmentEncoder openFormat(File dir, String baseName, String codecKey, int bitrateBps) throws IOException {
        boolean opus = CODEC_OPUS.equals(codecKey);
        String ext = opus ? ".ogg" : ".m4a";
        String mime = opus ? MediaFormat.MIMETYPE_AUDIO_OPUS : MediaFormat.MIMETYPE_AUDIO_AAC;
        int muxerFormat = opus ? MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG : MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4;
        if (!dir.exists()) dir.mkdirs();
        File file = uniqueFile(dir, baseName + "_" + codecKey + ext);
        MediaCodec codec = null;
        MediaMuxer muxer = null;
        try {
            MediaFormat format = MediaFormat.createAudioFormat(mime, SAMPLE_RATE, CHANNEL_COUNT);
            format.setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps);
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
            if (!opus) {
                format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            }
            codec = MediaCodec.createEncoderByType(mime);
            if (codec == null) throw new IOException("인코더 없음: " + mime);
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            muxer = new MediaMuxer(file.getAbsolutePath(), muxerFormat);
            return new AudioSegmentEncoder(file, codecKey, mime, bitrateBps, codec, muxer);
        } catch (Exception e) {
            releaseQuietly(codec);
            releaseQuietly(muxer);
            if (file.exists()) {
                try { file.delete(); } catch (Exception ignored) {}
            }
            if (e instanceof IOException) throw (IOException) e;
            throw new IOException(codecNameFor(codecKey) + " 준비 실패: " + e, e);
        }
    }

    private static File uniqueFile(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 2; i < 1000; i++) {
            f = new File(dir, stem + "_" + i + ext);
            if (!f.exists()) return f;
        }
        return new File(dir, stem + "_" + System.currentTimeMillis() + ext);
    }

    public File getFile() {
        return file;
    }

    public String getCodecKey() {
        return codecKey;
    }

    public String getMime() {
        return mime;
    }

    public int getBitrateBps() {
        return bitrateBps;
    }

    public String getLabel() {
        return Prefs.codecLabel(codecKey, bitrateBps);
    }

    /** PCM16(short) 샘플을 인코더에 넣는다. sampleCount는 short 개수. */
    public void feed(short[] pcm, int sampleCount) throws IOException {
        if (released || inputDone) return;
        if (sampleCount <= 0) return;
        int totalBytes = sampleCount * BYTES_PER_SAMPLE;
        int fedBytes = 0;
        int offsetSamples = 0;
        long deadline = System.currentTimeMillis() + 2000;
        while (fedBytes < totalBytes) {
            drain(false);
            int inIdx;
            try {
                inIdx = codec.dequeueInputBuffer(10000);
            } catch (IllegalStateException e) {
                throw new IOException("입력 버퍼 대기 실패: " + e.getMessage(), e);
            }
            if (inIdx < 0) {
                if (System.currentTimeMillis() > deadline) throw new IOException("입력 버퍼 대기 시간 초과");
                continue;
            }
            ByteBuffer inBuf = codec.getInputBuffer(inIdx);
            if (inBuf == null) throw new IOException("입력 버퍼 없음");
            inBuf.clear();
            inBuf.order(ByteOrder.nativeOrder());
            int remainingSamples = sampleCount - offsetSamples;
            int capSamples = inBuf.capacity() / BYTES_PER_SAMPLE;
            int chunkSamples = Math.min(remainingSamples, capSamples);
            if (chunkSamples <= 0) throw new IOException("입력 버퍼 용량 부족");
            ShortBuffer sb = inBuf.asShortBuffer();
            sb.put(pcm, offsetSamples, chunkSamples);
            long ptsUs = (samplesFed + offsetSamples) * 1000000L / SAMPLE_RATE;
            codec.queueInputBuffer(inIdx, 0, chunkSamples * BYTES_PER_SAMPLE, ptsUs, 0);
            offsetSamples += chunkSamples;
            fedBytes += chunkSamples * BYTES_PER_SAMPLE;
            deadline = System.currentTimeMillis() + 2000;
        }
        samplesFed += sampleCount;
        drain(false);
    }

    private void drain(boolean waitForEos) throws IOException {
        long deadline = System.currentTimeMillis() + 5000;
        while (true) {
            int outIdx;
            try {
                outIdx = codec.dequeueOutputBuffer(bufferInfo, waitForEos && !outputDone ? 10000 : 0);
            } catch (IllegalStateException e) {
                throw new IOException("출력 대기 실패: " + e.getMessage(), e);
            }
            if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!waitForEos) return;
                // EOS가 끝내 오지 않아도 이미 먹싱된 데이터는 남기고 종료한다 (muxer.stop은 release에서 수행).
                if (System.currentTimeMillis() > deadline) return;
            } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (muxerStarted) throw new IOException("출력 포맷이 두 번 변경됨");
                MediaFormat outFormat = codec.getOutputFormat();
                trackIndex = muxer.addTrack(outFormat);
                muxer.start();
                muxerStarted = true;
            } else if (outIdx == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED) {
                // API 21 미만 호환 상수 — 무시
            } else if (outIdx >= 0) {
                ByteBuffer outBuf = codec.getOutputBuffer(outIdx);
                int size = bufferInfo.size;
                int flags = bufferInfo.flags;
                if ((flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                    size = 0;
                }
                if (size > 0) {
                    if (!muxerStarted) throw new IOException("muxer 시작 전 데이터 출력");
                    if (outBuf == null) throw new IOException("출력 버퍼 없음");
                    outBuf.position(bufferInfo.offset);
                    outBuf.limit(bufferInfo.offset + size);
                    muxer.writeSampleData(trackIndex, outBuf, bufferInfo);
                }
                codec.releaseOutputBuffer(outIdx, false);
                if ((flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    outputDone = true;
                    return;
                }
            }
        }
    }

    /** EOS를 보내고 남은 출력을 모두 먹싱한 뒤 자원을 해제한다. 파일 바이트 수 반환. */
    public long finish() throws IOException {
        if (released) return file.length();
        try {
            if (!inputDone) {
                long deadline = System.currentTimeMillis() + 2000;
                int inIdx;
                while (true) {
                    drain(false);
                    try {
                        inIdx = codec.dequeueInputBuffer(10000);
                    } catch (IllegalStateException e) {
                        throw new IOException("EOS 입력 대기 실패: " + e.getMessage(), e);
                    }
                    if (inIdx >= 0) break;
                    if (System.currentTimeMillis() > deadline) throw new IOException("EOS 입력 버퍼 대기 시간 초과");
                }
                long ptsUs = samplesFed * 1000000L / SAMPLE_RATE;
                codec.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                inputDone = true;
            }
            if (!outputDone) drain(true);
        } finally {
            release();
        }
        return file.length();
    }

    /** 실패·중단: 자원을 해제하고 파일을 삭제한다. */
    public void abort() {
        release();
        try {
            if (file.exists()) file.delete();
        } catch (Exception ignored) {}
    }

    private void release() {
        if (released) return;
        released = true;
        if (muxer != null) {
            if (muxerStarted) {
                try { muxer.stop(); } catch (Exception ignored) {}
            }
            releaseQuietly(muxer);
        }
        releaseQuietly(codec);
    }

    private static void releaseQuietly(MediaCodec c) {
        if (c == null) return;
        try { c.stop(); } catch (Exception ignored) {}
        try { c.release(); } catch (Exception ignored) {}
    }

    private static void releaseQuietly(MediaMuxer m) {
        if (m == null) return;
        try { m.release(); } catch (Exception ignored) {}
    }
}
