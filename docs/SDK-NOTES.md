# SDK·프로토콜 조사 노트 (M02S / HeyCyan)

조사일 2026-12-12. 대상 저장소 `FerSaiyan/Alternative-HeyCyan-App-and-SDK`(`android/` 폴더)와
행님 S20+ 의 버그리포트(`downloads/btsnoop/FS/data/log/bt/btsnoop_hci.log`)를 직접 확인한 결과입니다.

## 1. 저장소·SDK 기본 정보

| 항목 | 값 | 확인 방법 |
| --- | --- | --- |
| 벤더 SDK 파일 | `android/CyanBridge/app/libs/glasses_sdk_20250723_v01.aar` (389KB) | 저장소 `android/README.md` |
| AAR 패키지 | `com.glasses.sdk`, 실제 코드는 `com.oudmon.ble.**` + `com.oudmon.qc_utils.**` | `AndroidManifest.xml`, `classes.jar` |
| AAR minSdk / targetSdk | **23 / 34** | AAR `AndroidManifest.xml` |
| 클래스 수 / 네이티브 라이브러리 | 368개 / **0개** (순수 자바) | `classes.jar` 목록 |
| 네트워크·인증 코드 | **없음** (클래스 안 URL 문자열 0개) | `classes.jar` 문자열 스캔 |
| 제조사 | Shenzhen QC.wireless (문서 표지), SDK 내부는 Oudmon/JieLi 계열 | `Android_SDK_Development_Guide_CN.pdf` |

> 즉 **SDK 는 "연결·명령 전달"까지만** 하고, 촬영을 허가하는 인증은 앱(정확히는 벤더 서버)이 담당합니다.

## 2. SDK 핵심 API (javap 로 뽑은 실제 시그니처)

### 검색·연결
```java
BleScannerHelper.getInstance().scanDevice(Context, UUID, ScanWrapperCallback)  // onLeScan/onParsedData
BleScannerHelper.getInstance().scanTheDevice(Context, String mac, OnTheScanResult)
BleScannerHelper.getInstance().stopScan(Context)

BleOperateManager.getInstance(Application)
BleOperateManager.getInstance().init()                     // Application.onCreate 에서
BleOperateManager.getInstance().connectDirectly(String mac)
BleOperateManager.getInstance().connectWithScan(String mac)
BleOperateManager.getInstance().unBindDevice() / disconnect() / isConnected
BleOperateManager.getInstance().classicBluetoothStartScan() / createBondBluetoothJieLi(BluetoothDevice)
```
초기화 순서(샘플 `MyApplication`): `BleBaseControl.setmContext` → `LargeDataHandler.getInstance()` →
`BleOperateManager.getInstance(app)` → `setApplication` → `init()`.

### 명령·응답
```java
LargeDataHandler.getInstance().glassesControl(byte[] payload,
        ILargeDataResponse<GlassModelControlResponse> cb)   // 모든 명령은 cmd 0x41 로 나간다
LargeDataHandler.getInstance().getPictureThumbnails(ILargeDataImageResponse cb)  // parseData(int, boolean, byte[])
LargeDataHandler.getInstance().syncBattery() / addBatteryCallBack(tag, cb)
LargeDataHandler.getInstance().syncDeviceInfo(cb)        // fw/hw/wifi 펌웨어 버전
LargeDataHandler.getInstance().syncTime(cb)
LargeDataHandler.getInstance().getVolumeControl(cb) / setVolumeControl(...) 
LargeDataHandler.getInstance().addOutDeviceListener(int type, ILargeDataResponse) // 상태 notify
```
응답 객체 `GlassModelControlResponse`: `dataType`, `errorCode`, `workTypeIng`(1/6 사진, 2 녹화, 4 전송, 5 OTA, 7 AI대화, 8 녹음),
`imageCount/videoCount/recordCount`, `p2pIp`.

### 상태 notify (`GlassesDeviceNotifyRsp.loadData`, `loadData[6]` 값)
| 값 | 의미 | 뒤따르는 바이트 |
| --- | --- | --- |
| 0x02 | 앞 버튼 AI 촬영 | `[9]==0x02` 이면 AI 사진 업로드 시작 |
| 0x03 | 안경 마이크 발화 시작 | `[7]==1` |
| 0x04 | OTA 진행 | `[7]` 다운로드, `[8]` soc, `[9]` nor |
| 0x05 | 배터리 | `[7]` %, `[8]` 충전중 |
| 0x08 | Wi-Fi IP | `[7..10]` IPv4 (전송 모드 진입 후) |
| 0x09 | P2P 오류 | `[7]==0xFF` 는 흔한 잡음 |
| 0x0C | 일시정지 | `[7]==1` |
| 0x0D | 앱 바인드 해제 | `[7]==1` |
| 0x0E | 저장공간 부족 | — |
| 0x12 | 볼륨 | 음악/통화/시스템 min·max·현재 |

### 촬영·전송 명령 (payload, `glassesControl` 로 전송)
| 기능 | payload |
| --- | --- |
| 사진 촬영 | `02 01 01` |
| 영상 시작/정지 | `02 01 02` / `02 01 03` |
| **전송 모드 진입(Wi-Fi IP 요청)** | `02 01 04` |
| AI 사진 + 썸네일 품질(0~6) | `02 01 06 q q 02` |
| 녹음 시작/정지 | `02 01 08` / `02 01 0C` |
| 미동기 미디어 개수 | `02 04` |
| P2P 리셋 | `02 01 0F` |

## 3. 와이어 프로토콜 (0xBC 프레임)

```
BC | opcode(1) | len(2, LE) | CRC16-MODBUS(payload)(2, LE) | payload
payload 없음 → len 00 00, CRC 자리 FF FF
```
| opcode | 이름 | 비고 |
| --- | --- | --- |
| 0x40 | 시계 맞춤 | 9바이트 BCD 레코드 |
| 0x41 | 카메라/전송 | **게이트 대상** |
| 0x45 | AI 인식 | **게이트 대상** |
| 0x47 | 능력 조회 | 응답 payload[8] = 인증 요구 비트 |
| 0x71 | 바인드 | mode 3 상태 / 2 바인드(앞버튼 20초) / 4 해제 |
| 0x72 | 서버 티켓 제시 | 244바이트 RSA 티켓 |
| 0x59 / 0x07 | 사진 데이터 | 40바이트 청크(BLE notify) + 이미지 본문 |
| 0x73 | 전송 흐름 제어/ACK | — |

## 4. 행님 기기 실측 — 인증 게이트가 있다

`btsnoop_hci.log`(2026-12-12 19:00 버그리포트)에서 안경 ACL handle 64, notify `0x0090`, write `0x008E` 로 오간 프레임:

| 순서 | 방향 | 프레임 | 해석 |
| --- | --- | --- | --- |
| 1 | → | `bc 40 10 00 …` | 시계 맞춤 |
| 2 | → | `bc 47 02 00 … 01 00` | 능력 조회 |
| 3 | ← | `bc 47 10 00 … 01 09 01 00 80 00 00 00 **d0** 00…` | **payload[8]=0xD0** → 기기인증(0x40)+바인드(0x10) 필요 |
| 4 | → | `bc 72 0c 01 …` (244B) | 서버 서명 티켓 |
| 5 | ← | `bc 72 02 00 … 02 01` | 티켓 승인 |
| 6 | → | `bc 71 14 00 … 03 12 "17969132929027715"` | 바인드 상태 조회(컨트롤러 id) |
| 7 | ← | `bc 71 02 00 … 03 01` | 이 기기에 등록된 컨트롤러(연결됨) |
| 8 | → | `bc 41 … 02 01 04 01` / `bc 45 … 04 01` | 그 뒤에야 촬영·AI 명령 통과 |
| 9 | ← | `0x59` 40바이트 × 다수 + `0x07` 약 21KB | 사진이 **BLE 로** 내려옴(LZO 압축 — SDK 에 `org.jvcompress.lzo` 포함) |

CyanBridge 소스 주석도 같은 사실을 명시합니다.
- "M02S/A02S post-auth units report 0xD0", "Current units that report device-auth required **ignore** legacy symmetric handshake",
  미프로비저닝 앱은 `ACTIVATION_UNAVAILABLE`.
- 서버 인증 값(`baseUrl`/`appId`/`accountToken`)은 **빌드 시 주입**(`local.properties`/CI secret)이라 공개 저장소에 없음.

### 결론
- 서드파티 앱이 새로 만들어도 **BLE 연결·배터리·버전·시계·볼륨** 은 된다.
- **사진 촬영(0x41)·AI 인식(0x45)·전송 모드(0x41 04)** 는 서명 티켓 없이는 `03`(거절) 으로 막힌다.
- 티켓을 만들려면 HeyCyan 이 앱을 프로비저닝해야 한다(CyanBridge 가 그렇게 받은 것). 우리 손으로는 불가능하며,
  기존 앱의 자격증명을 빌려 쓰는 것은 하지 않는다.
- 그래서 이 앱은 **컴패니언 구조**를 택했다: 촬영·저장은 공식 안경 앱, AI·음성은 이 앱.

## 5. Wi-Fi 사진 동기화(전체 해상도)가 필요해질 때

`android/AGENTS.md` 에 정리된 벤더 앱의 경로(참고용, 우리 앱은 아직 쓰지 않음):

1. `glassesControl(02 01 04)` 로 전송 모드 진입 → notify `0x08` 에서 안경 IP 획득
2. Wi-Fi P2P(WPS PBC) 연결, **삼성 기기는 `bindProcessToNetwork()` 필수**
3. `http://<안경IP>/files/media.config` → 파일 목록, `http://<안경IP>/files/<name>` → 본문
4. 평문 HTTP 이므로 `network_security_config.xml` 에서 cleartext 허용(이 프로젝트에 이미 넣어 둠)
5. Android 13+ 는 `NEARBY_WIFI_DEVICES` 필요, 구형은 위치 권한

## 6. Android 13(API 33) 권한 정리

| 용도 | 권한 |
| --- | --- |
| BLE 검색/연결 | `BLUETOOTH_SCAN`(neverForLocation), `BLUETOOTH_CONNECT` |
| 구형 호환(≤30) | `BLUETOOTH`, `BLUETOOTH_ADMIN`, `ACCESS_FINE_LOCATION` |
| Wi-Fi P2P/안경 HTTP | `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `NEARBY_WIFI_DEVICES` |
| 안경 앱이 저장한 사진 | `READ_MEDIA_IMAGES`(33+), `READ_EXTERNAL_STORAGE`(≤32) |
| 음성 질문 | `RECORD_AUDIO` |
| 상시 감시 | `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `POST_NOTIFICATIONS` |

## 7. 빌드 환경

- 이 작업 환경에는 원래 `java`/`gradle`/`android-sdk` 가 **없었습니다**(2026-12-12 확인).
- 검증을 위해 임시로 Temurin JDK 17 + Gradle 8.9 + Android SDK(platform 34, build-tools 34.0.0)를 받아
  `./gradlew :app:testDebugUnitTest :app:assembleDebug` 를 **캐시 없는 새 환경**에서 실행 → 성공(1분 7초, APK 14.6MB).
- 따라서 GitHub Actions(ubuntu-latest, JDK 17)에서도 같은 결과가 나옵니다. 워크플로우는 `docs/ARCHITECTURE.md` 4절 참고.
