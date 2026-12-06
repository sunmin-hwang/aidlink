"""Match current Government24 API records to the local source inventory."""

import argparse
import csv
import json
import re
import unicodedata
from collections import Counter
from pathlib import Path
from urllib.parse import parse_qs

from policy_link_coverage import BENEFIT_PATH, application_candidate, url_parts
from policy_source_batch import write_json


def key(value):
    return re.sub(r"[\W_]", "", unicodedata.normalize("NFKC", value or "").casefold())


def load_pages(directory, endpoint):
    records = {}
    paths = sorted(directory.glob(f"{endpoint}-*.json"))
    if not paths:
        raise ValueError(f"{endpoint} evidence is missing")
    total = None
    for page, path in enumerate(paths, 1):
        batch = json.loads(path.read_text(encoding="utf8"))
        if batch["endpoint"] != endpoint or batch["page"] != page or batch["http_status"] != 200:
            raise ValueError(f"unexpected API evidence in {path.name}")
        if total is not None and batch["total"] != total:
            raise ValueError(f"{endpoint} total changed during collection")
        total = batch["total"]
        for item in batch["data"]:
            external_id = "GOV24:" + str(item["서비스ID"])
            if external_id in records:
                raise ValueError(f"duplicate {endpoint} policy {external_id}")
            records[external_id] = (item, path.name, batch["checked_at"], batch["sha256"])
    if len(records) != total:
        raise ValueError(f"{endpoint} has {len(records)} of {total} rows")
    return records


def detail_sequence(value, external_id):
    url = url_parts(value)
    if url and url.scheme == "https" and url.hostname == "plus.gov.kr" and not url.fragment:
        query = parse_qs(url.query)
        seq = query.get("svcSeq", [])
        if (url.path.rstrip("/") == BENEFIT_PATH and len(seq) == 1 and seq[0].isdigit()
                and query.get("svcId", [external_id[6:]]) == [external_id[6:]]):
            return seq[0]
    return ""


def compare(inventory, listed, detailed):
    sequences = Counter(detail_sequence(entry[0].get("상세조회URL"), external)
                        for external, entry in listed.items())
    for policy in inventory:
        external = policy["external_id"]
        if not external.startswith("GOV24:"):
            continue
        result = {field: policy[field] for field in ("external_id", "name", "provider", "lifecycle_status")}
        result.update(collected_detail_url=policy.get("raw_detail_url") or "",
                      collected_application_url=policy.get("raw_application_url") or "",
                      official_detail_url="", official_application_candidate="")
        if external not in listed or external not in detailed:
            yield {**result, "status": "ABSENT_FROM_UPSTREAM"}
            continue
        summary, list_evidence, list_checked_at, list_digest = listed[external]
        detail, detail_evidence, detail_checked_at, detail_digest = detailed[external]
        official_detail = summary.get("상세조회URL") or ""
        original_seq = detail_sequence(result["collected_detail_url"], external)
        official_seq = detail_sequence(official_detail, external)
        result.update(
            api_title=summary.get("서비스명") or "", api_provider=summary.get("소관기관명") or "",
            api_detail_title=detail.get("서비스명") or "", api_detail_provider=detail.get("소관기관명") or "",
            api_detail_url=official_detail, api_application_url=detail.get("온라인신청사이트URL") or "",
            api_target=detail.get("지원대상") or "", api_selection=detail.get("선정기준") or "",
            api_procedure=detail.get("신청방법") or "", api_period=detail.get("신청기한") or "",
            api_updated_at=detail.get("수정일시") or "", list_evidence=list_evidence, detail_evidence=detail_evidence,
            list_checked_at=list_checked_at, detail_checked_at=detail_checked_at,
            list_sha256=list_digest, detail_sha256=detail_digest,
            sequence_changed=bool(original_seq and official_seq and original_seq != official_seq),
        )
        same_identity = (
            key(result["name"]) == key(result["api_title"]) == key(result["api_detail_title"])
            and key(result["provider"]) == key(result["api_provider"]) == key(result["api_detail_provider"])
            and bool(result["api_title"] and result["api_provider"])
        )
        if not same_identity:
            state = "IDENTITY_REVIEW_REQUIRED"
        elif not official_seq or sequences[official_seq] != 1:
            state = "DETAIL_ADDRESS_REVIEW_REQUIRED"
        else:
            state = "UPSTREAM_DETAIL_MATCH_LINK_PENDING"
            result["official_detail_url"] = official_detail
            result["official_application_candidate"] = application_candidate(result["api_application_url"])
        yield {**result, "status": state}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("inventory", type=Path)
    parser.add_argument("gov24_pages", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    listed = load_pages(args.gov24_pages, "serviceList")
    detailed = load_pages(args.gov24_pages, "serviceDetail")
    if listed.keys() != detailed.keys():
        parser.error("the Government24 list and detail APIs returned different service IDs")
    inventory = json.loads(args.inventory.read_text(encoding="utf8"))
    report = list(compare(inventory, listed, detailed))
    args.output.mkdir(parents=True, exist_ok=True)
    with (args.output / "api-comparison.csv").open("w", encoding="utf-8-sig", newline="") as stream:
        columns = list(dict.fromkeys(key for row in report for key in row))
        writer = csv.DictWriter(stream, fieldnames=columns)
        writer.writeheader()
        writer.writerows(report)
    candidates = [
        {"external_id": entry["external_id"], "title": entry["name"], "provider": entry["provider"],
         "url": entry["official_detail_url"],
         "metadata": {"source": "행정안전부 정부24 공개 API", "live_link_verification": "PENDING",
                      "detail": entry["detail_evidence"], "checked_at": entry["detail_checked_at"]}}
        for entry in report if entry["official_detail_url"]
    ]
    result = {
        "api_policy_count": len(listed),
        "local_gov24_policy_count": len(report),
        "statuses": dict(Counter(row["status"] for row in report)),
        "absent_by_lifecycle": dict(Counter(row["lifecycle_status"] for row in report
                                            if row["status"] == "ABSENT_FROM_UPSTREAM")),
        "changed_sequences": sum(bool(row.get("sequence_changed")) for row in report),
        "application_candidates": sum(bool(row["official_application_candidate"]) for row in report),
        "matched_api_fields": {
            field: sum(bool(str(row[field]).strip()) for row in report if row["official_detail_url"])
            for field in ("api_target", "api_selection", "api_procedure", "api_period")
        },
    }
    write_json(args.output / "api-candidates.json", candidates)
    write_json(args.output / "api-comparison-summary.json", result)
    print(json.dumps(result, ensure_ascii=False))


if __name__ == "__main__":
    main()
