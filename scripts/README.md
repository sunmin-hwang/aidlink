# 정책 원문 배치 점검

기존 정부24 원본 분류 CSV를 입력한다. 실행에는 Python 3.10 이상과 `requests`, `beautifulsoup4`가 필요하다.

```powershell
python -X utf8 scripts/policy_source_batch.py output/gov24-url-audit-20261206/raw-url-inventory.csv output/policy-batch-20261206 --priority-smoke output/release-review-20261206/http-smoke.json --limit 40
```

동일한 출력 경로로 다시 실행하면 관측 파일이 없는 고유 URL부터 이어간다. 정책별로 외부 ID를 보존하며 동일 수집 URL의 응답은 공유한다. 검색 기준 파일에는 외부 ID를 우선 사용한다. 외부 ID가 없으면 유일하게 일치하는 정책명으로 연결한다.

`--repair-format`은 HTML 엔티티가 들어간 쿼리와 스킴 없이 개별 경로나 쿼리가 시작되는 주소를 확인한다. 수집 당시 주소 및 최초 관측을 보존하려면 이 모드는 별도의 출력 디렉터리로 실행한다.

관측은 robots.txt와 사이트별 요청 제한을 적용한다. HTTP 상태, 최종 주소, 본문 해시와 텍스트는 원문 검수에 사용할 자료다. 수집기는 앱과 DB에 쓰지 않는다.

`policy-source-review-20261206.json`에는 정책별 공식 근거 주소, 조건과 절차, 접수기간 검토 메모가 있다. 관리자에 적용하기 전에 외부 ID로 현재 정책을 조회해 수집 시점의 기관·정책과 비교한다. 연결은 기존 관리자 원문 점검·승인 경로로 확인한다. 확정 기간만 관리자 기간 검수를 사용한다. 조건 초안은 검토 필요 상태로 저장한다.

정부24 혜택알리미 상세는 초기 HTML에 정책 본문을 담지 않는다. 로컬 실행 시 `AIDLINK_GOV24_BROWSER_RECEIPTS`에 운영자가 준비한 읽기 전용 JSON 파일을 지정하면 관리자 원문 점검에서 브라우저 관측을 사용할 수 있다. 각 기록에 `externalId`, `url`, `name`, `provider`, `observedAt`, `sha256`, `httpStatus`, `target`, `benefit`, `procedure`, `period`가 필요하다. 파일은 서버 시작 시 읽는다. 최근 24시간의 HTTP 200 관측이 현재 정책과 일치해야 점검이 통과하며, 원문 공개에는 같은 주소에 대한 기존 관리자 승인이 필요하다.
