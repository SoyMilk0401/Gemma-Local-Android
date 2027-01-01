# Gemma Local Android

Android 기기에서 Gemma 4 E2B와 E4B를 실행하고 웹 채팅과 OpenAI 호환 API를 제공하는 개인용 앱입니다. Java 화면과 포그라운드 서비스가 JNI를 통해 LiteRT-LM GPU 엔진을 호출합니다. 실행 시 Termux, ADB, Shizuku가 필요 없습니다.

## 사용법

1. ARM64 Android 기기에 APK를 설치하고 **모델 관리 → Hugging Face**에서 원하는 모델을 다운로드합니다. 기기에 저장된 동일 파일을 직접 가져올 수도 있습니다.
2. 컨텍스트와 MTP를 선택하고 **서버 시작**을 누릅니다. 기본 설정은 24,000토큰과 MTP 켜짐입니다. 메모리가 부족하면 16,384로 낮춰 보세요.
3. **웹 채팅 열기** 또는 http://127.0.0.1:8080/ 에서 대화합니다. 종료 시 앱의 **서버 중지**를 누릅니다.

**보안 주의** — 같은 Wi-Fi 접속이 기본으로 켜져 있습니다. 서버는 인증과 암호화가 없는 HTTP를 사용합니다. 신뢰하지 않는 네트워크에서는 시작 전에 공유를 끄세요. 도구 호출의 검증과 실행은 클라이언트가 담당합니다.

## 인터페이스

- GET /health, GET /v1/models, POST /v1/chat/completions
- 모델 ID는 local입니다. 기본 출력은 512토큰, 상한은 2,048토큰입니다.
- 일반 채팅은 SSE 스트리밍을 지원합니다. 도구 호출은 완성된 결과를 반환합니다.
- 서버 실행 후 같은 기기에서 `python verify.py`로 일반 응답, 스트리밍, 도구 호출을 확인합니다.

## 모델 및 빌드

### Hugging Face에서 받기

| Android LiteRT-LM 모델 | 파일 크기 | 파일명 |
|---|---:|---|
| [Gemma 4 E2B](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm) | 2.48 GB | gemma-4-E2B-it.litertlm |
| [Gemma 4 E4B](https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm) | 3.49 GB | gemma-4-E4B-it.litertlm |

- 서버 중지 후 모델 관리에서 다운로드합니다. Wi-Fi에 연결해야 하며 별도 인증 토큰은 필요 없습니다. 각 모델 페이지에서 사용 조건을 확인하세요.
- 다운로드는 포그라운드 서비스에서 실행합니다. 일시정지하거나 네트워크가 끊긴 경우 같은 화면에서 **이어받기**를 누릅니다. 임시 파일만 따로 삭제할 수 있습니다.
- Models.java에 명시한 리비전의 크기와 SHA-256을 확인하고 완료된 파일만 등록합니다. 기존 E4B는 유지합니다. 다른 모델을 쓰려면 **이 모델 사용**을 선택한 뒤 서버를 다시 시작합니다.
- 앱의 비공개 저장소에 저장되며 앱 삭제 시 함께 삭제됩니다. 모델, 라이브러리, 빌드 도구와 서명 키는 저장소에 포함하지 않습니다.

### 개발 환경

현재 빌드 스크립트는 Android ARM64 Termux 환경 전용입니다. 일반 Gradle 프로젝트가 아닙니다.

1. clang, Python 3, Android API 35의 android.jar를 준비합니다. android.jar는 sdk/android.jar에 둡니다.
2. env의 D 경로 아래에 Termux OpenJDK 21, aapt, zipalign, d8, apksigner를 준비합니다. 시스템 설치 도구를 사용하려면 env의 D를 해당 PREFIX로 조정합니다.
3. [LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM)의 Android ARM64 C 라이브러리를 lib/arm64-v8a/liblitert-lm.so에 놓고 LITERT_INCLUDE를 engine.h와 conversation.h가 있는 디렉터리로 설정합니다. 검증한 라이브러리 SHA-256은 d2b3a55166ccb14c81ce8042b713abf4f53d471fc6eb7e95fa71a919dda6a11b입니다.
4. 자체 서명 키 local.p12와 비밀번호 파일 signing.pass를 로컬에서만 준비합니다. 기존 설치를 업데이트하려면 원래 키가 필요합니다.
5. `sh build.sh`를 실행하면 서명 검증을 마친 GemmaLocal.apk가 생성됩니다.

Galaxy Z Fold4, Android 16에서 단문 채팅과 MTP 동작을 확인했습니다. 기기별 GPU 지원, 장문 안정성 및 백그라운드 실행 시간은 달라질 수 있습니다.
