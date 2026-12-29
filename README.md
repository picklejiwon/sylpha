# Sylpha (실파) 🌬️

**로컬 24시간 VAD(말소리 구간 검출) + Opus 압축 녹음 앱** — 온라인·백업·업데이트 기능은 **전부 기본 OFF**

- Android 10–17 (minSdk 29 · targetSdk 34 · compileSdk 34) · Java 17 · Gradle 8.7 · AGP 8.5.2
- 패키지: `com.jeongwon.sylpha` · 버전: **`0.2.6`** (versionCode 9)
- **온라인 기능은 모두 기본 OFF** — 대상 스위치를 켤 때만 통신합니다. 꺼져 있으면 어떤 네트워크 요청도 보내지 않습니다.
- 녹음·인덱스·메모는 원래처럼 기기 로컬에만 저장됩니다. (클라우드/외부 AI/STT 없음)
- NDK 없음 · 무거운 ML 모델 없음 · 순수 Java + Android 표준 API(`AudioRecord` · `MediaCodec` · `MediaMuxer` · `JobScheduler`)만 사용.
- APK 크기: 약 5.0 MB

> **v0.2.6 변경점 — 스마트 마이크 자동 전환 (미디어 재생 중 내장 마이크)**
> - **문제**: v0.2.3의 블루투스 마이크 우선은 OS가 이어폰을 통화(HFP/SCO) 경로로 묶기 때문에, 그동안 영상·음악을 이어폰으로 들으면 음질이 전화 음질로 떨어지고 볼륨도 따로 놀았습니다.
> - **해결(규격 한계 안에서)**: 안드로이드·클래식 블루투스 규격상 HFP 마이크를 잡은 채 A2DP 고음질 출력·일반 미디어 볼륨을 분리 제어할 수 없습니다. 그래서 **미디어 재생 중에는 블루투스 통신 장치를 잠시 풀고(`clearCommunicationDevice` / `stopBluetoothSco`) 내장 마이크로 녹음**해 A2DP 음질·볼륨을 그대로 유지하고, **재생이 멈추면 디바운스 2.5초 뒤 블루투스 마이크로 복귀**합니다.
>   - 감지: `AudioManager.AudioPlaybackCallback`(API 26+, `registerAudioPlaybackCallback`) + `AudioManager.isMusicActive()`. 재생 구성의 사용 용도가 미디어(`USAGE_MEDIA`·`USAGE_GAME`·`USAGE_UNKNOWN`)일 때만 미디어 재생으로 보고 통화·벨소리·알림·내비 안내는 제외합니다. ticker(1.5초) 폴링이 백업으로 함께 확인합니다.
>   - **재생 시작 → 즉시 전환**: 현재 말소리 구간은 `flush()`로 정상 저장(파일 누락 없음) 후 내장 마이크로 새 세션을 엽니다. **재생 종료 → 2.5초 디바운스**(`MicRoutePolicy.MEDIA_END_DEBOUNCE_MS`) 후에도 재생 중이 아니면 블루투스 마이크로 복귀합니다 — 잠깐 멈춤·다음 곡 전환 때 끊김 방지.
>   - 상태 기계는 순수 자바 `MicRoutePolicy.MediaHold` (동기화된 hold/debounce). 통화(다른 앱 마이크 점유)·일시정지 중에는 라우트를 바꾸지 않고, 중지·서비스 종료 시 `unregisterAudioPlaybackCallback`과 디바운스 타이머를 정리합니다. 블루투스 연결 해제·재연결·설정 변경 시에도 현재 재생 상태를 다시 계산합니다.
> - **설정 → 마이크 입력 → “미디어 재생 중 내장 마이크 (음질·볼륨 유지)” 스위치(기본 ON, `mic_media_builtin`)**: ‘블루투스 마이크 우선 (자동)’과 함께 켜져 있을 때만 동작. 끄면 예전처럼 재생 중에도 블루투스 마이크를 유지합니다. 설정 JSON 내보내기/가져오기에도 포함됩니다.
> - **메인 화면 상태 표시**: 히어로 카드에 `마이크 · 블루투스 마이크` / `마이크 · 내장 마이크 (미디어 재생 중)` / `마이크 · 내장 마이크` — 전환 사유를 짧게 보여 줍니다.
> - v0.2.5의 실시간 3지표·2×1 위젯 요약, v0.2.4의 SAF 저장 수정, v0.2.3 블루투스 라우팅·시안 A·온라인 기본 OFF는 그대로. 서명은 같은 디버그 키(`SHA-256 f0258587…`).
> - 단위 테스트 14개 추가(`MicRouteMediaHoldTest` — 미디어 용도 판별·라우트 결정·MediaHold 상태 전이/디바운스 경계·상태 문구·설정 키) → 합계 81개.

> **v0.2.5 변경점 — 녹음 중 실시간 시간 누적 + 오늘 요약 3지표**
> - **녹음 중 실시간 누적**: `RecorderStatus`에 열려 있는 말소리 구간(`openSegmentStartMs`)과 무음 구간(`openSilenceStartMs`, 없으면 -1)의 시작 시각을 두고, 순수 헬퍼 `liveTodaySpeechMs(now)`·`liveTodaySilenceMs(now)`로 지금까지의 오늘 몫을 계산합니다. 자정을 넘겨 열린 구간은 **오늘 자정 이후분만** 합산하고(클램프), 시계가 뒤로 간 경우 등 음수는 0으로 막습니다.
> - **오늘 요약 카드 3지표** — 300ms 폴링마다 메모리 값(`RecorderStatus`)만으로 실시간 갱신(디스크·SAF 읽기 없음):
>   - **전체 녹음 시간** (`today_total`): 실제 음성 + 무음 대기 누적 = `liveTodaySpeechMs + liveTodaySilenceMs` (저장분 포함)
>   - **실제 음성 시간** (`today_speech`): 저장 완료 말소리 시간 + 현재 진행 중 말소리 구간
>   - **저장 용량** (`today_size`): 실제 파일로 저장 완료된 바이트 그대로 + 진행 중 말소리 구간이 있으면 `( +약 N KB )` 추정치(비트레이트÷8×초)를 구분 표기 — 완료분과 추정분을 섞지 않습니다
>   - 무음 구간(타임스탬프만)·적용 코덱·24시간 WAV 대비 예상 절감률은 그대로.
>   - 진행 줄 문구를 `이번 구간 저장 중 · N초`로 정리.
> - **홈 위젯 2×1**: 아래 줄을 `전체 12분 · 음성 3분 · 360KB` 한 줄로(공간에 맞게 글자 크기 자동 축소, 7~12sp). 녹음 중에는 진행 중 구간의 오늘 몫까지 반영하고, 갱신은 기존 알림 ticker(1.5초)에서 문구가 분 단위로 바뀔 때 + 앱/위젯 클릭·상태 변화 시에만 일어납니다(300ms·1초 주기 갱신 없음).
> - `RecorderService`가 세션 시작·재개·구간 시작/종료·무음 기록·일시정지·중지 때 `openSegmentStartMs` / `openSilenceStartMs`를 갱신합니다.
> - v0.2.4의 SAF 저장 수정·오류 경고·v0.2.3 블루투스 마이크·시안 A UI·2×1 위젯·온라인 기능 기본 OFF는 그대로. 서명은 같은 디버그 키(`SHA-256 f0258587…`).
> - 단위 테스트 13개 추가(`RecorderStatusLiveTest` 10 · `StatusTextTest` 위젯 요약 3) → 합계 67개.

> **v0.2.4 변경점 — SAF 저장 버그 수정**
> - **말소리 저장이 0초·0B로 사라지던 버그 수정**: SAF 폴더에서 `publishAudio()`가 `DocumentFile.length()`(직후 0/캐시 값을 돌려줄 수 있음)로 크기를 검증하다 **방금 복사한 오디오 파일을 삭제**하던 문제 — 이제 `copy()`가 돌려준 **실제 복사 바이트 수**와 원본 크기를 비교하고, 공급자 보고 크기는 0이면 보조 확인에 쓰지 않습니다(0보다 클 때만 확인).
> - **`.jsonl`/`.json` 파일명 변형 수정**: `text/plain` MIME으로 `createFile`하면 공급자가 `index.jsonl.txt`처럼 `.txt`를 붙여 `findFile("index.jsonl")`이 계속 `null`이 되던 문제 — MIME을 `application/octet-stream`으로 만들고, 생성 직후 이름을 확인해 다르면 원래 이름으로 되돌리며, 이미 붙은 변형(`name.txt`·`name.*`)도 `findNamed()`로 찾아 이어 씁니다.
> - **SAF 쓰기 안전망**: `openOutputStream("wt")` 실패 시 `"w"` 폴백, 크기가 기대와 다르면(옛 내용 잔존·0바이트) 삭제 후 재생성, 오디오도 `"wt"`→`"w"` 폴백.
> - **오류 가시화**: `appendSpeech`·`appendSilence`·`appendStatus`·`writeStats`·`publishAudio`·`safReadText`의 예외를 더 이상 조용히 삼키지 않고 `Log.e("Sylpha", …)`와 `RecorderStatus.lastError`에 기록, 메인 화면 상단에 작은 **⚠ 경고 문구**로 표시합니다.
> - **진행 중 구간 표시**: 아직 닫히지 않아 저장 전인 말소리 구간의 경과 시간을 오늘 요약 카드에 `지금 말소리 구간 저장 중 · N초`로 표시하고, 구간이 저장되면 오늘 시간·용량과 홈 위젯을 즉시 갱신합니다.
> - v0.2.3의 블루투스 마이크 자동 전환·시안 A UI·2×1 위젯·온라인 기능 기본 OFF는 그대로입니다. 서명은 같은 디버그 키(`SHA-256 f0258587…`).

> **v0.2.3 변경점 — 블루투스 마이크 자동 전환**
> - **블루투스 이어폰이 연결되어 있으면 그 마이크를 먼저 사용**하고, 연결이 없거나 끊기면 **내장 마이크로 자동 폴백**합니다. 권한이 없거나 전환에 실패해도 예외 없이 내장 마이크로 녹음합니다.
>   - Android 12+: `AudioManager.getAvailableCommunicationDevices()` → `setCommunicationDevice(btDevice)` (SCO 우선, 없으면 BLE 헤드셋) + `AudioRecord.setPreferredDevice(btDevice)`.
>   - Android 11 이하: `startBluetoothSco()` + `setBluetoothScoOn(true)` → SCO 연결 대기(최대 2.5초), 시간 초과·오류 시 내장 마이크.
>   - 녹음 중 이어폰을 연결/해제하면 `AudioDeviceCallback`(및 구형 SCO 상태 브로드캐스트)이 감지해 현재 구간을 정상 종료(`flush`)하고 새 라우트로 세션을 다시 엽니다(`status` 이벤트 `mic_route`).
>   - 일시정지·중지·다른 앱에 마이크 반납 시 `clearCommunicationDevice()` / `stopBluetoothSco()`로 라우팅을 해제해 이어폰이 통화(HFP) 모드로 묶이지 않게 합니다.
> - **설정 → 마이크 입력 → “블루투스 마이크 우선 (자동)” 스위치(기본 ON)**: 끄면 내장 마이크 고정. Android 12+에서 필요한 ‘근처 기기’(`BLUETOOTH_CONNECT`) 권한이 없으면 설정 화면의 “근처 기기 권한 허용” 버튼 또는 녹음 시작 시 권한 요청으로 안내합니다.
> - 추가 권한: `MODIFY_AUDIO_SETTINGS`(설치 시), `BLUETOOTH`(Android 11 이하만), `BLUETOOTH_CONNECT`(Android 12+ 런타임 — 거부해도 내장 마이크로 녹음).
> - **변경 없음**: 알림 문구·아이콘·위젯·백업 로직·온라인 기본 OFF 정책·v0.2.2 기능은 그대로입니다. 서명은 같은 디버그 키(`SHA-256 f0258587…`).
> - 순수 자바 정책 분리 `MicRoutePolicy.java` + 단위 테스트 7개(합계 49개).
> - 주의: 블루투스 마이크를 쓰는 동안에는 OS가 이어폰을 통화(HFP/SCO) 경로로 묶으므로 **모노·통화 음질**로 전환됩니다(16 kHz 녹음에는 충분하지만 음악용 A2DP 음질은 아님).

> **v0.2.2 변경점 — 시안 A (은은한 버전)**
> - **조용한 상태 표시줄 알림**: 마이크 모양 아이콘(`ic_stat_mic`) 대신 **단색 바람결 벡터 아이콘(`ic_stat_wind`)** 을 쓰고, 문구를 **`Sylpha · 활성` / `Sylpha · 대기`**, **`백그라운드 실행 중 · 오늘 X시간 X분`** 으로 바꿨습니다. 알림 채널 이름도 `Sylpha 상태` 로 바뀝니다. 일시정지·통화 대기 중에는 `일시정지됨`·`잠시 멈춤`으로 표시합니다. (Android OS의 오른쪽 초록 마이크 표시 점은 시스템이 강제로 그리는 것이라 숨길 수 없습니다.)
> - **메인 상단 바 아이콘 버튼**: 글자 없는 원형 버튼 2개 — 왼쪽 **업데이트 확인**(원형 화살표, 새 버전이 있으면 빨간 점 표시, 누르면 확인 후 새 버전이면 설치 안내 창) · 오른쪽 **설정**(기어). 제목 `Sylpha` / `실파` 는 그대로.
> - **홈 화면 2×1 위젯(다크 카드)**: 왼쪽 민트 바람결 아이콘 · 가운데 상태 점(`#55E6C1` 활성 / 뮤트 그레이 대기) + `활성`/`대기` + `오늘 X시간 X분` · 오른쪽 원형 전원 버튼(`#1E3A36` 채움 · `#55E6C1` 테두리, 대기는 뮤트 슬레이트). 위젯 본문 탭 → `MainActivity`, 전원 버튼 탭 → 시작/중지. 위젯에는 `녹음`·`REC` 표현을 쓰지 않습니다.
>   - `SylphaWidgetProvider`(AppWidgetProvider) · `widget_sylpha.xml`(RemoteViews) · `sylpha_widget_info.xml` · `StatusText.java`(순수 자바 문구 포맷).
>   - 서비스 상태 변화(시작·중지·일시정지·재개·통화 대기·자정 넘김)와 부팅 수신 때 즉시 갱신하고, 실행 중에는 알림 ticker가 오늘 시간 문구가 바뀔 때마다(분 단위) 갱신합니다.
> - 새 버전 알림 점은 `Updater.checkNow()` 가 저장하는 `update_latest_tag` 와 현재 `VERSION_NAME` 을 시맨틱 비교해 표시합니다(설치 버전이 올라가면 자동으로 사라짐 · 설정 JSON에는 포함되지 않음).
> - v0.2.1의 재부팅 알림·v0.2.0의 SAF·백업·업데이터·메모·설정 JSON·VAD·Opus 인코딩은 그대로입니다. **배터리 모니터링은 추가하지 않았습니다.** 서명은 v0.2.0·v0.2.1과 같은 디버그 키(`SHA-256 f0258587…`)입니다.

> **v0.2.1 변경점**
> - **재부팅 후 “녹음 다시 켜기” 알림**: Android 14+의 `BOOT_COMPLETED` 백그라운드 마이크 서비스 제한을 우회하는 대신, 녹음을 켜 둔 상태에서 기기가 재부팅되면 상단에 **`Sylpha — 녹음 다시 켜기`** 알림을 띄웁니다. 알림을 한 번 탭하거나 `녹음 시작` 버튼을 누르면 `MainActivity` → `RecorderService` 로 **바로 녹음이 재개**됩니다.
>   - 녹음 시작 시 `was_recording_active=true`, 사용자가 직접 중지하면 `false`로 저장합니다(재부팅으로 강제 종료되면 `true`가 그대로 남습니다).
>   - 설정 → **재부팅 후 녹음 재개** 스위치(기본 **ON**)로 이 알림을 끌 수 있습니다.
>   - 알림 채널 `sylpha_boot_resume`(IMPORTANCE_DEFAULT) · 고유 알림 ID `4102` — 상시 포그라운드 알림(`4101`)과 충돌하지 않습니다. 녹음이 시작되면 이 알림은 자동으로 사라집니다.
>   - 추가 권한은 `RECEIVE_BOOT_COMPLETED` 하나뿐이며, 부팅 브로드캐스트에서 **서비스는 시작하지 않고 알림만** 띄웁니다.
>   - **배터리 모니터링 기능(배터리 % 기록, 시스템 배터리 화면 바로가기 등)은 추가하지 않았습니다.**
>   - v0.2.0의 SAF·백업·업데이터·메모·설정 JSON·VAD·Opus 인코딩은 변경 없음.

> **v0.2.0 변경점**
> - **저장 폴더 선택(SAF)**: 기본은 기존과 같은 앱 전용 저장소(`Android/data/com.jeongwon.sylpha/files/Sylpha/`).
>   설정에서 `ACTION_OPEN_DOCUMENT_TREE`로 원하는 폴더를 고르면(영구 읽기/쓰기 권한) 새 녹음이 그 폴더에 저장됩니다. 권한이 취소되면 자동으로 기본 저장소로 기록하고 경고를 표시합니다.
> - **다중 대상 백업(모두 기본 OFF)**: WebDAV · 커스텀 HTTP/웹훅 · Google Drive 슬롯(준비 중 스텁).
>   Wi-Fi 전용(기본 ON) · 충전 중 전용(기본 ON) · 예약(수동만/매일 HH:mm/6시간마다, JobScheduler) · 보낼 내용 선택 · 업로드 확인 후 오디오 자동 삭제(기본 OFF). `upload_state.json`(크기+SHA-256)으로 같은 파일은 다시 올리지 않습니다.
> - **앱 내 업데이터(기본 OFF)**: 업데이트 소스 URL(기본 `https://api.github.com/repos/picklejiwon/sylpha/releases/latest`) · 선택 Bearer 토큰 · 자동 확인 토글 · 시맨틱 버전 비교 · APK 다운로드 후 기존 FileProvider로 설치 화면 열기.
> - **녹음·설정 확장**: 구간 최대 분할 길이 `5/10/30/60분`(기본 10분, 실행 중 즉시 반영) · 날짜 상세 화면의 구간 **메모/북마크**(원본 `index.jsonl` 건드리지 않고 `notes.jsonl`에 별도 저장, ZIP에 포함) · **설정 JSON 내보내기/가져오기**(비밀번호·토큰 등 비밀값 제외).
> - **비밀값 저장**: 비밀번호·Bearer 토큰은 일반 설정 파일이 아니라 Android Keystore(AES-256-GCM)로 암호화해 별도 파일(`sylpha_secrets`)에 저장합니다. 설정 JSON·로그에는 절대 넣지 않습니다.
> - **변경/추가 권한**: `INTERNET`, `ACCESS_NETWORK_STATE`, `REQUEST_INSTALL_PACKAGES` (스위치 OFF면 미사용 · 아래 권한 표 참고).
> - **업그레이드**: 패키지·서명(디버그)·저장 경로가 v1.0.1과 같아 기존 설치 위에 덮어쓰기 설치하면 녹음 데이터가 유지됩니다.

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
| 최대 구간 | **10분** (5/10/30/60분 선택) | 자동으로 새 파일로 이어서 저장 (전원 차단·크래시 대비) |
| 비트레이트 | 16 kbps | 16 / 24 / 32 kbps 선택 (시간당 약 7 / 10.5 / 14 MB) |
| 코덱 | Opus (Ogg `.ogg`) | 기기가 Opus 인코더를 거부하면 **자동으로 AAC-LC(`.m4a`)** 대체 |
| 저장 공간 자동 삭제 | 꺼짐 | 켤 때만 저장 공간 한도 초과 시 가장 오래된 날짜부터 정리 |
| 백업·업데이트 | **모두 꺼짐** | 설정에서 직접 켠 대상만 동작 |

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
     │   · 행오버(기본 2초) 만료 → 구간 종료 / 최대 길이(기본 10분) 도달 → onSegmentLimit → 새 파일로 이어서 저장
     ├── 무음 간격 → index.jsonl에 {"type":"silence"} 기록만 (오디오 없음)
     └── 말소리 구간 → 아래 인코더
     ▼
[AudioSegmentEncoder]  구간당 파일 1개
     │   1순위  MediaCodec "audio/opus" + MediaMuxer MUXER_OUTPUT_OGG      → HHmmss_SSS_opus.ogg
     │   2순위  MediaCodec "audio/mp4a-latm"(AAC-LC) + MUXER_OUTPUT_MPEG_4 → HHmmss_SSS_aac.m4a
     │   (SAF 선택 폴더 모드에서는 cache/staging/YYYY-MM-DD 에 인코딩 후 publishAudio()로 복사·크기 검증)
     ▼
[StorageManager]  기본 저장소 또는 SAF 선택 폴더의 YYYY-MM-DD/  ← 오디오 + index.jsonl + daily_stats.json + notes.jsonl
     ▼
[RecorderStatus + 1.5초 알림 ticker] → MainActivity(300ms 폴링) · 상시 알림(일시정지/재개 · 중지)

── 이하 온라인 기능(별도 스레드/JobService — RecorderService와 완전히 분리) ──
[BackupManager]   수동 실행(별도 스레드) 또는 [BackupJobService ← JobScheduler(조건: Wi-Fi/충전)]
                  → WebDAV(MKCOL·PUT) / HTTP 웹훅(JSON·multipart POST) / Drive 스텁(전송 없음)
[Updater]         '지금 확인' 버튼 또는 자동 확인 토글 ON일 때만(24시간에 1회) GitHub Releases API 확인
```

### 통화·다른 앱의 마이크 점유 처리 (`READ_PHONE_STATE` 미사용)

1. `AudioManager.AudioRecordingCallback`에서 **내 AudioRecord의 세션 ID**가 `isClientSilenced()`이면 → `paused_call` 상태로 전환·기록하고 마이크 반납.
2. 오디오 루프에서 **2초 연속 전부 0 샘플**이면 OS/통화가 마이크를 막은 것으로 보고 `paused_call`(`mic_silent`) 전환.
3. 2.5초마다 마이크 프로브(0.5초 샘플링) → 돌아오면 **자동 재개**하고 `status` 이벤트(`resumed`, note=`auto_after_call`) 기록.
4. 사용자가 직접 누른 일시정지는 `paused_user` / `resumed`(note=`user`).

---

## 저장 위치

### 1) 기본(내부) 저장소 — 권한 필요 없음

```
/storage/emulated/0/Android/data/com.jeongwon.sylpha/files/Sylpha/
└── 2026-12-28/
    ├── 161005_120_opus.ogg      ← HHmmss_SSS_<코덱>.<ogg|m4a>
    ├── 161905_440_opus.ogg
    ├── index.jsonl              ← UTF-8, 한 줄에 JSON 객체 하나 (append 전용)
    ├── daily_stats.json         ← 날짜 요약(말소리/무음 시간·용량·절감률) 캐시
    └── notes.jsonl              ← 구간 메모·북마크 (수정 시 한 줄씩 추가, 마지막 항목이 최신)
```

### 2) 선택 폴더(SAF) — 설정 → “저장 폴더 선택…”

- `ACTION_OPEN_DOCUMENT_TREE`로 고른 폴더(예: `내부 저장소/SylphaBackup`) 아래에 같은 `YYYY-MM-DD/` 구조로 저장합니다.
- 영구 읽기/쓰기 권한(`takePersistableUriPermission`)을 보관합니다. 권한이 취소·만료되거나 폴더에 쓸 수 없으면 **자동으로 기본 저장소에 기록**하고 메인·설정 화면에 경고를 표시합니다.
- “기본 저장소로 되돌리기”를 누르면 앞으로의 새 녹음은 다시 기본 저장소에 저장됩니다(선택 폴더의 기존 기록은 그대로 남음).
- SAF 모드에서는 구간 파일을 먼저 `cache/staging/YYYY-MM-DD`에 인코딩한 뒤 선택 폴더로 복사·검증합니다(MediaMuxer가 일반 파일 경로만 받기 때문). DocumentFile 탐색 때문에 기본 저장소보다 약간 느립니다.

- 앱의 **모든 데이터는 기기에만** 저장됩니다(`allowBackup=false` + `data_extraction_rules`/`backup_rules`로 클라우드 백업·기기 이전 제외).
- 앱을 삭제하면 기본 저장소 폴더는 함께 삭제되므로, 오래 보관할 기록은 **ZIP 저장/공유**나 백업 기능을 쓰세요.

### 내보내기·공유

- 날짜 상세 화면: 구간별 **재생 / 공유 / 삭제 / 메모·북마크**, `index.jsonl` 공유, 하루치 **ZIP 저장**·**ZIP 공유**
- 설정 화면: 오늘 `index.jsonl` 공유, 오늘 ZIP 저장·공유, 현재 저장 경로와 권한 상태 표시
- ZIP 파일명 `sylpha-YYYY-MM-DD.zip` — `YYYY-MM-DD/index.jsonl`, `daily_stats.json`, `notes.jsonl`(있으면), 모든 오디오 파일 포함. 기본 저장소·SAF 폴더 모두에서 동작합니다.

---

## 백업·전송 (모두 기본 OFF · 녹음 서비스와 분리)

설정 → **백업·전송** 카드. 대상 스위치(WebDAV / HTTP / Drive)를 켤 때만 통신합니다.

### 공통 정책

| 항목 | 기본값 | 설명 |
|---|---|---|
| Wi-Fi에서만 업로드 | ON | Wi-Fi/Ethernet이 아니면 건너뜀 (JobScheduler `NETWORK_TYPE_UNMETERED` + 실행 직전 재확인) |
| 충전 중에만 업로드 | ON | 충전 중이 아니면 건너뜀 (`setRequiresCharging` + 재확인) |
| 예약 방식 | 수동만 | 수동만 / 매일 HH:mm(기본 03:00) / 6시간마다 — `JobScheduler`가 조건 충족 시에만 깨움 |
| 보낼 내용 | 오디오+index+통계 | 또는 index+통계만(메타데이터만). `notes.jsonl`은 메타데이터에 포함 |
| 업로드 후 로컬 오디오 자동 삭제 | 끔 | 7/30/90일. 켠 대상 **모두**에 업로드가 확인된 오디오만 지움(타임라인 `index.jsonl`은 유지) |

- 업로드 완료 파일은 `upload_state.json`(앱 내부 `filesDir`, 대상별 파일명·크기·SHA-256·시각)에 기록해, 같은 파일은 다시 올리지 않습니다.
- 설정 화면의 **“지금 백업 실행”**은 별도 스레드에서 동일한 정책으로 실행하며, 결과·오류 로그(최대 몇 줄)와 마지막 실행 시각을 보여줍니다.
- 모든 네트워크 작업은 연결 10초·읽기 20~30초 타임아웃과 try/catch로 감싸여 있으며, 실패해도 녹음 서비스에는 어떤 영향도 없습니다.
- 예약 작업(JobScheduler)은 추가 권한을 받지 않기 위해 `setPersisted`를 쓰지 않습니다 → **재부팅 후에는 앱을 한 번 열면 다시 잡힙니다.**

### WebDAV 대상 (기본 OFF)

- 입력: URL(예: `https://dav.example.com/remote.php/dav/files/me/`), 기본 폴더(기본 `Sylpha`), 아이디(선택), 비밀번호.
- 연결 테스트: `OPTIONS`(405/501이면 `HEAD`)로 확인 후 기본 폴더 `MKCOL`.
- 업로드: 날짜 폴더 `MKCOL`(이미 있으면 405를 성공 처리) → 파일 `PUT`. 폴더가 없어 409가 나오면 날짜 폴더를 만든 뒤 한 번 재시도.
- 경로: `{URL}{기본폴더}/{YYYY-MM-DD}/{파일명}`. `MKCOL` 같은 확장 메서드를 위해 최소 소켓 기반 HTTP/1.1 클라이언트를 자체 구현했습니다(HTTPS는 기본 신뢰 저장소 + 호스트명 검증).

### 커스텀 HTTP / 웹훅 대상 (기본 OFF)

- 입력: 엔드포인트 URL, 선택 `Authorization: Bearer …` 토큰.
- 메타데이터(`index.jsonl`, `daily_stats.json`, `notes.jsonl`): `application/json` POST —
  `{"app":"Sylpha","version":"0.2.0","type":"backup","day":"…","file":"…","sha256":"…","size":N,"content":"<파일 텍스트>"}`
- 오디오(`.ogg`, `.m4a`): `multipart/form-data` POST — `day`, `file`, `sha256`, `size` 필드 + `file` 파트.
- 연결 테스트: `{"app":"Sylpha","version":"0.2.0","type":"test","at":"…"}` JSON POST — 2xx면 성공.

### Google Drive 슬롯 (기본 OFF · 준비 중 스텁)

- OAuth Client ID(Google Cloud Console)와 대상 Folder ID(선택)를 입력해 저장할 수 있는 UI와 정책 자리만 준비되어 있습니다.
- **v0.2.0에는 Google OAuth 로그인·Drive 업로드가 아직 연결되지 않았습니다.** 스위치를 켜도 실제로 전송하지 않으며, 백업 실행 시 “건너뜀” 메모만 남기고, 업로드가 검증되지 않으므로 오디오 자동 삭제 대상에서도 제외됩니다. (가짜 인증·업로드를 하지 않습니다.)

---

## 앱 업데이트 (기본 OFF)

설정 → **앱 업데이트** 카드.

- 업데이트 소스 URL 기본값: `https://api.github.com/repos/picklejiwon/sylpha/releases/latest` (GitHub Releases API 형식 JSON: `tag_name`, `name`, `body`, `assets[]`의 `.apk` 자산).
- 비공개 저장소용 **Bearer 토큰**은 선택이며 Keystore 암호화 저장소에만 보관합니다.
- **자동 확인** 토글(기본 OFF): 켜면 앱을 열 때 24시간에 한 번만 조용히 확인합니다(새 버전이 있으면 토스트 안내). 꺼져 있으면 확인 버튼을 누를 때만 통신합니다.
- **지금 확인** → 시맨틱 버전 비교(`v0.2.0` < `v0.2.1`, `0.10.0` > `0.9.9`, 프리릴리스 < 정식) → 새 버전이면 **다운로드·설치** 버튼 표시 → APK를 `cache/apk/`에 내려받아 FileProvider URI + `REQUEST_INSTALL_PACKAGES`로 설치 화면을 엽니다.
- ‘알 수 없는 앱 설치’ 권한이 없으면 해당 설정 화면으로 안내합니다. 업데이트 APK는 현재 설치된 앱과 **같은 서명**이어야 덮어쓰기 설치됩니다.

---

## 구간 메모·북마크와 `notes.jsonl`

- 날짜 상세 화면의 각 구간에서 **★ 메모/북마크** → 북마크 체크 + 메모(최대 500자) 입력.
- 원본 append 전용 `index.jsonl`은 건드리지 않고 같은 날짜 폴더의 `notes.jsonl`에 한 줄씩 추가합니다(마지막 항목이 최신, 둘 다 비우면 “지움”).
  ```json
  {"type":"note","file":"161005_120_opus.ogg","bookmark":true,"note":"회의 내용","updated_at":"2026-12-28T17:20:05.120+09:00"}
  ```
- 북마크된 구간은 목록 제목 앞에 `★`가 붙고, 메모는 구간 아래에 표시됩니다. ZIP 내보내기와 백업(메타데이터)에 함께 포함됩니다.

---

## 설정 JSON 내보내기 / 가져오기

- 설정 → **설정 백업 (JSON)** → 내보내기(`ACTION_CREATE_DOCUMENT`, `sylpha-settings-YYYY-MM-DD.json`) / 가져오기(`ACTION_OPEN_DOCUMENT`).
- 허용 목록(`SettingsJson.EXPORT_KEYS`)의 일반 설정만 포함합니다 — VAD·비트레이트·여운·프리롤·최대 구간·자동 정리, 백업 정책(대상 스위치·URL·폴더·아이디·일정·자동 삭제), 업데이트 URL·자동 확인.
- **포함하지 않는 것**: WebDAV 비밀번호, HTTP Bearer 토큰, GitHub 토큰(애초에 별도 암호화 파일에 저장), 마지막 실행 상태·내부 플래그. 가져오기 파일에 `password`·`token`·`secret` 단어가 들어간 키가 있어도 무시합니다.
- 가져온 값은 형식·범위를 검증해 반영하고, 예약 백업을 다시 잡은 뒤 화면을 새로 고칩니다. SAF 저장 폴더 선택은 기기별 권한이라 포함되지 않습니다.

---

## `index.jsonl` 스키마

한 줄에 UTF-8 JSON 객체 하나. 시각은 기기 로컬 시간대의 ISO-8601(`+09:00` 형식)입니다.

### 1) 말소리 구간 — `speech`

```json
{"type":"speech","start":"2026-12-28T16:10:05.120+09:00","end":"2026-12-28T16:10:19.320+09:00","duration_ms":14200,"file":"161005_120_opus.ogg","codec":"opus","bitrate_bps":16000,"bytes":28412}
```

### 2) 무음 구간 — `silence` (오디오 없음 · 타임스탬프만)

```json
{"type":"silence","start":"2026-12-28T16:10:19.320+09:00","end":"2026-12-28T16:13:22.820+09:00","duration_ms":183500}
```

### 3) 상태·시스템 이벤트 — `status`

```json
{"type":"status","at":"2026-12-28T16:09:58.004+09:00","event":"started","note":"0.2.0"}
```

| `event` | `note` 예 | 의미 |
|---|---|---|
| `started` | `0.2.0` | 서비스 시작 |
| `paused_user` | `user` | 사용자가 일시정지 |
| `resumed` | `user` / `auto_after_call` | 재개 (수동 / 통화·마이크 점유 해제 후 자동) |
| `paused_call` | `mic_busy_other_app` / `mic_silent` | 통화·다른 앱이 마이크 사용 → 일시정지 |
| `stopped` | `user` | 사용자가 중지 |
| `encoder_error` | 오류 요약(≤200자) | 인코더 실패 — 해당 구간 저장 실패 |
| `storage_error` | 오류 요약 | (v0.2.0) SAF 선택 폴더로 복사 실패 — 임시 파일은 `cache/staging`에 보관 |
| `mic_route` | `bluetooth` / `builtin` | (v0.2.3) 마이크 입력 라우트가 바뀜 — 블루투스 우선 적용 또는 내장 마이크 폴백 |

`daily_stats.json`은 v1.0.1과 동일한 형식입니다.

---

## 권한 (최소 권한 · 온라인 기능은 기본 OFF)

| 권한 | 이유 |
|---|---|
| `RECORD_AUDIO` | 마이크 녹음 (런타임 권한) |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE` | 24시간 백그라운드 녹음용 포그라운드 서비스 |
| `POST_NOTIFICATIONS` | 상시 상태 알림 표시 (Android 13+ 런타임 권한) |
| `WAKE_LOCK` | 화면이 꺼져도 오디오 루프가 계속 돌도록 |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | 설정 화면의 “배터리 최적화 제외 요청” 바로가기 (선택) |
| `INTERNET`, `ACCESS_NETWORK_STATE` | (v0.2.0) 사용자가 켠 백업·업데이트 확인 **전용**. 모든 대상이 OFF면 사용하지 않음 |
| `REQUEST_INSTALL_PACKAGES` | (v0.2.0) 앱 내 업데이터가 내려받은 APK의 설치 화면 열기 |
| `RECEIVE_BOOT_COMPLETED` | (v0.2.1) 재부팅 후 “녹음 다시 켜기” 알림 표시 전용 — 부팅 시 서비스 자동 시작은 하지 않음 |
| `MODIFY_AUDIO_SETTINGS` | (v0.2.3) 블루투스 마이크 라우팅 전환(`setCommunicationDevice` / `startBluetoothSco`) — 설치 시 권한 |
| `BLUETOOTH` (Android 11 이하만) | (v0.2.3) 구형 SCO 연결 전환 |
| `BLUETOOTH_CONNECT` | (v0.2.3, Android 12+ 런타임) 블루투스 입력 장치 조회·전환 — 거부해도 내장 마이크로 녹음 |

`READ_PHONE_STATE` 등 민감 권한은 없습니다. (`DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`은 AndroidX Core가 자동 추가하는 서명 수준 내부 권한입니다.)
앱은 사용자가 입력한 로컬/사설 서버(예: NAS WebDAV `http://…`)에 접속할 수 있도록 평문 HTTP를 허용합니다(`usesCleartextTraffic=true`) — 가능하면 `https://`를 쓰세요(설정 화면에 경고 표시).

---

## 갤럭시 Z Fold7 (Android 14–17) 설치 후 체크리스트

1. **설치**: `sylpha-debug-v0.2.6.apk`를 폰으로 옮겨 설치합니다(출처를 알 수 없는 앱 설치 허용 필요). v0.2.0·v0.2.1·v0.2.2·v0.2.3·v0.2.4·v0.2.5·v1.0.1이 설치되어 있으면 같은 패키지·서명이라 **덮어쓰기 설치**되며 녹음·설정이 유지됩니다.
2. **첫 실행 → “녹음 시작”**: 마이크 권한 허용, 알림 권한 허용(Android 13+), ‘근처 기기’(블루투스) 권한 허용(Android 12+ · 거부해도 내장 마이크로 녹음).
3. **배터리 최적화 제외** → 설정 → “배터리 최적화 제외 요청”.
4. **삼성 백그라운드 사용 제한 해제**: 설정 → 배터리 → 백그라운드 사용 제한 → Sylpha → “사용 안 함”.
5. **최근 앱에서 잠금**(권장).
6. **v0.2.0 기능 확인(원할 때만)**:
   - 저장 폴더 선택 → 폴더 고르기 → 새 구간 1개 녹음 후 선택 폴더 `YYYY-MM-DD/`에 `.ogg`·`index.jsonl` 생성 확인 → “기본 저장소로 되돌리기”.
   - 백업: 대상 스위치 OFF 상태에서 “지금 백업 실행” → “켜진 백업 대상이 없습니다” 안내만 뜨는지(통신 없음) 확인 → WebDAV/HTTP 정보 입력 → “연결 테스트” → “지금 백업 실행”.
   - 업데이트: 기본 OFF에서 “지금 확인”만 수동 동작(현재는 릴리스 미배포면 404 안내) — 릴리스 생성 후 테스트.
   - 날짜 상세 → 구간 **메모/북마크** → ZIP에 `notes.jsonl` 포함 확인.
   - 설정 JSON 내보내기 → 파일 열어 비밀번호·토큰이 없는지 확인 → 가져오기.
7. **v0.2.1 재부팅 알림 확인**: 녹음을 켠 상태에서 폰을 재부팅 → 잠금 해제 후 상단 알림에 “Sylpha — 녹음 다시 켜기”가 뜨는지 확인 → 알림 탭 → 앱이 열리며 바로 “녹음 중지” 상태(녹음 재개)가 되는지 확인. 이어서 앱에서 직접 “녹음 중지” → 재부팅 → 알림이 **뜨지 않는지** 확인. 설정의 “재부팅 후 녹음 재개” 스위치로도 켜고 끌 수 있습니다.
8. **v0.2.2 시안 A 확인**: ① 녹음 중 상단 알림이 바람결 아이콘 + `Sylpha · 활성` / `백그라운드 실행 중 · 오늘 …` 으로 보이는지(마이크 모양 없음), ② 메인 상단 오른쪽 원형 아이콘 버튼 2개(업데이트 확인·설정), ③ 홈 화면 빈 곳 길게 누르기 → 위젯 → Sylpha → 2×1 위젯 추가 → `활성`/`대기`·`오늘 …`·원형 전원 버튼 확인 → 전원 버튼으로 시작·중지가 되는지, ④ 위젯 본문 탭으로 앱이 열리는지, ⑤ 새 버전이 있을 때 업데이트 아이콘에 빨간 점이 뜨고 탭하면 확인·설치 안내 창이 뜨는지.
9. **v0.2.3 블루투스 마이크 확인**: ① 설정 → 마이크 입력에 “블루투스 마이크 우선 (자동)” 스위치(기본 ON)와 ‘근처 기기 권한 허용’ 안내가 보이는지 → 권한 허용, ② 녹음 중 블루투스 이어폰 연결 → 잠시 뒤 이어폰 마이크로 전환(오디오 레벨 미터 반응·`index.jsonl`의 `"event":"mic_route","note":"bluetooth"`), ③ 이어폰 해제 → 자동으로 내장 마이크 복귀(`"note":"builtin"`), ④ 일시정지·중지 후 이어폰이 통화(HFP) 모드로 남지 않는지(음악 재생이 A2DP로 정상인지), ⑤ 설정 스위치를 끄면 이어폰이 연결돼 있어도 내장 마이크를 쓰는지.
10. **v0.2.4 SAF 저장 확인**: ① 기존 v0.2.3 위에 덮어쓰기 설치(기존 파일 유지), ② 녹음 시작 → 5초 정도 말하고 중지 → 메인 `오늘 요약`의 **말소리 저장 시간·용량**이 0이 아니고 `최근 기록`에 오늘 날짜가 뜨는지, ③ 선택 폴더 `내부 저장소/Recordings/Sylpha/YYYY-MM-DD/`에 `.ogg`(또는 `.m4a`)·`index.jsonl`·`daily_stats.json`이 **정확한 이름**으로 생겼는지(`.txt` 접미사 없음), ④ `index.jsonl`에 `"type":"speech"` 항목이 있는지, ⑤ 말하는 중에 `지금 말소리 구간 저장 중 · N초`가 보이는지, ⑥ 문제가 있으면 상단에 `⚠ …` 경고 문구가 뜨는지.
11. **v0.2.5 실시간 누적 확인**: ① 녹음 중 메인 `오늘 요약`에서 **전체 녹음 시간·실제 음성 시간·무음 구간**이 1초 단위로 올라가는지(화면을 켜 둔 채), ② 말하는 동안 **실제 음성 시간**이 바로 누적되고 **저장 용량**에 `( +약 N KB )`가 함께 표시되는지 → 말을 멈추고 구간이 저장되면 추정 표기가 사라지고 완료 용량에 합쳐지는지, ③ 홈 위젯 아래 줄이 `전체 … · 음성 … · …KB`로 보이고 녹음 중 분이 바뀌면 갱신되는지, ④ 일시정지하면 모든 시간이 멈추는지.
12. **v0.2.6 스마트 마이크 전환 확인**: ① 설정 → 마이크 입력에 “미디어 재생 중 내장 마이크 (음질·볼륨 유지)” 스위치(기본 ON)가 보이는지, ② 녹음 중 블루투스 이어폰 연결 상태에서 **유튜브·음악 앱 재생 시작** → 1~2초 안에 메인 상태가 `마이크 · 내장 마이크 (미디어 재생 중)`으로 바뀌고 이어폰 음질·볼륨이 정상(A2DP)인지, ③ 재생을 멈추면 약 2.5초 뒤 `마이크 · 블루투스 마이크`로 복귀하는지(잠깐 멈췄다 이어 보면 복귀 없이 유지), ④ 전환 순간 말소리 구간이 끊기거나 파일이 사라지지 않는지(`index.jsonl`에 `mic_route` 기록), ⑤ 스위치를 끄면 재생 중에도 블루투스 마이크를 유지하는지, ⑥ 통화·일시정지·중지 후에 마이크 라우팅이 꼬이지 않는지.

### 설정 항목 요약

| 항목 | 선택지 |
|---|---|
| VAD 민감도 | 예민 / 보통 / 둔감 + 보정 -6~+6 dB |
| 비트레이트 | 16 / 24 / 32 kbps |
| 무음 여운 | 1 / 2 / 3초 |
| 프리롤 | 0.5 / 0.8 / 1.2초 |
| 구간 최대 길이 | 5 / 10(기본) / 30 / 60분 |
| 저장 공간 자동 정리 | 끔 / 2GB / 5GB / 10GB |
| 저장 위치 | 기본 저장소 ↔ SAF 선택 폴더 · 오늘 index/ZIP 공유·저장 |
| 백업·전송 | 정책(Wi-Fi·충전·예약·보낼 내용·자동 삭제) · WebDAV · HTTP · Drive 스텁 · 지금 실행 |
| 앱 업데이트 | 소스 URL · 토큰 · 자동 확인 · 지금 확인 · 다운로드·설치 |
| 설정 백업 | JSON 내보내기 / 가져오기 |
| 재부팅 후 녹음 재개 알림 | 켜짐(기본) / 꺼짐 — 재부팅 직후 “녹음 다시 켜기” 알림 표시 |
| 마이크 입력 (v0.2.3) | 블루투스 마이크 우선(자동, 기본 켜짐) / 내장 마이크 고정 — 연결 해제 시 자동 폴백 · 근처 기기 권한 안내 |
| 마이크 입력 (v0.2.6) | 미디어 재생 중 내장 마이크 (음질·볼륨 유지, 기본 켜짐) — 재생 중엔 내장 마이크, 멈추면 2.5초 뒤 블루투스 마이크 복귀 |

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
    ├── build.gradle                   ← compileSdk 34 · minSdk 29 · targetSdk 34 · Java 17 · v0.2.6(9)
    ├── proguard-rules.pro
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml    ← 권한 13종(+AndroidX 자동) · RecorderService · BackupJobService · BootReceiver · SylphaWidgetProvider · FileProvider
        │   ├── java/com/jeongwon/sylpha/
        │   │   ├── Prefs.java             설정(SharedPreferences) + 고정 VAD 파라미터 + 백업 정책 로드/저장
        │   │   ├── SecretStore.java       비밀번호·토큰 전용 저장소 (Android Keystore AES-GCM)
        │   │   ├── Formats.java           ISO 시각·날짜·파일명·용량 포맷 유틸
        │   │   ├── RecorderStatus.java    서비스↔화면 상태 홀더(volatile) + 실시간 누적 헬퍼(v0.2.5) + 마이크 라우트/전환 사유(v0.2.6)
        │   │   ├── VadProcessor.java      ★ 순수 자바 적응형 VAD 상태 기계 (Android 의존 없음)
        │   │   ├── AudioSegmentEncoder.java ★ MediaCodec(Opus→AAC 대체) + MediaMuxer(Ogg→MP4)
        │   │   ├── StorageManager.java    경로·index·stats·notes·목록·삭제·ZIP · 내부/SAF 이중 저장 (v0.2.4 SAF 저장 검증·파일명 변형 대응·오류 기록)
        │   │   ├── NotificationHelper.java 상시 알림 채널·내용·버튼 — 조용한 문구(StatusText) + 바람결 아이콘 + 재부팅 “녹음 다시 켜기” 알림(v0.2.1)
        │   │   ├── StatusText.java        ★ 위젯·알림 문구 포맷 — 활성/대기·오늘 X시간 X분·위젯 요약 한 줄(v0.2.5) (순수 자바)
        │   │   ├── SylphaWidgetProvider.java ★ 홈 화면 2×1 위젯 — 상태·오늘 시간·전원 토글·탭 시 앱 열기 (v0.2.2)
        │   │   ├── BootReceiver.java      ★ 부팅 완료 수신 → “녹음 다시 켜기” 알림만 표시(v0.2.1)
        │   │   ├── BootResumePolicy.java  ★ 재부팅 알림 규칙·문구 (순수 자바 — v0.2.1)
        │   │   ├── MicRoutePolicy.java    ★ 블루투스 마이크 우선/내장 폴백 라우팅 정책 + MediaHold 디바운스 상태 기계 (순수 자바 — v0.2.3·v0.2.6)
        │   │   ├── RecorderService.java   ★ 포그라운드 서비스·오디오 루프·통화 감지·재개·블루투스 라우팅(v0.2.3)·미디어 재생 감지 스마트 전환(v0.2.6)
        │   │   ├── MainActivity.java      메인(상태·미터·시작/중지·오늘 요약·최근 날짜) + 원형 업데이트/설정 버튼·빨간 점(v0.2.2)
        │   │   ├── SettingsActivity.java  설정(녹음·저장 폴더·백업·업데이터·설정 JSON)
        │   │   ├── DayDetailActivity.java 날짜 상세(재생·공유·삭제·메모/북마크, ZIP)
        │   │   ├── BackupPolicy.java      ★ 백업 정책 모델 (순수 자바 — 직렬화·정규화)
        │   │   ├── UploadState.java       ★ upload_state.json 매니페스트 모델 (순수 자바)
        │   │   ├── BackupManager.java     백업 실행기(정책 확인·해시·업로드·자동 삭제·상태 저장)
        │   │   ├── BackupScheduler.java   JobScheduler 예약(수동/매일/6시간마다)
        │   │   ├── BackupJobService.java  예약 백업 JobService
        │   │   ├── HttpRaw.java           MKCOL용 최소 HTTP/1.1 소켓 클라이언트
        │   │   ├── WebDavTarget.java      WebDAV OPTIONS·MKCOL·PUT
        │   │   ├── HttpTarget.java        HTTP/웹훅 JSON·multipart POST
        │   │   ├── SemVer.java            ★ 시맨틱 버전 비교 (순수 자바)
        │   │   ├── Updater.java           GitHub Releases 확인·APK 다운로드·설치 화면
        │   │   └── SettingsJson.java      ★ 설정 JSON 내보내기/가져오기 — 비밀값 제외 (순수 자바)
        │   └── res/
        │       ├── layout/     activity_main · activity_settings · activity_day_detail · item_day · item_segment · widget_sylpha(2×1 위젯)
        │       ├── drawable/   카드·칩·버튼·알약 배지·아이콘 벡터 (런처: ic_launcher_background/foreground/monochrome · 상태 아이콘 ic_stat_wind · 상단 바 ic_refresh/ic_settings_gear/bg_circle_icon/bg_dot_red · 위젯 widget_bg_card/widget_bg_power_on/off/widget_dot_on/off/ic_widget_wind/ic_widget_power_on/off)
        │       ├── mipmap-anydpi-v26/ic_launcher.xml (적응형 아이콘 — 바람결 + 말소리 파형)
        │       ├── values/     colors · strings · styles
        │       └── xml/        file_paths(FileProvider — Sylpha/ · export/ · apk/) · sylpha_widget_info(위젯 2×1) · backup_rules · data_extraction_rules
        └── test/java/com/jeongwon/sylpha/
            ├── VadProcessorTest.java   ← VAD 7개
            ├── SemVerTest.java         ← 버전 비교 7개
            ├── BackupPolicyTest.java   ← 백업 정책 6개
            ├── UploadStateTest.java    ← 업로드 매니페스트 5개
            ├── SettingsJsonTest.java   ← 설정 JSON 비밀값 제외 5개
            ├── BootResumePolicyTest.java ← 재부팅 알림 규칙 5개
            ├── StatusTextTest.java     ← 위젯·알림 문구 포맷 10개
            ├── MicRoutePolicyTest.java ← 블루투스 마이크 라우팅 7개
            ├── StorageManagerPolicyTest.java ← SAF 저장 검증·파일명 변형 5개
            ├── RecorderStatusLiveTest.java ← 실시간 누적·자정 클램프·음수 방지 10개
            └── MicRouteMediaHoldTest.java ← 미디어 재생 중 내장 마이크 전환·디바운스 14개   (합계 81개)
```

의존성: `androidx.core:core:1.13.1`(FileProvider) · `androidx.documentfile:documentfile:1.0.1`(SAF) · 테스트용 `junit:junit:4.13.2` · `org.json:json:20240303`(테스트 전용).

---

## 빌드 방법

```bash
export JAVA_HOME=<JDK 17>  ANDROID_HOME=<Android SDK (platform 34 · build-tools 34.0.0)>
gradle testDebugUnitTest      # 단위 테스트 81개 (VAD·SemVer·BackupPolicy·UploadState·SettingsJson·BootResumePolicy·StatusText·MicRoutePolicy·MicRouteMediaHold·StorageManagerPolicy·RecorderStatusLive)
gradle lintDebug              # Lint — 오류 0
gradle assembleDebug          # → app/build/outputs/apk/debug/app-debug.apk
```

GitHub Actions(`.github/workflows/build.yml`)는 `main` push 시 `assembleDebug`로 APK를 만들어 `sylpha-debug-apk` 아티팩트로 올리고, 이어서 단위 테스트를 정보성으로 실행합니다.

---

## 알려진 한계와 주의

- **실기기(Z Fold7) 테스트 미완료** — v0.2.6의 미디어 재생 감지 스마트 전환(버즈·블루투스 이어폰에서 유튜브·음악 앱 재생 시 체감 음질·볼륨·2.5초 복귀), v0.2.5의 실시간 시간 누적·위젯 요약과 v0.2.4의 SAF 저장 버그 수정(복사 바이트 검증·MIME·이름 변형 대응), v0.2.3의 블루투스 마이크 자동 전환, v0.2.2의 위젯·조용한 알림은 코드·단위 테스트·린트·빌드까지만 검증했습니다. 첫 실기기 확인 항목은 위 체크리스트 12번(v0.2.6), 11번(v0.2.5), 10번(v0.2.4), 9번(v0.2.3), 8번(v0.2.2), 7번(재부팅 알림), 6번(v0.2.0 기능)입니다.
- **블루투스 마이크 음질(중요)** — 블루투스 이어폰 마이크를 쓰는 동안에는 OS가 이어폰을 통화(HFP/SCO) 경로로 묶으므로 **모노·통화 음질**로 전환됩니다(16 kHz 녹음에는 충분하지만 음악용 A2DP 음질은 아닙니다). 이어폰을 끊거나 설정에서 ‘블루투스 마이크 우선’을 끄면 내장 마이크로 녹음합니다.
- **블루투스 라우팅 기기 편차** — Android 12+는 `setCommunicationDevice()` + `AudioRecord.setPreferredDevice()`를 쓰지만 제조사·이어폰에 따라 SCO 연결에 1~2초가 걸리거나, 연결 직후 구간 앞부분이 내장 마이크로 잡힐 수 있습니다. 전환이 실패하거나 권한이 없으면 예외 없이 내장 마이크로 녹음합니다.
- **OS 마이크 표시** — Android 12+는 마이크를 쓰는 동안 상태 표시줄 오른쪽에 초록 점을 시스템이 직접 표시하며, 앱에서 숨길 수 없습니다. 왼쪽 아이콘·문구만 은은하게 바꾼 것입니다.
- **위젯 갱신 주기** — 위젯의 `전체 … · 음성 … · …KB`는 서비스가 실행 중일 때 알림 ticker(약 1.5초)가 문구 변화를 감지해 분 단위로 갱신하고(진행 중 말소리 구간 포함), 서비스가 꺼져 있으면(대기) 위젯을 누르거나 부팅·앱 상태가 바뀔 때 저장된 오늘 기록으로 다시 그립니다. 2×1 폭이 좁으면 글자 크기가 7sp까지 자동 축소됩니다. 위젯 용량은 실제 저장 완료 바이트만 표시합니다(진행 중 추정치 미포함 — 메인 화면 `저장 용량`의 `( +약 … )` 참고).
- **Google Drive는 스텁** — OAuth Client ID/Folder ID 입력 UI와 정책 자리만 있고 실제 OAuth 인증·업로드는 구현되지 않았습니다. 백업 실행 시 전송하지 않고 건너뜀 메모만 남깁니다.
- **재부팅 후 녹음 재개** — Android 14+ 정책상 부팅 직후 마이크 포그라운드 서비스를 자동 시작할 수 없어, 부팅 완료 수신 시에는 **알림만** 띄웁니다(사용자가 한 번 탭해야 녹음이 재개됨). 삼성의 강제 절전 대상으로 지정되거나 앱을 “강제 종료”한 경우에는 부팅 브로드캐스트가 오지 않아 알림이 뜨지 않을 수 있습니다. 알림 권한(`POST_NOTIFICATIONS`)이 꺼져 있어도 알림이 표시되지 않습니다.
- **예약 백업과 재부팅** — 예약 백업의 `JobScheduler`는 여전히 `setPersisted(false)`라 재부팅 후에는 Sylpha 앱을 한 번 열면 MainActivity가 예약을 다시 잡습니다. (v0.2.1의 `RECEIVE_BOOT_COMPLETED`는 재부팅 알림 전용입니다.)
- **WebDAV 구현 범위** — 단일 PUT 업로드(201/204), MKCOL 폴더 생성, OPTIONS/HEAD 테스트만 지원합니다. 리다이렉트는 따라가지 않으므로 최종 URL(대개 `https://…/`)을 입력하세요. 프록시는 시스템 설정을 쓰지 않습니다.
- **HTTP 대상** — 메타데이터는 JSON 본문의 `content` 필드(UTF-8 텍스트), 오디오는 multipart입니다. 2xx면 성공으로 봅니다.
- **업데이트** — GitHub Releases API 형식만 해석합니다. 릴리스에 `.apk` 자산이 있어야 하고, 현재 설치본과 같은 서명이어야 덮어쓰기 설치됩니다(디버그 키로 빌드한 APK끼리).
- **자동 확인 24시간 간격** — 앱을 열 때만 확인합니다(백그라운드 주기 확인 없음).
- **SAF 모드 성능** — DocumentFile 탐색·재작성 때문에 날짜 폴더에 파일이 아주 많으면 저장이 느려질 수 있습니다. 기본 저장소가 가장 빠릅니다.
- **통화 중에는 녹음되지 않습니다**(OS·통화 앱이 마이크 독점). 통화 종료 후 최대 약 2.5초 내 자동 재개.
- **Opus 인코더가 없는 기기**는 AAC-LC(`.m4a`)로 자동 대체됩니다.
- **자정을 넘는 한 구간**은 시작 시각이 속한 날짜 폴더에 저장됩니다.
- **자동 정리·자동 오디오 삭제는 기본 꺼짐** — 사용자가 켜야 동작하며 오늘 날짜 폴더는 절대 삭제하지 않습니다.
- 이 앱은 **디버그 서명 APK**입니다(사이드로드용).
