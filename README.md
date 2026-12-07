# AIDLINK

## 로컬 실행

Git과 Docker Compose v2 이상이 필요합니다. Windows와 macOS에서는 Docker Desktop을 켠 뒤 터미널에서 `docker compose version`으로 확인합니다. Java, Node.js, PostgreSQL은 컨테이너에서 실행됩니다. 앱 실행과 로컬 계정 확인에는 AWS 계정이나 외부 API 키가 필요하지 않습니다. 새 로컬 DB에서 실제 정책을 검색하려면 아래 정부24 수집을 설정합니다.

### 1. 코드와 환경 파일 준비

```bash
git clone https://github.com/sunmin-hwang/aidlink.git
cd aidlink
```

저장소 루트에서 `.env.example`을 `.env`로 복사합니다. 이미 `.env`가 있다면 이 단계는 건너뜁니다.

```powershell
# Windows PowerShell
Copy-Item .env.example .env
```

```bash
# macOS, Linux, WSL
cp .env.example .env
```

로그인과 프로필 저장을 확인하려면 처음 실행하기 전에 `.env`의 아래 세 항목을 수정합니다. 이메일과 비밀번호는 이 로컬 테스트 전용으로 정하고, 비밀번호는 12자 이상으로 입력합니다.

```dotenv
AIDLINK_BOOTSTRAP_ADMIN_ENABLED=true
AIDLINK_BOOTSTRAP_ADMIN_EMAIL=reviewer@example.test
AIDLINK_BOOTSTRAP_ADMIN_PASSWORD='replace-with-a-local-password'
```

#### 실제 정책 수집과 이메일 발송 설정

로컬에서도 PostgreSQL을 사용하는 같은 백엔드에서 정부24 자동 수집, 이메일 인증 가입, 주간 브리핑 생성, PDF 다운로드와 예약 메일 발송을 실행할 수 있습니다. 앱은 `http://localhost:3000`에서 열고 데이터는 로컬 PostgreSQL에 저장합니다. 새 로컬 DB의 계정, 저장 프로필, 브리핑 권한은 로컬에서 설정합니다.

1. 줄바꿈 형식의 `external-services.env`를 편집기로 열고, 그 안의 `이름=값`을 저장소 루트 `.env`의 같은 이름에 덮어씁니다. `.env.example`에서 복사한 나머지 항목은 유지합니다. `AIDLINK_GOV24_SERVICE_KEY`에는 전달받은 정부24 Decoding 키, `AIDLINK_SMTP_PASSWORD`에는 전달받은 Resend 발송용 API 키를 그대로 넣습니다. 전달 파일의 SMTP 설정과 Resend에서 인증된 발신 주소도 함께 반영합니다. 실제 키는 `.env`에만 저장합니다.
2. 아래 값으로 로컬 실행과 수신 범위를 설정합니다. `reviewer@example.com`은 실제로 받을 수 있는 테스트 주소로 바꿉니다. 가입 인증 메일과 브리핑 메일을 모두 확인하려면 양쪽 허용 목록에 같은 주소를 넣습니다. 여러 주소는 쉼표로 구분합니다.

   ```dotenv
   AIDLINK_SECURE_COOKIE=false
   AIDLINK_ACCOUNT_PUBLIC_BASE_URL=http://localhost:3000
   AIDLINK_GOV24_SCHEDULING_ENABLED=true
   AIDLINK_GOV24_DAILY_TIME=03:00
   AIDLINK_REGISTRATION_ENABLED=true
   AIDLINK_ACCOUNT_MAIL_ENABLED=true
   AIDLINK_ACCOUNT_MAIL_ALLOWED_RECIPIENTS=reviewer@example.com
   AIDLINK_BRIEFING_SCHEDULING_ENABLED=true
   AIDLINK_BRIEFING_MAIL_ENABLED=true
   AIDLINK_BRIEFING_MAIL_SCHEDULING_ENABLED=true
   AIDLINK_BRIEFING_MAIL_ALLOWED_RECIPIENTS=reviewer@example.com
   AIDLINK_MAIL_ALLOW_ANY_RECIPIENT=false
   ```

3. `.env`에 `AIDLINK_SMTP_HOST=smtp.resend.com`, `AIDLINK_SMTP_PORT=587`, `AIDLINK_SMTP_USERNAME=resend`, `AIDLINK_SMTP_AUTH=true`, `AIDLINK_SMTP_STARTTLS=true`가 있는지 확인합니다. `AIDLINK_ACCOUNT_MAIL_FROM`과 `AIDLINK_BRIEFING_MAIL_FROM`에는 전달받은 인증 발신 주소를 유지합니다. 반복 브리핑 권한도 확인할 경우 위의 초기 관리자 계정을 만들고, 브리핑에 사용할 수신 계정은 아래 검증 단계에서 따로 가입합니다.

### 2. 빌드 및 실행

```bash
docker compose up -d --build backend frontend
docker compose ps
```

PostgreSQL과 Tempo도 함께 시작됩니다. 운영 환경과 같이 요청 제한과 작업 잠금은 백엔드 메모리에서 처리합니다. 이전 구성으로 시작한 `aidlink-redis` 컨테이너가 남아 있다면 `docker stop aidlink-redis`로 중지할 수 있습니다. 첫 실행에서는 이미지 다운로드, 앱 빌드, 데이터베이스 초기화에 시간이 걸릴 수 있습니다. 브라우저에서 [백엔드 준비 상태](http://localhost:8080/actuator/health/readiness)가 `{"status":"UP"}`이면 [AIDLINK](http://localhost:3000)에 접속합니다. 준비 상태가 계속 열리지 않거나 포트 충돌이 발생하면 아래 명령으로 서비스 상태와 로그를 확인합니다.

```bash
docker compose ps -a
docker compose logs --tail=100 backend frontend postgres tempo
```

이미 로컬 앱을 실행 중이라면 `.env` 변경 후 `docker compose up -d --force-recreate backend`로 백엔드를 재생성합니다.

### 3. 기능 확인 및 종료

1. [정책 목록](http://localhost:3000/policies)을 엽니다. 새 DB의 초기 샘플은 보관 상태입니다. 아래 실제 수집이 완료되면 `청년`을 검색하고 결과를 선택해 상세 화면을 확인합니다.
2. 초기 계정을 설정했다면 [로그인](http://localhost:3000/auth)에서 위 이메일과 비밀번호를 입력합니다. **내 프로필**에서 테스트 정보를 저장하고 새로고침해 저장 결과를 확인합니다.
3. 초기 계정 생성이 끝나면 `.env`에서 `AIDLINK_BOOTSTRAP_ADMIN_ENABLED=false`로 바꾸고 `AIDLINK_BOOTSTRAP_ADMIN_PASSWORD=`로 비운 뒤 `docker compose up -d backend`를 실행합니다. 생성한 계정은 계속 사용할 수 있습니다.

#### 실제 정부24 수집과 Resend 수신 확인

1. [정부24 수집 상태](http://localhost:8080/api/v1/collections/gov24/status)에서 오늘 한국 날짜의 `collectionDate`, `enabled: true`, `status: COMPLETED`와 `readCount`를 확인합니다. 한국시간 03:00 이후 그날 성공 이력이 없으면 백엔드가 자동 수집합니다. `NOT_DUE`이면 예정 시각 이후 확인하고, `PENDING` 또는 `STARTED`이면 완료 후 다시 조회합니다. 실패하면 `docker compose logs --tail=100 backend`에서 수집 오류를 확인합니다. 수집 완료 후 [정책 목록](http://localhost:3000/policies)에서 실제 정책을 검색합니다.
2. [가입 화면](http://localhost:3000/auth)에서 허용 목록에 넣은 주소로 인증 메일을 요청하고, 받은 코드로 가입합니다. 로그인한 뒤 **내 프로필**을 저장합니다. 계정 인증 메일과 브리핑 메일은 각각 발송 설정과 수신 허용 목록을 사용합니다.
3. 반복 브리핑은 [브리핑 권한 설정](#11-브리핑-권한과-예약-발송-확인)의 관리자 요청을 사용합니다. 로컬에서는 `docker compose exec postgres psql -U aidlink -d aidlink`로 PostgreSQL에 접속해 해당 절의 사용자 ID 조회 SQL을 실행합니다. `.env`에서 `POSTGRES_USER`나 `POSTGRES_DB`를 바꿨다면 명령에도 같은 값을 사용합니다. 무료 1회 체험에는 반복 권한이 필요하지 않습니다.
4. 수신 계정으로 [정책 브리핑](http://localhost:3000/briefings)을 열어 한국시간 기준 요일과 시간을 지정하고 **이메일로도 받기**에 동의해 저장합니다. 화면에 표시된 다음 예약 시각까지 백엔드를 켜 둡니다. 예약이 실행되면 웹 보고서와 PDF 다운로드를 열어 보고, 발송 이력과 실제 수신함에서 첨부 PDF를 확인합니다.

확인이 끝나면 `docker compose stop`으로 컨테이너를 중지합니다. 같은 명령으로 다시 빌드·실행하면 기존 로컬 데이터베이스를 사용할 수 있습니다.

## AWS 배포 안내서

AIDLINK는 공공지원 정책을 검색하고 사용자 프로필과 정책 조건을 비교하는 서비스입니다. 이 문서는 **AWS EC2에 Docker 컨테이너를 배포하고 RDS PostgreSQL을 연결하는 과정**을 설명합니다. 명령어의 `YOUR_...`는 실제 값으로 바꿉니다.

현재 운영 주소는 **https://aidlink.duckdns.org** 입니다. 아래 절차로 별도 서비스를 만들 때는 본인 도메인과 새 DB를 사용합니다. 기존 운영 인프라의 Terraform 상태와 DB 접속 정보를 새 배포에 복사하지 않습니다.

작성 기준: 2026-12-04. 실제 배포 파일은 `infra/aws/terraform/`, `docker-compose.aws-lean.yml`, `.github/workflows/deploy-aws.yml`입니다. 현재 구성은 AWS 크레딧을 사용할 수 있지만 **항상 무료인 구성은 아닙니다.**

배포 순서: **EC2·RDS 준비 → `.env.aws` 작성 → 도메인 연결 → GitHub 배포 runner 등록 → ARM64 이미지 빌드·컨테이너 실행 → HTTPS 기능 확인**.

## 배포 설정 파일

직접 작성하는 **서버 환경변수는 `.env.aws` 하나**이며 앱·메일·모니터링 설정을 함께 관리합니다. [통합 예시](.env.aws.example)를 복사해 사용합니다. 로컬 개발용 `.env`나 `frontend/.env`를 추가로 준비할 필요는 없습니다.

| 준비할 파일/설정 | 위치와 작성 주체 |
| --- | --- |
| `.env.aws` | 서버 `/opt/aidlink/`. 새 RDS·도메인·선택 기능 값을 입력 |
| `production.tfvars` | 인프라를 새로 만들 때만 사용. [예시](infra/aws/terraform/terraform.tfvars.example)를 복사해 본인 계정·SSH·DB 설정 입력 |
| `backend.hcl` | 인프라를 새로 만들 때만 사용. 아래 4절에 따라 본인 Terraform 상태용 S3 지정 |
| GitHub 설정 | Fork의 `AWS_DEPLOY_ENABLED` 변수·`production` 환경·배포 runner 설정 |
| `.env.images`, `.env.monitoring-targets` | 배포 스크립트가 자동 생성. 직접 작성할 필요 없음 |

인프라 준비는 이 README와 `terraform.tfvars.example`을 참고합니다. `YOUR_...` 항목은 실제 AWS 계정·도메인·DB 값으로 바꿉니다. API/메일 자격 증명은 새 배포 환경에 맞게 준비하고, 기존 운영 DB 비밀번호·AWS 로그인 자격 증명·SSH 개인키를 재사용하지 않습니다. `.env.aws` 실제 값은 Git에 올리지 않습니다.

이 안내는 새 AWS 서버를 만드는 경로입니다. 이미 준비된 서버를 쓰는 경우에는 ARM64 Linux·Docker/Compose·PostgreSQL17·HTTPS 도메인 조건을 확인한 뒤 인프라 생성 절차를 건너뛸 수 있습니다. 현재 실행 이미지는 ARM64 전용입니다.

### 환경변수 입력 범위

| 확인할 기능 | `.env.aws`에 입력할 항목 |
| --- | --- |
| 기본 실행 | `AIDLINK_DOMAIN`, `AIDLINK_DB_URL`, `AIDLINK_DB_USERNAME`, `AIDLINK_DB_PASSWORD` |
| 최초 로그인 계정 | `AIDLINK_BOOTSTRAP_ADMIN_ENABLED/EMAIL/PASSWORD` — 새 DB에서 1회만 사용 |
| 실제 정책 수집 | `AIDLINK_GOV24_SERVICE_KEY`, `AIDLINK_GOV24_SCHEDULING_ENABLED` |
| 원문 링크 점검 | `AIDLINK_LINK_CHECK_SCHEDULING_ENABLED` 및 필요 시 `CRON`, `BATCH_SIZE` |
| 가입·재설정·이메일 변경 메일 | `AIDLINK_SMTP_*`, `AIDLINK_ACCOUNT_MAIL_*`, `AIDLINK_MAIL_*`; 가입을 열 때 `AIDLINK_REGISTRATION_ENABLED=true` |
| 브리핑 메일 | 공통 SMTP와 `AIDLINK_BRIEFING_MAIL_*`; 웹/PDF와 실제 메일 발송은 구분 |
| 모니터링 | `AIDLINK_MONITORING_ENABLED=true`, `GRAFANA_ADMIN_PASSWORD` |

정부24 자동 수집은 기본으로 켜져 있으므로 실행 전에 수집 키를 입력합니다. 외부 메일·링크 점검·모니터링·초기 계정 생성은 기본으로 꺼져 있습니다. 수집 키 없이 샘플 정책만 확인하려면 `AIDLINK_GOV24_SCHEDULING_ENABLED=false`로 설정합니다. 새 DB는 운영 DB의 전체 정책·사용자·구독 권한을 포함하지 않으며, 초기 관리자 생성만으로 브리핑 구독 권한까지 부여되는 것은 아닙니다.

전달받은 정책 수집 키와 SMTP 키는 아래 위치에 입력합니다. 수신자 제한·발신 주소 설정은 아래 메일 절차를 따릅니다. 비밀번호/API 키에 `$`·`#`가 있으면 dotenv의 작은따옴표로 감쌉니다. 예: `AIDLINK_DB_PASSWORD='your-value'`. 환경 파일은 Bash로 `source`하지 않고 Docker Compose의 `--env-file`로 읽습니다.

### API 키와 메일 설정 입력 위치

서버 `/opt/aidlink/.env.aws`에 다음 값을 한 줄씩 작성합니다. 실제 키는 Git에 올리지 않습니다.

| 사용할 값 | `.env.aws`의 입력 항목 |
| --- | --- |
| 정부24 일반 인증키의 Decoding 값 | `AIDLINK_GOV24_SERVICE_KEY` |
| Resend 발송용 API 키 | `AIDLINK_SMTP_PASSWORD` |
| SMTP 접속 설정 | `AIDLINK_SMTP_HOST=smtp.resend.com`, `AIDLINK_SMTP_PORT=587`, `AIDLINK_SMTP_USERNAME=resend`, `AIDLINK_SMTP_AUTH=true`, `AIDLINK_SMTP_STARTTLS=true` |
| 해당 키로 발송 가능한 인증된 발신 주소 | `AIDLINK_ACCOUNT_MAIL_FROM`, `AIDLINK_BRIEFING_MAIL_FROM` |
| 시험 메일을 받을 주소 | `AIDLINK_ACCOUNT_MAIL_ALLOWED_RECIPIENTS`, `AIDLINK_BRIEFING_MAIL_ALLOWED_RECIPIENTS` |

메일을 사용할 때는 `AIDLINK_ACCOUNT_MAIL_ENABLED=true`, `AIDLINK_BRIEFING_MAIL_ENABLED=true`, `AIDLINK_BRIEFING_MAIL_SCHEDULING_ENABLED=true`로 설정하고, 가입도 허용하려면 `AIDLINK_REGISTRATION_ENABLED=true`로 설정합니다. 지정 주소로만 시험할 때는 `AIDLINK_MAIL_ALLOW_ANY_RECIPIENT=false`를 유지합니다. 전체 항목과 기본값은 [.env.aws.example](.env.aws.example), 수신 범위 변경은 아래 메일 설정 절을 참고합니다.

`AIDLINK_DOMAIN`과 `AIDLINK_DB_URL/USERNAME/PASSWORD`는 새 도메인·RDS에 맞게 작성합니다. 초기 관리자 계정·Grafana 암호도 해당 배포에서 정합니다.

## 1. 배포 구조

```text
사용자 브라우저
    │ HTTPS :443
    ▼
DuckDNS 또는 본인 도메인 → EC2 Elastic IP
    │
    └─ EC2 t4g.small · Ubuntu 24.04 · ARM64 · RAM 2GiB
         ├─ Caddy: HTTPS 인증서 발급 및 요청 분배
         ├─ /api/* → Spring Boot · Java 21 · :8080
         └─ 나머지 → Next.js · Node.js 24 · :3000
                         │ 서버 측 API 요청
                         └────────────────→ Spring Boot
                                                │ JDBC + TLS :5432
                                                ▼
                                  RDS PostgreSQL 17 · db.t4g.micro
                                  외부 직접 접속 비활성화

GitHub dev → 검증 → main → CI 성공
    → GitHub ARM runner에서 이미지 병렬 빌드
    → GHCR에 이미지 저장
    → EC2 self-hosted runner에서 이미지 다운로드 및 교체

Terraform 상태 → 별도 비공개 S3 버킷
```

| 구성 | 이 저장소의 기본값 |
| --- | --- |
| 리전 / EC2·RDS 가용 영역 | 서울 `ap-northeast-2` / `ap-northeast-2a` |
| EC2 | `t4g.small`, ARM64, gp3 20GB, swap 2GB |
| DB | RDS PostgreSQL 17, `db.t4g.micro`, Single-AZ, gp3 20GB |
| 네트워크 | 기본 VPC·기본 서브넷 사용, EC2와 RDS는 같은 AZ |
| 외부 공개 포트 | 웹 TCP 80/443, HTTP/3 UDP 443, 관리자 IP에만 SSH 22 |
| DB 접근 | EC2 애플리케이션 보안 그룹에서만 5432 허용 |
| 백업 | RDS 자동 백업 7일, 삭제 보호, 최종 스냅샷 |

RDS는 `publicly_accessible=false`이며 전용 private subnet을 새로 만드는 구성은 아닙니다. 외부에서 DB 5432 포트를 열지 않습니다. 호스트의 앱 점검 포트 18080·13000도 `127.0.0.1`에만 바인딩됩니다.

## 2. 준비물과 비용 확인

- AWS 계정과 서울 리전의 EC2·RDS 생성 권한. 조직 계정이면 SCP에서도 서울 사용이 허용되어야 합니다.
- GitHub 공개 저장소. 이 배포는 GitHub의 `ubuntu-24.04-arm` runner를 사용합니다.
- 도메인 또는 DuckDNS 서브도메인. 기존 `aidlink.duckdns.org` 대신 본인 주소를 준비합니다.
- Git, AWS CLI v2, Terraform 1.10 이상, OpenSSH. S3 잠금 파일을 쓰므로 이 안내에서는 Terraform 1.10 이상을 사용합니다.
- 정부24 실제 데이터 수집 시 공공데이터포털 OpenAPI 인증키.

아래 터미널 예시는 **Bash 기준**입니다. Windows에서는 Ubuntu 등 사용자가 설치한 WSL 배포판의 Bash에서 실행할 수 있습니다. Docker Desktop 내부용 WSL 배포판은 작업 터미널로 사용하지 않습니다. AWS CLI 인증과 SSH 키는 명령을 실행하는 환경 안에서 준비합니다. Docker·Java·Node.js는 로컬에 설치하지 않아도 Actions로 빌드할 수 있습니다.

EC2 실행, EBS, RDS 실행·저장소, 공인 IPv4, S3 등에 비용이 발생할 수 있습니다. 크레딧 잔액·만료일과 서비스별 무료 혜택은 **본인 계정의 Billing에서 확인**합니다. EC2를 정지해도 EBS·Elastic IP·RDS 등 남은 리소스의 비용이 모두 중단되는 것은 아닙니다.

## 3. GitHub 저장소와 SSH 키 준비

1. [sunmin-hwang/aidlink](https://github.com/sunmin-hwang/aidlink)를 본인 계정으로 Fork합니다.
2. Fork 저장소의 Actions 사용을 활성화합니다.
3. 저장소를 내려받습니다.

```bash
git clone https://github.com/YOUR_GITHUB_ID/aidlink.git
cd aidlink
```

Terraform을 실행할 Bash에서 AWS 인증을 준비합니다. 이름 있는 AWS CLI 프로필을 사용하는 경우 프로필 이름을 아래에 넣습니다. IAM Identity Center를 쓴다면 처음 한 번 `aws configure sso --profile aidlink-deploy`로 프로필을 설정하고, 세션이 만료될 때 `aws sso login --profile aidlink-deploy`로 다시 로그인합니다.

```bash
export AWS_PROFILE=aidlink-deploy
export AWS_REGION=ap-northeast-2
aws sts get-caller-identity
```

Terraform의 `aws_account_id`에는 출력의 `Account` 값을 입력합니다. 이름 있는 프로필은 `production.tfvars`의 `aws_profile`에도 같은 이름을 넣습니다. `AWS_PROFILE`을 내보낸 같은 Bash에서 `terraform init`부터 실행해야 S3 백엔드도 그 프로필을 사용합니다. 이미 환경변수 인증이나 AWS 기본 프로필로 접속하는 경우에는 `aws_profile=null`을 사용하고, 위 `AWS_PROFILE` 지정 없이 같은 셸에서 `aws sts get-caller-identity`로 확인합니다. AWS 자격 증명은 앱의 `.env.aws`에 넣지 않습니다.

SSH 키가 없다면 생성합니다. 개인키를 Git에 넣지 않습니다.

```bash
ssh-keygen -t ed25519 -f ~/.ssh/aidlink
```

## 4. Terraform 상태용 S3 준비

Terraform으로 만들 앱 인프라와 별도로, 상태를 저장할 S3 버킷을 먼저 만듭니다. 버킷 이름은 전 세계에서 고유해야 합니다.

1. AWS S3 콘솔에서 서울 리전에 고유한 이름의 버킷을 만듭니다. 예를 들어 `aidlink-tfstate-<고유접미사>`를 사용합니다.
2. **모든 퍼블릭 액세스 차단**을 켜고 유지합니다.
3. 기본 암호화(SSE-S3 등)와 버킷 버전 관리를 활성화합니다.
4. Terraform 실행 주체에 버킷 목록 조회(`s3:ListBucket`), 상태 객체 읽기·쓰기(`s3:GetObject`, `s3:PutObject`), 잠금 객체(`production/terraform.tfstate.tflock`) 읽기·쓰기·삭제 권한을 부여합니다.

`infra/aws/terraform/backend.hcl`을 로컬에서 만들고 아래 내용을 본인 S3 값으로 수정합니다.

```hcl
bucket       = "your-unique-aidlink-tfstate"
key          = "production/terraform.tfstate"
region       = "ap-northeast-2"
encrypt      = true
use_lockfile = true
```

이 버킷은 아래 Terraform이 자동 생성하지 않습니다. 상태에 DB 비밀번호가 포함될 수 있으므로 다운로드·공유 권한도 제한합니다. `backend.hcl`, tfvars, 상태 파일과 plan 파일은 Git에 올리지 않습니다.

## 5. EC2와 RDS 생성

`cp infra/aws/terraform/terraform.tfvars.example infra/aws/terraform/production.tfvars`로 복사한 뒤 본인의 값을 입력합니다. 이 구성은 서울 리전의 기본 VPC를 조회합니다. 지정한 `availability_zone`에 EC2용 기본 서브넷이 있어야 하고, RDS 서브넷 그룹에는 서로 다른 가용 영역의 서브넷이 두 곳 이상 필요합니다. 누락된 기본 VPC나 기본 서브넷은 `terraform plan` 전에 준비합니다.

```hcl
aws_profile       = null
aws_account_id    = "YOUR_12_DIGIT_AWS_ACCOUNT_ID"
region            = "ap-northeast-2"
availability_zone = "ap-northeast-2a"
ssh_allowed_cidr  = "YOUR_PUBLIC_IPV4/32"
ssh_public_key    = "ssh-ed25519 YOUR_PUBLIC_KEY_CONTENT"
db_username       = "aidlink_admin"
db_password       = "YOUR_LONG_RANDOM_DB_PASSWORD"
```

`ssh_public_key`에는 `~/.ssh/aidlink.pub`의 내용 전체를 넣습니다. `ssh_allowed_cidr`에는 유지보수 PC의 실제 외부 IPv4와 `/32`를 넣고, SSH를 `0.0.0.0/0`으로 열지 않습니다. DB 비밀번호는 RDS가 허용하는 문자와 길이로 정합니다.

```bash
cd infra/aws/terraform
terraform init -backend-config=backend.hcl
terraform fmt -check
terraform validate
terraform plan -var-file=production.tfvars -out=production.tfplan
# 계정·리전·생성 리소스·비용을 확인한 뒤 실행
terraform apply production.tfplan
terraform output
cd ../../..
```

출력에서 다음을 기록합니다.

| 출력 | 용도 |
| --- | --- |
| `public_ip` | 도메인의 A 레코드, SSH 접속 |
| `database_endpoint` | EC2에서 DB 연결·백업 |
| `jdbc_url` | 서버 `AIDLINK_DB_URL` |

EC2 user-data가 Docker·Compose·swap과 `/opt/aidlink` 디렉터리를 준비합니다. 처음에는 수 분 걸릴 수 있습니다. EC2 콘솔의 인스턴스 상태 검사를 확인하고 SSH로 접속합니다. 최초 SSH 접속 시 호스트 키 지문을 EC2 콘솔 등 신뢰할 수 있는 경로와 대조합니다.

```bash
ssh -i ~/.ssh/aidlink ubuntu@YOUR_EC2_PUBLIC_IP
sudo cloud-init status --wait
docker version
docker compose version
free -h
```

Docker 소켓 권한 오류가 나면 로그아웃 후 다시 SSH로 접속합니다. 초기화 실패 시 `sudo tail -n 100 /var/log/cloud-init-output.log`를 확인합니다.

## 6. 서버 환경 변수와 도메인 준비

로컬 저장소에서 통합 예시를 복사합니다. 이미 작성한 `.env.aws`가 있다면 아래 설정을 그 파일에 반영합니다.

```bash
cp .env.aws.example .env.aws
chmod 600 .env.aws
```

최소 입력 내용:

```dotenv
AIDLINK_DOMAIN=YOUR_DOMAIN
AIDLINK_DB_URL=jdbc:postgresql://YOUR_RDS_ENDPOINT:5432/aidlink?sslmode=require
AIDLINK_DB_USERNAME=aidlink_admin
AIDLINK_DB_PASSWORD=YOUR_RDS_PASSWORD
AIDLINK_GOV24_SERVICE_KEY=YOUR_GOV24_DECODING_KEY
AIDLINK_GOV24_SCHEDULING_ENABLED=true
```

- `AIDLINK_DOMAIN`은 `https://`나 경로 없이 호스트 이름만 입력합니다.
- DB URL은 Terraform의 `jdbc_url` 출력과 일치시킵니다. 비밀번호는 URL에 넣지 않습니다.
- 정부24 키는 실행 전에 입력합니다. 수집하지 않을 때만 `AIDLINK_GOV24_SCHEDULING_ENABLED=false`로 끕니다.
- 공개 프론트엔드 변수나 GitHub 코드·Actions 로그에 DB 비밀번호와 API 키를 넣지 않습니다.
- 경량 Compose가 JVM, DB 풀, Secure Cookie·동일 출처 API·공개 계정 링크 URL·03:00 수집 시각을 설정합니다. 이 값들을 환경 파일에서 중복 지정하지 않습니다.

### 가입 메일 및 브리핑 수신 범위

실제 메일을 사용할 때는 `.env.aws`의 기존 항목을 아래 값으로 바꿉니다. Resend에서 인증된 도메인의 발신 주소와 그 주소로 발송할 수 있는 API 키를 사용합니다. 처음에는 계정 인증 메일과 브리핑 메일의 수신 주소를 각각 지정합니다. 아래 예에서는 같은 테스트 주소를 두 목록에 넣습니다. 여러 주소는 쉼표로 구분합니다.

```dotenv
AIDLINK_SMTP_HOST=smtp.resend.com
AIDLINK_SMTP_PORT=587
AIDLINK_SMTP_USERNAME=resend
AIDLINK_SMTP_PASSWORD='YOUR_RESEND_API_KEY'
AIDLINK_SMTP_AUTH=true
AIDLINK_SMTP_STARTTLS=true
AIDLINK_MAIL_ALLOW_ANY_RECIPIENT=false
AIDLINK_ACCOUNT_MAIL_FROM=noreply@notify.example.com
AIDLINK_ACCOUNT_MAIL_ALLOWED_RECIPIENTS=reviewer@example.com
AIDLINK_BRIEFING_MAIL_FROM=noreply@notify.example.com
AIDLINK_BRIEFING_MAIL_ALLOWED_RECIPIENTS=reviewer@example.com
AIDLINK_ACCOUNT_MAIL_ENABLED=true
AIDLINK_REGISTRATION_ENABLED=true
AIDLINK_BRIEFING_SCHEDULING_ENABLED=true
AIDLINK_BRIEFING_MAIL_ENABLED=true
AIDLINK_BRIEFING_MAIL_SCHEDULING_ENABLED=true
```

`AIDLINK_MAIL_ALLOW_ANY_RECIPIENT=false`이면 각 허용 목록이 비어 있는 경우 해당 종류의 메일 발송이 차단됩니다. 신규 가입을 열지 않으려면 `AIDLINK_REGISTRATION_ENABLED=false`를 사용합니다. 웹 브리핑과 PDF만 사용할 경우 `AIDLINK_BRIEFING_SCHEDULING_ENABLED=true`를 유지하고 브리핑 메일 관련 두 활성화 값을 `false`로 둡니다. 이후 수신 범위를 확대할 때는 [인증된 발신 도메인 설정](#인증된-발신-도메인으로-수신-대상-확대)을 따릅니다.

### 새 DB의 최초 로그인 계정

새 DB에는 기본 사용자나 공용 비밀번호가 없습니다. 메일 없이 최초 로그인 계정을 만들려면 **본인 새 DB에서만** `.env.aws`에 아래 값을 지정해 최초 배포합니다.

```dotenv
AIDLINK_BOOTSTRAP_ADMIN_ENABLED=true
AIDLINK_BOOTSTRAP_ADMIN_EMAIL=YOUR_TEST_LOGIN_EMAIL
AIDLINK_BOOTSTRAP_ADMIN_PASSWORD='YOUR_UNIQUE_PASSWORD_AT_LEAST_12_CHARACTERS'
```

### 설정 파일 전송 및 DNS 연결

도메인·DB·사용할 외부 서비스·초기 계정 설정을 완료한 `.env.aws`를 EC2에 전송합니다.

```bash
scp -i ~/.ssh/aidlink .env.aws ubuntu@YOUR_EC2_PUBLIC_IP:/opt/aidlink/.env.aws
ssh -i ~/.ssh/aidlink ubuntu@YOUR_EC2_PUBLIC_IP 'chmod 600 /opt/aidlink/.env.aws'
```

DuckDNS 대시보드에서 본인 서브도메인의 IPv4를 Terraform의 `public_ip`로 바꾸고 저장합니다. 별도 DNS 서비스라면 도메인의 A 레코드를 같은 IP로 설정합니다. 사용하지 않는 AAAA 레코드가 다른 서버를 가리키지 않는지도 확인합니다.

```bash
nslookup YOUR_DOMAIN
```

이후 앱을 시작하면 Caddy가 해당 도메인의 인증서를 발급합니다. DNS와 EC2 보안 그룹의 80/443 접근이 정상이어야 합니다. Caddy `/data` 볼륨은 인증서 저장소이므로 재배포 때 삭제하지 않습니다.

## 7. EC2에 GitHub 배포 runner 설치

이미지 빌드는 GitHub 제공 ARM runner가 담당합니다. EC2에는 **배포 전용 self-hosted runner**를 설치합니다.

1. 본인 저장소의 **Settings → Actions → Runners → New self-hosted runner**를 엽니다.
2. 운영체제 **Linux**, 아키텍처 **ARM64**를 선택합니다.
3. 안내된 공식 runner 다운로드·압축 해제 명령을 EC2의 `/home/ubuntu/actions-runner`에서 실행합니다. GitHub가 표시하는 최신 다운로드 주소·체크섬을 사용합니다.
4. `ubuntu` 사용자로 안내된 `./config.sh` 명령을 실행합니다. 저장소 URL은 본인 Fork이며, runner 이름은 예를 들어 `aidlink-seoul`로 정합니다.
5. 추가 label에 **`aidlink-deploy`**를 입력합니다. 기본 `self-hosted`, `Linux`, `ARM64` label도 유지합니다.
6. 일회성 등록 토큰은 GitHub 화면에서 확인해서 사용하고 저장소나 문서에 기록하지 않습니다.
7. runner 디렉터리에서 서비스로 등록합니다.

```bash
sudo ./svc.sh install ubuntu
sudo ./svc.sh start
sudo ./svc.sh status
```

GitHub Runners 목록에서 **Idle / Online** 상태를 확인합니다. runner의 `ubuntu` 사용자가 Docker를 실행하고 `/opt/aidlink`에 파일을 쓸 수 있어야 합니다. PR의 임의 코드를 이 runner에서 실행하는 워크플로를 추가하지 않습니다.

## 8. GitHub Actions 최초 배포

1. 저장소 **Settings → Environments**에서 `production`을 만들고 배포 가능 브랜치를 `main`으로 제한합니다.
2. **Settings → Secrets and variables → Actions → Variables**에 다음 Repository variables를 만듭니다.

| 이름 | 값 |
| --- | --- |
| `AWS_DEPLOY_ENABLED` | `true` |

3. Fork의 Actions 정책에서 저장소에 포함된 GitHub·Docker Actions 실행을 허용합니다. GHCR 로그인·게시에는 워크플로가 권한을 지정한 `GITHUB_TOKEN`을 사용하므로 별도 장기 PAT나 DB 비밀값을 Actions에 등록하지 않습니다.
4. **Actions → Deploy AWS → Run workflow → main**을 선택합니다.
5. `build (backend)`, `build (frontend)`, `deploy`가 모두 성공하는지 확인합니다.

워크플로는 ARM64 이미지를 GHCR에 게시하고, digest로 특정한 이미지를 EC2에 배포합니다. Fork에서도 이미지 주소는 `ghcr.io/본인계정/저장소이름-backend` 및 `-frontend` 형식으로 자동 계산합니다. GHCR 패키지 권한 오류가 나면 패키지와 저장소의 Actions 접근 연결을 확인합니다.

배포 단계는 Compose·Caddyfile·배포 스크립트를 `/opt/aidlink`에 복사하고 다음 파일을 생성·관리합니다.

| 서버 파일 | 역할 |
| --- | --- |
| `.env.aws` | 운영 DB·API 키·도메인. 운영자가 별도로 관리 |
| `.env.images` | 현재 backend/frontend 이미지 참조 |
| `.env.images.previous` | 직전 이미지 참조 |
| `docker-compose.aws-lean.yml` | 실행 서비스와 자원 제한 |
| `infra/aws/deploy.sh` | 교체, 상태 검사, 실패 시 이전 이미지 복구 |

새 DB는 최초 백엔드 실행 때 Flyway가 스키마와 샘플 데이터를 준비합니다. 별도로 테이블을 수동 생성하지 않습니다. 앱을 재배포해도 RDS 데이터는 유지됩니다.

### 선택: 같은 환경 파일로 모니터링 시작

`.env.aws`의 `AIDLINK_MONITORING_ENABLED=true`와 `GRAFANA_ADMIN_PASSWORD`를 설정하면 Actions가 Grafana·Prometheus·Loki·Alloy를 함께 시작합니다. 별도 `.env.monitoring` 파일은 만들지 않습니다. 최초 배포 후 직접 시작할 때는 EC2에서 `bash /opt/aidlink/infra/aws/deploy-monitoring.sh`를 실행합니다. 비밀번호는 Grafana 볼륨을 처음 만들 때 적용되며, 파일 수정만으로 기존 Grafana 계정 암호가 변경되지는 않습니다.

유지보수 PC에서 SSH 터널을 유지하고 `http://localhost:13002`로 접속합니다. Grafana 로그인 이름은 `admin`입니다.

```bash
ssh -i ~/.ssh/aidlink -N -L 13002:127.0.0.1:13002 ubuntu@YOUR_EC2_PUBLIC_IP
```

메트릭은 2일/256MB, Loki 로그는 24시간 보관 설정입니다. 모니터링 포트는 외부 공개하지 않습니다. 앱 컨테이너를 수동 재생성하면 로그 경로도 바뀌므로 이후 `deploy-monitoring.sh`를 다시 실행합니다.

`AIDLINK_MONITORING_ENABLED=false`는 이후 배포에서 모니터링 시작/갱신을 건너뛰며 이미 실행 중인 컨테이너를 중단하지 않습니다. 중단하려면 볼륨을 유지한 채 EC2에서 다음을 실행합니다.

```bash
cd /opt/aidlink
docker compose --env-file .env.aws -f docker-compose.aws-monitoring.yml stop
```

기존 서버는 `.env.aws`에 새 활성화 항목이 없을 때만 과거 `.env.monitoring`을 계속 읽습니다. 통합하려면 기존 Grafana 암호를 `.env.aws`로 옮기고 활성화 값을 명시한 후 스크립트를 실행합니다. 기존 파일 삭제나 운영 설정 변경은 자동으로 수행하지 않습니다.

## 9. 배포 결과 확인

EC2에서 컨테이너와 내부 상태를 점검합니다.

```bash
cd /opt/aidlink
docker compose --env-file .env.aws --env-file .env.images -f docker-compose.aws-lean.yml ps
curl -fsS http://127.0.0.1:18080/actuator/health/readiness
curl -I http://127.0.0.1:13000/auth
docker stats --no-stream
```

readiness 응답은 `{"status":"UP"}`이어야 합니다. 외부에서는 다음을 확인합니다.

```bash
curl -I https://YOUR_DOMAIN/auth
curl -fsS 'https://YOUR_DOMAIN/api/v1/policies/search?page=0&size=5'
```

브라우저에서는 랜딩 페이지, 로그인, 정책 목록, 검색 버튼과 검색 조건 변경, 상세 링크, 프로필 조회·저장, 로그아웃을 실제로 확인합니다. 프로필 저장 검증은 본인의 테스트 계정으로 진행합니다. 운영 계정의 데이터를 시험 삼아 바꾸지 않습니다.

세션·CSRF를 사용하는 변경 요청은 쿠키와 CSRF 토큰이 모두 필요합니다. 로그인 전 `GET /api/v1/auth/csrf`로 발급하고 응답의 `headerName`과 `token`을 사용합니다. 단순 HTTP 200이나 컨테이너 실행 상태만으로 전체 화면 동작 검증을 대체하지 않습니다.

외부의 `/actuator/*`는 Caddy가 의도적으로 404를 반환합니다. 위 내부 loopback 주소로 상태를 검사합니다. `NEXT_PUBLIC_API_BASE_URL`을 별도 외부 백엔드 주소로 바꾸지 않고 동일 도메인의 `/api/*`를 사용합니다.

초기 관리자 생성을 켠 경우 HTTPS `/auth`에서 지정한 계정으로 로그인합니다. 계정 생성과 로그인을 확인한 뒤 EC2의 `/opt/aidlink/.env.aws`에서 `AIDLINK_BOOTSTRAP_ADMIN_ENABLED=false`로 바꾸고 `AIDLINK_BOOTSTRAP_ADMIN_PASSWORD=`를 비웁니다. 이 옵션이 켜져 있으면 기동 때마다 지정한 계정의 비밀번호와 관리자 권한을 다시 설정합니다. 변경 후 backend를 재생성하고 다시 로그인합니다.

```bash
cd /opt/aidlink
docker compose --env-file .env.aws --env-file .env.images -f docker-compose.aws-lean.yml up -d --no-build --force-recreate backend
```

모니터링을 켰다면 컨테이너 로그 경로를 갱신하도록 `bash infra/aws/deploy-monitoring.sh`도 실행합니다.

## 10. 정부24 정책 수집

### 인증키 준비

1. 전달받은 정부24 일반 인증키의 **Decoding 값**을 서버 `.env.aws`의 `AIDLINK_GOV24_SERVICE_KEY`에 넣습니다. 직접 키를 발급하려면 [공공데이터포털의 대한민국 공공서비스 정보 API](https://www.data.go.kr/data/15113968/openapi.do)에서 활용 신청합니다. 이 프로젝트는 `/gov24/v3/serviceList`, `/gov24/v3/serviceDetail`을 사용합니다.
2. `AIDLINK_GOV24_SCHEDULING_ENABLED=true`가 기본값입니다. 유효한 키를 입력하면 아래 일정에 따라 자동 수집합니다. 수집을 멈추려면 `false`로 설정합니다.
3. 이미 실행 중인 서버의 환경 파일을 수정했다면 다음 명령으로 백엔드 컨테이너를 다시 생성합니다. 단순 `restart`만으로 환경 파일 변경이 반영되지는 않습니다.

```bash
cd /opt/aidlink
docker compose --env-file .env.aws --env-file .env.images -f docker-compose.aws-lean.yml up -d --no-build --force-recreate backend
```

### 실행 시각과 최초 수집

백엔드는 **한국시간 `Asia/Seoul` 기준 매일 03:00 이후** 그날 완료된 수집이 있는지 매분 확인합니다. 처음 켠 시각이 03:00 이후이고 그날 성공 이력이 없으면 시작 후 수집합니다. 03:00 이전에 켰다면 해당 시각까지 기다립니다. 서버의 로그 시간이 UTC여도 수집 기준 시간대는 한국시간입니다.

따라서 새 DB의 최초 실제 데이터 수집도 위 설정으로 시작할 수 있습니다. 기존 DB를 이전한 경우 오늘의 `COMPLETED` 이력이 이미 있으면 같은 날 다시 수집하지 않습니다. 상태 API는 읽기 전용이며 강제로 수집하는 API가 아닙니다.

```bash
curl -fsS https://YOUR_DOMAIN/api/v1/collections/gov24/status
```

`enabled=true`, 한국 날짜의 `collectionDate`, `status=COMPLETED`, `executionId`, `readCount`·`writeCount`를 확인합니다. 과거 이력만 보고 새 서버에서 수집했다고 판단하지 말고 실행 ID·시작/종료 시각·서버 로그를 함께 확인합니다.

EC2에서 로그를 확인합니다.

```bash
cd /opt/aidlink
docker compose --env-file .env.aws --env-file .env.images -f docker-compose.aws-lean.yml logs --tail=200 backend
```

RDS에 접속할 수 있는 운영 도구에서는 다음 SQL로 확인할 수 있습니다. DB는 EC2 내부에서 접속하거나 SSH 터널을 사용하며 외부에 공개하지 않습니다.

```sql
SELECT job_execution_id, status, start_time, end_time, exit_code
FROM batch_job_execution
ORDER BY job_execution_id DESC
LIMIT 5;

SELECT COUNT(*) AS government_policy_count
FROM policy
WHERE external_id LIKE 'GOV24:%';
```

### 선택 · 조건 추출 시범 기능

AI Studio에서 무료 등급과 모델을 확인한 뒤 로컬 `.env` 또는 서버 `.env.aws`에 `AIDLINK_GEMINI_API_KEY`를 입력합니다. `AIDLINK_GEMINI_ENABLED=true`이면 관리자 정책 검수 화면에서 후보를 만들 수 있습니다. 사용할 모델은 `AIDLINK_GEMINI_MODEL`로 지정하며 기본값은 `gemini-3.5-flash-lite`입니다. 실제 키는 로그나 Git에 기록하지 않습니다. [Gemini 요금](https://aistudio.google.com/docs/pricing#gemini-3.5-flash-lite) · [프로젝트별 호출 한도](https://aistudio.google.com/docs/rate-limits)

자동 처리를 쓰려면 `AIDLINK_AI_PIPELINE_SCHEDULING_ENABLED=true`와 신규·변경 수집을 시작할 시각을 ISO 8601 형식의 `AIDLINK_GEMINI_AFTER`에 지정합니다. 기본 실행 시각은 한국시간 03:30입니다. 후보는 정부24 출처, 근거 문구, 조건 트리, 불확실성을 보관하며 기존 Rule 검증을 거쳐 검토 대기열로 이동합니다.

`AIDLINK_GEMINI_MAX_CALLS_PER_DAY`의 기본값은 백엔드 프로세스당 최근 24시간 5회입니다. 실패한 호출도 계산하며 1~20 범위에서 설정합니다. 재기동 시 앱 카운터는 초기화되므로 프로젝트의 실제 무료 한도도 확인합니다. 입력과 출력 크기를 제한하며 사용자 프로필이나 메일을 모델에 전송하지 않습니다.

## 11. 브리핑 권한과 예약 발송 확인

1. HTTPS `/auth`에서 브리핑에 사용할 계정을 이메일 인증으로 가입하고 로그인합니다. **내 프로필**에서 정책 선별에 사용할 정보를 저장합니다. 무료 계정은 1회 체험을 사용할 수 있습니다.
2. 매주 생성되는 브리핑을 사용하려면 대상 계정에 반복 브리핑 권한을 부여합니다. EC2에 접속해 대상 계정의 숫자 ID를 조회합니다. `psql`이 없다면 EC2에서 `sudo apt-get install -y postgresql-client`로 설치합니다. 아래 접속 정보에는 `.env.aws`에 지정한 RDS 호스트, DB 이름, DB 사용자를 입력합니다. 비밀번호는 `psql` 프롬프트에서 입력합니다.

   ```bash
   psql -W "host=YOUR_RDS_ENDPOINT port=5432 dbname=aidlink user=aidlink_admin sslmode=require"
   ```

   `psql`에서 예시 이메일을 실제 가입 주소로 바꿔 조회합니다. ID를 확인한 뒤 `\q`로 종료합니다.

   ```sql
   SELECT id FROM app_user WHERE lower(email) = lower('reviewer@example.com');
   ```

3. 초기 관리자 계정으로 배포 사이트에 로그인한 브라우저에서 개발자 도구의 콘솔을 엽니다. 아래 `123`을 조회한 ID로 바꿔 실행합니다. 현재 로그인 세션을 사용하고 요청에 CSRF 토큰을 함께 보냅니다.

   ```javascript
   const userId = 123;
   const csrf = await fetch('/api/v1/auth/csrf', { cache: 'no-store' });
   if (!csrf.ok) throw new Error(`CSRF 요청 실패: ${csrf.status}`);
   const { headerName, token } = await csrf.json();
   const response = await fetch(`/api/v1/admin/briefing-access/${userId}`, {
     method: 'PUT',
     headers: { 'Content-Type': 'application/json', [headerName]: token },
     body: JSON.stringify({ enabled: true }),
   });
   if (!response.ok) throw new Error(`브리핑 권한 설정 실패: ${response.status}`);
   console.log(await response.json());
   ```

   응답에서 `subscribed: true`를 확인합니다. 이 권한은 반복 브리핑 이용을 활성화합니다.

4. 대상 계정으로 로그인해 **정책 브리핑**에서 한국시간 기준 요일과 시간을 저장합니다. 이메일도 받으려면 인증된 수신 주소로 **이메일로도 받기**에 동의합니다. 설정 시간이 지난 뒤 보고서 열람과 PDF 다운로드를 확인하고, 메일을 활성화했다면 발송 이력과 실제 수신함을 함께 확인합니다.

## 12. 수정과 재배포

```text
dev에서 수정·검증 → dev push → main으로 병합
→ main CI 성공 → Deploy AWS → 공개 사이트 동작 확인
```

`dev` push는 CI를 실행하지만 이 AWS 운영 배포를 시작하지 않습니다. main의 CI 성공 후 빌드·배포하며 수동 실행도 main에서만 가능합니다. ARM 빌드는 GitHub에서 병렬 처리하고 Docker 캐시를 재사용하므로 2GiB EC2 안에서 Gradle/npm 빌드를 하지 않습니다.

배포 스크립트는 백엔드 readiness와 프론트 HTTP를 확인하고 실패하면 이전 이미지로 복구를 시도합니다. **이미지 복구는 DB 마이그레이션을 되돌리지 않습니다.** DB 변경 전 백업과 이전 앱과의 호환성을 검토합니다. 백엔드 교체 후 기존 로그인 세션은 만료될 수 있습니다.

### 회원탈퇴·복구와 백업 복원

V26부터 탈퇴 요청 후 168시간 동안만 명시적 복구가 가능합니다. 일반 로그인과 기존 세션은 즉시 차단하고, 취소된 메일 예약은 복구해도 자동 재발송하지 않습니다. 기한이 지난 개인정보는 계정과 함께 정리하되 공용 정책은 보존합니다.

DB 백업은 사용자 결정에 따라 **자동 삭제하지 않고 보존**합니다. 대신 DB와 별개인 `account-erasure-ledger` 볼륨의 `/app/private/account-erasure.jsonl`을 반드시 유지합니다. 로컬 볼륨 이름은 `aidlink-account-erasure-ledger`이며 AWS lean Compose도 별도 영속 볼륨을 사용합니다. 삭제 기록에는 계정ID·원래 생성시각·삭제시각만 저장하고 이메일/프로필/비밀번호는 넣지 않습니다.

백업 복원은 backend를 중지한 상태에서 수행하고 **가장 최신 삭제 기록을 보존한 같은 볼륨**으로 다시 기동합니다. 기동 시 기록과 일치하는 과거 계정/개인 데이터를 재삭제한 뒤 API를 엽니다. 파일이 손상되거나 사용할 수 없으면 API 접근을 차단합니다. DB와 오래된 기록을 함께 되돌리거나 기록 볼륨을 삭제하면 이 보호를 보장할 수 없으므로, 기록이 유실된 복원본을 공개하지 말고 독립 보관한 최신 기록부터 복구합니다. 내려받은 자료·외부 보관 사본까지 자동 삭제하거나 회수하는 기능은 아닙니다.

`docker compose down -v`나 볼륨 정리로 삭제 기록을 지우지 않습니다. 배포 스크립트는 lifecycle 표시가 있는 새 이미지에서 표시 없는 이전 이미지로 자동 롤백하는 것을 차단하고 backend를 중지합니다. V25 이하 앱은 탈퇴 상태/삭제 기록을 강제하지 못하므로, 장애 시에도 호환되는 수정 이미지와 최신 기록으로 복구해야 합니다.

인프라 변경은 앱 push와 별개입니다. Terraform `plan`을 검토하고 필요한 변경만 `apply`합니다. 사용자 정의 AMI가 아니라 최신 Ubuntu AMI를 조회하므로 시간이 지난 뒤 plan에서 EC2 교체가 제안될 수 있습니다. `prevent_destroy`를 무심코 해제하지 않습니다.

## 가입 이메일 인증 개발·Resend 설정

이 절의 루트 `.env`는 개발 로컬용입니다. AWS에서는 같은 메일 변수를 앞서 준비한 `/opt/aidlink/.env.aws`에 작성합니다.

로컬 서비스는 Docker의 `http://localhost:3000` 한 곳에서 로그인·가입 인증·브리핑·PDF를 사용합니다. 브라우저의 `/api` 요청은 프런트가 내부 백엔드로 전달하며 `NEXT_PUBLIC_API_BASE_URL` 기본값은 빈 값입니다. 백엔드는 호스트 loopback8080에서 확인할 수 있고 앱 포트3000/8080은 loopback에만 바인딩합니다. 별도 시험용3004/18084 서버는 필요하지 않습니다.

현재 실행 설정의 기준은 Git 제외 루트 `.env`입니다. 초기 Resend 준비 파일 `.env.resend.local`에 입력한 SMTP 키·허용 주소를 이 파일로 통합한 뒤 사용하며, 준비 파일은 Docker가 자동으로 읽지 않습니다. 실제 자격 증명·수신 주소를 예시 파일이나 Git에 넣지 않습니다. 계정 발송과 브리핑 발송/worker는 별도 게이트이며, 브리핑 이메일은 주소 확인과 해당 일정의 PDF 수신 동의가 있어야 합니다. 구독 웹 브리핑은 요일 하나와 시간 하나(한국시간)를 정해 주 1회 자동 생성하며, 같은 주에 요일을 바꿔도 추가 생성하지 않습니다. 즉시 생성과 날짜 지정 1회 예약은 제공하지 않고, 기존 보고서 열람·PDF 다운로드·예약 메일 취소는 유지합니다.

무료 계정도 선택한 요일·시간에 계정당 1회 체험할 수 있습니다. 정책이 담긴 보고서 생성 성공 시에만 차감하며, 생성 실패·빈 결과·프로필 누락은 차감 없이 일정을 중지합니다. 다시 예약하면 주간 실행 제한을 지키며 재시도합니다. 성공한 체험 보고서와 PDF는 계속 열람할 수 있고, 탈퇴 취소·보고서 삭제로 체험 횟수가 초기화되지 않습니다. 이메일은 검증한 현재 주소에 별도 동의한 경우에만 이번 PDF를 발송하며, 체험 동의가 구독의 반복 수신 동의로 전환되지 않습니다. 기존 구독 보고서는 무료 체험 보고서와 별도로 접근을 제한합니다.

브리핑에는 프로필 판정·조건 검증 상태·마감순 우선순위에 따라 최대 5개 정책을 담습니다. PDF는 첫 장의 상태별 요약과 정책 표, 본문의 정책별 카드·신청 기간·공식 링크·페이지 번호를 제공합니다. 웹 보고서와 같은 저장 스냅샷을 사용하며 민감한 프로필 원문을 출력하지 않습니다. 한글 기본 글꼴 외 CJK 보조 글꼴의 라이선스와 출처는 `backend/src/main/resources/fonts/`에 함께 보관합니다.

자동 생성은 `AIDLINK_BRIEFING_SCHEDULING_ENABLED=true`로 켜며 기본 확인 간격 `AIDLINK_BRIEFING_POLL_MS=10000`입니다. 이메일 전송은 별도 `AIDLINK_BRIEFING_MAIL_ENABLED`와 `AIDLINK_BRIEFING_MAIL_SCHEDULING_ENABLED` 설정이 필요합니다. 일정 조회/저장은 `GET/PUT /api/v1/me/briefing-schedule`이며 저장에는 CSRF가 필요합니다. 기존 계정은 자동으로 일정이나 수신 동의를 등록하지 않습니다. 중지·탈퇴·권한 해제 시 자동 생성을 멈추며 이미 생성된 보고서는 보존합니다. 서버 중단 후에는 지난 회차를 모두 생성하지 않고 최신 예정 회차만 처리합니다.

PostgreSQL 프로필의 신규 가입은 이메일 인증이 필요합니다. `/auth`에서 인증 메일 요청 → 코드 확인 → 비밀번호 입력·가입 순서로 진행합니다. 가입 완료 안내 화면에서 `로그인하러 가기`를 누르면 이메일·비밀번호가 빈 로그인 화면으로 전환되며 자동 로그인하지 않습니다. AWS Compose는 기본적으로 가입을 차단하며, 인증된 발신 도메인과 메일 설정을 준비한 뒤 비공개 `.env.aws`의 `AIDLINK_REGISTRATION_ENABLED=true`로 재개할 수 있습니다. 기존 계정 로그인은 유지됩니다. 메모리 데모에서는 인증 기반 가입을 제공하지 않습니다.

- `POST /api/v1/auth/signup-email/request`: 이메일과 서버가 확인한 요청 IP별 발송 제한. CSRF 필요.
- `POST /api/v1/auth/signup-email/confirm`: `{email, code}`를 확인해 일회용 `verificationToken` 반환. CSRF 필요.
- `POST /api/v1/auth/register`: 기존 email/password와 `verificationToken`으로 계정 생성. 이메일 인증 전에는 계정·비밀번호를 저장하지 않습니다.

메일 인증번호는 앞자리 0을 포함하는 6자리 숫자로15분, 확인 후 가입용 토큰은192비트 무작위 값으로10분 동안 유효합니다. 짧은 인증번호는 BCrypt12 해시로, 가입용 토큰은 SHA-256 해시로 DB에 보관하고 성공 시 소비합니다. 잘못된 코드 5회 후 재발급이 필요합니다. 발송은 주소별 60초 간격·시간당 5회, 요청 IP별 시간당 10회입니다. IP는 원문 대신 해시한 제한 키로 저장합니다. 만료 24시간이 지난 인증 정보와 24시간이 지난 요청 제한 기록은 매시간 정리합니다. 실행이 지연돼도 API는 만료 시각부터 거부합니다. SMTP 실패·결과 불확실 시 해당 코드를 폐기하고 제한은 유지하며 자동 재발송하지 않습니다.

기존 브리핑과 같은 `JavaMailSender`/SMTP 설정을 사용하며, 계정용 발송 허용 설정은 별도입니다. [Resend SMTP](https://resend.com/docs/send-with-smtp)는 `smtp.resend.com:587` + STARTTLS, 사용자 `resend`, 비밀번호에 API 키를 사용합니다. 키는 Git 제외 환경 파일에만 넣습니다.

```dotenv
AIDLINK_ACCOUNT_MAIL_ENABLED=false
AIDLINK_ACCOUNT_MAIL_FROM=onboarding@resend.dev
AIDLINK_ACCOUNT_MAIL_ALLOWED_RECIPIENTS=
AIDLINK_SMTP_HOST=smtp.resend.com
AIDLINK_SMTP_PORT=587
AIDLINK_SMTP_USERNAME=resend
AIDLINK_SMTP_PASSWORD=
AIDLINK_SMTP_AUTH=true
AIDLINK_SMTP_STARTTLS=true
```

Resend 기본 발신 도메인은 가입한 본인 이메일 수신 시험용입니다. 다른 수신자에게 보내기 전 소유 발신 도메인을 인증해야 합니다. 기본 테스트 모드에서는 수신 허용 목록을 설정해야 하며 비어 있으면 모두 차단합니다. 계정 발송 허용과 브리핑 발송·예약 허용은 각각 별도로 켭니다. SMTP 접수는 실제 수신함 도착을 보장하지 않으며 HTTP API idempotency·웹훅 전달 추적을 구현한 것으로 보지 않습니다.

개발 로컬 검증은 기존 Docker의 PostgreSQL과 Mailpit(외부 전송 없음)을 사용합니다. CI의 `AIDLINK_SIGNUP_DB_TEST=true`가 CI PostgreSQL 기반 가입 인증 테스트를 활성화하며, CI의 테스트 SMTP는 localhost:11025, Mailpit 조회는 localhost:18025를 사용합니다. 새 AWS 서버의 외부 메일 시험은 수신 주소와 발송 범위를 확인한 뒤 진행합니다.

Resend SMTP 중복 방지에는 `Resend-Idempotency-Key` 헤더를 보냅니다. 가입 인증은 메일 요청별 무작위 UUID, 브리핑 인증은 목적과 코드별 식별자, PDF는 발송 요청 UUID를 사용합니다. 제공자의 24시간 중복 방지는 서버 DB의 장기 중복 방지·취소·UNKNOWN 상태 처리를 대체하지 않습니다. 외부 Resend의 실제 헤더 처리와 수신 여부는 별도 검증 대상입니다.

### 인증된 발신 도메인으로 수신 대상 확대

기본 `AIDLINK_MAIL_ALLOW_ANY_RECIPIENT=false`에서는 계정/브리핑의 수신 허용 목록을 사용하며 빈 목록은 모두 차단합니다. Resend에서 본인 소유 발신 도메인을 인증한 뒤에만 아래 설정으로 일반 수신자에게 확대할 수 있습니다.

```dotenv
# Example only: replace with a domain whose sending capability is verified in Resend.
AIDLINK_MAIL_ALLOW_ANY_RECIPIENT=true
AIDLINK_MAIL_VERIFIED_SENDER_DOMAIN=notify.example.com
AIDLINK_ACCOUNT_MAIL_FROM=noreply@notify.example.com
AIDLINK_BRIEFING_MAIL_FROM=noreply@notify.example.com
```

발신 주소 도메인이 설정과 정확히 일치해야 합니다. 빈 도메인·다른 발신 도메인·기본 `resend.dev`를 일반 발송 모드로 설정하면 발송을 차단합니다. 이 값은 운영자가 Resend 검증 결과를 확인한 뒤 입력하는 설정이며 앱이 DNS나 Resend 상태를 실시간 조회한다는 뜻은 아닙니다. 수신 대상 확대는 이메일 인증·구독 권한·건별 수신 동의·요청 제한·중복 방지·취소 검사를 생략하지 않습니다. 실제 DNS 값은 Resend가 해당 도메인에 생성한 값을 사용하며 임의 예시 값을 게시하지 않습니다.

## 13. 문제 해결과 운영 종료

| 증상 | 확인할 내용 |
| --- | --- |
| Terraform 계정 가드 오류 | `sts get-caller-identity`와 `aws_account_id`, CLI 프로필 확인 |
| 서울 리전 AccessDenied | IAM 권한과 조직 SCP의 서울 허용 여부 확인 |
| S3 상태·잠금 오류 | 버킷 리전, 실행 프로필, 객체 및 잠금 파일 권한, Terraform 버전 확인 |
| SSH 접속 실패 | EIP, 개인키, 유지보수 PC 공인 IP와 `/32` 규칙 확인 |
| runner가 Offline / 배포가 대기 | EC2 runner 서비스, Linux·ARM64·aidlink-deploy label과 production 환경 제한 확인 |
| GHCR 게시·다운로드 거부 | Actions packages 권한, 패키지 저장소 연결과 해당 실행의 로그 확인 |
| DB 연결 실패 | RDS Available 상태, endpoint·사용자·비밀번호, SG와 JDBC TLS 설정 확인 |
| Flyway 실패 | 최초 DB 오류와 이력 확인. 기존 migration SQL·이력 테이블을 임의 삭제하지 않음 |
| HTTPS 인증서 실패 | DNS A/AAAA, 80/443 접근, Caddy 로그와 발급 제한 확인 |
| API 502 또는 로그인 실패 | backend readiness, 컨테이너 로그, DB 연결과 Secure Cookie·동일 도메인 설정 확인 |
| 프로필 저장·로그아웃 403 | 다시 로그인하고 CSRF 토큰·세션 쿠키 확인 |
| 수집이 DISABLED | 서버 환경 파일의 수집 활성화 값과 컨테이너 재생성 여부 확인 |
| 정부24 401/403 | 활용 승인, 인증키 Decoding 값과 공백 확인 |
| 느린 응답·메모리 부족 | `docker stats`, `free -h`, DB 연결 대기·쿼리와 EC2 CPU Credit 확인 |

운영 종료 시 먼저 DB를 백업합니다. 이 Terraform에는 EC2·RDS `prevent_destroy`와 RDS 삭제 보호가 있으므로 일반 `terraform destroy`로 바로 지워지지 않습니다. 보관할 스냅샷과 상태를 확인한 후 보호 해제와 제거 계획을 검토합니다. 앱 컨테이너를 중지하는 것만으로 AWS 리소스 비용이 종료되지는 않습니다. 남은 EIP·EBS·RDS·스냅샷·S3와 runner 등록도 확인합니다.

## 설정 변경 검증

앱/DB를 시작하지 않고 예시 설정을 해석하고 스크립트의 신규·기존 설정 경로를 검사합니다. Python3·Docker Compose와 Bash가 필요합니다. Bash 검사에서는 Docker/curl을 시험용 명령으로 대체하며, DB나 실행 중인 서비스에 접근하지 않습니다.

```bash
bash infra/aws/tests/deploy-monitoring-test.sh
python3 infra/aws/tests/compose-config-test.py
```

이 검사는 새 AWS 계정에서의 실제 인프라 생성·메일 발송·전체 기능 검증을 대신하지 않습니다.

공식 참고: [AWS 임시 자격 증명 내보내기](https://docs.aws.amazon.com/cli/latest/reference/configure/export-credentials.html), [Terraform S3 상태와 잠금](https://developer.hashicorp.com/terraform/language/backend/s3), [GitHub runner 선택](https://docs.github.com/en/actions/how-tos/write-workflows/choose-where-workflows-run/choose-the-runner-for-a-job), [Docker dotenv 입력 규칙](https://docs.docker.com/compose/how-tos/environment-variables/variable-interpolation/).
