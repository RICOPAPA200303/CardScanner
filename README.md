# 명함 스캐너 (안드로이드 앱)

명함을 촬영하면 이름·회사·부서·직책·전화·이메일·주소를 읽어 칸을 채우고,
**‘연락처에 저장’** 한 번으로 휴대폰 연락처 앱에 넣어 주는 앱입니다.

- 기본 인식: 구글 ML Kit 한국어 문자 인식 — 폰 안에서 처리, **무료·인터넷 불필요**
- 선택 인식: 앱 **설정**에 Anthropic(Claude) API 키를 넣으면 Claude가 읽어 더 정확 (사용한 만큼 API 요금)
- 저장: 연락처 앱이 내용이 채워진 채로 열림 → 확인 후 ‘저장’ (권한 요청 없음)
- 지원: 안드로이드 8.0 이상

---

## 방법 1. Android Studio로 APK 만들기 (PC에서 약 30분, 처음 한 번)

1. **Android Studio 설치** — https://developer.android.com/studio 에서 내려받아 기본값으로 설치합니다.
   처음 실행하면 SDK를 자동으로 내려받습니다(10~20분).
2. **프로젝트 열기** — 이 zip을 풀고, Android Studio 첫 화면에서 **Open** → 압축을 푼 `CardScanner` 폴더 선택.
3. **동기화 기다리기** — 아래쪽 진행 표시줄의 “Gradle sync”가 끝날 때까지 기다립니다(처음엔 5~10분).
   - “Upgrade Android Gradle Plugin” 안내가 뜨면 일단 **닫아도** 됩니다(지금 버전으로 빌드됩니다).
   - “JDK” 관련 오류가 나면: File → Settings → Build Tools → Gradle → Gradle JDK를 **jbr-17 또는 jbr-21** 로.
4. **APK 만들기** — 메뉴 **Build → Build App Bundle(s) / APK(s) → Build APK(s)**.
   끝나면 오른쪽 아래 알림의 **locate**를 누르면 `app-debug.apk` 파일이 있는 폴더가 열립니다.
   (위치: `CardScanner/app/build/outputs/apk/debug/app-debug.apk`)
5. **휴대폰에 설치** — APK 파일을 카카오톡 ‘나와의 채팅’, 구글 드라이브, USB 등으로 휴대폰에 옮겨 누릅니다.
   “출처를 알 수 없는 앱” 경고가 나오면 **설정 → 이 출처 허용** 후 설치합니다.

> 휴대폰을 USB로 연결해 바로 설치하려면: 휴대폰 **설정 → 휴대전화 정보 → 소프트웨어 정보 → 빌드번호 7번 누르기**로
> 개발자 옵션을 켜고 **USB 디버깅**을 켠 뒤, Android Studio 위쪽의 ▶(Run) 버튼을 누르면 됩니다.

## 방법 2. GitHub에서 자동으로 APK 만들기 (PC에 아무것도 설치 안 함)

1. GitHub에 새 저장소를 만들고 이 폴더의 파일을 모두 올립니다(숨김 폴더 `.github` 포함).
2. 저장소의 **Actions** 탭 → “Build APK” 가 자동 실행됩니다(약 5~8분).
3. 끝난 실행을 누르고 아래 **Artifacts** 의 `CardScanner-apk` 를 내려받아 압축을 풀면 APK가 있습니다.

---

## 사용법

1. **카메라로 촬영** (또는 앨범에서 선택) → 자동으로 글자를 읽어 칸을 채웁니다.
2. 틀린 글자를 고칩니다.
3. **연락처에 저장** → 연락처 앱에서 저장할 계정(구글 계정 등)을 확인하고 **저장**.

### Claude AI 인식 켜기 (선택)
1. https://console.anthropic.com 에서 가입 → 결제 수단 등록 → **API Keys** 에서 키 생성(`sk-ant-`로 시작).
2. 앱 오른쪽 위 **설정** → 키 붙여넣기 → 저장. 화면의 “인식 방식”이 Claude AI로 바뀝니다.
3. Claude 연결이 실패하면 자동으로 기기 안 인식으로 읽고 이유를 알려 줍니다.
- 키는 이 휴대폰 안에만 저장됩니다. 다른 사람에게 앱을 줄 때는 키를 지우세요.
- 사용 모델: `claude-haiku-5-5` (`ClaudeReader.kt`의 `MODEL` 에서 변경 가능)

---

## 파일 구성

| 파일 | 하는 일 |
|---|---|
| `app/src/main/java/.../MainActivity.kt` | 화면, 촬영·앨범, 인식 실행, 연락처 저장, 설정 |
| `app/src/main/java/.../CardParser.kt` | 기기 안 인식 결과를 이름/회사/전화 등으로 나누는 규칙 |
| `app/src/main/java/.../ClaudeReader.kt` | (선택) Claude API로 명함 읽기 |
| `app/src/main/res/layout/activity_main.xml` | 화면 배치 |
| `app/src/main/res/values/strings.xml` | 화면 문구(한국어) |

기기 안 인식은 명함 디자인에 따라 이름·회사가 바뀌어 들어갈 수 있습니다. 자주 틀리는 형태가 있으면
`CardParser.kt`의 직책 목록(`TITLES`)이나 회사 표시(`COMPANY_MARKS`)에 단어를 추가해 보세요.
