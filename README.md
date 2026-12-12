# M02S 피클 (m02s-pickle-glasses)

갤럭시 S20+(Android 13)에 설치해 **M02S 스마트 안경 + 구글 Gemini** 를 한 몸처럼 쓰는 컴패니언 앱입니다.
안경용 공식 앱(HeyCyan)은 촬영·전송만 맡고, "사진을 이해하고 한국어로 말해 주는 일"은 이 앱이 합니다.
Gemini는 **행님 본인 API 키**로 직접 호출하므로 CyanBridge 같은 하루 25분 제한이나 구독이 없습니다.

| 기능 | 어떻게 동작하나 |
| --- | --- |
| ① 사진 자동 분석 | 안경 앱이 폰에 저장한 새 사진을 `MediaStore` 로 감지(포그라운드 서비스) → Gemini Vision → `TextToSpeech` 로 안경 스피커 출력 |
| ② 말로 묻기 | 앱의 큰 원터치 버튼 / 알림의 "말로 묻기" → 안경 마이크(블루투스 SCO + `SpeechRecognizer`) → Gemini → 안경 스피커 |
| ③ 모드 전환 | **오사카 번역**(메뉴판·간판·약국 설명을 요약·가격·추천까지) ↔ **일상 비서**(피클 말투) |
| ④ 설정·기록 | API 키(EncryptedSharedPreferences), 모델 이름, 인식 언어, 최근 분석 기록 20건 |

> 왜 카메라를 앱이 직접 못 누르는지는 [docs/SDK-NOTES.md](docs/SDK-NOTES.md) 에 실측 로그와 함께 정리했습니다.
> 요약: 행님 M02S는 벤더 서명 티켓이 있어야 촬영 명령(`0x41`)이 통과하는 "게이트 기기"입니다.
> 그래서 촬영은 공식 안경 앱에 맡기고, 이 앱은 **사진이 저장되는 순간**을 잡아 AI·음성을 담당합니다.

## 빌드

### GitHub Actions (PC 없이, 권장)
1. 이 폴더를 그대로 GitHub 저장소에 올립니다(공개 저장소면 Actions 무료).
2. `Actions` 탭 → **Build APK** → `Run workflow` (또는 `main` 에 push).
3. 끝나면 실행 결과 하단 **Artifacts** 에서 `m02s-pickle-debug-apk` 를 받습니다. 안에 `app-debug.apk`.

워크플로우: `.github/workflows/build-apk.yml` (JDK 17 → `chmod +x gradlew` → 단위 테스트 → `assembleDebug` → 아티팩트 업로드).
로컬에서 캐시 없이 같은 순서로 돌려 **빌드 성공(1분 7초)** 까지 확인했습니다.

### 로컬
필요: JDK 17, Android SDK(platform 34, build-tools 34.0.0). `ANDROID_HOME` 만 잡으면 `local.properties` 없이도 됩니다.

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./gradlew :app:assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest      # 0xBC 프로토콜 단위 테스트 9개
```

### 폰에 설치
- USB: `adb install -r app/build/outputs/apk/debug/app-debug.apk`
- 또는 APK 파일을 폰으로 옮겨 "출처를 알 수 없는 앱 설치" 허용 후 탭.

## 처음 한 번만 하는 설정
1. **안경 앱(HeyCyan)** 을 S20+ 에 설치하고 안경을 연결한 뒤,
   앨범 → 톱니바퀴 → **휴대폰에 자동 저장** 을 켭니다. (이 앱은 그 폴더의 새 사진을 봅니다)
2. [Google AI Studio](https://aistudio.google.com/apikey) 에서 API 키를 만들어 이 앱에 붙여 넣고 **저장**.
3. 안경을 폰 블루투스에 연결(오디오는 A2DP/HFP로 자동).
4. 권한 허용: 블루투스, 알림, 사진 읽기, 마이크.
5. **자동 감지 켜기** → 끝. 이제 안경 앞 버튼으로 사진을 찍으면 3~6초 뒤 안경에서 답이 들립니다.

## 폴더 구조

```
app/src/main/java/com/pickle/m02s/
  App.kt                     벤더 SDK 초기화(진단용)
  core/HeyCyanProtocol.kt    0xBC 프레임·CRC16·능력/게이트 해석 (순수 코틀린)
  core/Settings.kt           EncryptedSharedPreferences 설정 + 최근 기록
  capture/PhotoInbox.kt      MediaStore 감시 → JPEG 축소(1280px)
  ai/GeminiClient.kt         generateContent REST (사진/글)
  voice/VoiceQuestion.kt     SpeechRecognizer + 블루투스 SCO
  audio/GlassesSpeaker.kt    TextToSpeech → 안경 스피커
  pipeline/AnswerPipeline.kt 사진·질문 → Gemini → 음성 → 기록
  service/AnswerService.kt   포그라운드 서비스(사진 감시) + 알림 버튼
  ui/MainActivity.kt         설정·원터치 버튼·기록
app/src/test/...             HeyCyanProtocolTest (9개)
app/libs/glasses_sdk_20250723_v01.aar   벤더 SDK
docs/SDK-NOTES.md            SDK·프로토콜·게이트 조사 결과(근거 포함)
docs/ARCHITECTURE.md         앱 구조와 흐름
.github/workflows/build-apk.yml
```

## 아직 실기기에서 확인해야 하는 것
- 안경 앱이 저장한 사진의 **실제 폴더 이름**(기본 필터: `heycyan`, `cyanbridge`, `m02s`, `dcim/glasses`).
  `PhotoInbox.isGlassesFolder()` 한 줄만 고치면 됩니다.
- 안경 스피커 출력 경로(A2DP 자동 / 통화 중 SCO)와 첫 소리까지의 지연.
- `gemini-2.5-flash` 가 행님 키·지역에서 그대로 동작하는지(안 되면 설정에서 모델 이름만 교체).
- 배터리: 포그라운드 서비스 상시 실행 시 S20+ 소모(여행 중 하루 버티는지).

## 출처
- 벤더 SDK/샘플: [FerSaiyan/Alternative-HeyCyan-App-and-SDK](https://github.com/FerSaiyan/Alternative-HeyCyan-App-and-SDK) (Apache-2.0, `android/` 폴더)
- 이 앱은 그 저장소의 코드를 복사하지 않고 **공개된 프로토콜·SDK 사용법만 참고**해 새로 작성했습니다.
