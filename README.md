# Fold Remote 2.1

같은 APK를 두 Android 폰에 설치하고 어느 쪽에서든 상대 폰의 화면을 보고 터치할 수 있습니다. 공유할 폰이 화면과 재생음을 보내고, 조작하는 폰이 Tailscale IPv4 주소의 TCP 9425 포트로 직접 접속합니다. PC와 USB는 개발 중 설치나 검사에만 사용합니다. 기기 간 인터넷 경로에 따라 Tailscale이 자체 DERP를 사용할 수 있습니다. [Tailscale 연결 유형](https://tailscale.com/docs/reference/connection-types)

**v2.1 다운로드** · [Android APK](https://github.com/KevinFire2030/fold-remote/releases/download/v2.1/fold-remote-2.1.apk) · [소스 ZIP](https://github.com/KevinFire2030/fold-remote/releases/download/v2.1/fold-remote-2.1-source.zip) · [S24 개선 전후 HTML 보고서](https://github.com/KevinFire2030/fold-remote/releases/download/v2.1/claude-s24-v2.0-v2.1-39-apps.html) · [릴리즈 노트](https://github.com/KevinFire2030/fold-remote/releases/tag/v2.1)

두 폰에서 APK를 다운로드해 열고 Android 설치 안내를 따릅니다. 배포 파일은 실기기에서 검증한 디버그 서명 APK입니다. 같은 서명의 이전 버전은 업데이트로 설치할 수 있습니다. 화면 공유는 Android 8.0 이상, 재생음 공유는 Android 10 이상에서 지원합니다.

## v2.1 · 폰에서 허용한 앱 실행과 전경 확인

Fold Remote에서 **MCP 앱 허용**을 열고 실행을 허용할 앱을 선택한 뒤 **선택 저장**을 누릅니다. AI 공유 중 등록된 PC가 `phone_request_app_access`로 패키지 목록을 보내면 같은 위치에 **앱 요청 N개**가 표시됩니다. 폰에서 요청을 검토하고 선택을 저장하면 적용됩니다. 같은 화면에서 선택을 풀어 권한을 회수할 수 있습니다.

PC에서 `phone_allowed_apps`로 허용 목록을 읽고 `phone_open({"app":"<패키지 식별자>"})`으로 실행합니다. 응답의 `launchRequested`는 Android가 실행 요청을 받았는지 나타냅니다. `foregroundVerified`는 포커스를 가진 앱 창의 패키지가 요청한 패키지와 600ms 이상 연속으로 일치할 때 참이 됩니다. `phone_check_app({"package":"<패키지 식별자>"})`로 그 앱이 지금도 전경에 있는지 다시 확인할 수 있습니다. 앱을 삭제하고 재설치하면 폰에서 다시 허용해야 합니다. 패키지별 허용 범위는 앱 실행과 전경 확인입니다.

### S24 Ultra에서 v2.0과 비교

2026년 11월 29일, S24 Ultra(SM-S928N)에 설치된 실사용 상위 50개 앱 중 v2.0에서 패키지 입력이 거절됐던 39개를 같은 폰에서 다시 시험했습니다. USB로 APK를 업데이트하고 폰에서 해당 앱들을 허용했습니다. 실행과 판정은 PC의 Claude Pro에서 Tailscale MCP로 진행했습니다. 매번 홈 화면에서 시작해 앱을 연 뒤 별도 MCP 호출로 전경을 다시 조회했습니다.

| 같은 39개 앱에서 확인한 동작 | v2.0 | v2.1 |
| --- | ---: | ---: |
| Android가 패키지 실행 요청을 받음 | 0/39 (PC에서 입력 거절) | **39/39** |
| 요청한 앱이 실제 전경에 있고 후속 조회에서도 일치함 | 0/39 | **38/39** |

**Knox Teams**(`com.sds.teams`)는 전경 미확인으로 기록했습니다. Android는 두 차례 모두 실행 요청을 받았습니다. 두 번째 시도에서도 약 14초 동안 12회 조회했지만 S24에서 대상 앱의 창을 식별할 수 없었습니다.

시험 전과 후에 미허용 앱을 요청해 `not_allowed`와 `launchRequested=false`를 확인했습니다. 시험용 허용 39개를 모두 해제하고 화면 공유를 종료했습니다. 보고서에서 앱 이름이나 패키지를 검색하면 v2.0의 거절 지점과 v2.1의 실행 응답, 후속 조회 결과를 볼 수 있습니다. [앱별 개선 전후 HTML 다운로드](https://github.com/KevinFire2030/fold-remote/releases/download/v2.1/claude-s24-v2.0-v2.1-39-apps.html)

검증한 APK는 `kr.local.foldremote` 2.1(`versionCode 14`)입니다. S24에 설치한 파일과 릴리즈 APK의 SHA-256은 `1e74f4bd2ca3a85443e80d7bc8f6a3b737555eb0a854787aab8d6cd49a945914`입니다.

## v2.0 · PC의 AI에서 폰 사용하기

PC의 Codex 또는 Claude Code가 로컬 MCP 어댑터를 시작합니다. 어댑터는 해당 폰의 Tailscale IPv4 주소와 TCP 9425 포트로 연결합니다. 각 폰에서 선택한 PC의 Tailscale 주소와 등록한 키가 일치해야 합니다. APK를 설치한 뒤에는 USB와 ADB를 분리해도 원격 명령이 전달됩니다.

이 브랜치의 APK는 JDK 17, Gradle 8.7, Android SDK Platform 34와 Build Tools 34.0.0을 설치한 PC에서 저장소 루트를 열고 `gradle -p android assembleDebug`로 빌드합니다. 생성 파일은 `android/app/build/outputs/apk/debug/app-debug.apk`입니다.

1. 같은 tailnet의 PC와 폰에서 Tailscale을 연결합니다. 폰에서 Fold Remote를 열고 기존 접근성 서비스를 켠 뒤 **목록 가져오기**로 해당 PC를 불러옵니다.
2. 폰의 **AI PC 연결**에서 PC를 선택하고 **AI 공유 시작**과 Android **전체 화면 공유**를 승인합니다. PC에는 Node.js 22 이상과 이 저장소의 `mcp` 폴더가 필요합니다.
3. PC에서 아래 명령을 실행합니다. 폰의 **AI 연결 정보**에 표시된 여덟 자리 코드와 PC의 코드가 일치하면 폰에서 **이 PC 등록**을 누릅니다. 아래 예시의 IP를 대상 폰의 주소로 바꿀 수 있습니다.

```powershell
npm ci --prefix mcp
node mcp/pair.mjs --phone 100.64.85.91
```

4. 사용할 클라이언트에 어댑터를 등록합니다. 아래 PowerShell 명령은 저장소 최상위에서 실행합니다. 두 폰을 등록할 때는 각각 다른 이름과 주소를 사용합니다. [Codex MCP 설정](https://developers.openai.com/codex/mcp/) · [Claude Code MCP 설정](https://code.claude.com/docs/en/mcp)

```powershell
$adapter = (Resolve-Path mcp/server.mjs).Path
codex mcp add fold7 -- node $adapter --phone 100.64.85.91
claude mcp add --transport stdio fold7 -- node $adapter --phone 100.64.85.91
```

등록 키는 기본적으로 해당 PC 사용자 폴더의 `.fold-remote/<폰 IP>.key`에 보관합니다. 폰에서는 키의 지문만 저장합니다. **공유 종료**를 누르면 TCP 세션이 닫힙니다. **등록 해제**는 이 PC의 기존 키도 무효화합니다. 다음 세션을 열 때는 폰에서 Android 화면 공유 승인이 필요합니다.

| 작업 | MCP 도구와 동작 |
| --- | --- |
| 기기·설정 | `phone_status`, `phone_device_state`, `phone_settings`, `phone_settings_read`로 상태와 설정 화면 표시를 확인합니다. `phone_theme`는 삼성 디스플레이 설정에서 라이트·다크를 선택합니다. `phone_stream_volume`은 미디어·알람·벨소리·알림 음량을 설정합니다. |
| 시계 | `phone_clock`으로 이름 있는 알람이나 타이머를 만들거나, 이 도구로 만든 이름의 알람을 해제합니다. `phone_clock_read`로 시계의 표시를 확인합니다. |
| 화면·터치 | `phone_open`으로 앱을 열고 `phone_screen`으로 유튜브·계산기·시계의 JPEG를 받습니다. `phone_tap`과 `phone_swipe`는 해당 스냅샷의 0~1 좌표를 사용합니다. 스냅샷은 20초 동안 한 번 유효합니다. `phone_navigate`는 홈·뒤로를 요청합니다. |
| Play 앱 | `phone_play`로 카탈로그 순위별 설치 여부를 조회하고 공식 스토어 페이지, 앱 또는 정해진 일상 작업을 엽니다. `inspect`는 대상 화면과 완료 표시, `advance`는 그 작업의 다음 버튼을 확인합니다. 앱에서 Google 로그인을 제공하면 `google_sign_in`으로 시작합니다. [대상 앱과 작업](android/app/src/main/assets/play-catalog.json) |
| 작업 추천 | `phone_search`, `phone_remember`, `phone_patterns`, `phone_suggest`, `phone_resume`으로 조사 주제를 저장하거나 이어서 엽니다. |

### 유튜브와 조사 주제 자동완성

폰에서 **사용 패턴 → 학습 켜기**를 선택하면, 잠금을 푼 동안 유튜브·브라우저·GitHub 앱을 연 횟수를 10분 단위로 집계합니다. 검색어·채널·영상은 Fold Remote에서 실행하거나 명시적으로 저장한 작업에서 가져옵니다. Android 공유 메뉴의 **Fold Remote 작업 저장**으로 공개 채널이나 검색 주소도 저장할 수 있습니다. 기록은 기기별로 최근 90일, 최대 80개입니다. **작업 관리 → 기록 삭제**로 지울 수 있습니다.

- 부자회사원 채널을 저장한 뒤 `유튜브`를 입력하면 채널이 후보에 들어갑니다. `phone_suggest`의 `check_updates`를 켜면 PC가 해당 채널의 공개 피드에서 영상 ID와 게시 시간을 검사합니다. 지난 기록 이후 올라온 영상만 새 영상으로 표시합니다. 피드를 확인할 수 없으면 채널 열기를 제안합니다. [YouTube 공개 채널 피드](https://developers.google.com/youtube/v3/guides/push_notifications)
- `온톨로지`를 입력하면 일치하는 웹 검색, 강의 검색, GitHub 조사를 사용 횟수와 최근 사용 순으로 제안합니다. `continue_phone_task` 프롬프트의 `topic` 인수가 표준 MCP 자동완성을 제공합니다. 일반 채팅 입력 중 추천을 표시하는지는 클라이언트에 따라 다릅니다. 같은 후보를 `phone_suggest`로도 조회할 수 있습니다. [MCP completion](https://modelcontextprotocol.io/specification/2025-11-25/server/utilities/completion)

화면 잠금, Google 로그인, 기기 제조사 정책과 앱별 접근성 지원이 실제 조작 범위를 결정합니다. 설정이나 외부 앱의 실행 요청과 최종 화면 확인은 각각 별도 결과로 표시합니다.

### Fold7·Flip3 실사용 시험

2026년 11월 29일, 같은 v2.0 APK를 설치한 두 폰에 PC의 표준 MCP 클라이언트가 Tailscale로 접속했습니다. 기기마다 기본 기능 50개와 Google Play 앱 50개의 대표 작업을 실행했습니다. 성공은 1점, 앱 열기 등 중간 단계까지만 확인한 경우는 0.5점, 진행 제한과 실패는 0점입니다. 각 보고서에는 기대 동작, 실측 결과, 걸린 시간, 설치 여부와 재시험 이력이 들어 있습니다.

| 기기 | 기본 기능 / 50 | 앱 작업 / 50 | 종합 / 100 | 성공 | 부분 성공 | 진행 제한 | 실패 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Fold7 · Android 16 | 46.5 | 20 | **66.5** | 55 | 23 | 21 | 1 |
| Flip3 · Android 15 | 47 | 18.5 | **65.5** | 55 | 21 | 22 | 2 |

[두 기기 비교 HTML](test/results/v2.0/index.html) · [Fold7 상세 HTML](test/results/v2.0/fold7.html) · [Flip3 상세 HTML](test/results/v2.0/flip3.html). 파일을 내려받아 브라우저에서 열면 앱 이름, 기능 종류, 판정으로 찾아볼 수 있습니다.

- 두 폰 모두 이름을 지정해 알람을 만들고, 3초 타이머와 Google 계산기의 `2 + 3 = 5`를 확인했습니다. 알람 해제 뒤 Fold7에서는 Android의 다음 알람이 원래 값으로 돌아왔습니다. Flip3에서는 해제 요청까지만 확인해 부분 성공으로 기록했습니다.
- Flip3에서 디스플레이 설정을 다시 열면 직전의 앱 정보 화면이 나타나는 원인을 재현했습니다. 기존 설정 화면을 앞으로 가져오도록 수정한 뒤, 두 기기 모두 다크 적용과 라이트 복원 결과를 시스템 값으로 확인했습니다. 최종 APK로 각 100개를 다시 실행한 결과, 첫 실행 대비 점수가 Fold7은 63.5점에서 66.5점으로, Flip3는 61점에서 65.5점으로 올랐습니다.
- 두 기기에서 야간 화면 보호 설정의 외부 실행은 Android가 거부했습니다. Flip3에서 벨소리 음량을 올리는 작업도 소리 모드 권한으로 제한됐습니다. 앱이 별도 계정이나 새 Android 권한을 요구한 경우와 화면은 열렸지만 목표를 확인하지 못한 경우를 상세 보고서에서 구분합니다.
- Fold7 커버 화면에서 1080×2520, 펼친 Flip3에서 1080×2640 JPEG를 수신했습니다. 두 폰 모두 새 스냅샷에 대한 스와이프와 탭의 Android 완료 응답을 받았습니다. Fold7의 삼성 계산기에서 일부 입력 화면을 읽을 수 없어, `phone_open`은 사용 가능한 Google 계산기를 우선 엽니다.
- 두 폰 모두 Google Drive에서 지정한 기존 Google 계정이 활성 상태임을 확인했습니다. 다운로드 순위에는 기본 탑재 구성요소도 포함됩니다. Fold7은 기존 설치 26개와 Play 신규 설치 21개, Flip3는 기존 25개와 신규 22개로 각각 47개를 확인했습니다. 두 기기의 Play에서 Google 디지털 웰빙(20위), 글로벌 TikTok(39위), Xiaomi 파일 관리자(50위)는 설치할 수 없었습니다. 앱마다 대표 작업 하나를 선정했습니다. 공개 집계는 앱별 누적 설치 수를 제공합니다. [전 세계 누적 설치 순위](https://appsxray.com/most-downloaded) · [집계 방법](https://appsxray.com/about)
- 두 폰 모두 `온톨로지`로 저장한 GitHub 조사가 자동완성됐고, 부자회사원 채널 제안에서 실제 영상 ID와 게시일을 확인했습니다. Codex 데스크톱에서 MCP 도구 20개를 조회했고 Claude Code에서도 연결 상태를 확인했습니다. S24는 이 회차의 실기기 점수에서 제외했습니다.
- 두 폰의 AI 공유에서 키가 없거나 다른 키로 보낸 요청은 HTTP 401, 브라우저의 `Origin` 헤더가 붙은 요청은 HTTP 403으로 거부됐습니다.

다음 명령은 로컬 검증과 보고서 재생성에 사용합니다. 실기기 시험은 위의 페어링을 먼저 완료한 폰에서 실행합니다. 시계 시험은 이름이 `Fold Remote · QA`로 시작하는 알람과 타이머를 생성합니다.

```powershell
npm test --prefix mcp
node mcp/usability/run.mjs --phone 100.64.85.91
node mcp/usability/report.mjs
```

보고서 생성기는 실측 파일을 읽으며, 이 저장소만 내려받았을 때는 배포한 HTML에 포함된 측정값으로 세 파일을 다시 생성할 수 있습니다.

## 버전별 변경 사항

| 버전 | 변경 사항 |
| --- | --- |
| **2.1** | 폰에서 허용한 앱을 MCP로 실행하고 실제 전경을 확인합니다. S24 재시험에서 39개 실행 요청이 전달됐고 38개의 전경을 확인했습니다. |
| **2.0** | Tailscale PC용 MCP, 로컬 PC 등록, Android 설정·알람과 Play 앱 작업, 폰에 저장한 패턴 기반 추천을 추가했습니다. |
| **1.10** | 원격 세션 중 폴더블을 다시 펼치면 보안 자격 증명이 없는 드래그 잠금에서 공유 앱 또는 뷰어로 복귀합니다. Fold7에서 닫힌 커버로 공유를 이어 가는 설정과 실기기 결과를 아래에 정리했습니다. |
| **1.9** | 공유 폰의 해상도가 바뀐 뒤에도 전체 화면에서 원격 터치를 계속할 수 있습니다. S24 Ultra와 Z Flip3에서 양방향으로 확인했습니다. [v1.9 릴리즈](https://github.com/KevinFire2030/fold-remote/releases/tag/v1.9) |
| **1.7** | 전체 화면에서는 바뀐 영역을 원본 해상도로 보내고, S24는 화면 수신·디코딩·그리기를 전용 워커에서 처리합니다. [v1.7 릴리즈](https://github.com/KevinFire2030/fold-remote/releases/tag/v1.7) |
| **1.6** | 손가락을 누른 순간부터 이동하고 뗄 때까지 상대 폰의 한 번의 터치로 전달합니다. 드래그 중 화면을 더 자주 갱신하고, 전체 화면에서는 연결이 느려져도 캡처 해상도를 유지합니다. [v1.6 릴리즈](https://github.com/KevinFire2030/fold-remote/releases/tag/v1.6) |
| **1.5.2** | 폴드7 커버 화면을 원본 해상도로 전송합니다. 스크롤이 끝나면 고화질 프레임으로 글자와 아이콘을 다시 표시하고, 회전할 때는 이전 방향의 프레임을 정리해 새 화면이 멈추는 문제를 수정했습니다. [v1.5.2 릴리즈](https://github.com/KevinFire2030/fold-remote/releases/tag/v1.5.2) |
| **1.5.1** | 재생음 공유 중에는 조작하는 기기에서만 소리가 납니다. 뷰어가 연결을 끊거나 공유를 종료하면 공유 폰의 기존 미디어 음량과 음소거 상태를 복원합니다. |
| **1.5** | 같은 APK로 두 폰이 공유와 조작 역할을 바꿀 수 있습니다. Tailscale 계정의 기기 목록과 검색, 기기별 접속 허용, 웹 뷰어, 전체 화면 회전과 전용 런처 아이콘을 추가했습니다. |
| **1.4** | Windows PC에 USB로 연결한 폴드7을 scrcpy로 중계합니다. 웹과 Android WebView에서 화면, 터치, 유튜브 전체 화면 회전, 재생음을 지원합니다. |

처음 scrcpy를 실행한 때부터의 개발 대화와 화면 첨부는 [버전별 대화 기록](.specstroy/README.md)에서 볼 수 있습니다.

## v1.10 접고 펼칠 때의 화면 공유

**Fold7**에서 설정 → 디스플레이 → **커버 화면에서 앱 이어서 사용 → 항상**을 선택하면, 열린 앱을 커버 화면에서도 계속 사용할 수 있습니다. 실기기에서는 ‘안 함’일 때 접는 순간 Android가 잠금 화면을 이유로 화면 공유를 종료했습니다. ‘항상’은 Fold Remote를 종료한 뒤에도 적용되는 기기 설정입니다. 앱의 **접고 펼칠 때 화면 공유** 버튼에서 디스플레이 설정을 열 수 있습니다. Android가 화면 공유를 실제로 종료한 뒤에는 새 공유 승인이 필요합니다. [삼성 커버 화면 안내](https://www.samsung.com/us/support/answer/ANS10006882/) · [Android 화면 공유 수명 주기](https://developer.android.com/media/grow/media-projection)

**Flip3**는 펼칠 때 Android가 내부 화면을 깨워도 드래그 잠금에 머물러 다시 절전 상태에 들어갈 수 있습니다. 1.10에서는 원격 세션 안에서 실제로 접었다 펼친 경우, Android가 화면을 켠 뒤 일반 드래그 잠금을 닫고 원래 앱으로 돌아갑니다. PIN·패턴·비밀번호가 설정된 기기는 기기에서 잠금을 풀어야 합니다. [Android 잠금 화면 API](https://developer.android.com/reference/android/app/KeyguardManager)

**닫힌 Flip3**에서는 기존 연결과 새 연결 모두 S24로 재생음이 전달됐지만, 홈·설정·유튜브 화면을 보고 조작할 수는 없었습니다. 1080×2640 내부 화면은 꺼지고 512×260 커버는 일반 앱의 화면 목록에 나타나지 않았습니다. Fold Remote의 전체 화면 공유는 Android 기본 디스플레이를 캡처합니다. **닫힌 Fold7**에서는 기존 공유 승인이 살아 있는 동안 S24에서 새로 접속해 1080×2520 커버로 홈·설정·유튜브를 열었습니다. [Android 전체 화면 캡처 대상](https://developer.android.com/reference/android/media/projection/MediaProjectionConfig)

### S24 Ultra · Fold7 · Flip3 실기기 비교

각 방향에서 세 번씩 접고 펼쳤습니다. 공유 폰이 폴더블이면 공유 폰을, S24가 공유 폰이면 조작하는 폴더블을 움직였습니다. 시간은 완전히 펼친 상태를 감지한 순간부터 수신 폰에 원래 앱의 새 화면이 보일 때까지입니다. 첫 원격 탭은 공유 폰의 카운터가 정확히 한 번 증가해야 성공으로 셌습니다.

| 조작 → 공유 | v1.9 자동 복귀 | v1.10 첫 정상 화면 (1·2·3회, ms) | v1.10 첫 탭 성공 | 시험음 수신 (v1.9 → v1.10) |
| --- | ---: | --- | ---: | ---: |
| S24 → Fold7 | 0/3 | 삼성 홈 표시 · 4,953 · 1,869 | 2/3 | 0/3 → 3/3 |
| S24 → Flip3 | 0/3 | 831 · 1,118 · 1,137 | 3/3 | 3/3 → 3/3 |
| Fold7 → Flip3 | 0/3 | 809 · 838 · 1,130 | 3/3 | 3/3 → 3/3 |
| Fold7 → S24 | 3/3 | 453 · 452 · 445 | 3/3 | 3/3 → 3/3 |
| Flip3 → S24 | 0/3 | 564 · 599 · 1,016 | 3/3 | 0/3 → 3/3 |
| Flip3 → Fold7 | 0/3 | 313 · 362 · 309 | 3/3 | 0/3 → 3/3 |

13.5초 안에 원래 앱과 첫 탭을 확인한 횟수는 **3/18 → 17/18**, 펼친 뒤 시험음 수신은 **9/18 → 18/18**이었습니다. S24 → Fold7의 첫 회에는 공유가 유지된 채 삼성 홈이 표시돼 원래 앱을 다시 열었습니다. 측정 중 Fold7 공유 재승인은 6회에서 0회로, Flip3 화면을 직접 깨운 횟수는 9회에서 0회로 줄었습니다. 세 수신 폰 모두 내장 스피커에서 시험음을 직접 들었습니다. [v1.9 기준 측정](test/results/v1.10-physical-hinges.md) · [회차별 비교 보고서](test/results/v1.10-hinge-recovery.md) · [측정 원자료](test/results/v1.10-hinge-recovery.json)

## v1.9 해상도 전환 후 원격 터치

v1.7에서 S24 Ultra로 Z Flip3를 조작하던 중 Flip3의 해상도를 1080×2640에서 720×1760으로 낮추면, S24에는 새 크기의 영상이 보이지만 공유가 보기 전용으로 바뀌어 탭이 전달되지 않았습니다.

v1.9는 Android가 캡처 크기나 디스플레이 설정의 변경을 알릴 때마다 캡처 영역과 현재 전체 화면 크기를 다시 비교합니다. 두 알림이 어느 순서로 도착하든 전체 화면 크기가 일치하면 터치를 허용합니다. 터치 허용 상태가 바뀔 때는 진행 중인 터치를 정리하고, 화면이 정지해 있어도 기준 프레임을 다시 보내 새 좌표로 조작할 수 있게 합니다. [화면 캡처 구현](android/app/src/main/java/kr/local/foldremote/ProjectionStream.java)

### S24 Ultra ↔ Z Flip3 양방향 실기기 검증

2026년 11월 29일, Galaxy S24 Ultra(SM-S928N, Android 17)와 Galaxy Z Flip3(SM-F711N, Android 15)에 같은 v1.9 APK를 설치했습니다. Flip3는 펼친 내부 화면을 사용했습니다. 원격 연결은 Tailscale TCP 9425를 사용했고, USB로 공유 폰의 Android 해상도와 방향을 바꾸면서 **조작하는 폰이 실제로 디코딩한 프레임 크기**를 측정했습니다.

| 조작하는 폰 → 공유하는 폰 | 기본 세로 | 축소 세로 | 가로 | 같은 연결에서 축소·복원 | 수신한 테스트음 |
| --- | ---: | ---: | ---: | ---: | ---: |
| S24 Ultra → Z Flip3 | 1080×2640 | 720×1760 | 2640×1080 | 3/3회 성공 | 523.00 Hz |
| Z Flip3 → S24 Ultra | 1440×3120 | 1080×2340 | 3120×1440 | 3/3회 성공 | 523.64 Hz |

축소할 때마다 왼쪽 버튼과 오른쪽의 작은 표적을 눌러 공유 폰에서 각각 탭을 받았는지 확인했습니다. 두 방향 모두 기본 해상도로 복원한 뒤에도 탭이 전달됐습니다. 가로 화면에서도 두 표적을 누를 수 있었고, 세로로 돌아왔을 때 원래 프레임 크기와 터치를 확인했습니다.

두 방향 모두 스크롤, 뒤로, 홈, 연결 종료 후 재접속을 확인했습니다. 표의 주파수는 공유 폰에서 약 523 Hz의 테스트음을 재생하고 수신 폰에서 디코딩한 오디오 샘플로 측정한 값입니다. [회차별 실기기 측정 원자료](test/results/v1.9-s24-flip3.json)

## 두 폰 연결하기

1. 두 폰의 공식 Tailscale 앱에서 같은 테일넷에 연결합니다. 계정 로그인은 Tailscale에서 Google을 선택합니다. Fold Remote의 계정 영역을 누르면 공식 앱이 열립니다.
2. 두 폰에 같은 Fold Remote APK를 설치하고 각각 **목록 가져오기**를 누릅니다. 처음에는 Android 접근성 설정에서 **Fold Remote 기기 목록 및 터치**를 켭니다. 돌아오면 공식 Tailscale 화면에서 계정 이메일, 기기 이름, IPv4 주소를 읽고 목록을 표시합니다.
3. **공유할 폰**에서 **공유 시작**을 누르고, 화면을 보고 터치하도록 허용할 **상대 기기**를 선택합니다. **화면만** 또는 **화면과 재생음**을 고른 뒤 Android의 **전체 화면 공유**를 승인합니다.
4. **조작할 폰**에서 목록의 공유 폰을 누릅니다. **화면과 재생음**을 선택한 경우 연결 중에는 조작하는 폰에서만 미디어 소리가 납니다. 연결을 끊거나 공유를 종료하면 공유 폰은 원래 미디어 음량으로 돌아갑니다. 원래 음소거였다면 그 상태를 유지합니다. 전체 화면, 단일 손가락 터치·스와이프, 뒤로, 홈, 최근 앱을 사용할 수 있습니다. 전체 화면에서 공유 폰이 회전하면 뷰어도 회전합니다.
5. 반대 방향으로 연결할 때는 기존 공유를 종료하고 두 폰의 역할을 바꿉니다. 공유 폰의 **공유 종료** 버튼이나 Android 알림으로 언제든 세션을 종료할 수 있습니다. 새 세션은 Android 승인이 필요합니다. [Android 화면 공유](https://developer.android.com/media/grow/media-projection)

**브라우저로 접속**하려면 공유할 폰에서 브라우저를 사용할 기기를 허용한 뒤 **웹 접속 주소 복사**를 누릅니다. 허용한 기기의 브라우저에서 `http://<공유 폰의 Tailscale IPv4>:9425/`를 엽니다. 화면과 터치 전송은 두 기기의 Tailscale 터널을 이용합니다. 한 번에 한 뷰어가 접속할 수 있습니다.

## 전체 화면 화질

기존 버전은 폴드7 커버 화면을 462×1080으로 줄여 전송해 S24 전체 화면에서 작은 글자가 흐려졌습니다. 1.5.2에서는 원본 1080×2520을 전송하고, 마지막 움직임에서 약 240ms 뒤 같은 화면을 더 높은 JPEG 품질로 다시 보냅니다.

1.6 전체 화면은 움직이는 동안에도 캡처 해상도를 유지합니다. 전송이나 디코딩이 밀리면 최신 프레임을 우선하고, 뷰어의 수신 확인을 기다리는 영상 프레임을 두 장에서 한 장으로 줄입니다. 일반 창에서는 연결이 느릴 때 움직이는 화면의 긴 변을 최대 1600픽셀로 줄였다가 정지하면 캡처 해상도로 복귀합니다. 재생음은 별도 대기열을 사용합니다. 일반 기기의 캡처 상한은 긴 변 3200픽셀과 약 460만 픽셀이고, Android 저메모리 기기는 긴 변 1920픽셀과 약 210만 픽셀입니다.

## v1.7 전체 화면 반응 속도

폴드7은 현재 캡처와 이전 화면을 비교합니다. 버튼 하나의 색이 바뀌면 해당 사각형만 보내고, 스크롤로 이동한 영역은 이전 화면과 픽셀이 일치하는지 확인한 뒤 S24에서 복사합니다. 새로 나타난 부분은 원래 크기로 전송합니다. 단색과 단순한 글자·도형에는 무손실 표현을 사용하고, 복잡한 영상에는 JPEG를 사용합니다. 움직임에 사용한 JPEG 화질은 화면이 멈추면 다시 높입니다.

S24는 전용 워커에서 영상을 받아 화면에 그립니다. 회전·재접속 시에는 새 기준 화면을 받습니다. 기준 화면을 잃으면 다시 요청하고, 워커를 사용할 수 없는 브라우저는 전체 JPEG로 접속합니다. [HTML 표준의 OffscreenCanvas](https://html.spec.whatwg.org/multipage/canvas.html#the-offscreencanvas-interface)

스크롤이 멈춘 뒤에는 화질 보정이 필요한 영역을 하나씩 보냅니다. 사용자가 그 사이에 다시 탭하면 작은 눌림 표시를 먼저 전송할 수 있습니다. 보정하는 동안에도 캡처와 표시 해상도는 같습니다.

### S24 Ultra에서 v1.6과 비교

같은 S24 Ultra와 Z Fold7에 두 버전을 각각 설치하고 Tailscale로 직접 접속했습니다. 폴드7 커버 화면을 S24 전체 화면으로 보면서 85ms 탭과 550ms 스와이프를 번갈아 입력했습니다. 표는 S24가 누름 또는 첫 손가락 이동을 감지한 시점부터 **폴드7 테스트 페이지의 변화가 S24 WebView의 첫 합성 프레임에 나타날 때까지**의 시간입니다. USB는 Android 입력과 화면 관찰에 사용했습니다. 각 버전에서 준비 동작을 제외하고 동작별로 10회씩 두 번, 총 20회를 측정했습니다.

| S24 입력 → 폴드7의 변화가 S24에 표시 | v1.6 중앙값 | v1.7 중앙값 | v1.6 → v1.7 90백분위 |
| --- | ---: | ---: | ---: |
| 누름 → 눌림 표시 | 129ms | **76.5ms** | 143 → **82ms** |
| 첫 이동 → 첫 스크롤 표시 | 167ms | **135ms** | 193 → **151ms** |

v1.7의 탭은 65~87ms, 스크롤은 118~152ms 범위였습니다. 85ms 탭에서 손을 떼기 전에 눌림 표시가 보인 횟수는 v1.6에서 0회, v1.7에서 19회였습니다. 두 버전 모두 스크롤 20회 전부 손을 떼기 전에 화면이 움직였습니다.

<details><summary>20회 측정값 보기 (ms)</summary>

| 버전과 동작 | 1차 10회 | 2차 10회 |
| --- | --- | --- |
| v1.6 탭 | 122, 128, 147, 127, 126, 127, 116, 145, 130, 142 | 143, 114, 128, 131, 141, 119, 132, 118, 134, 136 |
| v1.6 스크롤 | 135, 184, 193, 160, 134, 151, 151, 201, 202, 167 | 143, 168, 151, 190, 192, 159, 167, 167, 177, 176 |
| v1.7 탭 | 81, 79, 66, 87, 66, 76, 81, 65, 77, 82 | 65, 75, 73, 79, 71, 87, 73, 74, 79, 82 |
| v1.7 스크롤 | 118, 127, 127, 136, 151, 152, 143, 135, 143, 144 | 135, 118, 135, 151, 136, 128, 135, 137, 119, 135 |

</details>

두 버전 모두 스크롤 중에 **1080×2520**을 유지했습니다. 같은 1000×1200 영역에서 폴드7 원본과 S24가 디코딩한 화면의 밝기 PSNR을 비교했습니다. 정지한 글자·목록은 **54.6 → 61.1dB**, 두 위치를 오가는 글자·무늬는 같은 위치의 원본 대비 **36.9 → 42.9dB**였습니다. 수치가 높을수록 해당 영역이 원본에 가깝습니다.

## v1.6 터치·스크롤 개선

v1.5.2는 손가락을 뗀 뒤 폴드7에서 스와이프 경로를 재생했습니다. v1.6은 S24에서 누르는 즉시 폴드7의 터치를 시작합니다. 손가락이 움직이는 동안 Android의 연속 제스처에 최신 좌표를 전달하고, 손을 떼면 그 자리에서 터치를 끝냅니다. 회전하거나 연결을 끊으면 대기 중인 좌표도 정리합니다. [Android 연속 제스처 API](https://developer.android.com/reference/android/accessibilityservice/GestureDescription.StrokeDescription#continueStroke(android.graphics.Path,long,long,boolean))

전송이 원활할 때는 터치 입력 후 0.5초 동안 캡처 최소 간격을 42ms에서 16ms로 줄입니다. S24 웹 뷰어는 디코딩한 프레임을 캔버스에 직접 표시합니다.

### S24 전체 화면에서 측정한 결과

Galaxy S24 Ultra에서 Tailscale로 Galaxy Z Fold7 커버 화면에 접속했습니다. S24에서 같은 위치를 85ms 동안 누르거나 550ms 동안 스와이프하고, 폴드7 테스트 페이지의 변화가 S24에 처음 보일 때까지 측정했습니다. 표는 각 동작의 중앙값입니다. v1.6은 설치 직후 4회와 연결이 안정된 상태에서 4회를 측정했습니다.

| S24에서 관찰한 변화 | v1.5.2 · 각 4회 | v1.6 · 각 8회 |
| --- | ---: | ---: |
| 누르기 시작부터 눌림 표시까지 | 232ms | 169ms |
| 첫 손가락 이동부터 스크롤 표시까지 | 710ms | 158ms |
| 손가락을 뗀 시점과 첫 스크롤 표시의 관계 | 뗀 후 176ms | 떼기 전 375ms |

입력 전달 시간도 따로 측정했습니다. S24에서 누름을 감지한 시점부터 폴드7 앱이 터치를 받을 때까지는 6회 측정에서 **6~14ms**였고, 두 폰 사이의 Tailscale 평균 왕복 지연은 **9ms**였습니다.

## 기기 목록과 권한

- 목록은 사용자가 가져오기를 누른 동안 공식 Tailscale 앱에 표시된 항목에서 만듭니다. 계정과 주소는 폰의 앱 전용 저장소에 보관합니다. 다른 계정이나 새 기기를 추가한 뒤에는 목록을 다시 가져오세요. 목록 화면에는 마지막으로 가져온 시각이 표시됩니다. 공식 앱의 화면 구조가 변경되거나 기기 검색 필터를 켜면 가져오기가 실패할 수 있습니다. [Tailscale Android 소스](https://github.com/tailscale/tailscale-android)
- 초록 점은 이 폰 또는 도달 가능 여부 검사에 응답한 기기입니다. 회색 점은 응답을 확인하지 못한 기기입니다. PC도 계정 목록에 나타나며, 화면을 공유하는 기능은 Android APK가 제공합니다.
- 호스트는 승인된 Tailscale IPv4에만 포트를 열고 허용한 상대의 실제 TCP 주소를 확인합니다. 웹 뷰어의 WebSocket 연결도 같은 출처에서만 받습니다. 잠긴 기기에 대한 원격 터치와 시스템 보안 화면은 Android의 제한을 따릅니다.
- 재생음은 Android 10 이상에서 앱이 캡처를 허용한 미디어·게임 소리를 전송합니다. Android에서 녹음 권한을 요청하며, 음원은 재생 오디오입니다. 영상 앱의 캡처 정책에 따라 소리가 전달되지 않을 수 있습니다. [Android 재생음 캡처](https://developer.android.com/media/platform/av-capture)

PC에 공유할 폰의 scrcpy 창이 열려 있으면 먼저 닫고 Android 화면 공유를 시작하세요. Galaxy 실기기에서는 회전할 때 scrcpy가 새 캡처 세션을 열어 기존 공유 영상이 멈추는 것을 확인했습니다. 이 경우 scrcpy 창을 닫고 공유를 다시 시작하면 됩니다.

## 실기기 검증

| 검증 버전 | S24 Ultra와 Z Fold7에서 확인한 동작 |
| --- | --- |
| **1.7 · 실제 조작** | S24에서 폴드7 디스플레이 설정을 스크롤하고 **글자 크기와 스타일**을 탭해 열었습니다. 710ms 길게 누르기, 연속 탭 4회, 누른 채 연결 종료 후 재접속을 확인했습니다. |
| **1.7 · 회전과 복구** | 가로 2520×1080에서 탭한 뒤 세로 1080×2520 전체 화면으로 돌아왔습니다. 수신 확인을 230ms 늦춘 상태에서 원본 크기의 변경 영역을 받았습니다. 기준 화면 재요청과 전체 JPEG 복구, 워커를 끈 뷰어의 재접속·탭도 확인했습니다. |
| **1.6 · 실제 조작** | S24에서 폴드7 기본 설정 목록을 스크롤하고 **디스플레이** 항목을 탭해 열었습니다. 700ms 길게 누르기와 연속 탭 4회가 전달됐습니다. 누른 채 연결을 끊으면 폴드7의 터치가 종료됐고, S24 전체 화면에서 재접속할 수 있었습니다. |
| **1.6 · 전체 화면과 회전** | S24가 디코딩한 폴드7 커버 화면은 세로 1080×2520, 가로 2520×1080이었습니다. 가로 화면에서 탭한 뒤 세로 전체 화면으로 복귀했습니다. |
| **1.6 · 화질** | 프레임 수신 확인을 230ms 늦춰도 스크롤 중과 정지 후 모두 1080×2520을 유지했습니다. 정지된 설정 화면에서 폴드7 원본과 S24가 디코딩한 영상의 같은 1000×1200 영역을 비교한 밝기 PSNR은 57.3dB였습니다. |
| **1.5 계열 · 양방향 접속과 탐색** | 두 폰의 역할을 바꿔 화면, 터치, 뒤로 가기를 확인했습니다. 허용한 기기의 Chrome에서도 재접속해 영상을 받았습니다. 가로에서 세로로 복귀한 뒤에도 터치와 뒤로 가기가 동작했습니다. |
| **1.5 계열 · 재생음** | 폴드7 유튜브 재생 시 S24에서 소리가 났고, 폴드7의 기존 음량은 연결 종료 후 복원됐습니다. 양방향 전송은 523Hz 테스트음으로도 확인했습니다. |

## v1.9 APK 빌드

위의 소스 ZIP을 풀거나 `git switch --detach refs/tags/v1.9`으로 릴리즈 소스를 엽니다. JDK 17, Gradle 8.7, Android SDK Platform 34와 Build Tools 34.0.0을 준비하고 저장소 루트에서 다음 명령을 실행합니다.

```powershell
Set-Location android
gradle assembleDebug lintDebug
```

생성된 APK는 `android/app/build/outputs/apk/debug/app-debug.apk`에 있습니다. 같은 APK로 두 폰을 업데이트하면 공유 폰에서 웹 뷰어도 함께 제공합니다.

두 폰에서 검증한 **v1.9 APK**의 패키지는 `kr.local.foldremote`(`versionCode 11`)이고, 두 기기에 설치된 APK와 배포 파일의 SHA-256은 모두 `e0b087fb279d1c9c4338c7de1a8d9e858d4504a635202a4df855800dd9191876`입니다. 저장소 루트에서 `node --test test/direct-frames.test.cjs`를 실행하면 스크롤 뒤에 도착한 탭의 그리기 순서와 기준 화면 복구를 검사할 수 있습니다.

이전 v1.7 배포 APK(`versionCode 10`)의 SHA-256은 `bfc9da75f65246e9076b3cf09e20fbaae2ed5866eefad226a5e8e3f4c0ee11a4`이고, v1.6(`versionCode 9`)은 `4360a6ded4f73302ac355f8ba34940c97bd99879ac599744eb02ecc2ddbdf7d2`입니다.

| 소스 위치 | 역할 |
| --- | --- |
| `android/app/src/main/java/kr/local/foldremote/` | `MainActivity`가 기기 선택을, `RemoteAccess`와 `LiveTouch`가 원격 터치 전달을, `ViewerActivity`가 Android 뷰어를 담당합니다. |
| 같은 폴더의 `SharingService`, `DirectServer`, `ProjectionStream`, `TileEncoder` | 화면 공유 세션, 승인된 기기의 HTTP·WebSocket 접속, 화면 캡처와 변경 영역 전송을 관리합니다. |
| 같은 폴더의 `PlaybackStream`, `HostMediaMute` | 재생음 캡처와 공유 폰의 미디어 음소거·복원을 담당합니다. |
| `public/direct/`, `public/viewer.js` | APK와 브라우저가 사용하는 웹 뷰어, 화면 표시, 전체 화면과 제스처를 구현합니다. |
| `android/app/src/main/res/` | 런처 아이콘과 접근성 서비스 설정이 있습니다. |

<details><summary>런처 아이콘 제작 프롬프트</summary>

내장 ImageGen으로 생성한 아이콘은 `android/app/src/main/res/drawable-nodpi/fold_remote_icon.png`에 있습니다.

Square Android launcher icon for Fold Remote. A single bold geometric mark formed by two interlocking outlined phone silhouettes, one with a folding hinge, suggesting two-way remote control. Warm ivory and vivid mint outlines on an edge-to-edge deep indigo background. Strong contrast, generous clear space, all of the mark centered within the middle 58% for Android adaptive masks, legible at 48 pixels. Flat graphic, no lettering, no frame, no watermark.

</details>

## 1.4 USB 중계 방식

이전 버전을 설치하거나 다시 빌드할 때는 v1.4 태그의 소스를 사용합니다. 폴드7은 Windows PC에 USB로 연결하고, S24에서는 Tailscale을 켠 뒤 브라우저 또는 Android 앱으로 접속합니다. [v1.4 소스 ZIP 다운로드](https://github.com/KevinFire2030/fold-remote/releases/download/v1.4/fold-remote-1.4-source.zip)

<details>
<summary>v1.4 구성, Windows 중계 서버 실행 및 APK 빌드</summary>

```text
S24 웹브라우저 / Android WebView
    └─ Tailscale HTTPS·WebSocket (9443)
         └─ Windows PC의 Node.js 중계 서버 (127.0.0.1:8765)
              └─ USB ADB·scrcpy ─ Galaxy Z Fold7
```

### 구현한 기능

| 기능 | 동작 |
| --- | --- |
| 화면·터치 | 폴드7 화면을 실시간으로 표시합니다. 터치·드래그·스와이프와 뒤로·홈·최근 앱·깨우기를 지원합니다. |
| 전체 화면 | 전체 화면 버튼을 누르면 폴드7 화면만 표시합니다. S24의 시스템 뒤로 가기 또는 PC의 Esc로 Fold Remote의 전체 화면을 닫습니다. |
| 유튜브 회전 | 폴드7에서 가로 영상을 전체 화면으로 열면 중계 영상 크기, 터치 좌표, S24 앱 방향이 함께 바뀝니다. 가로로 들었던 S24를 세로로 돌리거나 영상에서 아래로 스와이프하면 유튜브 전체 화면이 종료되고 원격 연결은 유지됩니다. |
| 미디어 소리 | 폴드7의 재생음을 48 kHz 스테레오로 전달합니다. S24의 미디어 음량과 앱의 소리 버튼으로 조절합니다. |
| 접속 키 | 서버가 처음 실행될 때 키를 생성합니다. 접속에 성공한 브라우저나 WebView는 다음 방문 때 키를 자동 입력합니다. |

중계 서버는 scrcpy의 H.264 영상을 FFmpeg로 JPEG 프레임으로 변환합니다. 캡처 설정은 긴 변 최대 1600픽셀, 최대 30fps입니다. 회전으로 인코더 설정이 바뀌면 영상 변환기만 교체해 음성과 제어 연결을 유지합니다. 실제 화질과 지연은 네트워크 및 PC 부하에 따라 달라집니다.

### Windows 중계 서버 실행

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

### 1.4 Android APK 빌드와 설치

릴리스 ZIP에는 Android 앱의 전체 소스가 포함됩니다. 위에서 설정한 `relayHost`가 APK의 접속 주소로 들어갑니다. PC에 JDK 17, Gradle 8.7, Android SDK Platform 34 및 Build Tools 34.0.0을 준비하고 `ANDROID_HOME`을 SDK 경로로 설정합니다.

```powershell
Set-Location android
gradle assembleDebug
```

생성 파일은 저장소 루트 기준 `android/app/build/outputs/apk/debug/app-debug.apk`입니다. 빌드 후 S24 브라우저로 중계 서버의 로그인 화면을 열고 **Android 앱 다운로드**를 누르거나, 해당 APK를 S24에 직접 설치합니다. 최소 지원 버전은 Android 8.0(API 26)입니다. 다른 PC 주소로 빌드하려면 Gradle 속성 `-PfoldRemoteHost=<호스트 이름>`으로 덮어쓸 수 있습니다.

### 사용 중 확인할 점

- **S24에서 소리가 작거나 안 들릴 때** 앱의 소리 버튼과 S24 미디어 음량을 확인합니다. PC에서도 S24의 scrcpy 창을 띄우려면 저장소 루트에서 `.\mirror-s24.ps1`을 실행합니다. 이 스크립트는 PC에 S24 화면만 보내고 소리는 S24에서 재생하게 합니다.
- **접속 키를 바꿀 때** 서버를 종료한 뒤 로컬 `access-key.txt`를 새로 생성하도록 파일을 치우고 서버를 다시 시작합니다. 브라우저나 앱에 기억된 키는 해당 사이트 데이터 또는 앱 데이터를 지우면 삭제됩니다.
- **화면 및 입력 범위** 단일 포인터 입력을 지원합니다. 잠금 해제는 폴드7의 기존 인증 절차를 사용하며, 보안 화면은 검게 표시될 수 있습니다.

### 소스 위치

| 경로 | 역할 |
| --- | --- |
| `server.js`, `relay-config.js`, `start.ps1` | 서버 설정, 접속 키, 웹 파일·APK 배포와 입력 API |
| `scrcpy-stream.js`, `scrcpy-media.js` | USB 중계 세션, 영상 변환, 음성 패킷, 회전 시 터치 처리 |
| `public/` | 웹 화면, 실시간 재생, 전체 화면과 제스처 |
| `android/app/src/main/` | WebView 앱, 전체 화면 표시와 S24 회전 감지 |
| `mirror-s24.ps1` | PC에서 S24 화면을 확인하는 실행 스크립트 |

1.4는 USB로 연결된 S24 Ultra와 Z Fold7에서 확인했습니다. 유튜브 전체 화면 진입 후 두 기기가 가로로 전환됐고, 아래 스와이프 및 S24의 Android 회전 명령으로 세로 복귀를 확인했습니다. 회전 중에도 같은 연결에서 영상과 음성이 전달됐으며 S24 미디어 출력에서 스테레오 신호를 측정했습니다.

</details>
