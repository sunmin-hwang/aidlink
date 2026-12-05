"""Check collected AIDLINK application URLs without making changes to the app."""

import argparse
import csv
import hashlib
import ipaddress
import json
import socket
import threading
import time
from collections import defaultdict, deque
from concurrent.futures import ThreadPoolExecutor, as_completed
from datetime import datetime, timezone
from html import unescape
from pathlib import Path
from urllib.parse import urljoin, urlsplit
from urllib.robotparser import RobotFileParser

import requests
from bs4 import BeautifulSoup

USER_AGENT = "AIDLINK-SourceReview/1.0"
REDIRECTS = {301, 302, 303, 307, 308}
MAX_BYTES = 1_000_000


def timestamp():
    return datetime.now(timezone.utc).isoformat()


def write_json(path, data):
    temporary = path.with_suffix(".tmp")
    temporary.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
    temporary.replace(path)


def site(url):
    host = urlsplit(url).hostname or ""
    return host.removeprefix("www.").lower()


def check_public(url):
    parts = urlsplit(url)
    if (parts.scheme not in {"http", "https"} or not parts.hostname
            or parts.username or parts.password or parts.port not in {None, 80, 443}):
        raise ValueError("unsupported URL")
    addresses = socket.getaddrinfo(parts.hostname, None, type=socket.SOCK_STREAM)
    if not addresses or any(not ipaddress.ip_address(result[4][0]).is_global for result in addresses):
        raise ValueError("non-public destination")


class Fetcher:
    def __init__(self):
        self.locks = defaultdict(threading.Lock)
        self.robots = {}
        self.last_request = {}
        self.paused = {}

    def request(self, url, delay=1.5, limit=MAX_BYTES):
        check_public(url)
        domain = site(url)
        if domain in self.paused:
            raise ValueError(self.paused[domain])
        time.sleep(max(0, self.last_request.get(domain, 0) + delay - time.monotonic()))
        self.last_request[domain] = time.monotonic()
        with requests.Session() as session:
            session.trust_env = False
            with session.get(url, headers={"User-Agent": USER_AGENT, "Accept-Language": "ko"},
                             stream=True, allow_redirects=False, timeout=(5, 8)) as response:
                if response.status_code in {429, 503}:
                    self.paused[domain] = f"site requests a pause (HTTP {response.status_code})"
                data = bytearray()
                if response.ok and response.status_code < 300:
                    started = time.monotonic()
                    for chunk in response.iter_content(32768):
                        if len(data) + len(chunk) > limit or time.monotonic() - started > 15:
                            break
                        data.extend(chunk)
                return response.status_code, response.headers, bytes(data)

    def policy(self, url):
        split = urlsplit(url)
        origin = f"{split.scheme}://{split.netloc}"
        if origin in self.robots:
            rules = self.robots[origin]
            if isinstance(rules, str):
                raise ValueError(rules)
            return rules
        rules = RobotFileParser()
        robot_url = origin + "/robots.txt"
        rules.set_url(robot_url)
        try:
            for _ in range(4):
                status, headers, data = self.request(robot_url, limit=128_000)
                if status in {404, 410}:
                    rules.parse([])
                    break
                if status == 200:
                    rules.parse(data.decode("utf-8", "replace").splitlines())
                    break
                if status not in REDIRECTS or not headers.get("Location"):
                    raise ValueError(f"robots.txt HTTP {status}")
                destination = urljoin(robot_url, headers["Location"])
                if site(destination) != site(url):
                    raise ValueError("robots.txt redirects to a different site")
                robot_url = destination
            else:
                raise ValueError("robots.txt redirect limit")
        except (requests.RequestException, OSError, ValueError) as error:
            self.robots[origin] = f"robots.txt unavailable: {error}"
            raise ValueError(self.robots[origin]) from error
        self.robots[origin] = rules
        return rules

    def fetch(self, url):
        chain = []
        result = {"checked_at": timestamp(), "collected_url": url, "chain": chain}
        try:
            for _ in range(7):
                with self.locks[site(url)]:
                    rules = self.policy(url)
                    if not rules.can_fetch(USER_AGENT, url):
                        raise ValueError("robots.txt disallows the application path")
                    rate = rules.request_rate(USER_AGENT)
                    delay = max(1.5, rules.crawl_delay(USER_AGENT) or 0,
                                rate.seconds / rate.requests if rate and rate.requests else 0)
                    status, headers, data = self.request(url, delay)
                chain.append({"url": url, "http_status": status})
                if status not in REDIRECTS or not headers.get("Location"):
                    break
                url = urljoin(url, headers["Location"])
            else:
                raise ValueError("application redirect limit")
            result.update(final_url=url, http_status=status, mime=headers.get("Content-Type", ""))
            if status == 200 and "html" in result["mime"].lower():
                charset = requests.utils.get_encoding_from_headers(headers)
                if charset == "ISO-8859-1":
                    charset = None
                soup = BeautifulSoup(data, "html.parser", from_encoding=charset)
                result["title"] = soup.title.get_text(" ", strip=True) if soup.title else ""
                for node in soup.select("script,style,noscript,svg,header,footer,nav"):
                    node.decompose()
                result["headings"] = [x.get_text(" ", strip=True) for x in soup.select("h1,h2,h3,h4")][:40]
                result["text"] = "\n".join(soup.stripped_strings)[:60_000]
                result["sha256"] = hashlib.sha256(data).hexdigest()
            elif status == 200:
                result["sha256"] = hashlib.sha256(data).hexdigest()
        except (requests.RequestException, OSError, ValueError) as error:
            result.update(final_url=url, error=str(error))
        return result


def read_inventory(path):
    with path.open(encoding="utf-8-sig", newline="") as source:
        return list(csv.DictReader(source))


def recover_format(raw_url):
    if "&amp;" in raw_url:
        return unescape(raw_url).rstrip("&")
    if raw_url.lower().startswith("www."):
        candidate = "https://" + raw_url
        parts = urlsplit(candidate)
        if not any(char.isspace() for char in raw_url) and (parts.path.rstrip("/") or parts.query):
            return candidate
    return None


def plan(rows, priorities, repair_format=False):
    groups = defaultdict(list)
    for row in rows:
        raw_url = row["raw_application_url"]
        if repair_format:
            candidate = recover_format(raw_url)
        else:
            candidate = raw_url if row["recovery_queue"] == "check_candidate" else None
        if candidate:
            groups[candidate].append(row)
    priority_rank = {policy_id: rank for rank, policy_id in enumerate(priorities)}
    ranked_urls = sorted(
        groups, key=lambda url: (
            min((priority_rank.get(row["id"], len(priorities)) for row in groups[url])),
            len(groups[url]), int(groups[url][0]["id"]),
        ),
    )
    buckets = defaultdict(deque)
    for url in ranked_urls:
        buckets[site(url)].append(url)
    ordered = []
    while buckets:
        for host in list(buckets):
            ordered.append(buckets[host].popleft())
            if not buckets[host]:
                del buckets[host]
    return ordered, groups


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("inventory", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--priority-smoke", type=Path)
    parser.add_argument("--limit", type=int, default=40)
    parser.add_argument("--repair-format", action="store_true",
                        help="check HTML-escaped queries and scheme-less individual paths")
    args = parser.parse_args()
    if args.limit < 1:
        parser.error("--limit must be positive")
    rows = read_inventory(args.inventory)
    priorities = []
    if args.priority_smoke:
        samples = json.loads(args.priority_smoke.read_text(encoding="utf-8"))["samples"]
        by_name = defaultdict(list)
        by_external_id = {row["external_id"]: row["id"] for row in rows}
        for row in rows:
            by_name[row["name"]].append(row["id"])
        for sample in samples:
            for result in sample["details"]:
                external_id = result.get("external_id")
                matches = by_name[result["name"]]
                if external_id in by_external_id:
                    priorities.append(by_external_id[external_id])
                elif not external_id and len(matches) == 1:
                    priorities.append(matches[0])
    output = args.output
    output.mkdir(parents=True, exist_ok=True)
    observations = output / "observations"
    observations.mkdir(exist_ok=True)
    ordered, groups = plan(rows, priorities, repair_format=args.repair_format)
    keys = {url: hashlib.sha256(url.encode()).hexdigest() for url in ordered}
    pending = [url for url in ordered if not (observations / f"{keys[url]}.json").exists()]
    batch = pending[:args.limit]
    if not batch:
        return
    start = time.monotonic()
    begun = timestamp()
    fetcher = Fetcher()
    with ThreadPoolExecutor(max_workers=12) as pool:
        futures = {pool.submit(fetcher.fetch, url): url for url in batch}
        for future in as_completed(futures):
            url = futures[future]
            item = future.result()
            item["policies"] = [{
                name: row[name] for name in
                ("external_id", "id", "name", "provider", "raw_id", "verified_source_url", "raw_application_url")
            } for row in groups[url]]
            write_json(observations / f"{keys[url]}.json", item)
    completed = {path.stem: json.loads(path.read_text(encoding="utf-8"))
                 for path in observations.glob("*.json")}
    next_url = next((url for url in ordered if keys[url] not in completed), None)
    results = [completed[keys[url]] for url in batch]
    summary = {
        "started_at": begun, "finished_at": timestamp(),
        "seconds": round(time.monotonic() - start, 2),
        "unique_urls": len(batch), "policy_rows": sum(len(groups[url]) for url in batch),
        "application_http_responses": sum(bool(row["chain"]) for row in results),
        "final_http_200": sum(row.get("http_status") == 200 for row in results),
        "html_text_observed": sum(bool(row.get("text")) for row in results),
        "completed_unique_urls": len(completed), "total_unique_urls": len(ordered),
        "next_url": next_url,
        "observations": [keys[url] for url in batch],
    }
    write_json(output / f"batch-{len(completed):03d}.json", summary)
    print(json.dumps({key: value for key, value in summary.items() if key != "observations"},
                     ensure_ascii=False))


if __name__ == "__main__":
    main()
