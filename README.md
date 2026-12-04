# BMW MN-Launcher 5.4

BMW F07 2016 530d xDrive 5GT + MEKEDE MN-L (Android 14, 2560×720 울트라와이드) 전용
개인용 홈 런처입니다. Kotlin + Android SDK만 사용하며 네이티브 라이브러리(.so)가 없어
ARM64 실기기와 x86_64 에뮬레이터(LD플레이어 등) 모두에서 설치·실행됩니다.

2.0은 CarCar Launcher(카카런처)의 실사용 구조를 기준으로 화면을 다시 만들었고,
4.0은 그 **가상화면 엔진을 원본 APK에서 분석해 이식**하고 이름·시작 화면·여백·테마를 개편한 버전입니다.
4.1은 비율 변경 시 왼쪽 창이 까맣게 굳는 문제를 고치려 했지만 **양쪽 창이 모두 안 나오게 됐고**,
4.2는 **4.1의 회귀를 되돌려 4.0의 출력 경로를 복원**한 뒤 4.0에서 실제로 문제였던 두 가지만 고친 버전입니다.
부팅 동영상·사진 선택기가 없던 기기 문제도 함께 고쳤습니다.
4.5는 **화면을 리사이즈하지 않고 갈아끼우는** 방식으로 바꿔 비율 조정·설정 왕복에서 창이 까매지지 않게 한 버전입니다(아래 4.5 절).
4.6은 4.5에서 남은 **"비율을 바꾸면 화면 전체가 터치 먹통"** 문제를 고친 버전입니다(아래 4.6 절).
4.7은 비율 변경 때 **새 `SurfaceView`를 만들어** 디스플레이를 갈아끼우는 버전이고(아래 4.7 절),
4.8은 **다른 화면(후진 카메라·다른 앱·차량 순정 화면)에서 런처로 돌아오면 두 창이 모두 까매지던** 문제를 고친 버전이고(아래 4.8 절),
4.9는 **음악 자동 재생이 어쩔 때는 안 되던** 문제를 고친 버전이고(아래 4.9 절),
4.10은 **후진 카메라·다른 화면에서 돌아오면 여전히 창이 까매지던** 문제를 비율 변경과 같은 경로(새 `SurfaceView` 교체)로 고친 버전입니다(아래 4.10 절).
4.11은 **내비 앱이 두 개 실행돼 안내 음성이 두 번 들리던** 문제를 고치고, 같은 원인으로 남아 있던 잠재 오류(창 교체·전체화면·앱 빼기·터치 좌표·부팅 영상)를 함께 손본 버전입니다(아래 4.11 절).
4.12는 **같은 앱 조합의 비율만 다른 프리셋으로 전환하면 창이 옛 비율 크기에 갇혀 오른쪽이 까맣게 비던** 문제를 고친 버전입니다(아래 4.12 절).
4.13은 독의 작은 시계를 없애고 **상단 중앙 BMW 마크를 모든 화면에 상시** 띄우며, 그 옆에 **Orbitron 시계**를 붙인 버전입니다(메뉴에 들어가면 시계만 숨습니다 — 아래 4.13 절).
4.14는 **비율을 바꿀 때마다 창의 앱이 꺼졌다 다시 켜지던 것을 없앤** 버전입니다(태스크를 새 화면으로 옮긴 뒤 플랫폼 `resizeTask`로 새 사각형에 맞춰 다시 그립니다 — 아래 4.14 절).
같이, **부팅 인트로 동영상의 소리가 나지 않던 문제**도 고쳤습니다(음소거 하드코딩 + 오디오 속성 미지정).
4.15는 화면을 갈아끼우지 않고 **살아 있는 가상화면을 제자리에서 리사이즈**하는 방식(원본 카카런처 패턴)으로 바꾼 버전이고,
4.16은 그 방식에서 **독의 프리셋을 한 번 눌렀을 때 비율만 바뀌고 앱이 안 바뀌던** 문제를 고친 버전입니다(아래 4.16 절).
4.17은 **런처가 부팅되며 세션을 열 때마다 음악 앱에 "응답 없음 · 대기"(ANR) 창이 뜨던** 문제를 고친 버전입니다(아래 4.17 절).
4.18은 **FLO가 소리를 내며 재생 중인데도 그 위에 "응답하지 않음"이 뜨던** 문제를, 음악 자동 재생 코드와 가상화면 엔진 전체를 다시 점검해 고친 버전입니다(아래 4.18 절).
4.19는 그 FLO ANR이 실차에서 다시 나오자 **재생 신호를 보내는 방식 자체를 바꾼** 버전입니다 — 딜레이로 때를 맞추는 대신, 앱이 스스로 재생 세션을 올릴 때까지 기다렸다가 그 세션으로 직접 재생을 요청합니다(아래 4.19 절).
4.20은 런처에 **Vgate vLinker BM+ 진단 어댑터 연동**을 더한 버전입니다 — BLE와 Classic 두 경로로 붙고, 상단 HUD에 배터리 전압·냉각수를 띄웁니다(아래 4.20 절).
4.21은 상단 HUD를 사용자가 확정한 **F1 스타일 바로 다시 그린** 버전입니다 — 8칸 계기(전압·냉각수·엔진오일·미션오일·부스트·DPF·연비·연료), BMW M 배지, 기어, 속도·RPM 7세그먼트와 네온 게이지, 그리고 BMW UDS로 읽는 미션·DPF 값까지 한 줄에 들어갑니다(아래 4.21 절).
5.0은 iDrive 8.5 홈·M Sport 클러스터·v4.21 분할의 **세 화면**을 레일 하나로 오가게 한 버전이고,
5.1은 그 5.0을 실차에서 써 보고 나온 **지도 가림·OBD 확장값·계기판 디테일**을 고친 버전입니다(아래 5.1 절).
5.3은 실차 로그가 가리킨 대로 **OBD 프로빙을 `7DF` 방송 하나로 줄이고 F10/N57 실차 검증 DID를 추가**하고, 사용자가 짚은 **독 두 번째 터치·클러스터 홈/스플릿/네이버맵 버튼·음악 앨범아트** 세 가지를 고친 버전입니다(아래 5.3 절).
5.4는 iDrive 홈으로 부팅할 때 **음악 자동 재생이 아예 걸리지 않던 것**과, 실차 로그가 가리킨 **표준 OBD2 센서(`0166`·`0162`/`0163`)·DID 후보 확장**, 그리고 사용자가 직접 돌릴 수 있는 **설정 화면 `DID 스캔` 버튼**을 더한 버전입니다(아래 5.4 절).
상단 바·하단 바를 없애고 **화면 전체를 두 개의 분할 창**, 왼쪽에 **56dp 슬림 독**만 남겼습니다.

## 5.4 — iDrive 홈에서도 음악이 시작되고, 이 차의 DID를 직접 스캔한다

실차 피드백(2026-12-04): *"음악 자동 재생 기능이 안 먹히는 것 같은데"*, *"부정응답이 많던데"*
(설정 화면 OBD 로그 사진: `DDE 7DF 403B`는 응답, 나머지는 `7F 22 22`). `versionCode 35`,
`versionName 5.4`(실차용 `5.4-systemuid`).

### 1) iDrive 홈으로 켜질 때의 음악 자동 재생

원인은 호출 지점이었습니다. v5.0에서 첫 화면이 분할(SPLIT)에서 iDrive 홈으로 바뀌었는데,
자동 재생 요청(`scheduleAutoPlay`)은 **분할 화면 프리셋을 열거나 창에 앱을 올릴 때만**
(`openPreset` → `launchApp`) 불렸습니다. 홈 화면은 창을 하나도 시작하지 않으므로 요청 자체가
만들어지지 않았고, 그 상태로 시동이 걸리면 음악이 한 번도 시작되지 않았습니다.

- 첫 화면이 분할이 아닐 때(홈·클러스터) 부팅이 끝나면 `startStartupMusic()`이 **설정에서 지정한
  음악 앱으로 같은 자동 재생 요청**을 한 번 냅니다(인트로가 있으면 인트로가 끝난 뒤, 1.5초 후).
- 그 화면에는 창이 없으므로 `autoPlayWanted`의 "그 앱이 아직 창에 놓여 있는지" 조건은 분할
  화면에서만 적용합니다.
- 이미 재생 중이면 아무 신호도 보내지 않는 v4.19 규칙은 그대로입니다.

그리고 **세션이 아예 없는 경우**의 마지막 수단을 하나 더했습니다. v4.19는 미디어 키를 없앴는데,
그 키가 문제였던 것은 **아직 로딩 중인 플레이어의 한가운데로** 배달됐기 때문입니다. 지금은
`getActiveSessions`로 35초를 기다려도 앱이 세션을 하나도 올리지 않았을 때 — 조종할 세션이 없고,
중간에 끊을 로딩도 없는 상태 — 에 한 번만 `KEYCODE_MEDIA_PLAY`를 보내고(`MAX_AUTO_PLAY_KEYS = 1`)
5초 뒤 세션이 올라왔는지 한 번 더 봅니다. 그 세션이 있으면 평소처럼 그 세션으로 재생을 겁니다.
네트워크가 없으면 보내지 않습니다.

### 2) 표준 OBD2 센서 확장 + 지원 PID 맵

- 연결 직후(프로빙 전) `0100`·`0120`·`0140`·`0160`을 한 번씩 읽어 **이 차가 지원하는 표준 PID를
  한 줄로** 로그에 남깁니다(`표준 PID 지원 N개 (00:OK 20:OK …) · 04,05,0B,0C,…`). 어떤 fallback이
  살아 있는지 한 번에 보입니다.
- **`0166` (MAF A/B)** — `g/s = raw / 32`, `kg/h = g/s × 3.6`. `015E`·`0110`이 모두 없을 때 연비
  계산에 들어갑니다(2바이트 짧은 응답도 읽습니다).
- **`0162` (엔진 토크 %)** + **`0163` (기준 토크 Nm)** — 둘 다 오면
  `actualTorqueNm = 기준토크 × % / 100`으로 클러스터의 토크 카드를 채웁니다. DDE의 `22 4500`이
  응답하면 그쪽이 우선입니다. 기준 토크는 세션마다 한 번만 읽습니다.
- **엔진오일 DID 후보**에 `4506`(1바이트 °C) · `4002`·`4004`(`4001`과 같은 1/4 °C) ·
  `5817`·`58EB`(E-series `A-40`)를 추가했습니다. `403B`가 뚫린 차라면 `40xx` 블록이 열려 있을
  가능성이 높습니다.

### 3) 설정 화면 `DID 스캔` 버튼

주행 중에는 절대 돌지 않습니다. 설정 화면에서 버튼을 눌렀을 때만 `MN-OBD` 스레드가 `7DF`로
`22 4000~40FF`, `22 4400~44FF`, `22 4500~45FF`, `22 5700~57FF`, `22 5800~58FF`를 120 ms
타임아웃으로 훑습니다.

- **긍정 응답(`62 xxxx …`)이 온 DID와 원시 바이트만** 로그에 남깁니다 —
  `DID 403B ← 62 40 3B 12`. `NO DATA`·`7F 22 22`는 남기지 않습니다.
- 64개마다 진행 줄, 끝나면 `DID 스캔 완료 · 1280개 질의 · 응답 N개 · 45.2초`.
- 스캔 중에는 일반 폴링이 멈추고(계기는 마지막 값을 유지) 끝나면 즉시 재개합니다. 버튼을 다시
  누르면 그 자리에서 중지하고, 연결이 끊겨 있으면 시작하지 않고 로그에 알립니다.

이걸로 이 차의 DDE가 실제로 어떤 DID를 갖고 있는지가 로그 한 장에 남습니다. 오일·ATF·연료가
계속 `--`인 이유를 추측하지 않고 바로 정할 수 있습니다.

## 5.3 — `7DF` 전용 프로빙·F-시리즈 DID, 그리고 눌리지 않던 세 버튼

실차 피드백(2026-12-04): "차량정보가 안올라와", "독 두 번째 터치 무반응",
"홈 스플릿 네이버맵 이거 버튼 안되고", "음악 앨범아트가 안 나와". `versionCode 34`,
`versionName 5.3`(실차용 `5.3-systemuid`).

### 1) 프로빙은 `7DF` 방송 하나로

실차 설정 화면 로그가 답을 갖고 있었습니다 — `DDE 6F1+12`·`DDE 6F1 12`·`DDE 7E0`은 모두
`NO DATA`, `DDE 7DF 5824`는 `부정 응답 7F 22 22`. ZGW 게이트웨이가 이 유닛에서 라우팅 헤더를
막고 **Mode 22는 브로드캐스트로만** 넘기며, 그 요청에는 모듈이 직접(그 DID는 없다고) 답합니다.

- 프로빙 경로를 `DDE/EGS/KOMBI 7DF` 하나씩으로 줄였습니다. 후보마다 `ATCEA`·`ATSH`·`ATCRA`를
  오가고 `NO DATA`를 기다리던 10여 초가 사라지고, 후보당 타임아웃 350 ms로 끝납니다.
  `6F1`·`ATCEA` 코드는 `Elm327`에 그대로 남겨 두고 기본 프로빙에서만 쓰지 않습니다.
- 후보는 라운드마다 1개씩 묻고, 속도·RPM은 그대로 매 라운드 읽습니다 — 계기판이 느려지지 않습니다.

### 2) F10/F07·N57 실차 검증 DID

- **엔진오일**: `4402`(1바이트 `A*0.75-48`, 2바이트면 `s16*0.1`) → `4408`(`s16*0.1` 또는 켈빈) →
  `4001`(`s16/4`) → 기존 `5806`·`4600`·`D116`·`5805`.
- **DPF**: 수트 `5774`·`403B`·`5870`, 온도 `579B`·`D130`, 상태 `4038`·`4039`(1 이상이면 재생 중).
- **토크**: `4500`(`s16/100` Nm) — 확인되면 클러스터 좌하단 카드가 추정 곡선 대신 DDE 값과
  그 값으로 계산한 출력을 `SPORT DISPLAYS (DDE)`로 표시합니다(없으면 지금처럼 `(EST.)`).
- **MAF**: `015E`·`0110`이 모두 없으면 `4077`(N57 MAF, `u16/100` kg/h)을 읽어 같은 L/h 연비 계산에 넣습니다.
- **ATF/기어/연료**: `4650`·`DA12`, `5881`·`DA0A`·`D031`, `5824`.
- 응답(`DATA`)·부정 응답(`7F 22 xx`)·`NO DATA`를 후보마다 한 줄씩 남기고, 끝나면 요약 한 줄을 남깁니다.

### 3) 눌리지 않던 세 버튼

- **독(ModeRail) 두 번째 터치**: `if (item != selected)`로 막고 있어 SET/APPS/NAVI를 다녀오면
  같은 항목의 다음 터치가 무시됐습니다. 이제 항목이 같아도 항상 `onPick`을 부릅니다. 하이라이트는
  마지막으로 누른 항목이 아니라 지금 화면(`setRailSelected`)이 정합니다.
- **클러스터 우하단 `HOME`·`SPLIT v4.21`·`NAVER MAP`**: 그려만 두고 `onTouchEvent`가 아무것도
  하지 않았습니다. 이제 그린 사각형 그대로 터치를 받아(디자인 좌표 역변환) 홈·분할·네이버 지도
  전체화면으로 연결하고, 미디어 바의 재생/정지 알약도 세션을 재생·일시정지합니다.
- **앨범아트**: 곡이 바뀐 뒤 커버가 아직 null이면 다시 조회하지 않던 조건을 `art == null`까지로
  넓히고, 비트맵이 없는 앱(FLO 등)을 위해 `ALBUM_ART_URI`·`ART_URI`·`DISPLAY_ICON_URI`를
  `content://`·`file://`·`http(s)://`로 읽습니다(2초 타임아웃, 곡당 2회까지만 시도, 320 px 다운샘플).

### 4) 빌드·검증

`assembleSystemuidRelease` → `zipalign` → AOSP `platform` 키 서명(`apksigner verify` 확인) →
`downloads/BMW-MN-Launcher-SystemUID_v5.3.apk`. 단위 테스트 8개 통과 — 미리보기 4개에 더해
`TouchRoutingTest`가 독 6개(두 번씩), 클러스터 숏컷 3개와 재생 알약, 홈의 퀵 칩 5개·`<<`/`||`/`>>`·
카드 본문을 실제 좌표로 눌러 콜백을 확인합니다.

## 5.2 — OBD가 멈추던 두 원인(`ATCEA 00`·프로빙)과 1초 늦던 음악 정보

실차 피드백(2026-12-04): "차량정보가 안올라와. 속도계도 안되고 뭔가 멈춘 느낌이야. 그리고 음악정보
리딩이 왜이렇게 느려? 바로바로 땡겨야지". `versionCode 33`, `versionName 5.2`(실차용 `5.2-systemuid`).

### 1) `ATCEA 00`이 모든 표준 PID를 죽이고 있었다

`withHeader`의 `finally`가 확장 주소를 끄려고 `ATCEA 00`을 보냈습니다. ELM327/vLinker에서 확장 주소를
끄는 명령은 인자 없는 `ATCEA`입니다. `ATCEA 00`은 "확장 주소 = 00"이 되어 어댑터가 이후 모든 요청 앞에
`00`을 붙였고, `010C`·`010D`·`0105`·`0100`이 전부 `NO DATA`가 되었습니다 — 속도계가 멈춘 이유입니다.
같은 이유로 `ATCRA 7FF`도 위험했습니다. `7FF`만 받는 필터가 남으면 `7E8`/`7E9`로 오는 표준 OBD 응답이
전부 버려집니다.

- `finally`는 이제 `ATSH 7DF` → `ATCRA`(인자 없음, 안 되면 `ATAR`) → `ATCEA`(인자 없음) 순서로 풀고,
  세션당 한 번 `0100`으로 확인합니다. 실패하면 `ATCEA`·`ATCRA`를 한 번 더 풀고 그 세션에서는 확장
  주소 경로를 닫습니다.
- `6F1`+`ATCEA` 경로에는 수신 필터를 함께 걸어(`12`→`612`, `18`→`618`, `60`→`660`) 다른 ECU의
  방송이 답에 섞이지 않게 했습니다. 필터를 건 경로는 반드시 위 순서로 풉니다.

### 2) 프로빙·미지원 PID 타임아웃이 폴링을 잡아먹던 문제

- 라운드는 이제 **속도·RPM 두 개**입니다(`POLL_GAP_MS 350 → 100`, 응답 타임아웃 600 ms).
  느린 값은 3라운드에 하나, 전압은 15라운드에 한 번입니다.
- 프로빙은 라운드당 **1개**, 2라운드에 한 번만 돌고 타임아웃은 500 ms입니다. 연결 직후에는 속도·RPM이
  **2라운드 성공할 때까지**(최대 12라운드) 프로빙을 시작하지 않습니다.
- `015C`·`012F`·`015E`/`0110`·`010B`·`0133`은 첫 두 번 응답이 없으면 그 세션에서는 더 묻지 않습니다
  (`StdSkip`) — 미지원 PID 하나가 매번 2.5초를 잡아먹지 않게.
- 프로빙 로그는 후보마다 한 줄씩 남습니다: `DDE 6F1+12 5806 → NO DATA` / `→ 부정 응답 7F 22 31`
  (ECU는 답했지만 DID가 없음) / `→ DATA`. 실차 로그만으로 ECU 도달 여부를 구분하려는 것입니다.

### 3) 음악 정보가 1초 늦던 문제

`NowPlaying`이 1초 폴링만 돌려 곡이 바뀌어도 최대 1초 뒤에 카드가 바뀌었습니다.
`MediaSessionManager.addOnActiveSessionsChangedListener`와 활성 `MediaController`의
`MediaController.Callback`(`onMetadataChanged`·`onPlaybackStateChanged`·`onSessionDestroyed`)을
`MN-Media` 핸들러에 등록해 **곡 변경·재생/일시정지가 즉시** 카드에 반영됩니다. 콜백은 세션 목록이
바뀔 때마다 새 목록으로 다시 걸고, `release()` 때 `MN-Media`에서 모두 해제합니다(중복 등록 없음).
폴링은 500 ms로 남아 진행 바와 콜백 누락 보완만 맡습니다.

### 4) 빌드

`assembleSystemuidRelease` → `zipalign` → AOSP `platform` 키 서명(`apksigner verify` 확인) →
`downloads/BMW-MN-Launcher-SystemUID_v5.2.apk`. 단위 테스트 4개 통과(`PreviewRenderTest`).

## 5.1 — 지도가 보이게, OBD 확장값이 나오게, 계기판을 실차에 맞게

실차(2026-12-04, MEKEDE MN-L) 사진에서 확인된 세 가지를 고쳤습니다.
`versionCode 32`, `versionName 5.1`(실차용 `5.1-systemuid`).

### 1) 홈 화면의 네이버 지도가 검게 가려지던 문제

`IdriveHomeView.drawContent()`가 매 프레임 `0…2560` 전체를 불투명 `#FF0A0E16`로 먼저 칠하고 있었습니다.
`mapLive`가 되면 그 위에 지도 대신 그려지던 대체 화면만 빠지고, 이 사각형은 그대로 남아 아래의
지도 `TextureView`를 100 % 가렸습니다 — 사진 속 오른쪽 절반이 검정이던 이유입니다.
이제 **지도가 살아 있으면 불투명 바탕은 그리지 않고** 스크림만 남깁니다(`0…480` 불투명,
`480…920` 투명 그라데이션, `920…2560` 완전 투명). 프리뷰 테스트가 같은 조건을 픽셀로 검사합니다
(`iDriveHomeOverLiveMap`).

- `NAVER MAP` 칩과 홈 화면의 `NAVI` 레일은 이제 **네이버 지도를 전체화면으로** 엽니다. 홈의 지도는
  같은 앱의 가상 디스플레이 사본이라, 그 사본을 먼저 닫아야 안내 음성이 두 번 들리지 않습니다.
  다른 화면에서 `NAVI`를 누르면 예전처럼 홈의 지도를 앞으로 가져옵니다.
- 홈으로 돌아오면(`onResume`) 지도가 오른쪽 사각형에 다시 붙습니다.
- 상단 카드의 `km/h`가 한 자리 속도 숫자에 붙어 보이던 간격을 15 px로 벌렸습니다.

### 2) OBD 확장값(`ENG OIL`·`ATF`·`DPF`·`ECON`·`FUEL LEVEL`·`GEAR`)이 `--`이던 문제

`ATRV`·`0105`·`010C`·`010B` 같은 표준 PID는 실차에서 정상이었으므로, 문제는 BMW 모듈에 묻는
`22 xxxx`(UDS) 요청 쪽이었습니다. v4.21은 `ATSH` 없이 기본 브로드캐스트로 물었고, F-시리즈의
DDE/EGS/KOMBI는 그 주소로는 답하지 않습니다.

- `Elm327.withHeader(header, cea, cra) { … }` — 모듈 주소를 잡고 **반드시 되돌리는** 헬퍼.
  `ATSH`+`ATCEA`(D-CAN 확장 주소), 주소 바이트를 요청에 직접 넣는 경로(`12 22 58 06`),
  11비트 UDS(`7E0`/`7E1`), 마지막으로 브로드캐스트까지 시도합니다.
  `ATCEA`를 모르는 어댑터는 `?`를 받는 즉시 그 경로를 포기하고, 복구 여부는 세션당 한 번 `0100`으로
  확인합니다(확장 주소가 남아 표준 PID가 죽는 사고를 막기 위해).
- 연결할 때마다 **한 번만** 후보를 프로빙해 응답하는 `DID`+경로를 캐시하고(`ObdManager`),
  이후 폴링은 그 한 경로만 읽습니다. 프로빙은 폴링 사이에 몇 개씩 나눠 하므로 속도·RPM은 늦지 않고,
  결과는 `ObdLog`에 한 줄로 남습니다(`프로빙 완료 · 오일=… · ATF=…`).
- 값은 **두 번 읽어 확인**하고 온도는 한 번에 12 °C 이상 뛰면 버립니다. 해석이 안 되는 후보는
  버리고 `--`를 유지합니다 — 그럴듯하지만 틀린 숫자를 만들지 않기 위해서입니다.
- 연비는 `015E` → `0110`(MAF) 순서 그대로입니다. DDE 분사량 DID는 근거가 확실한 번호가 없어
  넣지 않았습니다(틀린 DID는 틀린 연비가 됩니다).

### 3) 계기판(M View)

- `SPEED` 숫자를 150 → 190 px로 키우고, 세 자리(`188`·`260`)가 리본 게이지와 가운데 카드에
  닿지 않도록 위치를 다시 잡았습니다(프리뷰 3장으로 확인).
- 속도·RPM 숫자 뒤의 회색 고스트 세그먼트(`888`/`8888`)를 없앴습니다.
- **눈금 펄스가 안 보이던 원인 두 가지**를 고쳤습니다. ① 눈금을 그리는 쪽이 펄스 배열을 아예 읽지
  않아 크기·색이 늘 같았고, ② "펄스 없음"을 `Long.MIN_VALUE`로 표시해 `now - MIN_VALUE`가
  넘쳐 `hasPulseRunning()`이 항상 참이었습니다. 이제 지나간 눈금은 **1.75배 + 네온색**으로 0.3초
  커졌다 돌아오고, 표시값을 0.22초 동안 이어 붙여(`displaySpeed`/`displayRpm`) 1초에 20 km/h씩
  뛰는 폴링에서도 사이 눈금을 전부 통과하며 펄스가 걸립니다.
- 가운데 큰 사선박스 안의 6칸 카드를 **박스의 사선에 맞춰** 배치했습니다. 각 행의 y에서 박스 좌우
  경계를 구해 좌우 여백을 같게 두고, 아래 여백을 20 → 26 px로 넓혔습니다(이전에는 2 px).

### 4) 빌드

`assembleSystemuidRelease` → `zipalign` → AOSP `platform` 키 서명(`apksigner verify` 확인) →
`downloads/BMW-MN-Launcher-SystemUID_v5.1.apk`. 프리뷰는 `downloads/BMW-MN-Launcher-v5.1-*.png`.

## 5.0 — 세 화면: iDrive 8.5 홈 · M Sport 클러스터 · v4.21 분할

사용자 요청(2026-12-03~04): iDrive 8.5 Zero-Layer 홈(네이버 지도 배경)과 M View 클러스터를 더하고,
기존 v4.21 분할 화면을 그대로 남긴 채 **레일·독 버튼 하나로 세 화면을 오가게** 한다.
`versionCode 31`, `versionName 5.0`(실차용 `5.0-systemuid`). v4.21은 `v4.21` 태그로 보존했다.

### 1) 세 화면

| 모드 | 내용 |
|---|---|
| `IDRIVE_HOME` (기본 시작) | 네이버 지도 가상 디스플레이(`x 480…2560`, 전체 높이) + 좌측 스크림 페이드, 좌측 QuickSelect 카드 3장(OBD 6칸·미디어·주행), 우측 상단 시계/GEAR/SPEED/RPM 카드, 상단 중앙 턴바이턴 카드, 하단 퀵바 5개 |
| `SPORT_CLUSTER` | 좌 `SPEED` 리본 게이지(`0~260`)·우 `RPM` 리본 게이지(`0~5.5`)·중앙 `GEAR / ZF 8HP` + 2×3 텔레메트리 카드·좌하 `TORQUE/POWER`·우하 `BOOST/ECONOMY`·하단 미디어 바 |
| `SPLIT` | v4.21 그대로(상단 F1 바 + 독 + 좌우 분할). 독 위에 `iD`·`M` 버튼만 추가 |

시작 화면은 설정 > 시작 화면에서 고른다. 레일(홈·분할·내비·카·앱·설정)은 폭 104px, 라벨은 굵은
Orbitron + `textSkewX -0.15`로 실차에서 한눈에 읽히게 했고, 아이콘·라벨은 `FontMetrics`로 슬롯
정중앙에 놓는다.

### 2) 홈 화면

* 지도는 **진짜 앱**이다: `HomeMapDisplay`가 분할 화면과 같은 `DisplayHost`(platform/Shizuku/local)로
  `TRUSTED` 가상 디스플레이를 만들어 `TextureView`에 그린다. 새 Surface = 새 디스플레이(v4.5 규칙).
* 지도 왼쪽은 `#FF0A0E16 → 투명` 가로 그라데이션 스크림으로 카드 뒤에서 사라진다(`x 480…920`).
* 상단 위젯 우측 상단의 `///M` 마크는 `hud_m_only.png` — 사용자의 `hud_top_bar.png`에서 **원형 마크와
  `BMW Motorsport` 글자만 빼고** 삼색 사선 + M 레터링만 크롭하고 검정 배경만 투명화한 것이다.
* 턴바이턴: `NavigationListenerService`가 `com.nhn.android.nmap`의 진행 중 알림(extras + RemoteViews
  `setText`)에서 거리·안내문·방향·신호등 남은 초를 읽어 `NaviState`로 발행하고, 홈의 상단 중앙 카드가
  안내 중일 때만 표시한다. 신호등은 1초 카운트다운(`lightAt` + `elapsedRealtime`).
  SystemUID 빌드는 시작 시 `enabled_notification_listeners`에 스스로 등록을 시도하고, 안 되면 설정의
  버튼으로 시스템 목록을 연다.
* 미디어 카드는 `MediaSessionManager`의 실제 세션(앨범아트·곡·진행바·`<<`/`||`/`>>`)을 `MN-Media`
  스레드에서 1초마다 읽는다.

### 3) M 클러스터

* **리본 게이지**: 칸칸이 막대가 아니라 바깥/안쪽 두 폴리라인(`out`, `inn`)으로 만든 연속 띠다.
  바깥 실버 프레임 + 끝단 윙 라인만 그리고, 내부는 띠 축을 따라 시안→블루→퍼플→레드(SPEED),
  시안→블루→앰버→레드(RPM) 그라데이션이 채워지며 안쪽으로 `alpha = 215·(1-w)^1.65`로 녹아든다.
  현재 값에는 **비스듬한 BMW M 레드 레이저 바늘**(글로우 + 코어 + 팁 핫스팟)이 선다.
  눈금 숫자는 띠 안쪽(`w ≈ 0.42`)에 있고, 바늘과 같은 `value/max` 선형 보간을 쓴다.
  눈금을 지나칠 때마다 260ms 동안 그 숫자가 **1.0× → 1.75× → 1.0×** 로 커졌다 돌아오며 네온 색으로
  번쩍인다(스윕 세레모니 중에도, 주행 중에도).
* 중앙: `GEAR / ZF 8HP` + 2열×3행 각진 카드(`COOLANT TEMP`·`DPF STATUS`·`ENGINE OIL`·`BATTERY`·
  `ATF (8HP)`·`FUEL LEVEL`) + 11칸 세그먼트. 차량 사진은 넣지 않는다(사용자가 v7 레이아웃 선택).
* 좌하 카드에 `TORQUE`(Nm)·`POWER`(HP) — 530d 토크 곡선(1,500~3,000rpm 560Nm)에서 추정하고
  `hp = Nm×rpm/7127`로 서로 어긋나지 않게 계산한다. 우하 카드는 `BOOST`·`ECONOMY`.
* 상단 M View 바: `hud_m_only.png` + `BMW 530d GT / F07` + 12칸 시프트 라이트 + 시계.

### 4) 전환 연출

`HOME ↔ CAR` 전환은 320ms `PathInterpolator(0.22, 1, 0.36, 1)` 크로스페이드 + 슬라이드/스케일,
상단에 **M 3색 광선**(`MTransitionSweep`)이 스쳐 지나가고, 카드는 340ms 스태거로 밀려 들어온다.
클러스터에 들어갈 때는 게이지가 0에서 현재 값까지 450ms 스윕한다. **분할 화면은 크로스페이드만**
한다(살아 있는 가상 디스플레이의 Surface를 움직이면 v4.5 규칙에 걸린다). 나갈 때 `INVISIBLE`로만
두고 detached 하지 않는다.

### 5) 미리보기 렌더

`app/src/test/.../PreviewRenderTest.kt`가 Robolectric(네이티브 Skia) 위에서 두 화면을 실제
2560×720으로 그리고 `build/previews/`에 PNG로 남긴다 — 코드와 같은 경로로 그린 그림이다.

    gradle testSystemuidDebugUnitTest --tests '*PreviewRenderTest*'

이 작업 환경에는 에뮬레이터/시스템 이미지가 없어, 화면 렌더는 이 방식으로 확인한다.

## 4.21 — F1 스타일 상단 HUD: 8칸 계기 · 기어 · 속도/RPM 게이지

사용자 요청(2026-12-03): 확정된 시안 `HUD-F1-concept-full-v18.png` / `HUD-F1-concept-compare-v18.png` 를 그대로 앱에 올리고,
vLinker로 읽는 값을 8종으로 늘려 달라. HUD는 이제 **떠 있는 그림이 아니라 화면 맨 위의 진짜 바**다.

### 1) 레이아웃: 바가 차지한 만큼 창이 내려간다

`activity_launcher.xml` 의 최상위가 세로 `column` 이 되고, 그 첫 칸이 `topHudHost`(HUD 바), 두 번째 칸이
독+분할 창을 담는 `rootRow`(`0dp` + `weight=1`)다. 바 높이는 `ui/TopHud.heightFor()` 가 정한다 —
**화면 짧은 변의 10%**(2560×720에서 72px)를 쓰되, F1 배치가 필요로 하는 폭(`화면 폭 / 21.5`)을 넘지 않게 잘라
좁은 화면(세로 폰·LD플레이어)에서도 8칸이 뭉개지지 않는다. 바 안의 모든 치수는 바 높이의 비율이라 화면이
작아져도 같은 그림이 작아질 뿐이다.

* 바는 `clickable=false`·`focusable=false`·`focusableInTouchMode=false` 이고 `onTouchEvent` 를 소비하지 않는다.
* 부팅 인트로가 도는 동안 바는 `INVISIBLE` 이다(`GONE` 이면 창이 위로 올라가 가상화면이 리사이즈된다).
* 설정·앱 서랍처럼 슬롯이 없는 화면에서는 바를 창 최상단에 얹고 그 화면 루트에 같은 높이의 위쪽 여백을 준다 —
  뒤로가기 헤더가 바 밑에 깔리지 않는다.

### 2) 8칸 고정폭 계기

`BATT | COOLANT | ENG OIL | ATF | BOOST | DPF | ECON | FUEL`. 왼쪽 끝부터 시계 앞까지를 **정확히 8등분**한
고정 폭 셀로, 자릿수가 늘거나 `DPF REGEN` 으로 라벨이 길어져도 옆 칸이 밀리지 않는다(라벨만 그 칸에서 0.82배로
줄어든다). 칸 사이에는 1px 세로 구분선(`#37FFFFFF`)이 있고, 값이 없는 칸은 회색 `--` 로 남는다.

| 칸 | 값 | 출처 |
|---|---|---|
| BATT | 배터리 전압 | `ATRV` |
| COOLANT | 냉각수 온도 | `0105` |
| ENG OIL | 엔진오일 온도 | `015C` |
| ATF | 미션오일 온도 | BMW UDS `22 4650` (`byte × 0.75 − 48`) |
| BOOST | 부스트압 bar | `010B` − `0133` |
| DPF | 포집량 g (재생 중이면 주황 `DPF REGEN`) | BMW UDS `22 5774` · `22 579B` |
| ECON | 실시간 연비 km/L | `015E`(또는 `0110` + 차속) |
| FUEL | 연료 잔량 % | `012F` |

### 3) 오른쪽 F1 영역 — 전부 같은 28.3° 기울기(`tan θ = 28/52`)

* **BMW M 배지**: 청록 테두리(`#F538AFF0`) 평행사변형, 안쪽은 왼쪽 `#D25C626E` → 오른쪽 `#F00E1118` 그라데이션.
  안의 원형 마크·M 스트라이프·`BMW Motorsport` 는 `hud_top_bar.png` 에서 잘라낸 `hud_badge_bmw.png` 이며,
  **원형 마크 내부의 검은 링은 알파 합성으로 살려 두었다**(검정을 투명 처리하면 링까지 사라진다).
* **GEAR**: 같은 기울기의 작은 사선 박스. `P/R/N/D1~D8/S1~S8`, D는 청록·S는 주황·R은 노랑·N/P는 흰색.
* **SPEED / RPM**: `dseg7_modern_bold_italic` 7세그먼트 + 희미한 `888`/`8888` 고스트, 속도·회전수 비율에 따라
  색이 변하는 값(시안과 같은 네온 그라데이션)과 **28칸 / 34칸 사선 디지털 게이지**. 게이지의 색은 칸 위치가
  그라데이션 위 어디인지로 정해지므로, 차오른 칸은 시안처럼 청록 → 초록 → 노랑 → 주황 → 빨강으로 이어진다.
  만재는 300 km/h · 6500 rpm (시안의 118 / 4200이 그 자리에 놓이는 눈금).

### 4) OBD: 8종 폴링과 BMW UDS

`MN-OBD` 스레드 하나가 어댑터를 소유하는 v4.20 구조는 그대로다(UI 스레드 블로킹 없음). 한 라운드에
`ATRV`·`010C`·`010D`(운전자가 바로 보는 값)를 읽고, 나머지는 **10칸 회전 목록에서 두 개씩** 읽는다 —
냉각수·엔진오일·흡기압·연료량·기어·연료유량·미션온도·흡기압·DPF·대기압 순으로 돌아 약 5초에 한 바퀴.
`NO DATA`/`?`/`7F 22 …` 는 오류가 아니라 그 값만 건너뛰고 이전 값을 유지하며, 어댑터가 없으면 모든 칸이 `--` 다.

**기어**는 EGS가 답하면 그 값을(`EGS`), 답하지 않으면 속도·회전수 비율로 추정한다(`RPM`).
ZF 8HP의 각 단 기어비 × 최종감속 2.81 × 바퀴 둘레로 단마다 기대 `rpm/km/h` 를 계산해 12% 안에서 가장 가까운 단을
고르고, 20 km/h 미만(토크컨버터 슬립 구간)에서는 추정하지 않는다. 어디서 온 값인지는 설정 화면에 그대로 적힌다.

**DPF 재생**은 필터 온도(`22 579B`)가 500°C 이상이면 재생 중으로 본다(온도를 못 읽으면 포집량 24 g 이상을 기준으로).
그때 칸 라벨이 주황 `DPF REGEN` 으로 바뀌고 값도 주황이 된다.

### 5) 실차 확인 포인트

`adb logcat -s MNOBD` 또는 설정 → `OBD 진단` 의 로그에서:

1. `22 4650` 이 답을 주는지 — 답이 없으면 ATF 칸이 `--` 로 남는다(이 올인원에서 mode 22는 기능 브로드캐스트 `7DF` 로 보낸다).
2. 기어가 `(EGS)` 인지 `(RPM)` 인지 — `RPM` 이면 비율 추정이 돌고 있다는 뜻이고, 표시 단수가 실제와 맞는지 보면 된다.
3. `22 5774` 가 답을 주면 DPF 칸에 g 값이, 재생 중이면 주황 `DPF REGEN` 이 뜬다.
4. HUD 아래 분할 창이 바에 가리지 않는지(창 사각형이 바 밑에서 시작), 바를 눌러도 창의 터치가 그대로인지.

## 4.20 — vLinker BM+ 진단 연동: BLE로 먼저 붙고, 0000 펌웨어는 PIN 1234로 넘긴다

사용자 요청(2026-12-03): v4.19가 실차에서 ANR 없이 도는 것을 확인하고 *"다음 단계인 Vgate vLinker BM+ 연동 업그레이드"* 를 맡겼다.
어댑터는 이미 차에 꽂혀 있고, 올인원 블루투스 목록에는 `vLinker BM-Android`(Classic)와 `vLinker BM-IOS` / `vLinker BM+`(BLE)가 잡힌다.

### 왜 그냥 페어링하면 안 되나

vLinker BM+의 시작 안내서는 Android에게 **`vLinker BM-Android`를 PIN `1234`로 페어링**하라고 한다.
그런데 이 올인원의 `BT1731` 블루투스 펌웨어는 페어링 창에 **무조건 `0000`을 자동 입력**한다.
사용자가 BimmerLink로 시도했을 때 `vLinker BM-Android`가 페어링 도중 거절되며 목록에서 사라진 것이 그 결과다.

그래서 v4.20은 **두 경로**를 모두 갖고, 자동 연결은 **페어링이 필요 없는 BLE를 먼저** 시도한다.

| | 경로 A — BLE (먼저) | 경로 B — Classic SPP (폴백) |
|---|---|---|
| 대상 | `vLinker BM-IOS` / `vLinker BM+` | `vLinker BM-Android` |
| 페어링 | **없음** (GATT 직결) | **PIN 1234** 강제 |
| 붙는 방식 | 이름으로 스캔 → `connectGatt` → 서비스 탐색 → notify/write 선택 | `createBond` → `ACTION_PAIRING_REQUEST`를 priority 1000으로 받아 `setPin("1234")`+`setPairingConfirmation(true)`+`abortBroadcast` → RFCOMM |
| 실패 시 | Classic으로 넘어감 | 오류를 로그에 남기고 5→10→20→30초 간격 재시도 |

### BLE 특성 선택

vLinker/Vgate 계열은 보통 `FFF0` 프로필(`FFF1` notify, `FFF2` write)을 쓰지만, 펌웨어에 따라 `FFE0`/`FFE1`, Nordic UART도 나온다.
그래서 UUID를 고정하지 않고 **점수로 골라** 연결한다(선택한 서비스·특성 UUID는 설정 화면 로그에 그대로 남는다).
CCCD(`2902`) 쓰기는 GATT 콜백(메인 스레드)이 아니라 `MN-OBD` 스레드에서 한다 — 콜백 안에서 자기 콜백을 기다리면 메인 스레드가 멈추기 때문이다.

### 읽는 값과 주기

`ATZ` → `ATE0` → `ATL0` → `ATS0` → `ATH0` → `ATSP0` 로 초기화하고 `ATI`로 어댑터를 확인한 뒤, 약 1.5~2초 주기로 아래를 번갈아 읽는다.

| 명령 | 값 | 변환 |
|---|---|---|
| `ATRV` | 배터리 전압 | `12.6V` 그대로 |
| `0105` | 냉각수 온도 | `A - 40` °C |
| `010C` | 엔진 RPM | `((A×256)+B) / 4` |
| `010D` | 차속 | `A` km/h |
| `010B` | 흡기압(MAP) | `A` kPa |

`NO DATA`·`?`·`STOPPED`·`UNABLE TO CONNECT`는 오류가 아니라 그 값만 건너뛴다(지난 값을 유지).
쓰기가 연속 3회 실패하면 링크가 죽은 것으로 보고 닫은 뒤 재시도한다.

### 상단 HUD

OBD가 **실제로 연결되어 유효한 값이 들어올 때만** BMW 마크 **오른쪽**에 `14.2V | 88°C` 배지를 띄운다(왼쪽은 기존 Orbitron 시계).
값이 없거나, 설정에서 HUD 표시를 끄거나, 연결이 끊기면 배지는 사라지고 **v4.19와 똑같은 화면**이 된다. 메뉴가 열려 시계가 숨을 때는 배지도 같이 숨는다.

### 설정 화면

`OBD 진단 (vLinker)` 절에 스위치 두 개(자동 연결 / HUD 표시), 버튼 네 개(`vLinker 검색·연결`, `BLE 연결`, `PIN 1234 페어링`, `연결 해제`), 저장된 어댑터 주소·경로, 실시간 상태(전압·냉각수·RPM·차속·흡기압), 그리고 **최근 로그 12줄**이 있다.
실차에서 "왜 안 붙는지"를 사용자가 그 자리에서 보고 스크린샷으로 남길 수 있게 한 것이다. 같은 로그는 logcat 태그 `MNOBD`로도 나온다.

### 스레드·ANR

모든 블루투스 호출(스캔·페어링·GATT·소켓·AT 명령)은 `MN-OBD` 스레드 하나에서만 일어난다.
`BluetoothGattCallback`은 플랫폼이 메인 스레드로 배달하므로, 그 안에서는 **바이트 큐 적재와 UUID 선택만** 하고 기다리지 않는다.
가상화면·터치 라우팅·자동재생·HUD 코드는 손대지 않았다.

### 바뀐 파일

- `obd/ObdStatus.kt` (신규) — 상태 스냅샷·단계.
- `obd/ObdLog.kt` (신규) — 120줄 링 버퍼 + logcat `MNOBD`.
- `obd/ObdLink.kt` (신규) — `ObdLink`, `ClassicLink`(SPP + 채널1 폴백), `BleLink`(스캔·GATT·특성 선택), `ObdNames`.
- `obd/BluetoothPairing.kt` (신규) — PIN 1234 강제 페어링 수신기, Classic 검색·페어링.
- `obd/Elm327.kt` (신규) — AT 초기화, PID 파싱(공백/붙여쓰기 응답 모두).
- `obd/ObdManager.kt` (신규) — `MN-OBD` 워커, 자동 재연결, 리스너.
- `AndroidManifest.xml` — `BLUETOOTH(_ADMIN)`(≤30), `BLUETOOTH_SCAN`(`neverForLocation`), `BLUETOOTH_CONNECT`, `ACCESS_FINE_LOCATION`(≤30), `BLUETOOTH_PRIVILEGED`, `uses-feature` 2개.
- `data/Settings.kt` — `obdEnabled`, `obdHud`, `obdAddress`, `obdAdapterName`, `obdTransport`.
- `SettingsActivity.kt`, `res/layout/activity_settings.xml`, `res/values/strings.xml` — OBD 절·버튼·로그·권한 요청.
- `ui/TopHud.kt`, `res/layout/view_top_hud.xml` — 전압·냉각수 배지.
- `LauncherActivity.kt` — `ObdManager` 시작·리스너·HUD 반영, `onDestroy` 정리.
- `app/build.gradle.kts` — `versionCode 29`, `versionName "4.20"`.

### 실차 확인 포인트

1. 설정 → `OBD 진단` → `vLinker 검색·연결` → 로그에 `BLE: 발견 vLinker …` → `GATT 연결됨` → `ATI → ELM327 …` 가 보이는지.
2. BLE가 안 되면 `PIN 1234 페어링` → `페어링 요청 … variant=0 → PIN 1234` 와 `페어링 성공` 이 보이는지. 실패하면 로그가 `페어링 요청이 오지 않았습니다` 인지 `PIN이 거절되었습니다` 인지가 다음 수정의 단서다.
3. 상단 HUD에 `12.4V · 8x°C` 가 뜨고, 시동을 걸면 전압이 13.8~14.4V로 올라가는지.
4. 연결을 끊으면 배지가 사라지고 v4.19 화면으로 돌아오는지.

## 4.19 — 부팅 시간을 맞추는 대신, 앱이 준비되면 그 세션으로 재생

사용자 제보(2026-12-03): v4.18을 실차에 올린 뒤에도 **"FLO이(가) 응답하지 않음"** 이 다시 떴고,
*"딜레이를 주는 건 부팅 시간이 그때그때 달라서 의미가 없는 것 같고, 다른 방식으로 재생 방식을 바꿔봐"*.

### 왜 v4.18로도 안 됐나

v4.18은 "이미 재생·버퍼링 중이면 키를 보내지 않는다"까지 갔지만, **보내는 신호 자체가 여전히 미디어 키**였습니다.
`AudioManager.dispatchMediaKeyEvent(KEYCODE_MEDIA_PLAY)`는 시스템 전역 미디어 버튼으로 취급되어
미디어 세션 서비스를 거쳐 **플레이어의 메인 스레드에서 키 이벤트로 처리**됩니다. 부팅 직후의 플레이어는 바로 그
메인 스레드에서 스플래시·DB·스트림을 준비하고 있고, 거기에 키 이벤트가 들어가는 것이 ANR입니다.
키를 몇 초 뒤에 보낼지로는 해결되지 않습니다 — 이 차의 부팅 시간은 주행마다 다릅니다(사용자 지적).

### 새 방식

이제 **때를 짐작하지 않고 앱을 지켜봅니다.**

1. 음악 앱을 창에 올린 뒤 **1초 간격으로 최대 35초** 동안 `MediaSessionManager.getActiveSessions` 로
   그 앱이 자기 `MediaSession`을 올렸는지 확인합니다. 세션이 없으면 **아무것도 보내지 않습니다** —
   앱이 아직 준비 중이라는 뜻이고, 보낼 곳도 없다는 뜻입니다.
2. 이미 **재생·버퍼링·접속·빨리감기·되감기** 중이거나, 오디오 믹서에 이미 시작된 플레이어가 있으면
   **아무 신호도 보내지 않고 끝냅니다**.
3. 세션이 있고 **PAUSED·STOPPED·NONE** 일 때만 `MediaController.transportControls.play()` 를 **1회** 호출합니다.
   미디어 키가 아니라 앱 자기 세션으로 가는 바인더 요청 한 번입니다.
4. 그 요청 뒤 **4초** 뒤에 한 번 더 확인해서, 그래도 멈춰 있으면 **1회만 더** 요청합니다(요청당 최대 2회).
5. `getActiveSessions` 가 권한·리스너 제한으로 답하지 못하거나, 6초가 지나도 세션이 없으면
   앱의 **`MediaBrowserService`** 에 붙어 세션 토큰을 받아 같은 방식으로 요청합니다(요청당 최대 2회 연결).
6. **비율 변경·프리셋 재적용(리사이즈)은 신호를 전혀 보내지 않습니다.** v4.14부터 그때 앱은 꺼지지 않으므로,
   재생 중이던 곡은 그대로이고 멈춰 있던 곡은 사용자가 멈춘 것입니다.

| | v4.18 | v4.19 |
|---|---|---|
| 보내는 신호 | `dispatchMediaKeyEvent(KEYCODE_MEDIA_PLAY)` (미디어 키) | `MediaController.transportControls.play()` (앱 세션 직접) |
| 보내는 때 | 설정한 딜레이 + 상태 확인 | **앱이 자기 세션을 올린 뒤** (1초 폴링, 최대 35초) |
| 재생·버퍼링 중이면 | 키를 보내지 않음 | 그대로 (동일) |
| 최대 횟수 | 2회 (5초 간격) | **2회 (4초 간격)** |
| 리사이즈 시 | 7초 뒤 1회 (무음일 때) | **없음** |
| 세션이 안 보이면 | — | `MediaBrowserService` 로 토큰 획득 시도 |
| 실행 스레드 | `MN-MediaKey` | `MN-MediaCtl` (조회 포함 전부) |
| 설정의 딜레이 | 0~15초 슬라이더 | **없음** (슬라이더 제거) |

### 바뀐 파일

- `LauncherActivity.kt` — 자동 재생 체인 전면 교체(`scheduleAutoPlay` → `pollAutoPlay` → `probePlayer` →
  `sendTransportPlay` → `dispatchPlay` → `verifyAutoPlay`), `browseForPlayer`(MediaBrowser 경로),
  `readPlayer`/`sessionsOf`/`mixerHasStartedPlayer`, 전용 스레드 `MN-MediaCtl`(`postToMediaThread`).
  `onPaneRelayout` 은 로그만 남기고 아무 신호도 보내지 않습니다.
- `AndroidManifest.xml` — `MediaBrowserService` 서비스 조회용 `<queries>` 추가.
- `data/Settings.kt`, `res/layout/activity_settings.xml`, `res/values/strings.xml` — 자동 재생 딜레이 설정 제거
  (남아 있는 저장값은 읽지 않습니다).

### 함께 점검한 것 (전수)

- `dispatchMediaKeyEvent`·`KEYCODE_MEDIA_*` 를 보내는 코드는 저장소에 **0건**입니다(주석 제외).
- 메인 스레드에서 미디어 세션·플레이어 상태를 조회하던 코드도 0건 — 조회·요청은 모두 `MN-MediaCtl` 스레드입니다.
- 가상화면(`VirtualDisplayEngine`), 터치(`SystemTouchInjector`·`VirtualTouchRouter`), `TaskMover`,
  `WindowService` 는 v4.17·v4.18에서 손본 상태 그대로이며, 새로 앱의 메인 스레드를 건드리는 경로는
  `MediaBrowserService` 연결(요청당 최대 2회, 6초 간격) 하나뿐입니다.
- SplitEngine/가상화면·터치 라우팅·상단 HUD·프리셋·후진 복귀 코드는 건드리지 않았습니다.

### 확인용 로그(`adb logcat -s MNLauncher | grep "auto play"`)

```
auto play: watching com.flo (reason=OPEN, waitNetwork=true)
auto play: com.flo is already playing or preparing (session=true); not sending anything   ← 이미 재생 중
# 또는
auto play: asking com.flo to play (1/2, reason=OPEN)
auto play: play via session for com.flo (state=2, sent=true)
auto play: com.flo took the request and is playing or preparing
# 세션이 끝까지 안 올라오면
auto play: com.flo raised no MediaSession in 35012ms; leaving it alone
```

### 실차에서 확인할 것

1. 부팅 후 FLO 창 위에 **"응답하지 않음"이 뜨지 않는지** (가장 중요).
2. FLO가 예전처럼 **자동으로 재생되는지** — 세션이 늦게 올라오면 최대 35초까지 기다립니다.
3. 이미 재생 중이던 곡을 **멈추거나 처음으로 되돌리지 않는지**.
4. 비율 변경·프리셋 재적용 후 **재생이 그대로인지** (이제 신호를 보내지 않습니다).
5. 설정의 **"데이터 연결된 뒤에 재생"** 스위치 동작 (딜레이 슬라이더는 없어졌습니다).

### APK 파일명

- `BMW-MN-Launcher-SystemUID_v4.19.apk` / `BMW-MN-Launcher-SystemUID.apk` — 실차용, AOSP `platform` 키 서명

## 4.18 — 재생 중인 FLO에 "응답하지 않음"이 뜨던 문제 (가상화면·자동재생 전수 점검)

사용자 제보(2026-12-02): 사진 한 장 — FLO 화면이 그대로 그려져 있고 재생 바에는 `||`(재생 중)가 떠 있는데,
그 위에 시스템의 **"FLO이(가) 응답하지 않음 · 앱 닫기 / 대기"** 창이 떠 있었습니다. 그리고
*"Flo뿐만아니고 다른앱도 문제 될수있으니까 잘검토해"*, *"뭔 음악자동재생 코드에서 문제가 생기는듯"*.

사진이 원인의 절반을 말해 줍니다. **앱은 소리를 내고 있었고 화면도 그려져 있었는데** 시스템은 그 앱의
메인 스레드가 입력에 답하지 않는다고 판단한 상태입니다. 그런 모습이 나오는 길은 두 가지였고, 둘 다 런처가
만들고 있었습니다. (세 번째·네 번째는 같은 조사에서 함께 찾은, 다른 앱에도 그대로 해당되는 원인입니다.)

### 원인 1 — 앱이 그리던 표면이 사라진 뒤에도 가상화면이 그 표면을 계속 물고 있었다

`engine/VirtualDisplayEngine.kt`의 `onSurfaceTextureDestroyed()`는 TextureView의 `SurfaceTexture`와 그 위의
`Surface`를 즉시 `release()`한 뒤 `true`를 돌려주면서, 그 판의 `VirtualDisplay`에는 `setSurface(null)`을 하지
않았습니다.

런처가 다른 창에 가려지거나(후진 카메라·다른 앱·차량 메뉴), 비율이 바뀌어 TextureView가 갈아 끼워지거나,
엔진이 다시 만들어질 때 TextureView의 소비자는 사라집니다. 그런데 가상화면은 그 BufferQueue에 계속 프레임을
밀어 넣습니다. 앱 입장에서는 **자기가 그리는 창의 출력이 영원히 돌아오지 않는 상태**가 되고, RenderThread가
`dequeueBuffer`에서 멈춘 뒤 메인 스레드도 프레임 동기화에서 입력을 처리하지 못합니다. 시스템은 그것을
"응답하지 않음"으로 판정합니다 — 그때 화면에는 앱의 마지막 프레임이 그대로 남아 있으므로, 사진처럼 **멀쩡해
보이는 앱 위에 ANR 창**이 뜨는 것입니다.

수정 (`engine/VirtualDisplayEngine.kt`):

- `onSurfaceTextureDestroyed()`가 표면을 해제하기 **전에** 그 판의 디스플레이를 표면에서 떼어 냅니다
  (`host.setSurface(displayId, null)`, 새 `detachSurface()`). 이제 표면이 사라지면 앱은 잠시 "출력 없음"
  상태일 뿐, 죽은 큐에 그리지 않습니다.
- 엔진을 내릴 때(`release()`)도 판의 디스플레이를 먼저 떼고 나서 해제합니다. 셰이더·엔진 전환처럼 런처가
  자신의 디스플레이를 통째로 버리는 순간에도 앱이 죽은 큐를 붙들지 않습니다.
- 돌아오는 길은 v4.15 그대로입니다. 새 표면이 생기면 제자리 재부착(`setSurface` → `resize`)으로 다시 그립니다.

### 원인 2 — 리사이즈·프리셋·복귀가 겹칠 때마다 PLAY 키가 최대 4번씩 나갔다

`LauncherActivity`의 자동 재생은 **`AudioManager.isMusicActive` 하나만** 보고 "아직 안 울리니 키를 더 보내자"를
판단했습니다. 스트리밍 앱은 재생 명령을 받고 **버퍼링·접속 중일 때 오디오 출력이 없습니다** — 즉 키를 이미
받아 열심히 준비하고 있는데도 "무음"으로 읽혔고, 2초 간격으로 최대 4번까지 같은 키가 다시 들어갔습니다.
그 키는 앱의 `MediaSession`을 거쳐 **앱의 메인 스레드**에서 처리됩니다. 준비로 바쁜 그 스레드에 키를
계속 얹은 것이 ANR입니다. 여기에 요청이 겹치는 구조도 있었습니다.

- `onAppRestarted`가 **리사이즈(비율 변경·프리셋)마다** `scheduleAutoPlay()`를 불렀고,
- 독 프리셋(`applyPreset`)과 앱 선택(`launchApp`)도 각각 불렀으며,
- 부팅 12초가 지나면 그 요청들은 모두 `3초 대기 + 2초 간격 최대 4회`라는 공격적인 정책으로 돌았습니다.
- 키는 `AudioManager.dispatchMediaKeyEvent()`로 **런처 메인 스레드에서** 나갔습니다(바인더 호출 + 앱 세션 전달).

수정 (`LauncherActivity.kt`, `AndroidManifest.xml`):

| | v4.9 ~ v4.17 | v4.18 |
|---|---|---|
| 무엇을 보고 판단하나 | `isMusicActive` 만 | **앱의 `MediaSession` 재생 상태**(재생·버퍼링·접속·일시정지) + 오디오 믹서의 활성 플레이어 + `isMusicActive` |
| 재생·버퍼링 중이면 | 2초 뒤 또 전송 | **아무 키도 보내지 않음** |
| 일시정지 상태면 | 최대 4회 | **1회만** (살아서 답하는 세션이므로 한 번이면 충분) |
| 최대 키 수 / 간격 | 4회(콜드 3회) / 2초(콜드 3.5초) | **2회(콜드 2회) / 5초** |
| 같은 앱에 연속 전송 | 제한 없음 | **6초 안에 두 번 없음** (요청이 겹쳐도) |
| 앱을 새로 열 때 첫 키 | 설정값(기본 3초) | 설정값, **최소 4초** |
| 리사이즈 후 | 3초 뒤 2초 간격 최대 4회 | **음악이 살아 있으면 요청 자체를 만들지 않음**, 조용할 때만 7초 뒤 1회 |
| 키를 보내는 곳 | 런처 메인 스레드 | 전용 스레드 `MN-MediaKey` |

- 새 `playerPhase()`가 앱의 `MediaSession`(`MediaSessionManager.getActiveSessions`)과 오디오 믹서
  (`getActivePlaybackConfigurations`)를 차례로 물어 `PLAYING` / `PAUSED` / `SILENT`를 돌려줍니다. 두 조회는
  시그니처 권한이 필요한데, 플랫폼 서명 SystemUID 빌드는 그대로 보유하고(매니페스트에
  `MEDIA_CONTENT_CONTROL`·`MODIFY_AUDIO_ROUTING` 선언) 일반 빌드는 예외를 받아 예전처럼 `isMusicActive`만
  으로 동작합니다.
- `onAppRestarted` → `onPaneRelayout()`: 리사이즈되는 **그 순간** 오디오가 살아 있으면(=플레이어가 리사이즈를
  견뎠으면) 자동 재생 요청을 아예 만들지 않습니다. v4.12가 이 보정을 넣은 이유는 그때 비율 변경이 앱을
  **재시작**시켰기 때문이고, v4.14 이후로는 앱을 옮기고 리사이즈할 뿐이라 재생 중이던 플레이어는 그대로
  재생됩니다.
- `dispatchPlayKey()`: `KEYCODE_MEDIA_PLAY`의 down/up을 `MN-MediaKey` 스레드에서 보냅니다. 런처 메인 스레드는
  레이아웃·디스플레이 작업 중에 미디어 서비스 바인더를 기다리지 않습니다.

### 원인 3 — 포커스가 오갈 때마다 두 창을 전부 "복구"했다

`onWindowFocusChanged(true)`가 올 때마다 `scheduleRestore()` → `repairSides()`가 돌았습니다. 볼륨 팝업·토스트·
시스템 대화상자·**ANR 창**은 이 화면을 멈추지 않고 포커스만 가져갔다 돌려주는데, 그때마다 창 하나에
`getTasks` 바인더 왕복이 한 번씩, 태스크 목록이 잠깐 비어 보이면 `startActivity`까지 나갔습니다. 하필 앱이
바쁜 순간에, 그 앱의 디스플레이를 상대로요.

수정:

- **새 `checkPanes()`** — 포커스만 돌아온 복귀는 **표면과 디스플레이만** 봅니다(앱 태스크 목록은 보지 않음).
  앱까지 보는 확인은 1.2초 뒤 한 번만 따라가고, 창마다 2.5초에 한 번으로 제한합니다(`appCheckAt`).
- `LauncherActivity`는 한 번의 복귀에 **점검을 한 번만** 요청합니다(`scheduleReturn`, 700 ms). `onResume`·
  `onNewIntent`·포커스 변화가 같은 복귀에서 겹쳐도 마지막 하나만 남고, `onResume` 직후(500 ms)의 포커스
  변화는 같은 복귀로 봅니다.
- `applyPackagesOnLiveDisplay()` — **제자리 리사이즈**에서 220 ms 뒤 한 번 더 보내던 `startActivity`를 없앴습니다.
  그 창은 디스플레이도 표면도 잃지 않았고 액티비티도 멈추지 않았으므로, 두 번째 시작 요청은 앱의 재레이아웃
  도중에 들어가는 중복 호출이었습니다. (표면을 잃었다 돌아온 경우는 예전처럼 두 번 깨웁니다 — 그 경로가
  까매짐을 막는 v4.10의 수정입니다.)

### 원인 4 — 터치마다 블로킹 동기화를 두 번 했다

`touch/SystemTouchInjector.kt`는 `ACTION_DOWN`마다, 그리고 제스처가 끝날 때마다
`IWindowManager.syncInputTransactions(true)`를 불렀습니다. 이 호출은 **윈도우 매니저의 입력 트랜잭션이 적용될
때까지 기다리는 블로킹 바인더 호출**입니다. 원래 목적은 하나뿐입니다 — 디스플레이가 방금 만들어지거나
리사이즈된 직후에 손가락이 닿으면 새 좌표계로 들어가게 하는 것. 그 순간이 아닌 보통의 탭에서는 기다릴 것이
없고, 비용만 냅니다.

수정: 엔진이 디스플레이를 만들거나·리사이즈하거나·표면을 다시 붙일 때 그 시각을 기록하고
(`SystemTouchInjector.noteDisplayChange`), **그로부터 1.5초 안에 시작한 제스처만**, 400 ms에 한 번만
동기화합니다. 제스처가 끝난 뒤의 두 번째 동기화는 없앴습니다(이미 닿은 손가락의 좌표를 바꾸지 않으므로).
비동기 주입(`MODE_ASYNC`)과 전용 스레드 원칙(v4.6)은 그대로입니다.

### 함께 본 것 (전수 점검)

`LauncherActivity`·`VirtualDisplayEngine`·`SystemDisplayHost`·`ShizukuDisplayHost`·`TaskMover`·
`SystemTouchInjector`·`VirtualTouchRouter`·`SystemSplitEngine`·`Settings`·`AndroidManifest.xml`을 다시 훑었고,
기존 수정이 되돌아가지 않는지 확인했습니다.

- 터치 먹통(v4.6): 주입은 여전히 UI 스레드 밖, `MODE_ASYNC`.
- 복귀 까매짐(v4.8·v4.10): 표면을 잃은 창은 여전히 새 `TextureView` + 새 디스플레이로 복구하고, 그 경로의 두 번
  깨우기는 그대로 두었습니다.
- 내비 소리 중복(v4.11): `MULTIPLE_TASK`는 반대편 창이 같은 앱일 때만, 창을 비우거나 앱을 바꾸면 옛 태스크 제거.
- 비율 변경 시 앱 재시작 없음(v4.14) / 제자리 리사이즈(v4.15) / 프리셋 첫 터치에 앱 변경(v4.16): 그대로입니다.
  v4.18은 그 경로에서 **불필요한 두 번째 wake만** 덜어냈습니다.
- 부팅 중복 시작 방지(v4.17): `LaunchMark`·`STARTUP_SETTLE_MS` 유지.

### 확인용 로그(`adb logcat -s MNLauncher`)

```
auto play: com.music.player in 6000ms (reason=OPEN, cold=true, retry=5000ms, max=2), waitNetwork=true
auto play: com.music.player took the key and is preparing; leaving it alone
auto play: com.music.player still has sound after the relayout; not sending a key
pane LEFT display 13 detached from its surface (texture gone)
pane LEFT resized display 13 in place to 1280x720 @200 (wasLost=true, sizeChanged=false, surface=...)
```

### 실차에서 확인할 것

1. FLO가 재생 중일 때 "응답하지 않음"이 **다시 뜨지 않는지** — 특히 ① 부팅 직후 ② 비율 변경·프리셋 전환 직후
   ③ 후진 카메라·다른 화면에서 돌아온 직후
2. 음악이 예전처럼 자동으로 재생되는지(설정한 지연 뒤 첫 키, 최대 2번)
3. 비율을 바꿔도 음악이 끊기거나 처음부터 다시 시작하지 않는지
4. FLO 말고 다른 앱(내비·유튜브 등)에서도 같은 창이 뜨지 않는지
5. 두 창이 까매지지 않는지, 독 프리셋 첫 터치가 그대로 동작하는지(회귀 확인)

### APK 파일명

- `BMW-MN-Launcher-SystemUID_v4.18.apk` / `BMW-MN-Launcher-SystemUID.apk` — 실차용, AOSP `platform` 키 서명
  (`versionCode 27`, `versionName 4.18-systemuid`)
- `BMW-MN-Launcher.apk` — 일반 빌드(`versionCode 27`, `versionName 4.18`)

## 4.17 — 부팅 직후 음악 앱에 뜨던 "응답 없음 · 대기"(ANR)

사용자 제보(2026-12-01): *"런처에서 시작하면 음악앱이 자꾸 응답없음 · 대기 이런게 떠. 아직 부팅전에 뭔가
명령이 계속 나가서 그런가?"*

### 원인 — 한 앱을 세 곳에서 동시에 시작하고, 3초 뒤부터 재생 키를 연달아 보냈다

세션이 열리는 순간에 세 가지가 겹쳤습니다.

1. **같은 앱을 여러 번 시작했습니다.** 창의 디스플레이를 만드는 레이아웃 패스가 `createDisplay()`에서
   `packages[side]`의 앱을 띄우고, 런처의 `launchApp()`과 280 ms 뒤의 복귀 점검(`repairPane()`)이 같은 앱을
   또 요청할 수 있었습니다. 앱이 아직 자기 프로세스에서 첫 화면을 만드는 중일 때 두 번째 시작 요청이
   들어가면, 플랫폼은 이미 바쁜 메인 스레드에 새 시작 요청을 또 얹습니다.
2. **두 창을 같은 프레임에 콜드 스타트했습니다.** 내비와 음악 앱을 0 ms 간격으로 띄우면 이 유닛의 CPU·저장장치에
   부팅 부하가 한꺼번에 몰립니다.
3. **재생 키가 너무 일찍, 너무 자주 나갔습니다.** v4.9는 3초 뒤 첫 `KEYCODE_MEDIA_PLAY`를 보내고 2초 간격으로
   최대 4번까지 재시도했습니다. 플레이어의 스플래시·DB·세션이 아직 올라오는 중에 이 키들이 `MediaSession`
   처리로 들어가면서 ANR("응답 없음 · 대기")로 나타났습니다.

### 수정

**1) `engine/VirtualDisplayEngine.kt` — 한 창에 같은 앱은 한 번만 (`LaunchMark`)**

모든 시작 경로가 지나가는 `launchOnDisplay()`에 한 겹을 두었습니다.

- 같은 창·같은 디스플레이에 **같은 앱을 1.5초 안에** 다시 요청하면 시작하지 않고 `true`를 돌려줍니다(부르는 쪽의
  흐름은 그대로). `createDisplay()`·`launch()`·`repairPane()`·`scheduleRewake()` 중 어디서 겹쳐도 실제 `startActivity`는
  한 번입니다.
- `repairPane()`(280 ms 복귀 점검)은 **4초 안에 자기가 시작한 앱**이 태스크 목록에 아직 없더라도 "사라졌다"고
  판단하지 않습니다(`STARTUP_SETTLE_MS`). 콜드 스타트 중인 플레이어의 태스크는 몇백 ms 뒤에 생기므로, 그 사이
  다시 띄우는 것이 바로 세 번째 중복 시작이었습니다. 4초가 지나거나 디스플레이가 바뀐 뒤에는 예전처럼 동작합니다
  (다른 화면에서 돌아와 앱이 정말 사라진 경우는 그대로 다시 띄웁니다).
- 창을 비우거나(`clear()`) 새 의도를 기록하면(`forget()`/`preparePackages()`) 그 표시를 지웁니다. 그래서 부팅 직후
  바로 프리셋을 누르거나 좌우를 바꿔도 두 앱이 정상적으로 다시 시작됩니다.

**2) `LauncherActivity.kt` — 두 번째 창은 600 ms 뒤에**

`startSession()`과 `handleIntent()`의 콜드 스타트에서 가상화면 모드도 오른쪽 창을 `COLD_START_PANE_GAP_MS`(600 ms)
뒤에 시작합니다. (예전에는 두 창을 같은 프레임에 띄웠습니다.)

**3) 음악 자동 재생 — 콜드 스타트에는 넉넉히**

| | 예전 (v4.9~v4.16) | v4.17 콜드 스타트 |
|---|---|---|
| 첫 재생 키까지 | 설정값(기본 3초) | **최소 6초** (`Settings.COLD_START_MIN_AUTO_PLAY_DELAY_SEC`, 사용자가 더 길게 잡았으면 그 값) |
| 재시도 간격 | 2초 | **3.5초** |
| 최대 시도 | 4회(1+3) | **3회(1+2)** |

부팅 후 12초(`COLD_START_WINDOW_MS`)까지를 콜드 스타트로 봅니다. 그 뒤에 사용자가 직접 고른 음악 앱은 예전
그대로 설정값·2초 간격으로 동작합니다. (v4.18에서 이 정책을 다시 조정했습니다 — 아래 4.18 절.)
`autoPlayWanted()`(그 창에 그 음악 앱이 아직 있는지) 검사는 그대로입니다.

### 확인용 로그(`adb logcat -s MNLauncher`)

부팅 한 번에 창당 시작은 이렇게 한 줄씩만 나옵니다.

```
auto play: com.music.player in 6000ms (cold=true, retry=3500ms, max=3), waitNetwork=true
pane RIGHT was given com.music.player on display 13 412ms ago; not starting it again
pane LEFT app com.nhn.android.nmap was started 268ms ago on display 12; it is still coming up, not starting it again
```

### 실차에서 확인할 것

1. 시동을 걸고 런처가 뜰 때 음악 앱에 **"응답 없음" 창이 뜨지 않는지**
2. 같은 부팅에서 음악이 예전처럼 자동으로 재생되는지(6초 뒤 첫 키)
3. 부팅 직후 독에서 프리셋을 눌렀을 때 두 창의 앱이 정상적으로 바뀌는지
4. 후진 카메라·다른 화면에서 돌아왔을 때 두 창이 그대로 그려지는지(복귀 경로 회귀 없음)

## 4.16 — 독 프리셋을 한 번 눌렀을 때 비율만 바뀌고 앱이 안 바뀌던 문제

사용자 제보(2026-11-30): *"옆에 독에서 설정해 놓은 비율을 여러 개 설정해 놓고, 독에서 선택해서 바꾸면 처음에 한 번
딱 눌렀을 때는 비율은 바뀌는데 앱이 변경이 안 된다. 두 번째 누르면 바뀐다."*

### 원인 — 화면은 제자리에서 리사이즈하면서, 그 화면에 **무슨 앱이 있어야 하는지**는 보지 않았다

프리셋을 누르면 `LauncherActivity.applyPreset()`은 비율이 함께 바뀌는 경우에 빠른 길을 탑니다. 두 앱을
`engine.preparePackages()`로 **의도만** 기록해 두고(v4.11 — 새 앱은 "곧 생길 화면" 위에 띄워야 하므로 지금 화면에는
아무것도 띄우지 않음), 비율을 바꾼 뒤 레이아웃 패스가 각 창의 디스플레이를 교체하게 둡니다. 즉 앱 전환은
**디스플레이 교체 경로에 맡겨져** 있었습니다.

v4.15가 그 "교체"의 의미를 바꿨습니다. 디스플레이를 새로 만들지 않고 **살아 있는 디스플레이를 그 자리에서
`setSurface` + `resize`** 하는 경로(카카런처 `La8/c0` 패턴)로 바꿨는데, 그 분기(`finishPendingSwap()`의
`displayAlive == true` 쪽)는 **`packages[side]`를 아예 보지 않았습니다**. 그래서 첫 번째 클릭에서는 화면 크기만
새 비율로 바뀌고 원래 앱이 그대로 남았습니다.

두 번째 클릭이 되던 것은 같은 조건 덕분입니다. 그때는 `preset.ratio == ratio`라 위의 빠른 길을 타지 않고
평범한 `applySide()` → `launch()` 경로로 내려가는데, 실행(launch)은 원래 앱을 바꾸기 때문입니다.

### 수정

**1) `engine/VirtualDisplayEngine.kt` — 제자리 리사이즈가 앱까지 함께 옮긴다 (`applyPackagesOnLiveDisplay()`)**

디스플레이를 살려 두고 리사이즈한 뒤, 그 창이 **실제로 띄우고 있는 앱**(`activePackages` → `shownPackages` 순)과
**띄워야 하는 앱**(`packages`)을 비교해 세 갈래로 처리합니다.

| 상황 | 처리 |
|---|---|
| 앱이 바뀜 (프리셋이 비율과 앱을 한 번에 바꿈) | 이전 앱을 그 디스플레이에서 `removeTasks`로 내리고(v4.11 규칙 — 내비가 뒤에서 계속 안내하지 않게) 새 앱을 리사이즈된 디스플레이에 `launchOnDisplay`. 220 ms 뒤 한 번 더 확인(`scheduleRewake`) |
| 창이 빈 화면이 됨(프리셋의 `null`) | 그 디스플레이의 앱을 종료하고 `activePackages` 정리 — 빈 오버레이 뒤에서 내비가 말하지 않게 |
| 같은 앱 유지 | 앱을 **재시작하지 않고** `wakeOnDisplay` + `scheduleRewake`로 새 사각형에서 다시 그리게 하고, 크기가 바뀐 경우에만 자동재생 점검(`onAppRestarted` → 음악 앱이 멈춰 있으면 재생 키) |

같은 비교를 디스플레이를 새로 만드는 경로(`completeSwap()`)에도 맞춰, "지금 띄우고 있는 앱"을 `activePackages`
하나로만 판단하지 않고 `shownPackages`까지 함께 봅니다.

**2) 같은 경로에서 `setDisplayState(true)` 제거**

v4.15는 리사이즈 직후 `!frozenPanes.contains(side)`일 때 `setDisplayState(true)`를 보냈습니다. v4.11에서 확인한 대로
**한 번도 freeze한 적 없는 디스플레이에 "show"를 보내는 것**이 v4.1에서 두 창을 모두 까맣게 만든 호출입니다.
이제 이 경로는 디스플레이 상태를 건드리지 않습니다(전체화면으로 숨긴 창은 `setPaneVisible()`만 되살립니다).

**3) `LauncherActivity.kt` — 아무것도 바뀌지 않는 프리셋은 다시 실행하지 않는다**

비율과 두 앱이 지금 상태와 모두 같고 전체화면도 아니면 하이라이트만 옮기고 끝냅니다. 예전 코드로는 이 두 번째
클릭이 `launch()`를 타는데, 실행 인텐트에 붙는 `FLAG_ACTIVITY_RESET_TASK_IF_NEEDED`가 **열려 있던 내비 경로나
플레이어를 앱의 첫 화면으로 되돌릴 수** 있습니다. (v4.16 이전에는 이 두 번째 클릭이 앱을 바꾸던 클릭이었으니,
습관적으로 두 번 누르는 경우도 그대로 안전합니다.)

### 확인용 로그(`adb logcat -s MNLauncher`)

```
pane LEFT resized display 12 in place to 1740x720 @200 (wasLost=false, sizeChanged=true, surface=…)
pane LEFT switched to com.nhn.android.nmap on the kept display 12 (was com.music.player, started=true)
```

같은 앱만 유지된 쪽은 이렇게 남습니다.

```
pane RIGHT kept com.nxm.nxmnmap across the resize of display 13; waking it (sizeChanged=true, wasLost=false)
```

### 실차에서 확인할 것

1. 독에서 **비율과 앱이 함께 다른 프리셋**을 한 번만 눌렀을 때 → 비율과 앱이 한 번에 바뀌는지
2. **같은 앱 조합, 비율만 다른 프리셋** 전환 → 내비 경로·음악 재생이 끊기지 않고 창이 새 폭을 꽉 채우는지
3. 한쪽만 빈 화면인 프리셋 → 빈 창의 앱이 실제로 종료되고(안내 음성 없음) 반대쪽만 남는지
4. 전체화면 상태에서 프리셋 → 분할로 돌아오며 앱·비율이 맞는지

## 4.14 — 비율 변경 시 앱을 꺼지 않고 그대로 리사이즈 + 인트로 동영상 소리

사용자 제보(2026-11-27): *"시계랑 마크는 잘 뜨는 거 확인했고, 문제는 비율 변경할 때마다 앱이 모두 꺼지고
재시작한다"*, 그리고 *"인트로 재생 동영상을 넣는데 사운드가 안 나온다"*.

### 1) 비율 변경 — 앱을 살려 둔 채로 새 크기에 맞춤

v4.12·v4.13은 일부러 창의 앱을 꺼지게 했습니다. 새 크기로 만든 디스플레이에 옛 태스크를 옮기면 넘어온 창이
**옛 디스플레이에서 측정된 `bounds`를 그대로 들고 와** 지도가 옛 폭으로만 그려지고 나머지가 까맣게 남았기
때문입니다. 그 대신 앱을 종료하고 새로 띄워 처음부터 새 사각형으로 측정되게 한 것이고, 그 대가가 내비 경로·음악
재생이 끊기는 일이었습니다.

v4.14는 끊지 않는 쪽으로 해결합니다. 옮기는 것만으로는 부족했을 뿐, 빠져 있던 것은 플랫폼의 **리사이즈**입니다.

- `TaskMover.moveRootTasks()` — 실행 중인 태스크를 새 디스플레이로 그대로 옮깁니다(경로·재생 유지).
- `TaskMover.resizeTasksOnDisplay(displayId, width, height)` — 새 디스플레이의 태스크에
  `IActivityTaskManager.resizeTask(taskId, Rect(0, 0, w, h), 0)`를 리플렉션으로 보내 **새 사각형으로 다시 배치**합니다
  (`am task resize`와 같은 호출, 권한 `MANAGE_ACTIVITY_TASKS` — SystemUID 빌드가 플랫폼 서명으로 보유).
  먼저 `setTaskWindowingMode(taskId, WINDOWING_MODE_FULLSCREEN)`을 조용히 시도해, 태스크가 사각형을 다시
  계산해 버리는 경우를 막습니다(펌웨어에 없으면 그냥 넘어갑니다). 앱은 `onConfigurationChanged`/relayout으로
  제자리에서 새 크기에 맞춰 다시 그립니다.
- `wakeOnDisplay()` + `scheduleRewake()` — 리사이즈 직후 액티비티를 자기 디스플레이의 앞으로 다시 올려
  측정·재도색을 확실히 합니다.
- 옛 디스플레이 해제는 옮기기가 끝난 뒤 평소 지연(`RELEASE_DELAY_MS`)으로 처리합니다. 옮기기가 거부돼
  어쩔 수 없이 새로 띄운 경우에만 `FAST_RELEASE_MS`입니다(v4.11과 동일).
- 프리셋이 **앱까지 바꾸는** 경우는 예전처럼 옛 앱을 옛 디스플레이에서 내리고 새 앱을 새 디스플레이에 띄웁니다.
  후진카메라·외부 화면 복귀 경로(`sizeChanged == false`)는 그대로입니다.
- v4.13에서 넣었던 `forceStopPackage`·180 ms 재시작 큐는 **완전히 제거**했고, 더 이상 필요 없는
  `FORCE_STOP_PACKAGES` 권한도 선언에서 뺐습니다.

확인용 로그(`adb logcat -s MNLauncher`): `pane LEFT display N -> M (#k, …)` →
`pane LEFT moved <pkg> 748x720 -> 1740x720 on display M without a restart (resize sent=true)` →
`TaskMover: resizeTask(task=…, 1740x720) sent` → `pane LEFT app <pkg> came back with the pane; waking it on display M`.
`resize sent=false`가 보이면 그 펌웨어가 `resizeTask`를 거부한 것이고, 그때는 앱이 살아 있는 대신 옛 폭으로 남습니다.

### 2) 부팅 인트로 동영상 소리

`ui/CroppedVideoView.kt`가 `onPrepared`에서 `setVolume(0f, 0f)`로 **음소거를 하드코딩**하고 있었습니다(무음 인트로가
기본값이던 시절의 코드). 볼륨을 `1f`로 열고, `MediaPlayer`에
`AudioAttributes(USAGE_MEDIA, CONTENT_TYPE_MOVIE)`를 지정해 차량의 미디어 오디오 채널로 나가게 했습니다.
인트로를 넣지 않았거나 소리가 없는 파일이면 예전과 똑같이 조용합니다.

## 4.13 — 상단 BMW 마크 상시 표시 + Orbitron 시계 (독 시계 제거)

사용자 요청(2026-11-27): *"상단에 BMW 마크는 항상 떠 있게, 그 옆에 시계. 메뉴 들어가면 시계는 안 나오게끔,
마크는 계속 띄워져 있게."* 시안은 `downloads/bmw-hud-bar-skyblue-center.png`(로고 띠)와 `bwm-clock-font-2-orbitron.png`
(폰트 비교)로 고른 뒤 2560×720 목업(`downloads/bmw-launcher-hud-screen-mockup.png`)으로 확정된 비율을 그대로 씁니다.

### 무엇이 바뀌었나

- **독**: 위쪽의 `clockText`(HH:mm)·`dateText`·그 아래 2dp 파란 구분선을 없앴습니다. 독은 위에서부터 바로 저장한
  프리셋 타일로 시작합니다(`activity_launcher.xml`, `LauncherActivity`의 `clockTick`/`updateClock` 제거).
- **상단 HUD**(`res/layout/view_top_hud.xml`, `ui/TopHud.kt`): 마크는 화면 정중앙(`top|center_horizontal`)에,
  시계는 마크 왼쪽에 바짝 붙여 그립니다. 마크는 `hud_top_bar.png`(1739×440, 투명 배경)를 원본 비율로,
  높이는 **화면 짧은 변의 10 % = 2560×720에서 72 px**(폭 285 px)입니다. 시계는 **Orbitron**, 38 px(=마크 높이의 0.528배),
  흰색 + 은은한 검은 그림자(`#CC000000`, 반경 4 px)이고, 형식은 **`PM 7:32`**(`SimpleDateFormat("a h:mm", Locale.US)`)입니다.
  크기를 `dp`가 아니라 화면 픽셀에서 계산하는 이유: 런처 자체 밀도가 ‘런처 화면 크기’ 설정에 따라 바뀌기 때문입니다.
- **표시 규칙**: 마크는 **런처 분할·전체화면, 창 안 인라인 메뉴, 앱 서랍, 설정** 어디서나 그대로 있습니다.
  시계는 **메뉴가 앞에 있는 동안만** 꺼집니다(창 메뉴·앱 선택기, 독 프리셋 메뉴, 이름 변경, 비율 팝업, 앱 서랍, 설정).
  메뉴는 저마다 토큰으로 꺼짐을 알리고 닫힐 때 풀기 때문에, 두 메뉴가 겹쳐 열려도 시계가 남아 있지 않습니다.
- **부팅 인트로**: 인트로가 재생되는 동안 HUD는 `GONE`이고, 인트로 레이어가 사라진 뒤(`finishIntro`의 종료 콜백)
  다시 나타납니다. 인트로가 없으면 첫 프레임부터 마크가 있습니다.

### 4.13의 두 번째 수정 — 비율을 바꿔도 지도가 옛 폭에 갇히던 문제 (실차 사진 제보)

같은 날 실차 사진 제보: *"비율 조정하면 오른쪽 여백이 생기는 현상이 똑같다"* — 음악 30 : 네이버지도 70으로
바꿨는데 지도는 옛 50 % 폭으로만 그려지고 오른쪽 20 %가 비어 있었습니다. v4.12가 `removeTasks()` 직후
**같은 프레임**에서 앱을 다시 띄우던 것이 원인입니다. 두 가지가 옛 상태를 데려옵니다.

1. `removeTask`는 비동기라, 아직 살아 있는 옛 태스크가 **새 디스플레이로 다시 reparent**되며 옛 `bounds`를 들고 옵니다.
2. 앱의 **프로세스**(DisplayMetrics·GL 표면 캐시)는 그대로 살아 있어, 다시 띄워도 처음 읽은 폭으로 그립니다.

`VirtualDisplayEngine.completeSwap()`의 `sizeChanged` 분기만 이렇게 바꿨습니다.

- 옛 디스플레이를 **지연 없이 해제**합니다(`retire(host, oldId, 0L)` — 한 번에 하나씩 해제하는 큐는 그대로).
  옛 디스플레이가 없으니 옛 태스크를 새 디스플레이로 넘겨줄 대상 자체가 사라집니다.
- `FORCE_STOP_PACKAGES`(SystemUID 빌드가 플랫폼 서명으로 보유)로 앱 프로세스를 종료합니다
  (`ActivityManager.forceStopPackage` 리플렉션, 표준 빌드는 `SecurityException`을 잡고 그냥 넘어갑니다).
  **음악 앱**과 **양쪽 창에 같은 앱**인 경우는 제외합니다 — 재생 서비스가 끊기거나, 다른 창까지 함께 내려가기 때문입니다.
- 앱은 **180 ms 뒤**에 새 디스플레이에 새로 띄웁니다. 그 전에 `panes[side]?.displayId`와 `packages[side]`를
  확인해, 그 사이 비율을 또 바꿨거나 앱을 바꿨으면 이 재시작은 스스로 물러납니다. 두 창의 재시작은
  `SWAP_GAP_MS` 간격으로 **한 번에 하나씩** 나가 v4.6에서 배운 "두 디스플레이를 같은 순간에 건드리지 않는다"를 지킵니다.
- 후진 카메라·외부 화면 복귀(`sizeChanged == false`) 경로는 **한 줄도 건드리지 않았습니다** — 지금처럼
  `moveRootTasks` + `wakeOnDisplay`로 경로·재생을 유지합니다.

비용: 비율을 바꾸면 그 창의 앱은 진짜 콜드 스타트가 되어(지도 기준 수 초) 그동안 창이 검게 비어 있습니다.
옛 폭에 갇히는 것보다 낫다는 판단이며, v4.12도 이미 앱을 다시 띄우고 있었습니다.

> **4.14에서 바뀐 점**: 이 절의 프로세스 종료(`FORCE_STOP_PACKAGES`)와 180 ms 재시작은 **제거**되었습니다.
> 지금은 태스크를 새 디스플레이로 옮긴 뒤 플랫폼 `resizeTask`로 새 사각형에 다시 배치하므로, 비율을 바꿔도
> 내비 경로·재생이 끊기지 않습니다(위 4.14 절). 아래는 4.13 배포 시점의 기록입니다.

### 왜 `TYPE_APPLICATION_OVERLAY` 창이 아니라 화면 안의 뷰인가

시스템 오버레이는 다른 앱 위까지 마크를 따라다니지만, 표준 빌드에서는 `SYSTEM_ALERT_WINDOW` 허용이 필요하고
권한이 거부·회수되는 순간 `BadTokenException`/`SecurityException`이 **출발·후진 카메라 복귀처럼 실패하면 안 되는
지점**에서 터질 수 있습니다. 요구사항(분할창·창 메뉴·서랍·설정 위에서 항상 보임)은 런처 자신의 세 화면으로 모두
충족되므로, HUD를 `android.R.id.content`의 **마지막 자식**으로 붙였습니다. 이 위치라면 두 `SurfaceView`
(가상 디스플레이) 위에도 그려집니다 — 창 하단 핸들이 이미 같은 방식으로 표면 위에 떠 있습니다.

### 터치·기존 기능

- HUD의 모든 노드는 `clickable=false`, `focusable=false`, `focusableInTouchMode=false`이고 배경이 없습니다.
  클릭을 소비하지 않으므로 터치는 그 아래 형제(창 터치 라우터·투명 핸들·독 타일·서랍 행)로 그대로 내려갑니다.
- v4.12의 비율 프리셋 전환·후진 카메라 복귀·음악 자동 재생·내비 이중 실행 방지 코드는 손대지 않았습니다.
- 빌드·검증: `assembleSystemuidDebug`/`assembleStandardDebug` 성공, `lintDebug` **0 errors**(93~94 warnings),
  systemuid는 AOSP `platform` 키(SHA-1 `27:19:6E:38:6B:87:5E:76:AD:F7:00:E7:EA:84:E4:C6:EE:E3:3D:FA`)로 서명.

## 4.12 — 같은 앱 조합의 비율만 다른 프리셋으로 바꾸면 창이 옛 크기에 갇히던 문제

실차 제보(2026-11-27, v4.11): *"비율에 문제가있어. 분할셋팅을 여러개 해놨을때 만약 음악+네비 30:70 저장하고
같은앱을 음악+네비 70:30 그리고 같은앱을 비율별로 여러개를 저장하면 독에서 클릭해서 전환하면 저렇게 이상한 현상이
나타나서 안잡혀"* → *"자유롭게 여러가지 비율을 저장해도 비율별로 잘 분할되게 해. 오류가 너무 많아."*

### 원인 — 새 크기의 디스플레이에 옛 크기로 측정된 태스크를 넘겼다

사진에는 30:70으로 전환한 뒤 왼쪽 음악이 30 %로 나오고, 오른쪽 네이버지도가 **70 %로 늘어나지 않은 채 옛 30 %
크기 그대로** 그려지며 나머지 40 %가 까맣게 비어 있었습니다.

- **앱 조합까지 다른 프리셋**은 정상이었습니다. 창의 앱이 바뀌므로 `launchOnDisplay()`가 **새로 만든 디스플레이**에
  앱을 새로 띄우고, 앱은 처음부터 새 사각형으로 배치됩니다.
- **같은 앱 조합에 비율만 다른 프리셋**은 `applyPreset()`의 `inlineRatioChanges` 분기 → `preparePackages()` +
  `setRatio()`로 가고, 엔진은 `sameApp == true`라 `moveRootTaskToDisplay`로 **실행 중인 태스크를 새 크기
  디스플레이로 옮기기만** 했습니다. 창은 옛 디스플레이에서 측정된 `bounds`를 그대로 들고 오고, 네이버지도처럼
  MapView/OpenGL 표면을 쓰는 앱은 그 옛 버퍼에 계속 그립니다. 그래서 창의 왼쪽 부분만 채워지고 나머지는 까맣게
  남았습니다. 디스플레이 쪽 문제(v4.5)와 같은 뿌리의, **앱 쪽 문제**입니다.

### 수정 (`engine/VirtualDisplayEngine.kt`)

`completeSwap()`이 **옛 디스플레이를 만든 크기와 새 디스플레이를 만든 크기를 비교**합니다. 폭이나 높이가
`SIZE_TOLERANCE(2px)`를 넘게 달라졌으면:

1. 옛 디스플레이에 있던 앱을 그 자리에서 종료합니다(`TaskMover.removeTasks`) — 프리셋이 앱까지 바꾼 경우에는
   옛 앱도 함께 내려 두 인스턴스가 겹쳐 말하지 않습니다.
2. 창의 앱을 **새 디스플레이에 새로 띄웁니다**(`launchOnDisplay`). 앱은 처음부터 새 사각형으로 측정되므로
   옛 크기에 갇힐 수 없습니다.
3. 옛 디스플레이는 남은 것이 없으므로 곧바로 해제하고(`FAST_RELEASE_MS`), 새 디스플레이가 아직 배치되기 전에
   실행이 씹히는 경우를 위해 잠시 뒤 태스크를 한 번 더 확인합니다(`scheduleRewake`).

이 규칙은 창의 크기가 달라지는 **모든 경로**에 적용됩니다: 같은 앱·다른 비율 프리셋, 비율 메뉴, 분할바 드래그
(드래그는 손을 뗀 최종 사각형에서 한 번만 교체됩니다), 전체화면 전환.

**후진 카메라·외부 화면 복귀 경로는 건드리지 않았습니다.** 복귀는 창의 사각형이 그대로라 `sizeChanged == false`
이고, 지금처럼 `moveRootTasks` + `wakeOnDisplay`로 앱을 그대로 이어 갑니다(경로·재생 유지). v4.10/v4.11에서
확인된 "복귀하면 까매짐" 수정은 그대로입니다 — *"다른화면갔다가 다시왔을때 까만현상은 없어졌어"*.

### 프리셋 저장·독 표시 점검 (v4.12)

| 점검 항목 | 결과 | 처리 |
|---|---|---|
| 같은 앱 조합, 비율만 다른 여러 프리셋 저장 | `Settings.addPreset()`의 중복 검사가 `left`·`right`·**`ratio`**를 모두 비교해 30:70과 70:30이 각각 저장됩니다. 저장 자체는 정상이었습니다. | 그대로 |
| 독에서 비율 구분 | 독 행(`dock_preset.xml`)이 앱 아이콘 두 개와 함께 `ratioText`로 `30:70`을 표시합니다. | 그대로 |
| 길게 눌러 나오는 프리셋 메뉴 | 기본 이름이 `앱 + 앱`으로 같아 30:70과 70:30을 구분할 수 없었습니다. | 기본 이름에 비율을 넣습니다(`앱 + 앱 (30:70)`). |
| 독에서 눌렀을 때의 비율 | `setRatio()`가 `SplitLayout.ratio`를 갱신하고, 다음 레이아웃 패스에서 두 창이 정확히 그 비율로 measure/layout됩니다. 엔진은 그 `SurfaceView`의 **최종 크기**로 디스플레이를 만듭니다(`syncSide`는 레이아웃이 끝난 뒤 실행, 교체는 확정 후 60ms). | 그대로 |
| 비율이 다른 프리셋 연속 전환(30:70 → 70:30 → 50:50 → 30:70) | 교체는 창마다 하나의 슬롯(`scheduleSwap`)에서 재예약되고, 쿨다운(`SWAP_COOLDOWN_MS`)·두 창 간격(`SWAP_GAP_MS`)으로 한 번에 한 창씩만 바뀝니다. 옛 창의 태스크는 위 수정으로 종료됩니다. | 그대로 |
| 좌우 창 교체/빈 창 | `preparePackages()`는 의도만 기록하고, `activePackages`·`shownPackages`는 실제 실행한 앱만 담습니다(v4.11). | 그대로 |

### 트레이드오프

- **창 크기가 바뀌면 그 창의 앱은 다시 시작됩니다**(같은 앱·다른 비율 프리셋, 비율 메뉴, 드래그, 전체화면).
  지도 경로나 영상 재생 위치가 초기화될 수 있는 대신, 오른쪽이 까맣게 비는 현상이 원천적으로 사라집니다.
  음악 앱으로 지정한 앱은 다시 띄운 뒤 미디어 키를 다시 보내 재생을 이어 갑니다(`onAppRestarted`).
- 후진 카메라·외부 화면 복귀는 크기가 그대로라 **앱이 재시작되지 않습니다**(v4.10 그대로).

### 로그(`adb logcat -s MNLauncher`)

- `pane LEFT size 748x720 -> 1740x720; com.flo.android started fresh on display 12 (old task removed=true)`
- `re-waking <pkg> on display <id>` (새 디스플레이가 늦게 배치된 경우 한 번 더 확인)

### APK 파일명

- `BMW-MN-Launcher_v4.12.apk` (standard)
- `BMW-MN-Launcher-SystemUID_v4.12.apk` (systemuid, 실차 설치용)

## 4.11 — 내비 앱이 두 번 실행돼 소리가 겹치던 문제 (+ 같은 계열 잠재 오류 점검)

실차 제보(2026-11-27, v4.10): *"혹시 앱이 두개 실행되니? 왜 네비 소리가 두번씩 들리지?"* → *"그냥 바로 뽑아. 최종껄로 확인할께"*

### 원인 — 새로 띄우는 모든 실행에 `FLAG_ACTIVITY_MULTIPLE_TASK`가 붙어 있었다

`VirtualDisplayEngine.launchOnDisplay()`는 재정렬(`reorder`)이 아닌 모든 실행에 `FLAG_ACTIVITY_MULTIPLE_TASK`를
붙였습니다. 그래서 **이미 그 창에 떠 있는 앱을 다시 띄우는 모든 경우** — 프리셋을 다시 누르기, 창의 앱을 다시 고르기,
Shizuku가 늦게 붙어 엔진을 다시 세우기, 비율까지 바꾸는 프리셋 적용 — 마다 같은 앱의 **두 번째 인스턴스가 새로**
생겼습니다. 내비 앱 두 개는 같은 안내를 두 번 말합니다. (참고: `SystemSplitEngine`은 3.2에서 같은 이유로 이 플래그를
이미 빼 두었습니다.)

같은 증상의 원인이 두 가지 더 있었습니다.

- **창의 앱을 바꿔도 옛 앱이 그대로 살아 있었습니다.** `clear()`는 기록만 지웠고, 다른 앱을 고르면 새 앱만 띄웠습니다.
  옛 앱의 태스크는 그 창의 디스플레이에 남아 백그라운드에서 계속 말합니다(내비 안내·음악 재생).
- **디스플레이 교체 실패 시 옛 화면을 600ms 더 살려 두었습니다.** 태스크 이동이 거부되면 새 디스플레이에 앱을 새로
  띄우는데, 옛 디스플레이의 옛 인스턴스는 `RELEASE_DELAY_MS(600ms)` 뒤에야 해제됩니다. 그 사이 두 내비가 같이 말합니다.

### 수정 (`engine/VirtualDisplayEngine.kt`, `engine/TaskMover.kt`)

- **`MULTIPLE_TASK`는 "반대쪽 창에 같은 앱이 떠 있을 때"만** (`otherPaneShows`): 반대 창의 지정 앱·마지막 실행 앱·
  실제 태스크를 모두 확인해, 정말 같은 앱이 양쪽 창에 배치된 경우에만 두 번째 인스턴스를 만듭니다. 그 외에는
  `NEW_TASK`만 쓰므로 플랫폼이 이미 있는 인스턴스(이 디스플레이의 태스크, 또는 다른 디스플레이의 태스크 —
  `setLaunchDisplayId`가 이 창으로 옮깁니다)를 **재사용**합니다. 지도 경로·재생 목록이 초기화되지 않습니다.
- **창의 앱을 바꾸면 옛 앱을 창에서 내림** (`launch()` + `TaskMover.removeTasks`): 그 창의 디스플레이에 남은 옛 앱의
  태스크를 `IActivityTaskManager.removeTask`로 정리합니다. "앱 빼기"도 같습니다(`clear()`).
  - `preparePackages()`는 이제 **의도만** 기록합니다(비율까지 바꾸는 프리셋이 새 크기 디스플레이에 바로 띄우기 위해
    쓰는 경로). 실제로 띄운 앱은 `shownPackages`에 따로 기억해 "빈 창"이 되었을 때 정확히 그 앱만 내립니다.
  - **좌우 창 교체**는 두 창을 먼저 비운 뒤 다시 띄웁니다. 예전에는 옛 앱을 남겨 둔 채 새 앱을 띄워 한 창의
    디스플레이에 두 앱의 태스크가 같이 살았고, 그것이 다시 두 번째 안내 음성의 원인이었습니다. 교체 시 두 앱은
    다시 시작되지만 같은 앱이 두 번 도는 일은 없습니다.
- **이동 실패 폴백은 옛 디스플레이를 빠르게 해제**: 태스크 이동이 거부돼 새로 띄운 경우, 60ms 뒤 한 번 더 이동을 시도하고
  옛 디스플레이는 `FAST_RELEASE_MS(140ms)`에 해제합니다(정상 이동 시에는 기존 600ms 유지).

### 같은 점검에서 함께 고친 잠재 오류

| 점검 항목 | 찾은 문제 | 수정 |
|---|---|---|
| 전체화면 토글 | 들어갈 때 **보이는 창에도** `setDisplayState(true)`를 보냈습니다. 이 펌웨어에서 "얼리지 않은 디스플레이를 살리기"는 v4.1에서 두 창을 모두 까맣게 만든 바로 그 호출입니다. | 엔진이 **자기가 얼린 창만** 되살립니다(`frozenPanes`). 전체화면 진입은 반대 창만 얼리고, 복귀는 그 창만 풉니다. 얼린 채 디스플레이가 교체되면 새 디스플레이도 얼린 상태로 만듭니다. |
| 전체화면 복귀 | 숨겨진 창은 `INVISIBLE`이라 표면이 사라질 수 있는데, 복귀 시 이전 표면을 다시 붙이려 했습니다. | 4.10의 표면 손실 경로(새 `SurfaceView`)가 그대로 처리합니다. 복귀 시 크기·표면을 다시 확인해 필요할 때만 새로 만듭니다. |
| 앱 교체·빈 창 선택 | 옛 앱이 창 뒤에서 계속 실행(위 참조). | 창의 앱 교체·"앱 빼기"·빈 창으로 끝나는 프리셋에서 옛 앱 태스크 제거. |
| 비율 드래그/프리셋 | `applyBounds()`가 **가상 디스플레이 엔진에도 항상 `commit=true`** 를 넘겨, 드래그 중에도 "확정된 변경"(60ms)으로 처리했습니다. 손가락이 잠깐 멈추면 드래그 도중 창이 교체될 수 있었습니다. | `commit`을 그대로 전달하고, 확정된 변경은 그 순간 `markCommitted()`로 엔진에 알립니다. 드래그 중에는 380ms 대기(디바운스), 프리셋·비율 메뉴·전체화면·복귀는 예전처럼 60ms로 처리됩니다. |
| 음악 자동재생 ↔ 복귀 | 복귀(`onResume`)는 자동재생 체인을 취소하지 않고, 재실행도 "이미 재생 중"이면 키를 보내지 않습니다. 다만 위 중복 실행 때문에 같은 앱이 두 번 뜨면 두 인스턴스가 각각 재생을 시도할 수 있었습니다. | 중복 실행을 없애 두 인스턴스 문제 자체가 사라졌습니다. 체인의 토큰·설정·창 확인 조건은 그대로입니다. |
| 터치 좌표/displayId | 창의 표면 크기가 이미 새 크기인데 디스플레이는 아직 옛 크기인 순간(교체 직후)에, 터치가 옛 디스플레이 좌표로 그대로 들어가 **엉뚱한 버튼**을 누를 수 있었습니다. | `mapToDisplay()`가 그 순간의 이벤트를 실제 대상 디스플레이 좌표로 환산해 주입합니다(평소에는 복사 없음). |
| 부팅 영상/사진 | `prepareAsync()`가 응답하지 않거나 `SurfaceTexture`가 나오지 않으면 부팅 화면이 **영원히 검은 채** 남을 수 있었습니다(터치로만 넘어감). | `CroppedVideoView`에 8초 준비 감시(`prepareWatchdog`)를 넣어, 준비되지 않으면 실패로 처리해 부팅 화면을 끝냅니다. 파일·경로는 앱 전용 저장소로 복사해 두므로 부팅 시 권한 문제가 없습니다. |
| 냉시작 + 앱 지정 인텐트 | 앱 서랍에서 창을 지정해 런처를 다시 켜면(런처가 죽어 있던 경우) 지정한 창만 뜨고 반대 창은 비어 있었습니다. | 지정하지 않은 창은 저장된 세션에서 복원해 함께 띄웁니다. |

### 남는 트레이드오프

- 창의 앱을 바꾸면 옛 앱은 **종료**됩니다(그 창에서 백그라운드로 계속 말하지 않도록). 같은 앱을 다시 고르면 태스크가
  재사용되어 경로가 유지됩니다.
- 태스크 제거는 시스템 UID 빌드에서만 동작합니다(표준 빌드는 권한이 없어 조용히 넘어갑니다).
- 좌우 창 교체는 두 앱을 다시 시작합니다(한 창에 두 앱의 태스크가 남지 않도록). 경로·재생 목록은 초기화됩니다.
- 로그(`adb logcat -s MNLauncher`): `removed <pkg> from display <id>`, `cleared; <pkg> removed …`, `TaskMover: removeTask(…)`.

### APK 파일명

- `BMW-MN-Launcher_v4.11.apk` (standard)
- `BMW-MN-Launcher-SystemUID_v4.11.apk` (systemuid, 실차 설치용)

## 4.10 — 후진·외부 화면 복귀도 "새 `SurfaceView` 교체"로

실차 제보(2026-11-27, v4.9): *"비율 조정은 잘 되는데, 음, 후진 카메라 갔다가 다시 돌아오면 까맣게 변하는 현상은
변함이 없어. 다시 확인해 봐."*

### 원인 — 잘 되는 경로와 안 되는 경로를 가른 조건 한 줄

4.7에서 넣은 새 `SurfaceView` 교체는 비율 변경에서 100% 동작합니다. 그런데 그 경로를 고르는 조건이
`swapDisplay()`의 `pane.surface === surface` 였습니다. 비율 변경은 `SurfaceView`가 그대로라 표면 객체도 같아
이 조건이 참이 되고, **후진에서 돌아올 때는 `surfaceDestroyed` → `surfaceCreated`로 표면 객체가 새로 생겨**
조건이 거짓이 됩니다. 그래서 복귀는 조건에 걸리지 않고 **한 번 표면을 잃은 `SurfaceView`에 새 디스플레이를
다시 붙이는** 경로(4.5·4.8에서 "이 펌웨어는 그리지 않는다"고 확인한 바로 그 경로)로 내려갔습니다.
새 코드는 `repairPane()`까지 고쳐 두었지만, 그 아래에서 실제로 디스플레이를 만드는 `swapDisplay()`가
4.7의 조건을 그대로 들고 있었던 것이 원인입니다.

### 수정 (`engine/VirtualDisplayEngine.kt`)

- **표면 손실도 새 `SurfaceView` 교체로**: `swapDisplay()`는 `pane.surface === surface` **또는
  `surfaceLost`** 일 때 `mintSurfaceView()`를 탑니다. `replaceDisplayNow()`의 조기 반환 조건에도
  손실 기록을 넣어, 사각형과 표면 객체가 같아 보여도 손실이 있으면 재건합니다(비율 변경 때 성공한 경로와 동일).
- **깨우기 인텐트에서 `ACTION_MAIN` 제거**: `wakeOnDisplay()`는 최상단 액티비티를 **컴포넌트만 지정한**
  `Intent()` + `NEW_TASK | REORDER_TO_FRONT`로 깨웁니다. `ACTION_MAIN` 필터가 없는 서브 액티비티도 깨어나고,
  지도 경로·재생 화면이 앱 첫 화면으로 바뀌지 않습니다.
- **약 220ms 뒤 한 번 더 깨우기** (`scheduleRewake`): 태스크 이동과 첫 깨우기가 디스플레이 생성과 같은
  프레임에 일어나 새 디스플레이가 아직 배치되기 전에 씹힐 수 있습니다. 220ms 뒤 그 디스플레이의 태스크가
  남아 있으면 최상단 액티비티를 다시 깨우고, 태스크가 사라졌으면 런치 인텐트(`reorder`)로 엽니다.
  엔진이 release됐거나 그 사이 창이 다른 디스플레이로 바뀌었으면 건너뜁니다.
- **손실 재건 횟수 제한**(`MAX_LOSS_REPAIRS = 3`): 새 디스플레이를 만들 수 없는 기기에서 1초마다 `SurfaceView`를
  새로 만들고 앱을 재시작하는 무한 반복을 막습니다. 3회를 넘으면 손실 기록을 지우고 지금 표면에 다시 붙입니다.
- **커밋 플래그를 창별로 만료**(`COMMIT_WINDOW_MS = 1200`): `onResume()`은 `scheduleBounds(commit = true)`와
  `scheduleRestore()`를 동시에 겁니다. 예전의 `commitPending` 하나짜리 플래그가 무기한 남아 있으면 **나중의 분할바
  드래그가 드래그 도중에 디스플레이를 갈아끼우게** 되므로(그래서 `GEOMETRY_SETTLE_MS`가 있습니다), 커밋은 창마다
  따로 기억하고 그 커밋을 실제로 처리한 패스에서 소비하며, 처리되지 않아도 1.2초 뒤에는 만료됩니다.
  복귀와 커밋된 bounds는 창마다 하나뿐인 `scheduleSwap` 슬롯에서 만나므로 한 번의 교체로 합쳐집니다.
- 로그(`adb logcat -s MNLauncher`): `came back (newSurface=…, lost=…, alive=…)`, `rebuilding on a fresh
  SurfaceView after a surface loss (1/3)`, `came back with the pane; waking it on display …`, `re-waking …`.

### APK 파일명 규칙 (v4.10부터)

배포 파일 이름 뒤에 버전을 붙입니다.

- `BMW-MN-Launcher_v4.10.apk` (standard)
- `BMW-MN-Launcher-SystemUID_v4.10.apk` (systemuid, 실차 설치용)
## 4.9 — 음악 자동 재생이 어쩔 때만 되던 문제

실차 제보(2026-11-27): *"음자동 재생이 어쩔땐 안되 아무래도 구동 타이밍때문에 그런것 같은데. 지정앱이 완전이 켜지고
데이터 통신이 가능할때 재생기능이 동작하면 좋겠어 아니면 앱켜지고 초단위로 딜레이를 주고 재생하는기능이 추가되야할것같아"*

### 원인 — 정확히 1.5초 뒤에 한 번만 보내고 끝냈다

4.8까지는 음악 앱을 열면 `AUTO_PLAY_DELAY_MS = 1500L` 만큼 기다렸다가 `KEYCODE_MEDIA_PLAY`를 **한 번** 보내고
끝났습니다. 이 기기는 부팅 직후 음악 앱(QQ음악·스포티파이 등)이 뜨는 데 시간이 걸리고 LTE/Wi-Fi가 아직 붙지
않은 경우가 많아, 1.5초 시점의 키는 **앱이 아직 받을 준비가 안 됐거나 네트워크가 없어** 그대로 무시됐습니다.

### 수정

- **설정에 두 가지를 추가** (`Settings.kt`, `SettingsActivity.kt`, `activity_settings.xml`, `strings.xml`)
  - **자동 재생 딜레이** 0~15초 SeekBar(기본 **3초**, 값은 `3초`처럼 표시).
  - **데이터 연결된 뒤에 재생** 스위치(기본 **ON**).
  - 자동 재생이 꺼져 있으면 두 항목은 흐리게 표시됩니다.
- **자동 재생 체인** (`LauncherActivity.kt` — `scheduleAutoPlay`)
  - 새 요청이 들어오면 **이전 체인을 먼저 취소**하고(토큰 증가 + 대기 중인 단계 제거) 설정한 딜레이부터 다시 셉니다.
  - `데이터 연결된 뒤에 재생`이 켜져 있으면 `ConnectivityManager`의 활성 네트워크가 `NET_CAPABILITY_INTERNET`을
    가질 때까지 **1초 간격, 최대 25초** 기다립니다(`NET_CAPABILITY_VALIDATED`는 이 기기에서 늦게 오므로 요구하지 않음).
    25초가 지나면 타임아웃을 로그로 남기고 마지막으로 한 번 시도합니다.
  - 재생 키를 보내기 전 `AudioManager.isMusicActive`를 확인해 **이미 재생 중이면 아무것도 보내지 않습니다**
    (재생 중인 곡이 토글·정지되던 부작용 방지).
  - `KEYCODE_MEDIA_PLAY` DOWN → 60ms 뒤 UP을 보내고, **1.5초 뒤 `isMusicActive`를 다시 확인**합니다. 아직 조용하면
    **2초 간격으로 최대 3회**(총 4번) 더 시도합니다.
  - 각 단계는 시작될 때 **자동 재생 설정이 켜져 있는지, 지정 음악 앱이 그대로인지, 그 앱이 아직 창에 놓여 있는지**를
    다시 확인합니다. 사용자가 그 창을 다른 앱으로 바꿨거나 설정을 껐거나 새 요청이 들어오면 남은 단계는 즉시 중단됩니다.
  - `onDestroy()`에서 대기 중인 단계를 모두 제거합니다.
  - `AndroidManifest.xml`에 `ACCESS_NETWORK_STATE`를 추가했습니다(권한이 없거나 읽을 수 없으면 재생을 막지 않습니다).
- 로그(`adb logcat -s MNLauncher`): `auto play: … in 3000ms`, `sending PLAY (1)`, `is playing`, `no sound yet, retrying`,
  `still offline after 25000ms, trying … anyway`.

## 4.8 — 다른 화면에서 돌아오면 두 창이 모두 까매짐

실차 제보(2026-11-26, v4.6): *"4.6에서 후진을 넣으면 화면이 카메라로바뀌거든 근데 끝나고 다시 런쳐로돌아가는데
이때 화면이 모두 까매.계속 반복"* — 이어서 *"후진이 문제는 아닌것같고 다른 화면에서 다시 복귀하면 다 그런것같아"*.
후진 카메라만의 문제가 아니라 **런처 앞에 다른 창이 들어왔다가 빠지면 매번** 두 창이 검게 남는 증상입니다.

### 원인 — 돌아오는 길에 "표면이 바뀌었다"를 아무도 보지 않았다

다른 창이 런처를 덮으면 두 창의 `SurfaceView`는 표면을 잃고(`surfaceDestroyed`), 돌아올 때 **새 표면**을 받습니다.
그런데 창의 디스플레이는 **옛 BufferQueue에 묶인 채** 남습니다(4.5에서 확인한 이 펌웨어의 성질 — 새로 만든
디스플레이만 그립니다). 돌아오는 길에 그 사실을 처리하는 코드가 없었습니다.

- `VirtualDisplayEngine.resume()`은 `surfaceLost`가 기록된 창을 **건너뛰었습니다**(`if (!surfaceLost.contains(side)) continue`).
  정확히 디스플레이를 갈아끼워야 하는 창을 빠뜨린 것이고, 표면이 그 전에 새로 만들어져 `surfaceLost`가
  비워진 경우도 보지 않았습니다.
- `LauncherActivity.onResume()`은 **런처 자신의 화면(설정·앱 서랍)에서 돌아올 때만** `resume()`을 예약했습니다.
  v3.2의 자유창 가드(닫은 창이 다시 열리는 문제)를 가상 디스플레이 엔진에도 그대로 적용한 탓에,
  카메라·다른 앱에서 돌아올 때는 엔진에 아무 요청도 가지 않았습니다.

### 수정

- **돌아오기를 하나의 경로로** (`engine/VirtualDisplayEngine.kt` — `repairPane`)
  - 돌아올 때마다 창의 **지금 표면과 지금 디스플레이를 직접 확인**합니다. 표면이 디스플레이와 다르거나,
    표면을 잃었다는 기록이 있거나, 플랫폼이 그 디스플레이를 더 이상 알려주지 않으면 새 디스플레이를 만듭니다.
    콜백이나 플래그를 믿지 않으므로 콜백을 놓친 경우도 덮습니다.
  - 새 디스플레이로 앱의 루트 태스크를 옮긴 뒤, **그 태스크의 최상단 액티비티**를 `REORDER_TO_FRONT`로 깨웁니다
    (`wakeOnDisplay`). 태스크 이동만으로는 상태는 남지만, 다른 창 뒤에서 멈춘 액티비티는 다시 앞으로 오기 전까지
    프레임을 그리지 않습니다. 앱의 **메인 액티비티**를 앞으로 부르면 지도 경로·재생 화면이 앱 첫 화면으로
    바뀌어 버리므로, 태스크 정보에서 최상단 액티비티를 읽어 그것만 앞으로 옮깁니다(읽을 수 없을 때만 런치 인텐트 사용).
  - `onResume` 시점에는 창이 아직 배치·표시 전일 수 있어, 표면·크기가 준비될 때까지 **350ms 간격으로 최대 6회** 다시 확인합니다.
  - 표면을 잃었다는 기록이 남아 있으면 같은 `Surface` 객체가 돌아온 경우에도 디스플레이를 갈아끼웁니다
    (죽은 BufferQueue에 묶인 디스플레이는 같은 표면으로도 다시 그리지 않습니다).
- **돌아오는 길을 모두 잡음** (`LauncherActivity.kt`)
  - 가상 디스플레이 엔진일 때는 `onResume()`에서 **자유창 가드와 무관하게** 창 복구를 예약합니다.
    앱을 다시 띄울지는 엔진이 태스크를 확인해 결정하므로(창이 살아 있으면 아무것도 하지 않음),
    "닫은 앱이 다시 열리는" v3.2 증상은 되살아나지 않습니다.
  - 홈 키로 돌아올 때의 `onNewIntent()`, 덮고 있던 창이 포커스만 돌려줄 때의 `onWindowFocusChanged(true)`에서도
    같은 복구를 예약합니다.
- **디스플레이가 사라진 경우** — 플랫폼이 목록에서 지운 디스플레이를 물고 있던 창은 `displayAlive()`로 걸러
  새로 만듭니다(읽을 수 없으면 살아 있는 것으로 봅니다 — 모르는 채 앱을 재시작하지 않기 위해).

### 남는 트레이드오프

- 돌아올 때마다 두 창의 표면을 확인하고, 필요하면 디스플레이를 새로 만듭니다. 창이 그대로 살아 있으면
  태스크 확인 한 번만 하고 끝나므로 평소 비용은 없습니다.
- 두 창이 동시에 새로 만들어져야 하는 경우 4.6의 순서 제한(한쪽 → 180ms → 다른 쪽)을 그대로 따릅니다.
  두 번째 창은 그만큼 늦게 돌아옵니다.

## 4.7 — 비율 변경 시 새 `SurfaceView`로 갈아끼움

비율 변경·프리셋 적용처럼 창의 표면을 그대로 두고 크기만 바뀌는 경우, v4.7은 **옛 디스플레이가 아직 물고 있는
표면에 새 디스플레이를 묶지 않고** 새 `SurfaceView`를 만들어 그 표면으로 디스플레이를 만듭니다
(`mintSurfaceView` → `finishPendingSwap`). 우측 검은 여백과 비율 변경 직후의 간헐적 검은 화면이 이 경로에서 사라졌고,
프리셋은 앱을 옛 크기 디스플레이에 먼저 띄우지 않고 새 크기 디스플레이에 바로 띄웁니다(`preparePackages`).

## 4.6 — 비율 변경 후 화면 전체 터치 먹통

실차 제보(2026-11-26, v4.5): *"전보다는 좋아졌어 그런데 화면비율 변경이 들어가면 화면전체가 터치가 안되는 문제가있어. 물론 껏다키면 다시동작해"*

### 원인 — 터치 주입이 **런처 메인 스레드**에서 플랫폼을 기다리고 있었다

창을 터치하면 `VirtualDisplayEngine`의 `SurfaceView` 리스너가 그 자리(메인 스레드)에서 `SystemTouchInjector.inject()`를 불렀고,
그 안에서 두 개의 **블로킹 바인더 호출**이 돌았습니다.

1. `IWindowManager.injectInputAfterTransactionsApplied` — 원본 카카런처는 이걸 **자기 창(`Lw7/g`)의 스레드**에서 부릅니다.
   우리는 손가락이 도착하는 바로 그 스레드에서 불렀습니다. 이 호출은 *진행 중인 디스플레이 트랜잭션이 적용될 때까지* 기다립니다.
2. `IWindowManager.syncInputTransactions(true)` — 원본 `La8/c0.i`는 **제스처가 끝날 때(UP/CANCEL/HOVER_EXIT)** 부르는데,
   v4.5는 조건이 정반대라 **드래그의 `ACTION_MOVE`마다** 동기 호출을 했습니다.

비율을 바꾸면 두 창의 디스플레이가 **동시에** 새로 만들어지고, 앱 태스크가 옮겨지고, 옛 디스플레이가 해제됩니다.
그 순간이 정확히 위 두 호출이 기다리는 트랜잭션의 한가운데입니다. 메인 스레드가 거기서 멈추면,
**화면 전체(디스플레이 0)를 소유한 것이 런처 자신**이므로 이후의 모든 터치가 처리되지 않습니다.
앱을 껐다 켜면 새 프로세스·새 메인 스레드라 다시 동작합니다 — 증상과 100% 일치합니다.

### 수정

- **터치 주입을 메인 스레드에서 완전히 분리** (`touch/SystemTouchInjector.kt`)
  - `SurfaceView` 리스너는 `MotionEvent.obtain(event)`로 **복사만** 하고(프레임워크가 원본을 곧 재활용하므로),
    복사본을 전용 스레드 `MN-TouchInject`(`HandlerThread`, `THREAD_PRIORITY_DISPLAY`)에 넘깁니다.
  - 그 스레드가 `setDisplayId` → (DOWN 직전) `syncInputTransactions(true)` → `InputManager.injectInputEvent(…, MODE_ASYNC)`
    → (UP/CANCEL/HOVER_EXIT에서만) `syncInputTransactions(true)` 순으로 처리하고 복사본을 `recycle()` 합니다.
  - `injectInputAfterTransactionsApplied` 호출은 **제거**했습니다(`WindowService`에서도 삭제).
  - 주입 스레드가 밀리면(대기 24건 초과) **중간 MOVE만** 버립니다. DOWN/UP은 절대 버리지 않으므로 제스처는 끊기지 않고,
    큐가 무한정 자라지도 않습니다. 권한 조회(IPC)도 이제 한 번만 캐시합니다.
  - Shizuku 경로도 같은 결함이 있어 `IShizukuControl.injectTouch`를 **`oneway`** 로 바꾸고 동기화 조건을 원본과 같게 고쳤습니다
    (표준 APK에서 메인 스레드가 원격 프로세스를 기다리지 않음).
- **디스플레이 교체를 한 번에 하나씩** (`engine/VirtualDisplayEngine.kt`)
  - 비율 변경은 양쪽 창을 동시에 옮기므로 교체가 같은 프레임에 몰립니다. 이제 한쪽을 끝낸 뒤 **240ms** 뒤에 다른 쪽을 교체합니다.
  - 옛 디스플레이 해제도 한 번에 하나씩, 600ms 간격으로 처리합니다(즉시 해제 두 건이 겹치지 않게).
- **비율 메뉴는 닫힌 뒤에 적용** (`ui/RatioMenu.kt`)
  - `Dialog.dismiss()`가 창을 제거한 **뒤** 디스미스 콜백에서 비율을 적용합니다. 포커스를 쥐고 있던 다이얼로그 창 제거와
    디스플레이 교체 트랜잭션이 겹치지 않습니다.
- **태스크 이동 대상 검증** (`engine/TaskMover.kt`)
  - `displayId`를 받지 않는 옛 `getTasks(...)` 폴백은 **디스플레이가 명시적으로 일치하는 태스크만** 돌려줍니다
    (`strictlyOn`). 필드를 읽을 수 없으면 채택하지 않습니다.
  - `moveRootTasks()`는 디스플레이 **0**(런처 자신·차량 시스템 UI)을 출발지·도착지로 절대 받지 않습니다.

### 남는 트레이드오프

- 두 번째 창의 디스플레이 교체가 240ms 늦어집니다(그 사이 그 창은 이전 화면을 잠깐 보여 줌). 교체 중 두 창이 동시에
  트랜잭션을 만들지 않는 것이 목적이므로, 비율 변경은 "한쪽 → 다른 쪽" 순서로 진행됩니다.
- 같은 창을 900ms 안에 다시 교체하지 않는 쿨다운은 그대로입니다(디바이더를 빠르게 흔들어도 앱이 반복 재시작되지 않음).

## 4.5 — 창을 "리사이즈"하지 않고 "갈아끼움" (비율·메뉴 왕복에서 검정)

실차 제보(2026-11-26, v4.4): 부팅 동영상·음악 자동시작·터치·분할은 모두 정상. 그런데
① **비율을 조정하면 왼쪽 창이 까매지고**, ② **설정 같은 메뉴에 들어갔다 나오면 두 쪽 다 까매지고**,
③ 그 상태에서 앱을 껐다 켜면 다시 정상 — 그리고 다시 메뉴에 들어가면 또 까매지는 반복이었습니다.

### 1. 원본 카카런처는 표면을 재사용하지 않는다 (dexdump 재분석)
`carcar-3.3.10`의 `classes.dex`를 `dexdump -d`로 다시 풀어 확인한 사실입니다.

| 클래스 | 하는 일 |
|---|---|
| `La8/c0` | VirtualDisplayManager. 필드 `c` = `VirtualDisplay`, `q` = 현재 표면(Flutter `SurfaceProducer` 래퍼 `Lo1/b`), `r` = **보류된 옛 표면 목록** |
| `La8/c0.b()` | **크기 변경 경로**: ① 현재 표면을 `r`에 넣고 ② **새 `SurfaceProducer`를 발급**해 ③ `setDefaultBufferSize(w,h)` ④ `setSurface(새 표면)` ⑤ 그 다음에 `VirtualDisplay.resize(w,h,dpi)` ⑥ `DisplayListener` 등록. 옛 표면은 256 ms 뒤 `release()` |
| `La8/c0.a()` | 현재 표면을 `setSurface`하고 1024 ms 뒤 후속 패스를 예약 |
| `La8/c0.d()/e()` | 숨김 = `setSurface(null)` + `setDisplayState(false)`, 복귀 = `setDisplayState(true)` + `setSurface(현재 표면)` |
| `La8/b0` (`DisplayListener`) | `onDisplayAdded(내 id)` → `setDisplayState(true)`, `onDisplayChanged(내 id)` → 256 ms 뒤 재부착/재적용. `onDisplayRemoved`는 아무것도 안 함 |
| `La8/z` (`Runnable`) | 위 지연 패스들(0·1·2·3)의 실제 동작. case 0 = 콜백+보류 표면 정리, case 1 = `a()` + 필요 시 `b()`, case 2 = 보류 표면 `release`, case 3 = 재부착 |
| `La8/k` | AppView 래퍼. 크기 갱신(`e(DDDZLy4/b;)`)은 값이 1px 이내로 같고 배율도 같으면 콜백만 하고, 아니면 `La8/c0.b()`를 부릅니다 |

핵심은 **원본이 기하(크기)가 바뀔 때마다 출력 표면 자체를 새로 발급한다**는 점입니다.
그리고 AOSP `VirtualDisplayAdapter`를 보면 그 이유가 분명합니다.
- `setSurfaceLocked(surface)`는 `mSurface != surface`일 때만 반영합니다(= **같은 Surface 객체를 다시 붙이는 것은 아무 일도 하지 않음**).
- `resizeLocked(w,h,dpi)`도 표면을 다시 묶지 않고 `setDisplaySize`만 예약합니다.
- 둘 다 `SurfaceControl.Transaction`으로 한 번에 반영되며, **디스플레이가 살아 있는 채로 표면/크기를 바꾸는 경로**입니다.

이 펌웨어(MEKEDE MN-L, Android 14)에서는 그 "살아 있는 디스플레이를 다시 묶는" 경로가 먹히지 않습니다.
그래서 원본의 `onDisplayChanged` 재부착(`a()`)도 **표면 객체가 같으면 AOSP 수준에서 no-op**이고,
원본이 정상 동작하는 진짜 이유는 **새 표면 + 새 크기로 다시 묶기**입니다.
우리 `SurfaceView`는 표면을 마음대로 새로 발급할 수 없으므로, v4.5는 사용자가 확인해 준 유일한 정상 경로를 씁니다 — **디스플레이를 새로 만드는 것**입니다.

### 2. v4.5 엔진 (`VirtualDisplayEngine`)
1. pane의 사각형이나 표면이 지금 디스플레이가 만들어진 값과 다르면 **정착(settle) 대기** 후(드래그는 초당 수십 번 레이아웃되므로 마지막 사각형만 유효) 디스플레이를 **새로 만듭니다**(`host.create`). 크기·표면이 같으면 아무 것도 하지 않습니다(±2px 허용).
2. 새 디스플레이를 만든 뒤 **실행 중인 앱의 root task를 새 디스플레이로 옮깁니다**(`TaskMover` → `ActivityTaskManager.getService().moveRootTaskToDisplay(rootTaskId, displayId)`, 즉 `am display move-stack`과 같은 호출, 권한 `INTERNAL_SYSTEM_WINDOW`). 내비 경로·재생 상태가 유지됩니다.
3. 옮기지 못하면(권한/펌웨어 거부) **새 디스플레이에 앱을 다시 실행**합니다(`setLaunchDisplayId` + `REORDER_TO_FRONT`). 이 경로 실패는 그 창에만 상태 문구를 남기고 엔진 전체를 자유창 모드로 몰지 않습니다.
4. 그 다음에야 옛 디스플레이를 `release()` 합니다(600 ms 뒤). **생성 → 이동 → 해제 순서**를 지켜 앱 태스크가 먼저 사라지는 일이 없습니다.
5. 같은 창을 0.9초 안에 두 번 갈아끼우지 않습니다(레이아웃이 흔들려도 앱이 반복 재시작되지 않게).

### 3. 설정·앱 서랍은 "반투명 창"으로 (메뉴 왕복 근본 수정)
원본 카카런처의 설정 화면은 Flutter **내부 화면**이라 런처 Activity가 멈추지 않고, 그래서 표면이 파괴될 일이 없습니다.
우리는 별도 Activity였기 때문에 메뉴에 들어가면 `LauncherActivity`가 `onStop` → SurfaceView 표면 파괴 → 재부착이 안 먹혀 양쪽 다 까매졌습니다.
- `SettingsActivity`·`AppDrawerActivity` 테마를 `Theme.BmwLauncher.Floating`(`windowIsTranslucent=true`, 배경 검정)으로 바꿨습니다.
- 반투명 창은 아래 Activity를 가리지 않으므로 런처는 `onPause`만 되고 **표면이 그대로 살아 있습니다**. 화면은 이전과 똑같이 검정이고, 터치는 위 창이 받습니다.
- 이 경로에서는 `onResume`이 가상화면을 건드리지 않습니다(표면 객체·크기가 같으면 no-op). 앱이 사라졌는지 보는 확인도 **표면이 실제로 파괴된 경우에만** 합니다.

### 4. 그 밖의 변경
- **독 숨김은 레이아웃을 바꾸지 않습니다**(`GONE` → `INVISIBLE`). 예전에는 독을 숨길 때마다 창이 56dp 넓어졌고, v4.5 엔진에서는 그때마다 디스플레이를 갈아끼워야 해서 **6초 자동 숨김마다 앱이 재시작**될 수 있었습니다. 이제 독이 숨으면 왼쪽에 56dp 검은 띠가 남고 창은 그대로입니다.
- 창 메뉴에 **`화면 다시 그리기`** 를 넣었습니다. 어떤 이유로든 창이 까매졌을 때 그 창만 새 디스플레이로 다시 만듭니다(런처 재시작 불필요).
- `WindowService.dontOverrideDisplayInfo(displayId)`는 **새로 만드는 모든 디스플레이**에 그대로 적용됩니다(`SystemDisplayHost.create`, `ShizukuControlService.createDisplay`).
- 원본의 `onDisplayAdded → setDisplayState(true)`는 이식하지 않았습니다. v4.0~v4.4가 그 호출 없이 정상 출력했고, 검증되지 않은 상태 토글은 v4.1에서 창을 모두 잃은 전례가 있습니다. 대신 표시 장치 상태·실제 크기를 `MNLauncher` 태그로 남깁니다.

### 5. 남는 트레이드오프
- 비율 변경·전체화면 전환·화면 배율(dpi) 변경은 **디스플레이를 갈아끼우는 일**이라, root task 이동이 허용되면 앱이 그대로 유지되고, 거부되면 그 창의 앱이 한 번 다시 시작됩니다(음악은 서비스 재생이 계속, 내비는 경로를 다시 잡아야 함). 창이 까만 채로 남는 것보다는 낫다는 판단입니다.
- 화면이 꺼졌다 켜지면(차량 슬립) 표면이 파괴되므로 깨어날 때 두 창이 다시 만들어집니다. 이전 버전에서는 이 경우 창이 까맣게 남았습니다.
- 진단 로그(`adb logcat -s MNLauncher`): `pane left display 12 -> 15 (#2, 1264x720 @160 …)`, `TaskMover: moveRootTaskToDisplay(rootTask=…, display=…) -> true`, `pane left surface destroyed; display 12 kept`, `display 15 reports 1264x720, state 2`.


## 4.4 — `setFixedSize` 완전 제거 (비율 조정 시 양쪽 창 검정)

실차 제보(2026-11-26): v4.3은 **처음 켰을 때 왼쪽·오른쪽 두 창 모두 정상 출력**되었고,
**화면 비율을 조정하는 순간 두 창이 모두 까매졌습니다**.

원인은 v4.3의 조건부 핀에 그대로 남아 있던 `setFixedSize`입니다.
- 부팅 직후 50:50에서는 `surfaceFrame == width × height`라서 **핀을 건너뛰었고 → 두 창 정상**.
- 비율을 움직이는 순간 `surfaceFrame != width × height`가 되어 **`holder.setFixedSize(w,h)`가 호출**되고,
  `SurfaceView`가 표면을 파괴·재생성하는 사이에 표시 장치가 죽은 표면을 가리켜 **양쪽 창이 검게** 되었습니다.
  (원본 카카런처도 이 호출을 하지 않습니다.)

v4.4는 **엔진에서 `setFixedSize` 호출과 `pinned`/`pinAttempts` 로직을 완전히 삭제**했습니다.
`match_parent` SurfaceView는 레이아웃이 바뀌면 프레임워크가 버퍼 크기를 스스로 맞추고 `surfaceChanged`로 알려 주므로,
비율 변경 경로는 이제 **표면 객체가 바뀐 경우 `host.setSurface(existing, surface)` + `host.resize(existing, w, h, dpi)`** 만 합니다.
표면이 잠깐 사라졌다 돌아오면(`surfaceDestroyed → surfaceCreated`) 새 표면을 `attachSurface`로 다시 붙이고,
표시 장치는 그대로 두므로 앱이 재시작되지 않습니다.

## 4.3 — 표면 타이밍 수정(양쪽 창 검정) · 런처 자체 폴더 탐색기

실차 제보(2026-11-26): v4.2 설치 후 **독·분할선·회색 핸들은 정상이나 두 창 안이 모두 검정**,
그리고 부팅 동영상을 고르려 하면 펌웨어 기본 선택기가 `LOCAL > Ts` 폴더만 보여 **파일이 있는 폴더로 갈 수 없음**.

### 1. 검은 화면 — `setFixedSize`가 방금 파괴 예약한 표면을 화면에 넘기고 있었음
v4.2는 `sync()` 안에서 `holder.setFixedSize(w,h)`를 호출한 **바로 그 패스에서** `host.create(...)`/`setSurface`/
`resize`에 **그 순간의 구 `Surface`**를 넘겼습니다. `SurfaceView.setFixedSize`는 기존 Surface를
`surfaceDestroyed`로 파괴하고 새 Surface를 **비동기로** 만든 뒤 `surfaceCreated → surfaceChanged`를
다시 부릅니다. 즉 화면은 한 프레임 뒤 죽는 표면을 출력 표면으로 붙잡은 셈이고, 두 창 모두 검게 남습니다.

- `surfaceFrame`이 이미 창 크기(`w×h`)와 같으면 **`setFixedSize`를 호출하지 않고** `pinned`만 기록합니다
  (`match_parent` SurfaceView는 레이아웃이 끝나면 이미 그 크기 → 불필요한 표면 파괴 자체가 없음).
- 크기가 달라 실제로 핀해야 할 때는 **핀한 뒤 즉시 `return`**. 새 표면이 `surfaceCreated`/`surfaceChanged`로
  도착한 다음 패스에서 그 안정된 표면으로 `create`/`setSurface`/`resize`를 합니다.
  같은 사각형에 대한 재시도는 2회로 제한(`MAX_PIN_ATTEMPTS`)해 표면 재생성 루프도 막습니다.
- `surfaceCreated`도 직접 표면을 붙이지 않고 **스케줄만** 합니다(같은 재진입 규칙).
- `SystemDisplayHost`·`LocalDisplayHost`의 `if (display.display == null) return` 가드 제거 — v4.0에는 없었고,
  그 속성은 `resize`/`setSurface`가 동작하는지와 무관합니다. 각 호출은 자체 `try/catch`로만 감쌉니다.

**진단**: 권한(`ADD_TRUSTED_DISPLAY`)이 없는데 SystemUID 빌드이거나, `create`가 실패하거나, 앱 실행이
예외를 내면 **창 위에 짧은 상태 문구**(예: `시스템 권한 미인식 · ADD_TRUSTED_DISPLAY 없음`)가 남고
`MNLauncher` 태그에 어느 경로(플랫폼 권한/Shizuku/자체 권한)였는지 로그가 찍힙니다. 정상일 때는 표시되지 않습니다.

### 2. 부팅 동영상 — 런처 자체 폴더 탐색기 (`util/BootFileBrowser.kt`)
- 선택 버튼 **짧게 누르면 바로 런처의 폴더 탐색기**가 열립니다. 펌웨어 기본 선택기는 다이얼로그의
  **`시스템 선택기`** 보조 버튼으로만 남겼습니다(그 선택기가 `LOCAL > Ts`만 보여 주는 기기이므로).
- 루트 목록: **내장 저장소** + `StorageManager.storageVolumes`(SD·USB, 이동식 표시) + `/storage/*` 및
  `/mnt/media_rw/*`에 마운트된 볼륨 + 런처의 `intro` 폴더.
- 폴더 탭 → 하위 폴더와 미디어 파일(`mp4·mkv·webm·3gp·avi·mov·m4v` / `jpg·jpeg·png·webp·bmp·gif·heic`)을
  나열하고 `⬑ 상위 폴더`로 자유롭게 이동. 목록은 워커 스레드에서 만들어 큰 `DCIM`에서도 멈추지 않습니다.
- `MANAGE_EXTERNAL_STORAGE`가 없으면 설정 화면으로 안내(거절해도 열리며 일부 폴더만 보임). SystemUID 빌드는
  `android.uid.system`이라 그대로 읽습니다. 고른 파일은 기존처럼 `files/intro/`로 **복사**해 적용합니다.
- `갤러리 색인` 버튼은 v4.2의 MediaStore+폴더 스캔 목록을 그대로 남긴 것입니다.

## 4.2 — v4.1 회귀 되돌림 · 왼쪽 창 리사이즈 · 부팅 로고 선택기

### 증상 정리 (실차 MEKEDE MN-L, 2026-11-26)
- v4.0(`62249b1`): 오른쪽 창 정상. 비율을 바꾸면 **왼쪽 창만 까맣게 굳음**.
- v4.1(`a97f67d`→`e820f19`): 설치 후 **양쪽 창 모두 아무것도 안 나옴**.
- 설정에서 부팅 동영상·사진을 고르면 **"선택기를 열 수 없습니다"**.

### v4.1이 왜 양쪽 다 지웠나 (v4.0 대비 바뀐 것만)
| v4.1이 바꾼 것 | 왜 창을 못 보이게 하는가 | v4.2 |
|---|---|---|
| `displayManager.getDisplay(existing) == null`이면 그 창을 `release` + 재생성 | AOSP `DisplayManagerService.getDisplayInfoInternal`은 `info.hasAccess(uid)` 또는 `isUidPresentOnDisplayInternal(uid, displayId)`일 때만 정보를 줍니다. 우리 창은 `OWN_DISPLAY_GROUP`(자기 디스플레이 그룹)이고 런처 자신은 그 화면 위에 창을 두지 않으므로, 펌웨어가 이 조건을 만족시키지 않으면 `getDisplay()`는 null입니다. 그러면 1.5초 스로틀마다 두 창을 모두 버리고 다시 만들고, `DESTROY_CONTENT_ON_REMOVAL` 때문에 재생성 때마다 그 화면의 앱까지 사라져 **영원히 까만 화면**이 됩니다. | 제거. 화면이 목록에 없다는 것은 "그리지 않는다"는 증거가 아닙니다. |
| `verify()`: 400ms 뒤 `getRealSize()`를 읽어 다르면 표면 재연결, 화면이 null이면 즉시 `drop` | 만든 창을 400ms 뒤 스스로 부수는 같은 문제. 위 항목과 겹쳐 "만들자마자 사라지는" 루프가 됩니다. | 로그만 남기고, 실제로 크기가 어긋난 경우에만 `resize` 1회 재적용(`drop`·`setSurface` 없음). |
| 생성 직후·`resume`마다 `setDisplayState(true)` | AOSP에서 이 호출은 장치의 `mIsDisplayOn`을 바꾸고 `DisplayDeviceInfo`를 무효화해 CHANGED 이벤트를 보냅니다. 생성 직후의 상태 변경은 펌웨어가 그 화면의 logical display를 다시 계산하게 만들 수 있습니다. v4.0은 한 번도 부르지 않고 오른쪽 창을 정상 출력했습니다. | 생성/리사이즈 경로에서 제거. 전체화면 freeze(`setPaneVisible`)에서만 사용. |
| 생성 시 `setSurface` → `resize` 순서로 교체 (원본 `La8/c0.b`를 따른 것) | 원본의 그 경로는 Flutter 텍스처 producer를 쓰는 다른 구현이고, 우리 네이티브 `SurfaceView` 경로에서 검증된 순서는 v4.0의 `resize` → `setSurface`입니다. | v4.0 순서로 복원(`SystemDisplayHost.create`, `ShizukuControlService.createDisplay`). |
| `SurfaceHolder.setFixedSize` 완전 제거 | v4.0은 이 호출로 창 버퍼를 창 사각형에 맞춰 두고 정상 출력했습니다. 제거하면 버퍼 크기를 뷰 레이아웃에만 맡기게 되어, 이 펌웨어에서 v4.0이 만들던 "버퍼 = 표시 크기" 조건이 사라집니다. | 되살리되 **스케줄된 패스에서, 사각형이 실제로 바뀔 때만 1회** 부릅니다. |

### v4.0에서 실제로 문제였던 두 가지 (v4.2가 고친 것)
1. **표면 콜백 안에서 표시 장치를 만졌습니다.** v4.0은 `surfaceChanged` 안에서 곧바로
   `setFixedSize`/`resize`를 호출했습니다. `SurfaceView`가 자기 표면을 갱신하는 도중에 그 표면의
   버퍼 크기를 다시 잡는 셈이라, 실차에서 **왼쪽 창이 비율 변경 뒤 굳었습니다**(오른쪽은 정상).
   v4.2는 콜백에서 **스케줄만** 하고, 실제 작업은 메인 루퍼의 다음 패스에서 합니다.
2. **출력 표면을 떼어냈습니다.** v4.0은 `surfaceDestroyed`에서 `setSurface(null)`을 불렀습니다.
   플랫폼 문서상 가상 화면의 출력 표면을 떼는 것은 "화면을 끄는 것"과 같고,
   `DESTROY_CONTENT_ON_REMOVAL`과 만나면 그 화면의 앱까지 정리되어 **다시 붙여도 돌아오지 않습니다**.
   v4.2는 표면이 사라져도 표시 장치와 앱을 그대로 두고, 새 표면이 오면 교체만 합니다.

그 밖에: 화면 재생성은 `resize`가 **연속 2회 거부**될 때만(그때는 앱이 이미 그 화면에서 사라진 상태),
진단용으로 `MNLauncher` 태그에 창 생성·리사이즈·표면 소멸·크기 리포트를 로그로 남깁니다.

### 부팅 로고 선택기 (v4.2)
증상: "사진/동영상 선택기를 열 수 없습니다". 원인은 `ActivityResultContracts.OpenDocument()`가
`ACTION_OPEN_DOCUMENT` **하나만** 시도한 것입니다. 이 기기에는 `DocumentsUI`가 없거나,
`android.uid.system`으로 도는 SystemUID 빌드의 호출을 펌웨어가 거부해 `ActivityNotFoundException`이 났습니다.

- `BootMediaPicker.launch`가 `ACTION_OPEN_DOCUMENT` → `ACTION_GET_CONTENT`(`*/*` + video/image) →
  `ACTION_PICK`(동영상, 사진) 순으로 시도합니다.
- 전부 실패하면 **런처 내장 목록**: 갤러리 MediaStore의 동영상·사진 + `Download·Movies·Pictures·DCIM·Music`
  폴더 직접 스캔(mp4·mkv·webm·3gp·avi·mov·m4v / jpg·jpeg·png·webp·bmp·gif·heic)을 한 다이얼로그로 보여 줍니다.
  선택 버튼을 **길게 누르면** 언제든 이 목록이 열립니다(선택기는 열리는데 아무것도 안 보이는 기기용).
- 고른 파일은 앱 전용 저장소(`files/intro/`)로 **복사**합니다. 부팅 로고는 어떤 URI 권한도 없는
  부팅 시점에 재생되어야 하므로 `content://` 핸들만으로는 다음 부팅에서 사라집니다.
- 매니페스트에 `READ_MEDIA_VIDEO`, `READ_MEDIA_IMAGES`, `READ_EXTERNAL_STORAGE`(≤32),
  `MANAGE_EXTERNAL_STORAGE` 추가 — SystemUID 빌드는 설치 시, 표준 빌드는 실행 시 부여됩니다.

## 4.0 — 카카런처 가상화면 엔진 이식 · 이름/부팅로고/여백/테마 개편

사용자 요청(2026-11-26): 앱 이름 `BMW MN-Launcher`, 독수리 같은 로고 없는 부팅 화면 +
사용자 시작 동영상, 위아래 여백 없는 분할 화면, `완전블랙 / 완전블랙` 테마, 카카런처 가상화면 엔진 이식.

### 1. 카카런처 원본 APK 분석 결과 (dexdump)

`carcar-3.3.10-default`의 `classes.dex`(Flutter + 네이티브 Kotlin 플러그인)를
`build-tools/34.0.0/dexdump -d`로 풀어 확인한 사실입니다. 가상화면 관련 코드는
`com.example.virtual_display_views.VirtualDisplayViewsChannel`(Flutter 채널)과
`Lo1/*`, `La8/*`(VirtualDisplayManager), `Lw7/*`·`Lx7/*`·`Ly7/*`·`Lz7/*`(SurfaceView 기반 AppView),
`Lb8/*`, `Lv7/*`(설정 값)에 들어 있었습니다.

| 항목 | 원본 구현 | 이식 위치 |
|---|---|---|
| 가상화면 생성 | `DisplayManager.createVirtualDisplay(name, w, h, dpi, null, 0xD09)` — 표면 없이 만들고 나중에 붙임 | `SystemDisplayHost`, `ShizukuControlService.createDisplay` |
| 플래그 | `0xD09` = `PUBLIC`\|`OWN_CONTENT_ONLY`\|`DESTROY_CONTENT_ON_REMOVAL`\|`TRUSTED`\|`OWN_DISPLAY_GROUP` (3337) | 같은 상수, 약한 조합으로 순차 폴백 |
| 화면 정보 고정 | `IWindowManager.dontOverrideDisplayInfo(displayId)` — 생성 직후, 리사이즈 때마다 | `WindowService.dontOverrideDisplayInfo` |
| 크기/밀도 | `VirtualDisplay.resize(w, h, floor(densityDpi × scale))` — 비율 변경 시 실시간 | `VirtualDisplayEngine.sync` → `DisplayHost.resize` |
| 표면 | Flutter `TextureRegistry.SurfaceProducer.getSurface()` → `setSurface` / `setSurface(null)` | `SurfaceView.holder.surface` → `DisplayHost.setSurface` |
| 터치 | `MotionEvent.setDisplayId(id)` → `IWindowManager.syncInputTransactions(true)` → `InputManager.injectInputEvent(event, ASYNC)` → 다시 sync (다운/포인터다운 전, 업 제외) | `SystemTouchInjector`, `ShizukuControlService.injectTouch` |
| 터치(강화) | `IWindowManager.injectInputAfterTransactionsApplied(event, 0)` — 화면 트랜잭션 적용 후 주입 | 같은 곳에서 우선 시도 |
| 숨긴 창 | `VirtualDisplay.setDisplayState(false/true)` — release 대신 freeze | `DisplayHost.setState`, 전체화면 전환 |
| 앱 실행 | `ActivityOptions.setLaunchDisplayId(displayId)` + `FLAG_ACTIVITY_NEW_TASK` | `VirtualDisplayEngine.launchOnDisplay` |
| 키 입력 | `KeyEvent.setDisplayId(id)` 후 같은 주입 경로 (BACK) | `SystemTouchInjector.injectBack` |
| 디스플레이 감시 | `DisplayManager.registerDisplayListener` | (기존 `SurfaceHolder` 콜백 + resize로 갈음) |

원본 `Lw7/g`는 Flutter 텍스처 표면을 `SurfaceControl` 컨테이너 레이어로 감싸
(`IWindowSession.reparentDisplayContent`) 가상화면을 그 TextureView에 합성합니다.
이 프로젝트는 Flutter가 아니라 네이티브 View를 쓰므로, 같은 역할을 `SurfaceView.holder.surface`를
가상화면 출력 표면으로 직접 쓰는 방식으로 대체했습니다(합성 레이어 불필요).

원본은 `sharedUserId="android.uid.system"` + 플랫폼 서명으로 위 권한을 직접 갖습니다.
그래서 이 프로젝트도 **두 가지 APK**를 만듭니다.

- **`BMW-MN-Launcher.apk` (standard)** — `sharedUserId` 없음. `ADD_TRUSTED_DISPLAY`,
  `INJECT_EVENTS`, `MANAGE_ACTIVITY_TASKS`를 선언하지만 일반 설치는 허용되지 않으므로,
  화면 생성·터치 주입을 **Shizuku**(adb shell UID)로 수행하고, Shizuku가 없으면 접근성 제스처,
  그것도 없으면 자유창 안전 모드로 자동 전환합니다. 폴드8·일반 태블릿에 그대로 설치됩니다.
- **`BMW-MN-Launcher-SystemUID.apk` (systemuid)** — `sharedUserId="android.uid.system"` 포함.
  런처 프로세스가 곧 시스템 UID라 카카런처와 **완전히 같은 경로**로 동작합니다.
  실차(MEKEDE MN-L)에서 플랫폼 키로 서명된 ROM에만 설치됩니다(아래 주의점 참고).

### 2. 앱 이름 · 부팅 화면 (로고 제거 + 사용자 시작 동영상)

- 이름: **BMW MN-Launcher** (런처 목록·설정·홈 선택 화면 모두).
- **기본 부팅 화면에는 로고가 없습니다.** 카카런처의 독수리 스플래시를 재현하지 않고, 내장 M
  애니메이션도 기본값에서 뺐습니다. 시작 동영상/사진을 지정하지 않으면 곧바로 분할 화면이 뜹니다.
- **안드로이드 12+ 시스템 스플래시도 검정·아이콘 없음**으로 바꿨습니다(`Theme.BmwLauncher.Splash`).
  콜드 스타트 때 앱 아이콘이 잠깐 뜨던 것도 사라집니다.
- 설정 → 시작 및 복원 → **부팅 동영상·사진 선택**으로 mp4/webp/png/jpg를 고르면 그 파일이
  부팅 로고가 됩니다. 영상은 원본 비율 그대로 화면 가운데에서 재생되고(자르지 않음), 끝나면
  자동으로 분할 화면으로 넘어갑니다. 화면을 터치하면 즉시 건너뜁니다.
- `부팅 로고 없음`으로 지우거나, 원하면 `기본 M 인트로`를 명시적으로 고를 수 있습니다.

### 3. 분할 화면 여백 제거 (0dp · 직사각)

- 창 아래 **28dp 핸들 띠를 없앴습니다.** 앱 화면(SurfaceView)이 창 사각형을 **위아래 끝까지** 채웁니다.
- 핸들은 이제 **투명 오버레이**입니다. 창 하단 가장자리에 72×4dp 회색 알약 하나만 그리고,
  4초 뒤 28%로 흐려져 앱 화면을 가리지 않으며, 손이 닿으면 다시 밝아집니다.
  짧게 누르기·길게 누르기·위로 스와이프 모두 그대로 창 메뉴를 엽니다.
- 상태바·내비게이션 바는 몰입 모드로 항상 숨기고, 컷아웃도 `LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS`로
  그 위까지 그립니다. 여백·모서리 반경 0dp, 배경 `#000000`.
- 자유창 안전 모드에서만 창 아래 16dp를 비워 핸들이 창에 가려지지 않게 했습니다(가상화면은 0dp).

### 4. 테마 — 완전블랙 / 완전블랙

- 설정 → 테마에 **완전블랙 / 완전블랙** 두 항목을 넣었습니다(기본: 첫 번째).
  둘 다 배경 `#000000`이고, 두 번째만 창 테두리 1dp를 없앤 완전 평면입니다.
- 창·독·오버레이·설정 화면 배경을 모두 `#000000`, 모서리 0dp로 통일했습니다.

### 5. 설치 주의점

- **standard APK**: 일반 폰/태블릿(폴드8 포함)에 그대로 설치됩니다. 가상화면 방식은 Shizuku 권한을
  허용해야 하며, 없으면 접근성 서비스(Android 11+)로 탭·스크롤만 되고, 그것도 없으면 자유창 모드로 뜹니다.
- **SystemUID APK**: `sharedUserId="android.uid.system"` 때문에 **플랫폼 키로 서명되지 않은 기기에서는
  설치 자체가 거부**됩니다(`Package … has no signatures that match those in shared user android.uid.system`).
  실차에서는 ① 플랫폼 키로 다시 서명(apksigner)하거나 ② 서명 검증을 끈 커스텀 ROM/루팅 환경에서만 설치하세요.
  두 APK는 패키지명이 달라(`com.hyteck.bmwf07launcher.systemuid`) 한 기기에 같이 설치할 수 있습니다.
- 앱 데이터(프리셋·설정)는 두 APK가 서로 공유하지 않습니다.


## 3.4 — 가상 디스플레이 + Shizuku 터치 주입 · 하단 회색 바 클릭 메뉴

사용자 결정(2026-11-24): "가상디스플레이방식으로 해야겠네" — 자유창 대신 **가상 디스플레이**를 기본으로.

- **가상 디스플레이 방식은 Shizuku가 필요합니다.** 안드로이드는 앱이 스스로 만든 가상 화면에 다른 앱을
  올리는 것을 거부합니다(`setLaunchDisplayId` → SecurityException, 자기 앱조차). 다른 앱을 올리려면 그 화면이
  `TRUSTED`여야 하고, 그 플래그는 `ADD_TRUSTED_DISPLAY`(signature|role) 권한이 있어야 합니다. 그래서 **화면 생성
  자체를 Shizuku의 shell 서비스에서** 합니다. 권한이 없으면 크래시 없이 자유창 안전 모드로 폴백합니다.
- **가상 디스플레이 창을 실제로 만질 수 있습니다.** 런처 안에 그린 두 앱은 터치를 받지 못했는데,
  이제 판의 `SurfaceView`가 받은 터치를 그 창의 가상 디스플레이로 넘깁니다.
  - 1순위 **Shizuku**: `ShizukuControlService`(adb shell UID 2000, `INJECT_EVENTS`)가
    `InputManager.injectInputEvent` + 이벤트 `displayId`로 다운·무브·업·멀티터치를 그대로 주입합니다(지연 없음).
  - 2순위 **접근성 서비스**(Shizuku 없이도): `GestureDescription.Builder.setDisplayId()`(Android 11+,
    공개 API)로 손가락이 지나간 경로를 손을 뗀 순간 그 디스플레이에 재생합니다(한 손가락).
  - 둘 다 없으면 예전처럼 **자유창 안전 모드**로 자동 폴백하며, 설정 화면에 Shizuku 상태
    (`연결됨 / 권한 필요 / 미실행`)와 **권한 요청** 버튼이 나옵니다.
- **하단 반투명 회색 바.** 각 창 아래 28dp 띠 안에 96×6dp 회색 pill(`#669E9E9E`, 누르면 밝아짐)을
  그렸습니다. **한 번 짧게 누르면** 그 창의 메뉴(`앱 변경·선택 / 전체화면 / 앱 빼기 / 화면 배율`)가
  바로 열립니다. 띠 전체가 터치 영역이고, 길게 누르기·위로 스와이프도 그대로 동작합니다.
- **가상 창은 `TRUSTED` 플래그를 먼저 시도**하고, 펌웨어가 거부하면 `PUBLIC|SUPPORTS_TOUCH`로 내려갑니다.
- 3.3의 동작(무한 재실행 방지, 풀스크린, 사진 인트로)은 그대로입니다.

설치 후: 설정 → Shizuku 권한 요청 → 허용. Shizuku가 없으면 접근성 서비스만 켜도 탭·스크롤이 됩니다.

## 3.3 — 분할 창 복구 · 닫은 앱이 다시 열리는 문제 수정

3.2에서 생긴 두 가지 회귀만 고쳤습니다. 3.2의 나머지 기능(완전 풀스크린, 20dp 핸들 길게 누르기,
인트로 사진)은 그대로입니다.

- **자유창 분할이 다시 50:50으로 열립니다.** 3.2에서 `FLAG_ACTIVITY_MULTIPLE_TASK`를 빼자 펌웨어가
  넘겨준 사각형을 무시하고 앱을 전체화면으로 열었습니다. 새 배치(`reorder = false`)에 3.1과 같은
  `MULTIPLE_TASK or RESET_TASK_IF_NEEDED` 플래그를 다시 붙였습니다. 이미 떠 있는 창을 올릴 때는
  그대로 `REORDER_TO_FRONT`만 씁니다.
- **닫은 앱이 저절로 다시 열리지 않습니다.** 3.2는 런처가 포커스를 받을 때마다(`onResume`) 무조건
  두 창을 다시 올렸기 때문에, 자유창의 `×`로 앱을 닫으면 곧바로 그 앱이 다시 실행되어 끝나지 않았습니다.
  이제 설정 화면·앱 서랍을 열기 직전에만 `resumeFromOwnScreen = true`로 두고, 그 화면에서 돌아왔을
  때만 창을 다시 올립니다. 사용자가 앱 창을 닫아 런처로 돌아온 경우에는 아무것도 실행하지 않습니다.

## 3.2 — 완전 풀스크린 · 1초 길게 누르기 · 인트로 사진

- **상태바·내비게이션 바를 항상 완전히 숨깁니다.** 3.1까지는 `systemUiVisibility` 플래그만 썼는데,
  LD플레이어와 일부 순정 헤드유닛에서는 시계·배터리 아이콘이 있는 상단 상태바가 그대로 남았습니다.
  이제 `WindowCompat.setDecorFitsSystemWindows(false)` + `WindowInsetsControllerCompat`(Immersive Sticky)로
  두 바를 숨기고, `onResume`과 `onWindowFocusChanged`에서 다시 적용합니다. 대화상자·키보드 때문에 바가
  돌아와도 런처가 포커스를 가진 순간 바로 사라집니다. (런처·설정·앱 서랍 세 화면 모두)
- **창 하단 핸들을 20dp로 키우고, 약 0.8초 길게 누르면 바로 그 창 메뉴가 열립니다.** 예전에는 플랫폼
  기본 롱클릭(약 0.5초, 손을 떼야 동작)에 기대고 있어 핸들이나 빈 창에서 메뉴가 늦게, 또는 클릭으로
  처리되었습니다. 이제 손가락이 0.8초 머무는 순간 짧은 햅틱과 함께 `앱 변경·선택 / 전체화면 / 앱 빼기`
  메뉴가 열리고, 짧은 탭·위로 스와이프도 그대로 동작합니다.
- **앱 창은 핸들 띠 위에서 끝납니다.** 자유창이 창 사각형 전체(핸들 20dp 포함)에 놓이던 3.1까지는
  앱이 떠 있는 동안 하단 핸들이 창에 가려져 메뉴를 열 수 없었습니다. 이제 엔진에 넘기는 사각형의
  아래를 핸들 높이만큼 줄여, 앱이 떠 있어도 핸들은 항상 런처 것이고 길게 누르기가 닿습니다.
- **메뉴 이름을 쓰는 말 그대로**: `앱 변경 · 선택`(빈 창은 `앱 선택`), `전체화면`(전체화면 중에는
  `전체화면 해제`), `앱 빼기`, `화면 배율`. 빈 창에는 `앱 빼기`를 넣지 않습니다.
- **`FLAG_ACTIVITY_MULTIPLE_TASK` 제거** (3.3에서 원복): 네이버지도·QQ음악HD처럼 한 태스크만 쓰는 앱에
  두 번째 태스크를 만들라고 요구하지 않으려던 변경이었지만, 사각형이 무시되고 앱이 전체화면으로
  열리는 회귀를 낳아 3.3에서 3.1 플래그로 되돌렸습니다.
- **인트로에 사진도 사용 가능**: 설정에서 `사진·동영상 선택`으로 이미지를 고르면 MIME 타입을 함께
  저장하고, 시작할 때 검은 화면 가운데에 원본 비율 그대로(`FIT_CENTER`, 자르지 않음) 약 2.5초 보여 준 뒤
  자동 종료합니다. 화면을 터치하면 즉시 넘어가고 안내 문구는 표시하지 않습니다.

## 3.1 — 독 침범 방지 · 인트로 원본 비율

- **독 위로 창이 덮지 않습니다.** 3.0은 독과 왼쪽 창 사이에 2dp만 두었는데, 자유창은 테두리·그림자가
  사각형 밖으로 몇 픽셀 더 그려져 왼쪽 창이 독 위를 살짝 덮었고, 독 버튼의 첫 터치를 그 창이 가져갔습니다.
  이제 독이 왼쪽에 있으면 `left >= 독 오른쪽 + 8dp`(최소 독 너비 + 8dp), 오른쪽에 있으면
  `right <= 독 왼쪽 - 8dp`로 잡고, 같은 여백을 엔진에서 한 번 더 확인한 뒤 창을 띄웁니다.
- **인트로 동영상은 원본 비율 그대로** 나옵니다. 화면 전체 뷰에 `setTransform` 행렬을 덮어쓰던 방식을
  없애고, 영상 원본 해상도를 받아 `min(부모너비/영상너비, 부모높이/영상높이)`로 계산한 픽셀 크기를
  **뷰 자체 크기**(`FrameLayout.LayoutParams`, `Gravity.CENTER`)로 지정합니다. 원본보다 크게 늘리지 않고,
  잘라내지도 않으며, 남는 좌우는 검은색입니다.

## 3.0 — 일반 앱 권한만으로 안정 동작 (Shizuku 불필요)

v2.1에서 `네이버지도`·`QQ음악HD`가 `응답하지 않음` 후 꺼진 원인은 **반복 `startActivity`**였습니다.
(비율 변경마다 좌/우 재실행 + repair 재실행 + onResume 재실행) 3.0은 이 반복을 전부 없앴습니다.

- **실행은 사용자 동작당 정확히 1회**: 앱 선택·프리셋 실행 때만 `setLaunchBounds(Rect)`로 한 번 실행하고,
  좌/우 사이는 350ms 간격을 둡니다.
- **드래그 중에는 다른 앱 창을 건드리지 않습니다.** 비율은 중앙선에서 손을 뗀 순간(또는 비율 프리셋을
  누른 순간) 한 번만 적용하고, 같은 사각형이면 아무 호출도 하지 않습니다. repair 반복은 삭제했습니다.
- **설정·앱 서랍에서 돌아올 때**: 앱을 다시 실행하지 않고 이미 떠 있는 창을 한 번만 앞으로 올립니다.
- 일반 앱 권한으로는 OS가 다른 앱의 창 크기를 직접 바꾸는 것을 막으므로, 기기가 자유창 사각형을
  받아주지 않으면 앱을 억지로 재실행하지 않고 그대로 둡니다(앱이 죽지 않습니다).
- 가상 디스플레이 방식은 `창별 배율`용 실험 기능으로 남겨 두었습니다. (가상 화면에 그린 앱은 터치가
  런처로 전달되어 실사용에는 자유창 모드를 권장합니다.)

## 화면 구조

```
┌────┬────────────────────────┬─┬────────────────────────┐
│프리│  ⓑⓜⓦ  PM 7:32   (상단 중앙 HUD, 항상)          │
│셋  │  왼쪽 창 (앱 또는 +)   │ │  오른쪽 창 (앱 또는 +) │
│셋  │                        │ │                        │
│+   │                        │ │                        │
│앱  │                        │ │                        │
│설정│                     ▬  │ │                     ▬  │  ← 투명 핸들 오버레이(0dp)
└────┴────────────────────────┴─┴────────────────────────┘
```

- **올블랙 + 0dp 직사각**: 배경 `#000000`, 모든 모서리 반경 0dp, 위아래 여백 0dp, 장식 없음.
- **좌측 슬림 독(56dp)**: 저장한 분할 프리셋 타일 → `+` 저장 →
  전체 앱 서랍 → 설정 → `‹` 숨기기. 숨기면 화면 왼쪽 가장자리의 얇은 선을 눌러 다시 꺼냅니다.
- **상단 HUD(4.13)**: 화면 정중앙에 BMW 마크, 그 왼쪽에 Orbitron 시계(`PM 7:32`). 마크는 모든 화면에서 항상,
  시계는 메뉴가 열려 있는 동안과 부팅 인트로에서만 숨습니다. 둘 다 터치를 받지 않아 아래 창·독·목록이 그대로 동작합니다.
- **창 하단 얇은 핸들(18dp 오버레이)**: 앱 화면을 가리지 않는 투명 오버레이. 4초 뒤 흐려지고,
  탭하거나 약 0.8초 길게 누르면 그 창의 메뉴(앱 변경·선택 · 전체화면 · 앱 빼기 · 화면 배율)가 창 안에서 열립니다,
  전체화면에서는 우상단 `복귀` 칩이나 핸들 다시 길게 눌러 2분할로 돌아옵니다.
- **중앙 디바이더**: 평소에는 1px 선. 좌우로 끌면 5:5 ~ 2:8 (20~80%) 자유 조절,
  탭하면 `5:5 6:4 7:3 8:2 / 4:6 3:7 2:8 / 좌우 바꾸기` 팝업.

## 기능

- **빈 슬롯에서 시작**: 처음 설치하면 앱을 자동 실행하지 않고 양쪽 창에 `+ 앱 추가`가 뜹니다.
  (설정에서 '마지막 분할 상태 기억'이 켜져 있고 저장된 조합이 있을 때만 복원합니다.)
- **프리셋**: 지금 두 앱 + 비율을 독의 `+`로 저장. 타일을 탭하면 그 조합으로 전환,
  길게 누르면 실행/이름 변경/좌우 앱 변경/순서 이동/삭제. 최대 12개.
  설정의 `BMW 추천 6종 프리셋 불러오기` 버튼으로 네이버지도·티맵 × FLO·QQ MUSIC·ReVanced를
  한 번에 넣을 수 있습니다.
- **전체 앱 서랍**: 자주 쓰는 앱 고정(상단 섹션), 앱 숨기기/복원, 탭=전체화면 실행,
  길게 누르면 좌/우 창에서 열기.
- **두 가지 실행 엔진**
  1. `가상 디스플레이` — 런처 안에 두 앱을 직접 렌더링. 비율·창별 배율이 즉시 반영됩니다.
  2. `시스템 분할/자유 창` — `ActivityOptions.setLaunchBounds`로 실제 앱 창을 배치합니다.
- **창별 앱 화면 배율(120~360 dpi, 기본 200)**: 창 아래 핸들 메뉴나 설정에서 왼쪽·오른쪽 창의 앱 UI 배율을 따로 맞춥니다.
  가상 디스플레이 전용이며, 시스템 자유창에서 배율을 바꾸면 안내와 함께 가상 디스플레이로 전환해 적용합니다.
- **런처 화면 크기(65~130%)**: 설정·앱 선택기·앱 서랍의 글자와 아이콘 크기를 한 번에 조절합니다.
- **음악 앱 자동 재생**: 설정에서 음악 앱을 지정하고 켜 두면, 그 앱을 창·프리셋·부팅 복원으로 열 때
  설정한 딜레이(기본 3초) 뒤 미디어 PLAY 키를 보내 재생을 시작합니다. 데이터 연결된 뒤에 재생을 켜 두면
  통신이 붙을 때까지 최대 25초 기다리고, 그래도 조용하면 2초 간격으로 3번 더 시도합니다.
- **빈 창은 `+ 앱 추가` 하나**: "터치하면 다시 엽니다" 같은 안내 문구 없이 + 버튼만 보이고, 누르면 창 안에서 앱 목록이 열립니다.
- **창 안에서 열리는 메뉴**: 창 아래 핸들이나 `+ 앱 추가`를 누르면 앱 목록·메뉴가 **그 창 안에서만** 열립니다(별도 다이얼로그 창이 아니라).
  왼쪽 창 메뉴는 왼쪽 창 밖으로 나가지 않으므로, 오른쪽 창 메뉴가 옆의 자유창 앱에 가려지지 않습니다.
- **시작/복원**: 부팅 시 자동 실행(`RECEIVE_BOOT_COMPLETED`), 마지막 좌/우 앱·비율·배율 복원.
  모든 설정은 `SharedPreferences.commit()`으로 즉시 기록해 시동이 급히 꺼져도 유지됩니다.
- **부팅 로고(선택)**: 직접 고른 동영상·사진을 시작 화면으로 씁니다. 지정하지 않으면 로고 없이 바로 시작합니다.
  영상은 원본 비율을 유지한 채 화면 가운데에 맞춰 재생하고, 남는 좌우는 올블랙이며, 위에 안내 문구를 띄우지 않습니다(터치하면 스킵).
  `TextureView`로 재생하며 2560×720에서도 비율이 틀어지지 않고, 끝나면 자동으로 분할 화면으로 넘어갑니다.

## 2.1에서 고친 것 (2026-11-24 저녁)

- **창 안에서만 열리는 메뉴**: `AppPickerDialog`/`PaneSheet`를 Dialog 창에서 각 창(`leftPane`/`rightPane`) 내부 오버레이로 교체.
  Dialog는 별도 창이라 자유창 앱(네이버지도)에 가려졌고, 화면 가운데에 걸쳐 떴습니다. 지금은 누른 창 안에서만 뜨고,
  2:8 좁은 창에서는 한 줄 버튼·작은 글자·패키지명 숨김으로 자동 전환됩니다.
- **양쪽 창이 함께 리사이즈**: 시스템 자유창에서 두 앱의 bounds를 같은 프레임에 보내면 하나만 적용되던 문제를 stagger(240ms)+재적용(repair)으로 고쳤습니다.
  가상 디스플레이는 좌/우 display를 같은 패스에서 `setSurface`(표면이 바뀐 경우)+`resize` 하고 220ms 뒤 한 번 더 확인합니다.
- **설정/앱 서랍을 다녀와도 앱 유지**: `onResume`에서 활성 엔진의 `resume()`으로 두 앱(또는 전체화면 앱)을 현재 bounds 그대로 다시 전면에 올립니다.
- **화면 튐 제거**: 동일 bounds는 한 번만 적용하고, 런처 내 화면 전환은 `overridePendingTransition(0,0)`·`FLAG_ACTIVITY_NO_ANIMATION`으로 애니메이션을 없앴습니다.

## 2.0에서 고친 리사이즈 버그

> 증상: 분할바를 움직이면 선만 움직이고 앱은 그대로이거나, 한 번 줄어든 창이 다시 커지지 않음.

- **가상 디스플레이**: 비율이 바뀔 때마다 `VirtualDisplay`를 release/recreate하던 코드를 없앴습니다.
  이제 `SurfaceHolder.setFixedSize(w,h)` → `VirtualDisplay.resize(w,h,dpi)` 순서로 크기를 맞추고,
  같은 display id로 `FLAG_ACTIVITY_REORDER_TO_FRONT` 재호출해 앱이 새 창 크기로 다시 배치되게 합니다.
  4초 주기 워치독이 실제 뷰 크기와 display 크기를 비교해 놓친 콜백도 스스로 고칩니다.
- **일시정지 복귀**: `surfaceDestroyed`에서 display를 release하지 않고 `display.surface = null`만 한 뒤,
  돌아오면 `surfaceCreated`에서 새 surface를 다시 붙이고 resize + 재실행합니다.
  (예전에는 런처를 나갔다 오면 창이 비었습니다.)
- **레이아웃**: `layout_weight` 대신 비율을 직접 계산하는 `SplitLayout`으로 바꿔, 줄였다 늘려도
  두 창이 항상 새 폭으로 다시 measure/layout됩니다. 모든 레이아웃 변경은
  `OnLayoutChangeListener` → `engine.applyBounds(측정된 사각형)`로 엔진에 전달됩니다.
- **시스템 분할**: 비율 변경 시 실행 중인 앱을 새 `Rect`로 `setLaunchBounds` + `REORDER_TO_FRONT`
  재호출해 실제 창 크기를 따라오게 했습니다.

## 빌드

로컬: JDK 17 + Android SDK 34 + Gradle 8.7

```
gradle assembleDebug     # 두 APK(standard, systemuid) 모두 빌드
gradle lintDebug         # 두 debug 변형 lint (오류 0건)

gradle assembleStandardDebug    # 표준 APK만
gradle assembleSystemuidDebug   # SystemUID APK만
```

산출물:
- `app/build/outputs/apk/standard/debug/app-standard-debug.apk`
- `app/build/outputs/apk/systemuid/debug/app-systemuid-debug.apk`

배포용 파일명은 뒤에 버전을 붙입니다(v4.10부터): `BMW-MN-Launcher_v4.10.apk`,
`BMW-MN-Launcher-SystemUID_v4.10.apk`.

GitHub Actions로 뽑을 때는 저장소 루트의 `GITHUB_ACTIONS_BUILD.yml` 내용을
`.github/workflows/build.yml`로 복사해 Actions에서 실행하면 됩니다.

## 첫 실행 설정

1. 설정(⚙) → **기본 런처로 설정**에서 이 앱을 홈으로 지정합니다.
2. 설정(⚙) → **부팅 시 자동 실행**을 켜 둡니다(홈 지정 시에는 시스템이 직접 띄웁니다).
3. 분할 방식 선택
   - `가상 디스플레이`: 그대로 사용. 펌웨어가 막으면 안내 후 시스템 분할로 자동 전환됩니다.
   - `시스템 분할`: **접근성 서비스**를 켜고, 개발자 옵션의 `자유 형식 창`(freeform)을 켭니다.
4. 독이 비어 있으면 설정에서 **BMW 추천 6종 프리셋 불러오기**를 누르거나,
   창의 `+ 앱 추가`로 앱을 넣고 독의 `+`로 저장합니다.

## 알려진 제약

- 가상 디스플레이 모드는 기기 펌웨어가 서드파티 앱의 가상 화면 실행을 허용해야 합니다.
  막혀 있으면 안내 후 시스템 분할로 바뀌며, 이때는 앱 자체 배율은 바꿀 수 없습니다.
- 시스템 분할 모드에서 다른 앱의 창 크기를 바꾸려면 그 앱을 다시 앞으로 불러야 합니다
  (안드로이드가 일반 앱의 창 이동을 막기 때문). 비율을 크게 바꾼 뒤 앱이 옛 크기로 보이면
  해당 창 핸들을 한 번 눌러 다시 열면 새 크기로 배치됩니다.
- YouTube ReVanced는 패키지명에 `revanced`가 들어간 앱을 자동으로 찾습니다.
