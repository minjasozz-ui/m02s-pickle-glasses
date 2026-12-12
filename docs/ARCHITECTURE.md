# 앱 구조와 흐름

## 1. 한 장 그림

```
┌─────────────── 갤럭시 S20+ (Android 13) ───────────────┐
│                                                        │
│  [HeyCyan 앱]  ── BLE/전송 ──►  M02S 안경               │
│      │ (촬영·저장, 벤더 인증 티켓 보유)                  │
│      ▼                                                 │
│  MediaStore(DCIM/…/HeyCyan)                            │
│      │ ContentObserver                                 │
│      ▼                                                 │
│  [AnswerService] ──► [PhotoInbox] ──► [AnswerPipeline] │
│                                          │       │     │
│                            [GeminiClient]│       │[GlassesSpeaker]
│                             (REST, 내 키) │       │  (TTS)
│                                          ▼       ▼     │
│                                     Gemini API   안경 스피커(A2DP)
│                                                        │
│  [MainActivity] 큰 버튼 ──► [VoiceQuestion] ──► 안경 마이크(SCO) │
└────────────────────────────────────────────────────────┘
```

핵심은 **촬영을 이 앱이 하지 않는다**는 점입니다(이유: `SDK-NOTES.md` 4절). 안경 앞 버튼 → 공식 앱이
사진을 저장 → 이 앱이 그 순간을 잡아 AI·음성을 담당합니다. 사용자 입장에서는 "버튼 누르고 몇 초 뒤
안경에서 답이 들린다"로 동일하고, 대신 25분 제한·구독이 없습니다.

## 2. 세 가지 흐름

### ① 사진 자동 분석 (주 경로)
1. `AnswerService` 가 `MediaStore.Images` 에 `ContentObserver` 등록(포그라운드 서비스, `dataSync`).
2. 변경 알림 → `PhotoInbox.scan()` 이 `_ID > 마지막ID` 이고 폴더가 안경 앱(`heycyan`/`cyanbridge`/`m02s`)인 최대 3장 조회.
3. 긴 변 1280px·JPEG 85% 로 줄여(전송량↓) `AnswerPipeline.answerPhoto()`.
4. `GeminiClient.ask(jpeg, mode.prompt)` → `generateContent` (모델 기본 `gemini-2.5-flash`).
5. `GlassesSpeaker.speak(답)` → 안경 스피커. 답변·소요시간은 `Settings` 기록(최근 20건).
6. 실패(키 없음/한도/네트워크)는 기록에 `⚠` 로 남기고 짧은 안내를 읽어 줍니다. 서비스는 죽지 않습니다.

측정 지점: 사진 감지 시각 → 첫 소리까지. 아이폰 단축어 조합이 8~9초였고, 목표는 **3~6초**입니다.

### ② 말로 묻기
1. 큰 버튼(또는 알림의 "말로 묻기") → `MainActivity` 가 열리며 곧바로 `VoiceQuestion.start()`.
   - 백그라운드에서 마이크를 여는 것은 Android 13+ 에서 막히므로, 사용자가 누른 알림이 화면을 띄우고
     그 화면에서 마이크를 여는 방식이 가장 확실합니다(정책 위반 없음).
2. `AudioManager.startBluetoothSco()` + `MODE_IN_COMMUNICATION` → `SpeechRecognizer` 가 **안경 마이크** 입력 사용.
3. 인식 결과 → `AnswerPipeline.answerQuestion()` → Gemini(텍스트) → TTS → 안경.
4. "연속 대화" 가 켜져 있으면 답을 읽은 뒤 다시 듣기 시작.

인식 언어는 `ko-KR`/`ja-JP`/`en-US` 중 선택(오사카에서 일본어 발화를 그대로 받아쓸 때 `ja-JP`).

### ③ 모드
| 모드 | 프롬프트 요지 |
| --- | --- |
| 오사카 번역 | ①한 줄 요약 ②핵심 항목 "일본어-한국어"+가격 ③무난한 추천 1~2개 ④점원에게 할 한 문장 |
| 일상 비서 | 피클 말투로 3~5문장, 물건·문서·풍경에 맞춘 바로 쓸 정보 |

프롬프트는 `Settings.Mode` 에 모여 있어 앱을 다시 빌드하지 않고도 문구만 바꿔 재빌드하면 됩니다.

## 3. 설계 판단

| 결정 | 이유 |
| --- | --- |
| 벤더 SDK 는 초기화만, 촬영엔 미사용 | 게이트(티켓) 없이는 `0x41` 이 거절됨. SDK 의 BLE 링크를 잡으면 오히려 안경 앱이 끊겨 촬영이 안 됨 |
| `MediaStore` 감시 | 안경 앱의 저장 경로를 알 필요 없이 "새 사진"만 보면 됨. 권한도 `READ_MEDIA_IMAGES` 하나 |
| `HttpURLConnection` + `org.json` | 외부 의존성 0 → 빌드가 가볍고 CI 실패 지점이 적음 |
| EncryptedSharedPreferences | API 키는 기기 밖으로 나가면 안 됨. Keystore 불가 시 평문으로 조용히 폴백 |
| 포그라운드 서비스(`dataSync`) | 화면이 꺼져도 사진을 잡아야 함. Android 14 시간 제한은 사진이 올 때만 일하므로 영향 적음 |
| 순수 코틀린 프로토콜 모듈 | 0xBC/CRC16/게이트 해석을 JVM 단위 테스트로 고정(9개). 나중에 BLE 직접 제어로 확장할 때 그대로 재사용 |

### 확장 지점 (게이트가 열리면)
- HeyCyan 이 앱을 프로비저닝하거나, 기기가 게이트 없는 모델이면 `HeyCyanProtocol` 의 프레임을 그대로 써서
  `VendorCapture` 를 추가하면 됩니다: `glassesControl(photo)` → `getPictureThumbnails` → 같은 `AnswerPipeline`.
- 전체 해상도가 필요하면 `SDK-NOTES.md` 5절의 Wi-Fi 동기화 경로(`media.config` HTTP)를 붙입니다.

## 4. GitHub Actions

`.github/workflows/build-apk.yml`

| 단계 | 내용 |
| --- | --- |
| `actions/checkout@v4` | 저장소 체크아웃 |
| `actions/setup-java@v4` | Temurin **17** |
| `gradle/actions/setup-gradle@v4` | Gradle 캐시 |
| SDK 보강 | 러너에 `platforms;android-34`, `build-tools;34.0.0` 없으면 설치(라이선스 자동 동의) |
| 테스트 | `./gradlew :app:testDebugUnitTest` |
| 빌드 | `./gradlew :app:assembleDebug` |
| 업로드 | `actions/upload-artifact@v4` → `m02s-pickle-debug-apk` (APK 없으면 실패 처리) |

`local.properties` 는 커밋하지 않습니다(러너의 `ANDROID_HOME` 사용). `gradlew` 실행 권한은 워크플로우에서 부여합니다.

## 5. 실기기 점검표

- [ ] 안경 앱 자동 저장 폴더 이름 확인 → `PhotoInbox.isGlassesFolder()`
- [ ] 사진 1장 → 답변까지 걸린 시간(로그 `AnswerPipeline`, 화면 소요시간)
- [ ] 안경 스피커로 소리 나는지(A2DP), 통화 중에도 나는지(SCO)
- [ ] 마이크: 안경으로 말할 때 폰 마이크가 아니라 안경 마이크를 쓰는지
- [ ] `gemini-2.5-flash` 동작(400/429 발생 시 모델명·키 점검)
- [ ] 하루 사용 후 배터리 소모
- [ ] 화면 꺼짐/앱 종료 상태에서 사진 감지가 유지되는지(배터리 최적화 예외 필요할 수 있음)
