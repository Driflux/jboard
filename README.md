# jboard

백엔드·인프라·미들웨어 개발자를 위한 기술 글 수집·검색 서비스입니다.

국내외 기업 기술블로그, 릴리스 노트, 장애 회고, 개발 관련 AI 뉴스를 RSS로 모아 카테고리·태그·한글 검색으로 보여 줍니다.

- 스택: Java 25, Spring Boot, Thymeleaf, MySQL 8.4, Docker Compose
- 브랜치: `dev`(기본, 개발) → `main`(배포)

## 관리자 계정

관리자는 한 명이고 계정은 환경변수로 받습니다. 둘 중 하나라도 없거나 해시가 BCrypt 형식이 아니면 앱이 시작하지 않습니다.

- `JBOARD_ADMIN_USERNAME`: 아이디
- `JBOARD_ADMIN_PASSWORD_HASH`: 비밀번호의 BCrypt 해시. `htpasswd -nBC 12 "" | tr -d ':\n'`을 실행하고 비밀번호를 입력해 만듭니다(비밀번호를 명령행 인자로 넘기면 셸 기록에 남습니다)

해시에는 `$`가 들어 있어 `.env`에서는 작은따옴표로 감쌉니다.
