"""Inventory official policy link candidates from a local read-only policy snapshot."""

import argparse
import csv
import json
import re
from collections import Counter, defaultdict
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

from policy_source_batch import write_json


BENEFIT_PATH = "/portal/benefitV2/benefitTotalSrvcList/benefitSrvcDtl"
OLD_GOV24_PATH = "/portal/rcvfvrSvc/dtlEx/"


def url_parts(value):
    if not value:
        return None
    try:
        url = urlsplit(value.strip())
        if (url.scheme in {"http", "https"} and url.hostname and not url.username
                and not url.password and url.port in {None, 80, 443}):
            return url
    except ValueError:
        return None
    return None


def gov24_detail(value, external_id):
    url = url_parts(value)
    if not url or not external_id.startswith("GOV24:"):
        return False
    query = parse_qs(url.query)
    return (url.scheme == "https" and url.hostname == "plus.gov.kr"
            and url.path.rstrip("/") == BENEFIT_PATH and not url.fragment
            and query.get("svcId") == [external_id.removeprefix("GOV24:")]
            and len(query.get("svcSeq", [])) == 1 and query["svcSeq"][0].isdigit())


def application_candidate(value):
    url = url_parts(value)
    if not url or (url.hostname in {"gov.kr", "www.gov.kr"} and url.path.startswith(OLD_GOV24_PATH)):
        return ""
    if url.query or not re.fullmatch(r"/?(?:(?:main|home|index)(?:\.[a-z]+)?/?)?", url.path, re.I):
        return value.strip()
    return ""


def observation_index(directories):
    latest_access = {}
    verified = defaultdict(dict)
    for directory in directories:
        for path in sorted(directory.glob("*.json")):
            entry = json.loads(path.read_text(encoding="utf8"))
            url = entry.get("collected_url")
            if not url:
                continue
            external_ids = entry.get("verified_external_ids", [])
            final_url = entry.get("final_url")
            access = entry
            if external_ids:
                # Access to a shared address does not transfer a policy's content verdict.
                access = {key: value for key, value in entry.items()
                          if key in {"collected_url", "final_url", "http_status",
                                     "checked_at", "sha256", "error"}}
            latest_access[url] = access
            final_address = url_parts(final_url)
            browser_verified = (
                entry.get("http_status") is None
                and entry.get("browser_body_verified") is True
                and entry.get("link_type") == "OFFICIAL_BODY"
                and entry.get("checked_at")
                and entry.get("validation_note")
                and not entry.get("error")
                and final_address
                and final_address.scheme == "https"
            )
            if final_address and (entry.get("http_status") == 200 or browser_verified):
                for external in external_ids:
                    verified[external][(url, final_url)] = entry
    return latest_access, verified


def coverage(inventory, observations, verified, catalog_matches):
    for policy in sorted(inventory, key=lambda row: (row["provider"], row["external_id"])):
        external = policy["external_id"]
        raw_detail = policy.get("raw_detail_url") or ""
        detail = raw_detail if gov24_detail(raw_detail, external) else ""
        raw_application = policy.get("raw_application_url") or ""
        application = application_candidate(raw_application)
        public = (policy.get("verified_source_url") or "") if policy["source_link_published_usable"] else ""
        catalog = [entry for entry in catalog_matches.get(external, [])
                   if entry["provider"] == policy["provider"] and url_parts(entry["url"])]
        candidates = dict.fromkeys(url for url in (detail, application, *(entry["url"] for entry in catalog)) if url)
        evidence = {(url, observations[url].get("final_url")): observations[url]
                    for url in candidates if url in observations}
        matches = verified.get(external, {})
        evidence.update(matches)
        confirmed = next(iter(matches.values()), None)
        if public:
            state = "PUBLIC_BODY_CONFIRMED"
        elif confirmed:
            state = "CONFIRMED_OFFICIAL_LINK"
        elif candidates:
            state = "COLLECTED_PENDING_VERIFICATION"
        elif external.startswith("SAMPLE-") and policy["lifecycle_status"] == "ARCHIVED":
            state = "ARCHIVED_SAMPLE_WITHOUT_OFFICIAL_LINK"
        else:
            state = "NEEDS_OFFICIAL_LINK"
        yield {
            "external_id": external, "local_policy_id": policy["id"], "name": policy["name"],
            "provider": policy["provider"], "lifecycle_status": policy["lifecycle_status"],
            "state": state, "published_official_url": public, "gov24_detail_candidate": detail,
            "raw_gov24_detail_url": raw_detail, "application_candidate": application,
            "raw_application_url": raw_application,
            "official_catalog_candidates": json.dumps([
                {key: entry[key] for key in ("url", "title", "provider", "metadata")} for entry in catalog
            ], ensure_ascii=False) if catalog else "",
            "confirmed_link_url": confirmed["final_url"] if confirmed else "",
            "confirmed_link_type": confirmed.get("link_type", "") if confirmed else "",
            "http_observations": json.dumps([
                {field: entry.get(field) for field in (
                    "collected_url", "final_url", "http_status", "checked_at", "sha256", "error",
                    "validation_note", "link_type", "browser_body_verified"
                )} for entry in evidence.values()
            ], ensure_ascii=False) if evidence else "",
        }


def csv_write(path, ledger, headings):
    temporary = path.with_suffix(".tmp")
    with temporary.open("w", encoding="utf-8-sig", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=headings)
        writer.writeheader()
        writer.writerows(ledger)
    temporary.replace(path)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("inventory", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--observations", type=Path, action="append", default=[])
    parser.add_argument("--catalog-matches", type=Path, action="append", default=[])
    args = parser.parse_args()
    inventory = json.loads(args.inventory.read_text(encoding="utf8"))
    if not inventory or len({row["external_id"] for row in inventory}) != len(inventory):
        parser.error("inventory must contain policies with unique external IDs")
    matches = defaultdict(list)
    for path in args.catalog_matches:
        for entry in json.loads(path.read_text(encoding="utf8")):
            matches[entry["external_id"]].append(entry)
    observations, verified = observation_index(args.observations)
    ledger = list(coverage(inventory, observations, verified, matches))
    args.output.mkdir(parents=True, exist_ok=True)
    csv_write(args.output / "all-policies.csv", ledger, ledger[0])
    waiting = [row for row in ledger if row["state"] in {
        "COLLECTED_PENDING_VERIFICATION", "NEEDS_OFFICIAL_LINK"
    }]
    csv_write(args.output / "institution-queue.csv", waiting, ledger[0])
    result = {
        "total": len(ledger),
        "lifecycle_counts": dict(Counter(row["lifecycle_status"] for row in ledger)),
        "coverage_states": dict(Counter(row["state"] for row in ledger)),
        "active_states": dict(Counter(row["state"] for row in ledger if row["lifecycle_status"] == "ACTIVE")),
        "gov24_detail_candidates": sum(bool(row["gov24_detail_candidate"]) for row in ledger),
        "institution_catalog_policy_candidates": sum(bool(row["official_catalog_candidates"]) for row in ledger),
        "application_policy_candidates": sum(bool(row["application_candidate"]) for row in ledger),
        "unique_application_candidates": len({row["application_candidate"] for row in ledger
                                              if row["application_candidate"]}),
        "institution_counts": dict(Counter(row["provider"] for row in waiting).most_common()),
    }
    write_json(args.output / "summary.json", result)
    print(json.dumps({key: value for key, value in result.items() if key != "institution_counts"},
                     ensure_ascii=False))


if __name__ == "__main__":
    main()
