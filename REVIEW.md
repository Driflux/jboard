# 리뷰 규칙

PR 전 Codex 리뷰와 사람 리뷰가 함께 쓰는 규칙이다. 지적이 규칙에 근거하면 `[R-01]`처럼 ID를 붙인다.

## 규칙

- **R-01** · 수집기 HTTP 요청 · 요청 대상은 http, https만 허용한다. 사설 IP, 루프백, 링크 로컬 주소는 차단하고 리다이렉트마다 다시 검사한다. 응답 크기와 시간에 상한을 둔다 (SSRF 방지)
- **R-02** · `src/main/resources/templates/**` · 피드에서 온 값은 `th:text`로 출력한다. `th:utext`는 쓰지 않는다 (XSS 방지)
- **R-03** · 전체 · 비밀값은 환경변수로만 받고 저장소에 두지 않는다. `.env`, 인증서·키 파일이 PR에 있으면 `risk-gate`가 실패하고 `reviewed` 라벨로도 통과하지 않는다
- **R-04** · `src/main/resources/db/migration/**` · 이미 적용된 마이그레이션은 그대로 두고 새 파일을 추가한다
- **R-05** · 수집기 · 조건부 요청(ETag, If-Modified-Since)과 지수 백오프를 지킨다. 상대 서버를 과도하게 호출하지 않는다
- **R-06** · `Dockerfile`, `compose*.yaml` · arm64를 지원하는 이미지만 쓴다
- **R-07** · 전체 · 코드와 설정 파일은 주석 없이 이름과 구조로 의도를 드러낸다

## 검사

- `./gradlew build`
- `PYTHONPATH=.github/review python3 -m unittest discover -s .github/review/tests`
