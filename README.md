# Sylpha (실파) 🌬️

**실파 · 로컬 음성 금고** — 로컬 전용 24시간 VAD(말소리 구간 검출) + Opus 압축 녹음 앱

- Android 10–17 (minSdk 29 · targetSdk 34 · compileSdk 34) · Java 17 · Gradle 8.7 · AGP 8.5.2
- 패키지: `com.jeongwon.sylpha` · 버전: `1.0.1` (versionCode 2)
- **인터넷 권한 없음** — 어떤 데이터도 외부로 나가지 않습니다. 서버·클라우드·외부 AI·STT 없음.
- NDK 없음 · 무거운 ML 모델 없음 · 순수 Java + Android 표준 API(`AudioRecord` · `MediaCodec` · `MediaMuxer`)만 사용.
- APK 크기: 약 5 MB

> **v1.0.1 변경점** — 앱 이름 `LocalVoiceVault` → **`Sylpha` (실파)**, 패키지 `com.jeongwon.localvoicevault` → `com.jeongwon.sylpha`,
> 저장 폴더 `LocalVoiceVault/` → `Sylpha/`, ZIP 파일명 `sylpha-YYYY-MM-DD.zip`, 알림 채널 `sylpha_recorder`,
> 런처 아이콘을 민트·틸·하늘 그라데이션의 바람결 + 말소리 파형 모티프로 새로 디자인했습니다.
>
> **이미 `LocalVoiceVault`가 설치되어 있다면 먼저 삭제하세요.** 패키지 이름이 바뀌어 별도 앱으로 설치됩니다.
> 이전 앱에 쌓인 녹음은 이전 앱을 삭제하면 함께 사라지므로, 남길 기록이 있으면 이전 앱에서 ZIP으로 내보낸 뒤 삭제하세요.

---

## 무엇을 하는 앱인가

주변 소리를 24시간 감시하다가 **말소리가 있는 구간만** 잘라내 **Opus 16 kbps**(기본)로 압축해 휴대폰 로컬에 저장합니다.
말소리가 없는 무음 구간은 **오디오를 저장하지 않고 시작·끝 시각과 길이만** `index.jsonl`에 기록합니다.

| 항목 | 기본값 | 설명 |
|---|---|---|
| 샘플링 | 16 kHz · 모노 · PCM16 | `AudioRecord` 20 ms 프레임(320샘플) |
| 말소리 판정 | 적응형 VAD (보통) | 프레임 RMS dBFS + 노이즈 플로어 자동 추적 |
| 프리롤 | 0.8초 | 말소리 감지 직전 소리도 함께 포함 (앞부분 잘림 방지) |
| 무음 여운(Hangover) | 2초 | 이만큼 조용하면 구간 종료. 말 중간의 짧은 멈춤은 이어서 저장 |
| 최소 말소리 | 0.4초 | 짧은 클릭·기침·문소리는 무시 |
| 최대 구간 | 10분 | 자동으로 새 파일로 이어서 저장 (전원 차단·크래시 대비) |
| 비트레이트 | 16 kbps | 16 / 24 / 32 kbps 선택 (시간당 약 7 / 10.5 / 14 MB) |
| 코덱 | Opus (Ogg `.ogg`) | 기기가 Opus 인코더를 거부하면 **자동으로 AAC-LC(`.m4a`)** 대체 |
| 자동 삭제 | 꺼짐 | 켤 때만 저장 공간 한도 초과 시 가장 오래된 날짜부터 정리 |

24시간 내내 저장해도 말소리가 없으면 용량은 **거의 0**이고, 말소리가 1시간 있어도 약 **7 MB**(16 kbps)입니다.
같은 시간을 16 kHz WAV로 저장하면 약 115 MB(24시간 기준 2.76 GB)입니다.

---

## 동작 구조

```
[AudioRecord]  16kHz mono PCM16 · 20ms(320샘플) · VOICE_RECOGNITION(실패 시 MIC)
     │  (포그라운드 서비스 · 마이크 타입 · PARTIAL_WAKE_LOCK)
     ▼
[VadProcessor]  순수 Java 적응형 VAD (Android 의존 없음 — 단위 테스트 대상)
     │   · 프레임 RMS → dBFS
     │   · 무음 구간에서 노이즈 플로어 자동 상·하향 추적 → 임계값 = max(플로어+마진, 절대하한) + 보정
     │   · 프리롤 링버퍼(최대 60프레임) → 후보 버퍼(프리롤+후보)
     │   · 후보 확정: 말소리 누적 ≥ 0.4초 AND dB 표준편차 ≥ 1.2 (일정한 생활 소음은 말소리로 보지 않음)
     │   · 행오버(기본 2초) 만료 → 구간 종료 / 10분 도달 → onSegmentLimit → 새 파일로 이어서 저장
     ├── 무음 간격 → index.jsonl에 {"type":"silence"} 기록만 (오디오 없음)
     └── 말소리 구간 → 아래 인코더
     ▼
[AudioSegmentEncoder]  구간당 파일 1개
     │   1순위  MediaCodec "audio/opus" + MediaMuxer MUXER_OUTPUT_OGG      → HHmmss_SSS_opus.ogg
     │   2순위  MediaCodec "audio/mp4a-latm"(AAC-LC) + MUXER_OUTPUT_MPEG_4 → HHmmss_SSS_aac.m4a
     │   (인코더 생성·configure·start·muxer 생성·출력 포맷 변경 중 어느 단계라도 실패하면
     │    같은 구간을 AAC-LC로 재시도하고, 성공하면 이후 구간은 Opus 시도를 건너뛴다)
     ▼
[StorageManager]  Sylpha/YYYY-MM-DD/  ← 오디오 + index.jsonl + daily_stats.json
     ▼
[RecorderStatus + 1.5초 알림 ticker] → MainActivity(300ms 폴링) · 상시 알림(일시정지/재개 · 중지)
```

### 통화·다른 앱의 마이크 점유 처리 (권한 추가 없음, `READ_PHONE_STATE` 미사용)

1. `AudioManager.AudioRecordingCallback`에서 **내 AudioRecord의 세션 ID**(`getClientAudioSessionId`)가 `isClientSilenced()`이면 → `paused_call` 상태로 전환·기록하고 마이크 반납.
2. 오디오 루프에서 **2초 연속 전부 0 샘플**이면 OS/통화가 마이크를 막은 것으로 보고 `paused_call`(`mic_silent`) 전환.
3. 2.5초마다 마이크 프로브(0.5초 샘플링, 비-0 샘플 5개 이상이면 정상) → 돌아오면 **자동 재개**하고 `status` 이벤트(`resumed`, note=`auto_after_call`) 기록.
4. 사용자가 직접 누른 일시정지는 `paused_user` / `resumed`(note=`user`).

---

## 저장 위치 (권한 0개 · 스코프 저장소)

```
/storage/emulated/0/Android/data/com.jeongwon.sylpha/files/Sylpha/
└── 2026-12-28/
    ├── 161005_120_opus.ogg      ← HHmmss_SSS_<코덱>.<ogg|m4a>
    ├── 161905_440_opus.ogg
    ├── index.jsonl              ← UTF-8, 한 줄에 JSON 객체 하나 (append 전용)
    └── daily_stats.json         ← 오늘 요약(말소리/무음 시간·용량·절감률) 캐시
```

- 앱 전용 외부 저장소(`getExternalFilesDir(null)`)를 사용하므로 **어떤 저장소 권한도 필요 없고**, 스코프 저장소 정책으로 지워지지 않습니다. 외부 저장소를 못 쓰는 환경이면 앱 내부 저장소(`getFilesDir()/Sylpha/`)로 대체합니다.
- 앱의 **모든 데이터는 기기에만** 저장됩니다(클라우드 백업·기기 이전 제외 설정 `allowBackup=false` + `data_extraction_rules`/`backup_rules`).
- 앱을 삭제하면 이 폴더도 함께 삭제되므로, 오래 보관할 기록은 앱의 **ZIP 저장/공유** 기능으로 다른 폴더(예: Documents)에 내보내세요.

### 내보내기·공유

- 날짜 상세 화면: 구간별 **재생 / 공유 / 삭제**, `index.jsonl` 공유, 하루치 **ZIP 저장**(`ACTION_CREATE_DOCUMENT` — 시스템 파일 선택기로 원하는 폴더에 저장) · **ZIP 공유**
- 설정 화면: 오늘 `index.jsonl` 공유, 오늘 ZIP 저장·공유, 현재 저장 경로 표시
- ZIP 파일명은 `sylpha-YYYY-MM-DD.zip` 이며, `YYYY-MM-DD/index.jsonl`, `daily_stats.json`, 모든 오디오 파일이 들어 있습니다.

---

## `index.jsonl` 스키마

한 줄에 UTF-8 JSON 객체 하나. 시각은 기기 로컬 시간대의 ISO-8601(`+09:00` 형식)입니다.

### 1) 말소리 구간 — `speech`

```json
{"type":"speech","start":"2026-12-28T16:10:05.120+09:00","end":"2026-12-28T16:10:19.320+09:00","duration_ms":14200,"file":"161005_120_opus.ogg","codec":"opus","bitrate_bps":16000,"bytes":28412}
```

| 필드 | 형식 | 의미 |
|---|---|---|
| `type` | `"speech"` | 이벤트 종류 |
| `start` | ISO-8601 | 저장된 오디오의 첫 프레임 시각 (**프리롤 시작** 포함) |
| `end` | ISO-8601 | 저장된 오디오의 마지막 프레임 끝 시각 (행오버 꼬리 포함) |
| `duration_ms` | 정수 | `end - start` (ms) |
| `file` | 문자열 | 같은 날짜 폴더의 오디오 파일명 `HHmmss_SSS_<codec>.<ext>` |
| `codec` | `"opus"` \| `"aac"` | 실제로 사용된 코덱 |
| `bitrate_bps` | 정수 | 16000 / 24000 / 32000 |
| `bytes` | 정수 | 완성된 파일 크기(바이트) |

### 2) 무음 구간 — `silence` (오디오 없음 · 타임스탬프만)

```json
{"type":"silence","start":"2026-12-28T16:10:19.320+09:00","end":"2026-12-28T16:13:22.820+09:00","duration_ms":183500}
```

| 필드 | 형식 | 의미 |
|---|---|---|
| `type` | `"silence"` | 이벤트 종류 |
| `start` / `end` | ISO-8601 | 무음(또는 말소리로 저장되지 않은) 구간의 시작·끝 |
| `duration_ms` | 정수 | 구간 길이(ms) |

### 3) 상태·시스템 이벤트 — `status`

```json
{"type":"status","at":"2026-12-28T16:09:58.004+09:00","event":"started","note":"v1.0.1"}
```

| `event` | `note` 예 | 의미 |
|---|---|---|
| `started` | `v1.0.1` | 서비스 시작 |
| `paused_user` | `user` | 사용자가 일시정지 |
| `resumed` | `user` / `auto_after_call` | 재개 (수동 / 통화·마이크 점유 해제 후 자동) |
| `paused_call` | `mic_busy_other_app` / `mic_silent` | 통화·다른 앱이 마이크 사용 → 일시정지 |
| `stopped` | `user` | 사용자가 중지 |
| `encoder_error` | 오류 요약(≤200자) | 인코더 실패 — 해당 구간 저장 실패 |

### `daily_stats.json` (index.jsonl에서 계산한 날짜 요약 캐시)

```json
{
  "date": "2026-12-28",
  "updated_at": "2026-12-28T16:20:03.512+09:00",
  "speech_ms": 14200,
  "speech_segments": 1,
  "silence_ms": 183500,
  "silence_events": 2,
  "total_bytes": 28412,
  "last_codec": "opus",
  "last_bitrate_bps": 16000,
  "raw_bytes_for_speech_ms": 454400,
  "compression_ratio": 0.0625,
  "saved_vs_raw_for_speech_pct": 93.75
}
```

- `raw_bytes_for_speech_ms` = 말소리 저장 시간을 16 kHz WAV(32 KB/초)로 저장했다면 필요했을 용량
- `compression_ratio` = `total_bytes / raw_bytes_for_speech_ms`, `saved_vs_raw_for_speech_pct` = 절감률(%)
- 앱 메인 화면의 **24시간 WAV 대비 예상 절감률**은 오늘 00:00~현재 경과 시간 × 32 KB/초와 오늘 저장 용량을 비교해 계산합니다.

---

## 권한 (모두 최소 · **INTERNET 없음**)

| 권한 | 이유 |
|---|---|
| `RECORD_AUDIO` | 마이크 녹음 (런타임 권한) |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE` | 24시간 백그라운드 녹음용 포그라운드 서비스(`foregroundServiceType="microphone"`) |
| `POST_NOTIFICATIONS` | 상시 상태 알림 표시 (Android 13+ 런타임 권한) |
| `WAKE_LOCK` | 화면이 꺼져도 오디오 루프가 계속 돌도록 (PARTIAL_WAKE_LOCK, 서비스 종료 시 해제) |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | 설정 화면의 “배터리 최적화 제외 요청” 바로가기 (선택) |

`INTERNET` 권한은 선언조차 하지 않습니다. `READ_PHONE_STATE` 등 민감 권한도 없습니다.
(빌드 결과의 `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`은 AndroidX Core 라이브러리가 자동 추가하는 서명 수준 내부 권한입니다.)

---

## 갤럭시 Z Fold7 (Android 14–17) 설치 후 체크리스트

1. **설치**: `sylpha-debug-apk` artifact의 `app-debug.apk`(또는 `sylpha-debug-v1.0.1.apk`)를 폰으로 옮겨 설치합니다(출처를 알 수 없는 앱 설치 허용 필요 — 사이드로드). **이전 `LocalVoiceVault`가 설치되어 있으면 먼저 삭제하세요.**
2. **첫 실행 → “녹음 시작”**:
   - 마이크 권한 **허용** (필수)
   - 알림 권한 **허용** (Android 13+ — 상태 알림 표시)
3. **배터리 최적화 제외** (필수 권장): 앱 → ⚙ 설정 → **“배터리 최적화 제외 요청”** → 허용.
   또는 설정 → 앱 → Sylpha → 배터리 → **제한 없음(제한 해제)**.
4. **삼성 백그라운드 사용 제한 해제** (필수 권장): 설정 → 배터리 → 백그라운드 사용 제한 → Sylpha → **“사용 안 함”**(절대 절전 아님).
5. **최근 앱에서 잠금**(권장): 최근 앱 화면에서 Sylpha 카드를 길게 눌러 **잠금**. 실수로 스와이프해 닫아도 서비스가 유지됩니다.
6. **알림 고정**: 설정 화면의 상시 알림(말소리 대기 중 / 녹음 중 · 일시정지/재개 · 중지 버튼)이 항상 보이는지 확인합니다.
7. **절전 모드**: 잠금 화면·절전 모드에서도 서비스가 유지되는지 며칠 사용하며 확인하고, 통화 중에는 알림이 **“통화 중 일시정지”**로 바뀌었다가 통화가 끝나면 자동 재개되는지 봅니다.
8. **민감도 조정**: 주변 소음이 많은 곳(사무실·카페)에서 파일이 자꾸 생기면 설정 → VAD 민감도를 **둔감**으로, 작은 목소리가 빠지면 **예민**으로, 또는 보정 슬라이더로 -6~+6 dB 미세 조정.

### 설정 항목

| 항목 | 선택지 |
|---|---|
| VAD 민감도 | 예민(마진 7 dB · 하한 -58 dBFS) / 보통(12 dB · -52) / 둔감(18 dB · -45) + 보정 슬라이더 -6~+6 dB |
| 비트레이트 | 16 kbps(권장) · 24 kbps · 32 kbps — 새 구간부터 적용 |
| 무음 여운(Hangover) | 1초 · 2초(권장) · 3초 |
| 프리롤 버퍼 | 0.5초 · 0.8초(권장) · 1.2초 |
| 저장 공간 자동 정리 | 끔(기본) · 2GB · 5GB · 10GB (켜면 한도 초과 시 가장 오래된 날짜 폴더부터 통째로 삭제, 오늘은 제외) |
| 배터리 최적화 | 상태 표시 + 제외 요청 바로가기 + 앱 배터리 설정 열기 |
| 저장 위치·내보내기 | 현재 경로 표시 · 오늘 `index.jsonl` 공유 · 오늘 ZIP 저장/공유 |

설정 변경은 실행 중인 서비스에 **즉시 반영**됩니다(민감도·여운·프리롤은 다음 프레임부터, 비트레이트는 다음 구간부터).

---

## 프로젝트 구조

```
sylpha/
├── .github/workflows/build.yml       ← GitHub Actions: assembleDebug → artifact sylpha-debug-apk
├── .gitignore
├── build.gradle                       ← AGP 8.5.2
├── settings.gradle                    ← rootProject.name = "Sylpha"
├── gradle.properties                  ← android.useAndroidX=true 등
├── README.md
└── app/
    ├── build.gradle                   ← compileSdk 34 · minSdk 29 · targetSdk 34 · Java 17 · v1.0.1(2)
    ├── proguard-rules.pro
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml    ← 권한 5종(INTERNET 없음) · RecorderService(microphone) · FileProvider
        │   ├── java/com/jeongwon/sylpha/
        │   │   ├── Prefs.java             설정(SharedPreferences) + 고정 VAD 파라미터
        │   │   ├── Formats.java           ISO 시각·날짜·파일명·용량 포맷 유틸
        │   │   ├── RecorderStatus.java    서비스↔화면 상태 홀더(volatile)
        │   │   ├── VadProcessor.java      ★ 순수 자바 적응형 VAD 상태 기계 (Android 의존 없음)
        │   │   ├── AudioSegmentEncoder.java ★ MediaCodec(Opus→AAC 대체) + MediaMuxer(Ogg→MP4)
        │   │   ├── StorageManager.java    경로·index.jsonl·daily_stats.json·목록·삭제·ZIP
        │   │   ├── NotificationHelper.java 상시 알림 채널·내용·버튼
        │   │   ├── RecorderService.java   ★ 포그라운드 서비스·오디오 루프·통화 감지·재개
        │   │   ├── MainActivity.java      메인(상태·미터·시작/중지·오늘 요약·최근 날짜)
        │   │   ├── SettingsActivity.java  설정
        │   │   └── DayDetailActivity.java 날짜 상세(구간 재생·공유·삭제, ZIP 내보내기)
        │   └── res/
        │       ├── layout/     activity_main · activity_settings · activity_day_detail · item_day · item_segment
        │       ├── drawable/   카드·칩·버튼·알약 배지·아이콘 벡터 (런처: ic_launcher_background/foreground/monochrome)
        │       ├── mipmap-anydpi-v26/ic_launcher.xml (적응형 아이콘 — 바람결 + 말소리 파형)
        │       ├── values/     colors · strings · styles
        │       └── xml/        file_paths(FileProvider) · backup_rules · data_extraction_rules
        └── test/java/com/jeongwon/sylpha/
            └── VadProcessorTest.java   ← 7개 VAD 단위 테스트 (JUnit4, JVM)
```

의존성은 `androidx.core:core:1.13.1`(FileProvider 전용)과 테스트용 `junit:junit:4.13.2` 뿐입니다.

---

## 빌드 방법

### GitHub Actions로 APK 만들기 (약 2분)

1. 저장소: `https://github.com/picklejiwon/sylpha` (비공개 저장소, `main` 브랜치).
2. `main` 브랜치에 push 하면 `.github/workflows/build.yml`이 자동으로 실행됩니다(`workflow_dispatch`로 수동 실행도 가능).
   - JDK 17 · Android SDK API 34 · build-tools 34.0.0 · Gradle 8.7
   - `gradle assembleDebug` → `app/build/outputs/apk/debug/app-debug.apk`
   - APK 업로드 후 선택 단계로 `gradle testDebugUnitTest`(VAD 단위 테스트, 실패해도 APK 아티팩트는 이미 업로드됨)
3. Actions 실행 화면 → **Artifacts** → `sylpha-debug-apk` 다운로드 → zip 풀면 `app-debug.apk`.

### 로컬 빌드 (JDK 17 + Android SDK 있는 환경)

```bash
export ANDROID_HOME=~/Android/Sdk
gradle assembleDebug          # 또는 ./gradlew assembleDebug (Gradle 8.7)
gradle testDebugUnitTest      # VAD 단위 테스트 7개
gradle lintDebug              # Lint (오류 0)
```

---

## 알려진 한계와 주의

- **통화 중에는 녹음되지 않습니다**(OS·통화 앱이 마이크를 독점). 통화가 끝나면 최대 약 2.5초 안에 자동 재개합니다.
- **Opus 인코더가 없는 기기**에서는 자동으로 AAC-LC(`.m4a`)로 저장되며, 실제 사용 코덱은 화면(적용 코덱)과 `index.jsonl`의 `codec`/`bitrate_bps`에 그대로 표시됩니다. 기기별로 재생 가능 여부가 다를 수 있습니다.
- **같은 파일이 아닌 날짜 경계**: 자정을 넘어 이어지는 한 구간은 시작 시각이 속한 날짜 폴더에 저장됩니다.
- **배터리**: 화면이 꺼져 있어도 PARTIAL_WAKE_LOCK과 포그라운드 서비스로 계속 동작합니다. 제조사 절전 정책을 해제하지 않으면 시스템이 서비스를 종료할 수 있습니다(위 체크리스트 3~5).
- **앱 삭제 시 데이터 삭제**: `Android/data/com.jeongwon.sylpha/files/Sylpha`는 앱과 함께 삭제됩니다. 보관이 필요하면 ZIP으로 내보내세요.
- **자동 삭제는 기본 꺼짐**: 설정에서 2/5/10GB 한도를 직접 켜야 동작하며, 오늘 날짜 폴더는 절대 삭제하지 않습니다.
- **업데이트**: 인터넷 권한이 없어 앱 내 자동 업데이트는 지원하지 않습니다. 새 버전은 APK를 다시 설치합니다(같은 패키지·서명이면 덮어쓰기, 데이터 유지).
- 이 앱은 **디버그 서명 APK**입니다(사이드로드용). Play 스토어 배포는 해당하지 않습니다.
