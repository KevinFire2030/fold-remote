# Fold Remote 1.4

Galaxy S24 Ultra에서 집에 있는 Galaxy Z Fold7의 화면을 보고 터치하는 개인용 원격 제어 앱입니다. 폴드7은 Windows PC에 USB로 연결합니다. S24에서는 Tailscale을 켠 뒤 브라우저 또는 Android 앱으로 접속합니다. [1.4 소스 ZIP 다운로드](https://github.com/KevinFire2030/fold-remote/releases/download/v1.4/fold-remote-1.4-source.zip)

```text
S24 웹브라우저 / Android WebView
    └─ Tailscale HTTPS·WebSocket (9443)
         └─ Windows PC의 Node.js 중계 서버 (127.0.0.1:8765)
              └─ USB ADB·scrcpy ─ Galaxy Z Fold7
```

## 구현한 기능

| 기능 | 동작 |
| --- | --- |
| 화면·터치 | 폴드7 화면을 실시간으로 표시합니다. 터치·드래그·스와이프와 뒤로·홈·최근 앱·깨우기를 지원합니다. |
| 전체 화면 | 전체 화면 버튼을 누르면 폴드7 화면만 표시합니다. S24의 시스템 뒤로 가기 또는 PC의 Esc로 Fold Remote의 전체 화면을 닫습니다. |
| 유튜브 회전 | 폴드7에서 가로 영상을 전체 화면으로 열면 중계 영상 크기, 터치 좌표, S24 앱 방향이 함께 바뀝니다. 가로로 들었던 S24를 세로로 돌리거나 영상에서 아래로 스와이프하면 유튜브 전체 화면이 종료되고 원격 연결은 유지됩니다. |
| 미디어 소리 | 폴드7의 재생음을 48 kHz 스테레오로 전달합니다. S24의 미디어 음량과 앱의 소리 버튼으로 조절합니다. |
| 접속 키 | 서버가 처음 실행될 때 키를 생성합니다. 접속에 성공한 브라우저나 WebView는 다음 방문 때 키를 자동 입력합니다. |

중계 서버는 scrcpy의 H.264 영상을 FFmpeg로 JPEG 프레임으로 변환합니다. 캡처 설정은 긴 변 최대 1600픽셀, 최대 30fps입니다. 회전으로 인코더 설정이 바뀌면 영상 변환기만 교체해 음성과 제어 연결을 유지합니다. 실제 화질과 지연은 네트워크 및 PC 부하에 따라 달라집니다.

## Windows 중계 서버 실행

1. PC에 Node.js와 npm, [scrcpy 3.3.4 Windows 배포판](https://github.com/Genymobile/scrcpy/releases/tag/v3.3.4), [FFmpeg](https://ffmpeg.org/download.html), Tailscale을 준비합니다. 중계 코드는 scrcpy **3.3.4**의 프로토콜을 사용합니다. Windows 배포판의 `adb.exe`와 `scrcpy-server`를 같은 폴더에 둡니다.
2. 개발자 옵션에서 USB 디버깅을 켠 폴드7을 PC에 연결하고, 폴드7에서 이 PC를 승인합니다. PowerShell에서 `C:\scrcpy\adb.exe devices -l`을 실행해 폴드7의 상태가 `device`인지 확인합니다.
3. ZIP을 푼 폴더 또는 저장소 루트에서 다음 명령을 실행합니다.

```powershell
Copy-Item .\fold-remote.example.json .\fold-remote.local.json
notepad .\fold-remote.local.json
```

| 설정 | 넣을 값 |
| --- | --- |
| `targetSerial` | `adb devices -l`에 표시된 **원격 제어 대상 폴드7**의 일련번호 |
| `relayHost` | 중계 PC의 Tailscale 전체 DNS 이름. `https://`, 포트, 경로를 제외한 호스트 이름 |
| `scrcpyDir` | scrcpy 3.3.4를 압축 해제한 폴더 |
| `ffmpegPath` | FFmpeg 실행 파일의 경로. PATH에 있으면 `ffmpeg.exe` |
| `viewerSerial` | PC에 **S24 화면도** 띄울 때 사용하는 S24의 USB 일련번호 |

4. 의존성을 설치하고 서버를 실행합니다. 검증에 사용한 Node.js 버전은 24입니다.

```powershell
npm ci
.\start.ps1
```

5. PC와 S24를 같은 Tailscale 네트워크에 연결합니다. PC의 별도 PowerShell에서 아래 명령을 실행하고 `9443`이 `tailnet only`로 표시되는지 확인합니다. [Tailscale Serve 안내](https://tailscale.com/kb/1242/tailscale-serve)

```powershell
tailscale serve --bg --https=9443 http://127.0.0.1:8765
tailscale serve status
```

6. S24에서 `https://<relayHost>:9443/`을 열고 서버 창에 표시된 키를 입력합니다. 원격 사용 중에는 중계 서버, USB 연결, Tailscale이 켜져 있어야 합니다.

## Android APK 빌드와 설치

릴리스 ZIP에는 Android 앱의 전체 소스가 포함됩니다. 위에서 설정한 `relayHost`가 APK의 접속 주소로 들어갑니다. PC에 JDK 17, Gradle 8.7, Android SDK Platform 34 및 Build Tools 34.0.0을 준비하고 `ANDROID_HOME`을 SDK 경로로 설정합니다.

```powershell
Set-Location android
gradle assembleDebug
```

생성 파일은 저장소 루트 기준 `android/app/build/outputs/apk/debug/app-debug.apk`입니다. 빌드 후 S24 브라우저로 중계 서버의 로그인 화면을 열고 **Android 앱 다운로드**를 누르거나, 해당 APK를 S24에 직접 설치합니다. 최소 지원 버전은 Android 8.0(API 26)입니다. 다른 PC 주소로 빌드하려면 Gradle 속성 `-PfoldRemoteHost=<호스트 이름>`으로 덮어쓸 수 있습니다.

## 사용 중 확인할 점

- **S24에서 소리가 작거나 안 들릴 때** 앱의 소리 버튼과 S24 미디어 음량을 확인합니다. PC에서도 S24의 scrcpy 창을 띄우려면 저장소 루트에서 `.\mirror-s24.ps1`을 실행합니다. 이 스크립트는 PC에 S24 화면만 보내고 소리는 S24에서 재생하게 합니다.
- **접속 키를 바꿀 때** 서버를 종료한 뒤 로컬 `access-key.txt`를 새로 생성하도록 파일을 치우고 서버를 다시 시작합니다. 브라우저나 앱에 기억된 키는 해당 사이트 데이터 또는 앱 데이터를 지우면 삭제됩니다.
- **화면 및 입력 범위** 단일 포인터 입력을 지원합니다. 잠금 해제는 폴드7의 기존 인증 절차를 사용하며, 보안 화면은 검게 표시될 수 있습니다.

## 소스 위치

| 경로 | 역할 |
| --- | --- |
| `server.js`, `relay-config.js`, `start.ps1` | 서버 설정, 접속 키, 웹 파일·APK 배포와 입력 API |
| `scrcpy-stream.js`, `scrcpy-media.js` | USB 중계 세션, 영상 변환, 음성 패킷, 회전 시 터치 처리 |
| `public/` | 웹 화면, 실시간 재생, 전체 화면과 제스처 |
| `android/app/src/main/` | WebView 앱, 전체 화면 표시와 S24 회전 감지 |
| `mirror-s24.ps1` | PC에서 S24 화면을 확인하는 실행 스크립트 |

1.4는 USB로 연결된 S24 Ultra와 Z Fold7에서 확인했습니다. 유튜브 전체 화면 진입 후 두 기기가 가로로 전환됐고, 아래 스와이프 및 S24의 Android 회전 명령으로 세로 복귀를 확인했습니다. 회전 중에도 같은 연결에서 영상과 음성이 전달됐으며 S24 미디어 출력에서 스테레오 신호를 측정했습니다.
