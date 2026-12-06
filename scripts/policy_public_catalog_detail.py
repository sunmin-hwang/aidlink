"""Verify policy-specific government details on public welfare platforms."""

import argparse
import csv
import json
import re
import shutil
import time
from collections import Counter
from pathlib import Path
from urllib.parse import parse_qs, urlencode, urlsplit

from policy_gov24_catalog_compare import key
from policy_link_coverage import BENEFIT_PATH
from policy_source_batch import Fetcher, write_json


SOURCES = {"gangnam": "강남구 공개 복지 상세", "incheon": "인천시 보조금24 공개 상세"}
MINISTRY_RENAME_SOURCE = "https://www.mogef.go.kr/nw/enw/nw_enw_s001d.do?bbtSn=712949&mid=mda700"
MAX_IDENTICAL_ERROR_PAGES = 6


def address(external_id, source="gangnam"):
    if not re.fullmatch(r"GOV24:[A-Z0-9]{10,16}", external_id):
        raise ValueError("Expected a Government24 external ID")
    suffix = external_id.removeprefix("GOV24:")
    if source == "incheon":
        return "https://www.incheon.go.kr/icbenefit/ICB020201/view?" + urlencode({"srvcId": suffix})
    query = urlencode({"id": suffix, "mid": "ID03_02", "type": ""})
    return f"https://bokji.gangnam.go.kr/api/web/serviceDetail.do?{query}"


def detail_fields(text, policy):
    lines = [line.strip() for line in text.splitlines() if line.strip()]
    try:
        start = lines.index("인쇄")
        target = lines.index("지원대상", start + 1)
        benefit = lines.index("지원내용", target + 1)
        procedure = lines.index("신청방법", benefit + 1)
        documents = lines.index("구비서류", procedure + 1)
        info = lines.index("서비스 정보", documents + 1)
        period = lines.index("신청기한", info + 1)
        provider = lines.index("소관기관", period + 1)
    except ValueError:
        return {}
    if provider + 1 >= len(lines) or key(lines[provider + 1]) != key(policy["provider"]):
        return {}
    if not any(key(line) == key(policy["name"]) for line in lines[start + 1:target]):
        return {}
    fields = {
        "title": policy["name"], "provider": lines[provider + 1],
        "target": "\n".join(lines[target + 1:benefit]),
        "benefit": "\n".join(lines[benefit + 1:procedure]),
        "procedure": "\n".join(lines[procedure + 1:documents]),
        "period": "\n".join(lines[period + 1:provider]),
    }
    if not all(fields.values()):
        return {}
    if "선정기준" in lines[target + 1:benefit]:
        selection = lines.index("선정기준", target + 1, benefit)
        fields["target"] = "\n".join(lines[target + 1:selection])
        if not fields["target"]:
            return {}
        fields["selection"] = "\n".join(lines[selection + 1:benefit])
    return fields


def official_service_id(value, external_id):
    try:
        url = urlsplit(value)
    except ValueError:
        return False
    identifier = external_id.removeprefix("GOV24:")
    return url.scheme == "https" and (
        (url.hostname == "plus.gov.kr" and url.path.rstrip("/") == BENEFIT_PATH
         and parse_qs(url.query).get("svcId") == [identifier])
        or (url.hostname in {"www.gov.kr", "gov.kr"} and url.path.rstrip("/") == f"/portal/rcvfvrSvc/dtlEx/{identifier}")
    )


def incheon_fields(text, policy):
    lines = [line.strip() for line in text.splitlines() if line.strip()]
    try:
        heading = lines.index("찜")
        period = lines.index("신청기간", heading + 1)
        contact = lines.index("전화문의", period + 1)
        procedure = lines.index("신청방법", contact + 1)
        type_index = lines.index("지원형태", procedure + 1)
        target = lines.index("지원대상", type_index + 1)
        benefit = lines.index("지원내용", target + 1)
        documents = lines.index("제출서류", benefit + 1)
        reference = lines.index("사업안내", documents + 1)
    except ValueError:
        return {}
    if (heading < 2 or key(lines[heading - 2]) != key(policy["provider"])
            or key(lines[heading - 1]) != key(policy["name"])):
        return {}
    references = (line for line in lines[reference + 1:] if line.startswith("https://"))
    if not any(official_service_id(line, policy["external_id"]) for line in references):
        return {}
    fields = {
        "title": lines[heading - 1], "provider": lines[heading - 2],
        "target": "\n".join(lines[target + 1:benefit]), "benefit": "\n".join(lines[benefit + 1:documents]),
        "procedure": "\n".join(lines[procedure + 1:type_index]), "period": "\n".join(lines[period + 1:contact]),
    }
    return fields if all(fields.values()) else {}


def former_ministry_fields(text, policy):
    current = "성평등가족부"
    if any(key(policy.get(field)) != key(current) for field in ("provider", "api_provider", "api_detail_provider")):
        return {}
    if any(key(policy.get(field)) != key(policy["name"]) for field in ("api_title", "api_detail_title")):
        return {}
    fields = detail_fields(text, {**policy, "provider": "여성가족부"})
    if not all(key(fields.get(field)) and key(fields[field]) == key(policy.get(f"api_{field}"))
               for field in ("target", "procedure", "period")):
        return {}
    return fields


def verify(receipt, policy, source="gangnam"):
    url = address(policy["external_id"], source)
    if receipt.get("http_status") != 200 or receipt.get("final_url") != url:
        return {}
    extract = incheon_fields if source == "incheon" else detail_fields
    page_text = receipt.get("text", "")
    fields = extract(page_text, policy)
    identity_evidence = {}
    note = f"{SOURCES[source]}에서 정책명·소관기관·지원대상·절차·신청기한을 확인했다."
    if not fields and source == "gangnam":
        fields = former_ministry_fields(page_text, policy)
        if fields:
            note += f" 페이지의 여성가족부는 2025-10-01 출범한 성평등가족부의 이전 명칭이다. {MINISTRY_RENAME_SOURCE}"
            identity_evidence["provider_identity_source"] = MINISTRY_RENAME_SOURCE
    if not fields:
        return {}
    comparison = {
        field: "MATCH" if key(fields[field]) == key(policy.get(f"api_{field}")) else "TEXT_DIFFERS"
        for field in ("target", "selection", "procedure", "period")
        if field in fields and policy.get(f"api_{field}")
    }
    return {
        "verified_external_ids": [policy["external_id"]], "link_type": "OFFICIAL_BODY",
        "observed_fields": fields, "upstream_comparison": comparison,
        "validation_note": note, **identity_evidence,
    }


def retryable_receipt(receipt):
    error = receipt.get("error", "").casefold()
    return receipt.get("http_status") is None and any(
        phrase in error for phrase in ("timed out", "connection reset", "temporarily unavailable", "nameresolutionerror")
    )


def catalog_error_digest(receipt):
    if receipt.get("http_status") == 200 and "ERROR" in receipt.get("text", "").splitlines():
        return receipt.get("sha256")
    return None


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("api_comparison", type=Path)
    parser.add_argument("queue", type=Path)
    parser.add_argument("receipts", type=Path)
    parser.add_argument("verified", type=Path)
    parser.add_argument("--limit", type=int, default=30)
    parser.add_argument("--source", choices=SOURCES, default="gangnam")
    parser.add_argument("--refresh-receipts", action="store_true",
                        help="recheck saved response bodies without making any new requests")
    parser.add_argument("--retry-unanswered", action="store_true",
                        help="retry saved transport failures while preserving their original receipts")
    args = parser.parse_args()
    if args.limit < 1:
        parser.error("a positive limit is required")
    if args.refresh_receipts and args.retry_unanswered:
        parser.error("receipt-only refresh makes no requests")
    with args.api_comparison.open(encoding="utf-8-sig", newline="") as stream:
        policies = {row["external_id"]: row for row in csv.DictReader(stream)}
    args.receipts.mkdir(parents=True, exist_ok=True)
    args.verified.mkdir(parents=True, exist_ok=True)
    fetcher = Fetcher()
    counts = Counter()
    last_request = 0.0
    previous_error = None
    consecutive_errors = 0
    for external in dict.fromkeys(args.queue.read_text(encoding="utf-8-sig").splitlines()):
        if external not in policies:
            continue
        policy = policies[external]
        name = external.replace(":", "-") + ".json"
        path = args.receipts / name
        verified_path = args.verified / name
        if verified_path.exists() and not args.refresh_receipts:
            continue
        receipt = json.loads(path.read_text(encoding="utf8")) if path.exists() else None
        retry = args.retry_unanswered and receipt and retryable_receipt(receipt)
        if args.refresh_receipts and receipt is None:
            continue
        requested = receipt is None or retry
        if requested:
            if counts["new_requests"] >= args.limit:
                break
            time.sleep(max(0, last_request + 2 - time.monotonic()))
            last_request = time.monotonic()
            if retry:
                history = args.receipts / "transport-failures"
                history.mkdir(exist_ok=True)
                recorded_at = re.sub(r"[^0-9]", "", receipt["checked_at"])
                shutil.copy2(path, history / f"{path.stem}-{recorded_at}.json")
                counts["retries"] += 1
            receipt = fetcher.fetch(address(external, args.source))
            counts["new_requests"] += 1
            write_json(path, {**receipt, "external_id": external, "provider": policy["provider"], "name": policy["name"]})
        outcome = verify(receipt, policy, args.source)
        counts["http_200"] += receipt.get("http_status") == 200
        counts["matched"] += bool(outcome)
        counts["unresolved"] += not outcome
        if outcome:
            evidence = {k: receipt[k] for k in ("collected_url", "final_url", "checked_at", "http_status", "sha256")}
            write_json(verified_path, {**evidence, **outcome})
        elif args.refresh_receipts and verified_path.exists():
            historical = args.receipts / "retired-verifications"
            historical.mkdir(exist_ok=True)
            verified_path.replace(historical / name)
        print(external, receipt.get("http_status"), bool(outcome), receipt.get("error", ""), flush=True)
        if not args.refresh_receipts and (receipt.get("http_status") in {403, 429, 503} or not receipt.get("http_status")):
            break
        if requested:
            error = catalog_error_digest(receipt) if not outcome else None
            consecutive_errors = consecutive_errors + 1 if error and error == previous_error else int(bool(error))
            previous_error = error
            if consecutive_errors >= MAX_IDENTICAL_ERROR_PAGES:
                print("Stopped after different policy IDs returned the same catalog error page.", flush=True)
                break
    print(dict(counts))


if __name__ == "__main__":
    main()
