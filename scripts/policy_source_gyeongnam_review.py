"""Match Gyeongnam's published list and detail bodies to local policy IDs."""

import argparse
import csv
import json
from collections import Counter, defaultdict
from pathlib import Path

from policy_source_batch import write_json


FIELDS = {
    "서비스 내용": "benefit", "서비스 내용 요약": "summary", "신청기한": "period",
    "지원대상": "target", "선정기준": "criteria", "구비서류": "documents",
    "소관 기관 명": "provider", "소관 부서 명": "department", "문의처 정보": "contact",
    "신청방법": "procedure", "신청": "application_action", "이전": "end",
}


def title_key(value):
    return "".join(char.lower() for char in value if char.isalnum())


def candidates(catalog, ledger):
    by_title = defaultdict(list)
    regional = [row for row in ledger if row["provider"].startswith("경상남도")]
    authorities = sorted({row["provider"] for row in regional}, key=len, reverse=True)
    for row in regional:
        by_title[(row["provider"], title_key(row["name"]))].append(row)
    for item in catalog:
        metadata = item["metadata"]
        department = metadata.get("담당부서", "")
        provider = next((name for name in authorities
                         if department == name or department.startswith(name + " ")), None)
        options = by_title[(provider, title_key(item["title"]))]
        if len(options) == 1 and metadata.get("정보제공") == "보조금24":
            policy = options[0]
            if policy["state"] not in {"PUBLIC_BODY_CONFIRMED", "CONFIRMED_OFFICIAL_LINK"}:
                yield {**item, "external_id": policy["external_id"], "local_policy_id": policy["local_policy_id"],
                       "provider": provider, "lifecycle_status": policy["lifecycle_status"]}


def body(item, observation):
    if observation.get("http_status") != 200 or observation.get("final_url") != item["url"]:
        return None
    lines = observation.get("text", "").splitlines()
    if "정보제공" not in lines:
        return None
    start = lines.index("정보제공")
    if start < 1 or lines[start + 1:start + 2] != ["보조금24"]:
        return None
    if title_key(lines[start - 1]) != title_key(item["title"]):
        return None
    fields = {}
    current = None
    for line in lines[start + 2:]:
        if line in FIELDS:
            current = FIELDS[line]
            fields[current] = []
            if current == "end":
                break
        elif current:
            fields[current].append(line)
    result = {field: "\n".join(value).strip() for field, value in fields.items()}
    if result.get("provider") != item["provider"] or not result.get("target") or not result.get("benefit"):
        return None
    if not result.get("procedure") and not result.get("documents") and "application_action" not in result:
        return None
    return result


def load(path):
    return json.loads(path.read_text(encoding="utf8"))


def admin_manifest(report, inventory):
    with inventory.open(encoding="utf-8-sig", newline="") as stream:
        known = {row["external_id"]: row for row in csv.DictReader(stream)}
    for item in report:
        external = item["external_id"]
        fields = item["observed_fields"]
        original = known.get(external)
        if (not fields or item["lifecycle_status"] != "ACTIVE" or not original
                or original["id"] != item["local_policy_id"]):
            continue
        displayed_period = fields.get("period", "").strip()
        listed_period = item["metadata"].get("신청기간", "").strip()
        entry = {
            "id": int(item["local_policy_id"]), "external_id": external, "url": item["url"],
            "conditions": "경남 공식 상세에서 소관기관과 정책명을 대조했다. " + fields["target"][:800],
            "target_observed": fields["target"][:850],
            "procedure_observed": (fields.get("procedure") or
                                   "공식 상세의 신청 안내와 제출서류를 확인한다. " + fields.get("documents", ""))[:780],
            "period": (f"경남 공식 상세 신청기한은 {displayed_period[:600] or '미표기'}이며 "
                       f"목록 표시는 {listed_period[:600] or '미표기'}다. "
                       "현재 접수 여부와 개인 자격은 이 기록으로 확정하지 않는다."),
        }
        if displayed_period and listed_period and displayed_period != listed_period:
            entry["period_comparison"] = {"detail": displayed_period, "catalog": listed_period}
        yield entry


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("catalog", type=Path)
    parser.add_argument("ledger", type=Path)
    parser.add_argument("observations", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--additional-observations", type=Path, action="append", default=[])
    parser.add_argument("--admin-inventory", type=Path, help="generate the existing local review runner manifest")
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    receipts = args.output / "verified"
    receipts.mkdir(exist_ok=True)
    with args.ledger.open(encoding="utf-8-sig", newline="") as stream:
        matched = list(candidates(load(args.catalog), list(csv.DictReader(stream))))
    observations = {}
    for directory in [args.observations, *args.additional_observations]:
        for path in directory.glob("*.json"):
            record = load(path)
            if record.get("collected_url"):
                observations[record["collected_url"]] = record
    counts_by_id = Counter(item["external_id"] for item in matched)
    report = []
    for item in matched:
        observation = observations.get(item["url"], {})
        fields = body(item, observation) if counts_by_id[item["external_id"]] == 1 else None
        report.append({**item, "http_status": observation.get("http_status"), "body_confirmed": bool(fields),
                       "observed_fields": fields, "error": observation.get("error")})
        if fields:
            external = item["external_id"]
            evidence = {key: observation.get(key) for key in
                        ("collected_url", "final_url", "http_status", "checked_at", "sha256")}
            evidence.update(verified_external_ids=[external], link_type="OFFICIAL_BODY",
                            validation_note="경남 공식 상세의 정책명, 소관기관, 대상과 신청 안내 대조.",
                            list_index=item["metadata"], observed_fields=fields)
            write_json(receipts / (external.replace(":", "-") + ".json"), evidence)
    write_json(args.output / "reviewed.json", report)
    if args.admin_inventory:
        write_json(args.output / "admin-manifest.json", list(admin_manifest(report, args.admin_inventory)))
    pending = [item["url"] for item in report if item["http_status"] is None and not item["error"]]
    (args.output / "remaining-urls.txt").write_text("\n".join(pending), encoding="utf8")
    print(json.dumps({
        "matched_candidates": len(matched),
        "http_200": sum(item["http_status"] == 200 for item in report),
        "body_confirmed": sum(item["body_confirmed"] for item in report),
        "pending_requests": len(pending),
    }))


if __name__ == "__main__":
    main()
