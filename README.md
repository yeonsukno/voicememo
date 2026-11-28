# 음성 메모 (Android)

## APK 만들기
1. Android Studio에서 File > Open → 이 VoiceMemo 폴더 선택 (Gradle 동기화 자동 진행)
2. Build > Build App Bundle(s) / APK(s) > Build APK(s)
3. 결과물: app/build/outputs/apk/debug/app-debug.apk → 휴대폰에 복사해 설치 ("출처를 알 수 없는 앱" 허용 필요)

## 기능
- 텍스트 메모 작성·자동 저장·검색·공유·삭제
- 🎤 받아쓰기: 말하면 글자로 변환되어 본문에 입력(한국어, Google 음성 인식 사용)
- ● 녹음: 메모마다 여러 개 녹음, 화면이 꺼져도 계속 녹음(알림에서 정지), 재생·탐색·삭제
- 📅 일정: 날짜·시간(또는 종일)을 고르면 메모 내용으로 캘린더 앱에 일정 추가 화면이 열림
- 메인 화면 🎙 바로 녹음: 새 메모를 만들고 즉시 녹음 시작
