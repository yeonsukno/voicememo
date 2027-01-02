# 실시간 통역 자막

유튜브 등 다른 앱에서 나는 외국어 소리를 받아 한국어 자막(과 음성)으로 보여주는 안드로이드 앱. Android 10 이상.

- 소리 받기: AudioPlaybackCapture (화면 공유 동의 필요, 화면은 저장하지 않음)
- 선택: 구글 Gemini Live Translate (본인 API 키를 앱에 입력, 소리가 구글로 전송됨)
- 기본 음성 인식: Vosk, 번역: ML Kit. 둘 다 폰 안에서 처리하며 API 키와 요금이 없음
