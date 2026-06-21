# 박스 옮기기 (Sokoban) v1.1 — 그래픽·테마·클리어 연출 개선

- 회사: A (Aurora Labs)
- 버전: v1.0 → v1.1 (versionCode 1 → 2, versionName "1.0" → "1.1")
- 작업 범위: 비주얼·테마·연출만. 퍼즐 로직(밀기/되돌리기/레벨 생성)·조작(D패드)은 변경 없음.
- 작성일: 2026-06-21

## 1. 작업 목표 (CEO 지정: 그래픽·테마)
1. 타일 비주얼 개선 (벽/바닥/박스/목표칸/플레이어)
2. 클리어 연출 (목표 안착 반짝임 + 레벨 클리어 파동·체크)
3. 다크 테마 정돈 (일관 팔레트)

## 2. 변경 파일
- app/src/main/java/com/ryu/sokoban/MainActivity.kt — 핵심 비주얼·연출 전면 개선
- app/src/main/java/com/ryu/sokoban/ui/Theme.kt — 게임 화면을 항상 다크 팔레트로 고정
- app/build.gradle.kts — versionCode 2 / versionName "1.1"
- studio.json — version "v1.1", desc 끝에 v1.1 설명 추가
- docs/REPORT-Sokoban-v1.1.md — 본 문서 (신규)

## 3. 핵심 변경 내용

### 3-1. 다크 테마 팔레트 (일관성)
- 공통 색 상수 도입: PAL_BG_TOP/BOT(딥 퍼플 배경 그라데이션), PAL_PANEL/PANEL_SOFT(패널·버튼), PAL_ACCENT(핑크), PAL_ACCENT2(라벤더), PAL_TEXT/TEXT_DIM.
- 배경을 기존 파스텔 → 다크 퍼플 선형 그라데이션으로 교체.
- HUD 카드·D패드·컨트롤 버튼·난이도 버튼·오버레이를 모두 같은 팔레트로 통일.
- Theme.kt는 시스템 다크모드 여부와 무관하게 항상 Dark colorScheme 사용(게임 톤 고정).

### 3-2. 타일 비주얼
- 벽: 단색 → 음영 돌블록(상단 밝음→하단 어두움 그라데이션 + 윗면 하이라이트 라인 + 아래 그림자 라인).
- 바닥: 다크 체커(교차 톤).
- 목표칸: 기존 원 테두리 → 점선 테두리(8개 점 원형 배치) + 반투명 중심 표식.
- 박스(나무상자 느낌): 그라데이션 몸체 + 대각선 나무결 줄무늬 + 윗 모서리 하이라이트 + 두꺼운 나무판 테두리.
- 목표 위 박스(완료 강조): 초록 그라데이션 + 흰 체크 표시로 미완(나무색)과 명확히 구분.
- 플레이어: 단순 원 → 방향 표시 캐릭터(그림자 + 라벤더 그라데이션 바디 + 바라보는 쪽 두 눈 + 노란 방향 삼각형). 이동 방향(faceDir)을 추적해 상/하/좌/우로 회전.

### 3-3. 클리어 연출
- 박스가 목표칸에 새로 안착할 때: 해당 칸 중심에서 별표 반짝임 2개(약 700ms, 페이드아웃).
- 레벨 클리어 오버레이: 캔버스로 3겹 확장 파동 링(시차 확산) + 큰 초록 체크 원 + 기존 텍스트 연출.
- 부드러운 프레임 구동: LaunchedEffect 안에서 withFrameMillis로 clockMs 갱신. 반짝임이 살아있거나 WON 상태일 때만 루프를 돌리고, 끝나면 break로 종료(상시 리컴포지션 방지).

### 3-4. 부가
- 컨트롤 행에 "되돌리기" 버튼 노출(기존 undo() 로직은 이미 존재, UI만 추가). "다시 / 되돌리기 / 새 판" 3분할.

## 4. 컴파일 함정 점검 (지침 항목별)
- withFrameMillis import: androidx.compose.runtime.withFrameMillis 만 사용. compose.ui 경로 없음.
- DisposableEffect/onDispose: 미사용(해당 없음).
- Paint().apply { color = ... } 루프변수 충돌: Paint 객체 미사용. DrawScope 직접 그리기만 사용(해당 없음).
- 문자열 템플릿: 한글이 붙는 보간은 모두 ${변수}한글 형태로 작성(예: ${cleared}판, 이동 ${moves}).

## 5. self-check 결과
- grep "compose.ui.withFrameMillis" → 없음 (통과)
- grep $변수+한글 (.kt) → 없음 (통과)
- import androidx.compose.runtime.withFrameMillis 존재 확인 (통과)
- 괄호 짝(주석·문자열 제외): 코드 기준 () 617/617, {} 135/135, [] 94/94 모두 일치 (통과)
  - (전체 텍스트 기준 paren 6 차이는 한글 주석·문자열 내 괄호 때문. 코드 토큰만 보면 균형.)

## 6. 검증 한계
- 샌드박스 빌드 불가(Android SDK 없음·네트워크 차단) → 구문/짝 점검·정적 스캔으로만 검증.
- Android Studio에서 assembleDebug 실기기/에뮬레이터 확인 필요.
  - 확인 포인트: 다크 배경·점선 목표칸·나무상자/완료 체크·플레이어 방향 회전·안착 반짝임·클리어 파동 정상 표시, 프레임 루프가 클리어/반짝임 종료 후 멈추는지.
