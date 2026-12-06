"""Verify current Government24 public detail links in a separate browser profile."""

import argparse
import csv
import hashlib
import json
import re
import subprocess
import time
from pathlib import Path
from urllib.parse import urljoin, urlsplit, urlunsplit

from policy_gov24_catalog_compare import detail_sequence, key
from policy_source_batch import BeautifulSoup, Fetcher, REDIRECTS, USER_AGENT, timestamp, write_json


MAX_IDENTICAL_UNMATCHED = 3


def detail_fields(html, policy):
    page = BeautifulSoup(html, "html.parser", from_encoding="utf8")
    block = page.select_one("main") or page.select_one("#container") or page.body
    if not block:
        return {}
    for element in block.select("script,style,nav,header,footer"):
        element.decompose()
    headings = {key(element.get_text(" ", strip=True)) for element in block.find_all(re.compile(r"^h[1-6]$"))}
    if key(policy["name"]) not in headings:
        return {}
    parts = [line.strip() for line in block.get_text("\n", strip=True).splitlines() if line.strip()]
    try:
        section = parts.index("서비스 상세")
        target = parts.index("지원대상", section)
        selection = parts.index("선정기준", target)
        benefit = parts.index("지원내용", selection)
        application = parts.index("신청방법", benefit)
        period = parts.index("신청기간", application)
        procedure = parts.index("신청방법", period)
        documents = parts.index("제출 서류", procedure)
        agency = parts.index("소관기관", documents)
    except ValueError:
        return {}
    if agency + 1 >= len(parts) or key(parts[agency + 1]) != key(policy["provider"]):
        return {}
    form = next((i for i in range(procedure + 1, documents) if parts[i] == "신청서"), documents)
    matched = {
        "title": policy["name"], "provider": parts[agency + 1],
        "target": "\n".join(parts[target + 1:selection]),
        "benefit": "\n".join(parts[benefit + 1:application]),
        "period": "\n".join(parts[period + 1:procedure]),
        "procedure": "\n".join(parts[procedure + 1:form]),
    }
    if not all(matched.values()):
        return {}
    if form < documents:
        matched["forms"] = "\n".join(parts[form + 1:documents])
    return matched


def explicit_detail_url(address):
    parts = urlsplit(address)
    return urlunsplit(parts._replace(path=parts.path.rstrip("/") + "/"))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("api_comparison", type=Path)
    parser.add_argument("queue", type=Path, help="one local Government24 external ID per line")
    parser.add_argument("output", type=Path)
    parser.add_argument("--chrome", type=Path, required=True)
    parser.add_argument("--profile", type=Path, required=True)
    parser.add_argument("--limit", type=int, default=40)
    parser.add_argument("--direct-detail", action="store_true",
                        help="visit the explicit detail path after the service's slash redirect has been verified")
    args = parser.parse_args()
    if args.limit < 1 or not args.chrome.is_file():
        parser.error("positive limit and an installed Chrome executable are required")
    if args.profile.exists():
        parser.error("choose a new, empty browser profile path for this batch")
    with args.api_comparison.open(encoding="utf-8-sig", newline="") as source:
        policies = {row["external_id"]: row for row in csv.DictReader(source)}
    queue = [external for external in dict.fromkeys(args.queue.read_text(encoding="utf-8-sig").splitlines())
             if external in policies and policies[external]["official_detail_url"]]
    args.output.mkdir(parents=True, exist_ok=True)
    app = Fetcher()
    attempted = 0
    previous_unmatched_sha = None
    identical_unmatched = 0
    for external in queue:
        destination = args.output / (external.replace(":", "-") + ".json")
        if destination.exists():
            continue
        if attempted >= args.limit:
            break
        policy = policies[external]
        original = policy["official_detail_url"]
        if not detail_sequence(original, external):
            raise SystemExit(f"inconsistent official detail address for {external}")
        address = explicit_detail_url(original) if args.direct_detail else original
        rules = app.policy(original)
        if not all(rules.can_fetch(agent, link) for agent in (USER_AGENT, "*") for link in (original, address)):
            raise SystemExit("official website disallows this path")
        rate = rules.request_rate(USER_AGENT)
        delay = max(2, rules.crawl_delay(USER_AGENT) or 0, rate.seconds / rate.requests if rate and rate.requests else 0)
        status, headers, _ = app.request(address, delay, limit=32_768)
        attempted += 1
        record = {"collected_url": original, "final_url": address, "http_status": status,
                  "checked_at": timestamp(), "external_id": external}
        if status in REDIRECTS and headers.get("Location"):
            redirect = urljoin(address, headers["Location"])
            if (detail_sequence(redirect, external) == detail_sequence(address, external)
                    and rules.can_fetch(USER_AGENT, redirect) and rules.can_fetch("*", redirect)):
                record["redirect_http_status"] = status
                address = redirect
                status, _, _ = app.request(address, delay, limit=32_768)
                record.update(final_url=address, http_status=status)
            else:
                record["error"] = "정부24 주소가 같은 정책의 상세 이외의 페이지로 이동한다."
        if status == 200:
            time.sleep(delay)
            try:
                render = subprocess.run([
                    str(args.chrome), "--headless=new", "--no-first-run", "--disable-background-networking",
                    "--lang=ko-KR", f"--user-data-dir={args.profile.resolve()}", "--dump-dom",
                    "--timeout=16000", "--virtual-time-budget=13000", address,
                ], capture_output=True, timeout=32, check=True)
                fields = detail_fields(render.stdout, policy)
                record["sha256"] = hashlib.sha256(render.stdout).hexdigest()
                if fields:
                    record.update(verified_external_ids=[external], link_type="OFFICIAL_BODY",
                                  observed_fields=fields,
                                  validation_note="정부24 공개 상세의 렌더링된 제목·소관기관·대상·절차·신청기간을 대조했다.")
                else:
                    record["error"] = "브라우저에서 정책 제목·기관·필수 본문 필드를 모두 확인하지 못했다."
            except (subprocess.CalledProcessError, subprocess.TimeoutExpired):
                record["error"] = "브라우저가 정책 상세를 제공하지 않았다."
            time.sleep(delay)
        write_json(destination, record)
        print(external, status, bool(record.get("observed_fields")), flush=True)
        if status in (403, 429, 503):
            break
        unmatched_sha = record.get("sha256") if not record.get("observed_fields") else None
        if unmatched_sha and unmatched_sha == previous_unmatched_sha:
            identical_unmatched += 1
        else:
            identical_unmatched = int(bool(unmatched_sha))
        previous_unmatched_sha = unmatched_sha
        if identical_unmatched >= MAX_IDENTICAL_UNMATCHED:
            print("Stopped after consecutive policies returned the same unverified document.", flush=True)
            break
    print("New attempted policies", attempted, flush=True)


if __name__ == "__main__":
    main()
