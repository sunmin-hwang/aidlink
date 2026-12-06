"""Collect public policy catalog pages from the Gyeongnam official portal."""

import argparse
import hashlib
import json
import re
from pathlib import Path
from urllib.parse import parse_qs, urlencode, urljoin, urlsplit

from policy_source_batch import BeautifulSoup, Fetcher, USER_AGENT, site, timestamp, write_json


ORIGIN = "https://baro.gyeongnam.go.kr"
MENU = "a10703000000"


class GyeongnamFetcher(Fetcher):
    def request(self, url, delay=2.0, limit=1_000_000):
        return super().request(url, max(2.0, delay), limit)


def detail_batch(url_file, output, limit):
    queue = dict.fromkeys(line.strip() for line in url_file.read_text(encoding="utf8").splitlines() if line.strip())
    fetcher = GyeongnamFetcher()
    fresh = 0
    next_url = None
    for url in queue:
        parts = urlsplit(url)
        numbers = parse_qs(parts.query).get("govNo", [])
        if (parts.scheme != "https" or parts.netloc != "baro.gyeongnam.go.kr"
                or parts.path != "/baro/policyView.es" or len(numbers) != 1 or not numbers[0].isdigit()):
            raise ValueError("detail URL must be from the public Gyeongnam government catalog")
        path = output / (hashlib.sha256(url.encode()).hexdigest() + ".json")
        if path.exists():
            continue
        if fresh >= limit:
            next_url = url
            break
        record = fetcher.fetch(url)
        if record.get("http_status") in {429, 503} or (record.get("error") and not record.get("chain")):
            next_url = url
            break
        write_json(path, record)
        fresh += 1
    checkpoint = {"new_detail_observations": fresh, "next_url": next_url, "input_urls": len(queue)}
    if next_url and fresh < limit:
        checkpoint["stop_reason"] = record.get("error") or f"HTTP {record['http_status']}"
    write_json(output / "detail-checkpoint.json", checkpoint)
    print(json.dumps(checkpoint, ensure_ascii=False))


def list_url(page):
    return f"{ORIGIN}/baro/policySearch.es?" + urlencode({"mid": MENU, "page_no": page})


def read_page(fetcher, page):
    url = list_url(page)
    with fetcher.locks[site(url)]:
        robots = fetcher.policy(url)
        if not robots.can_fetch(USER_AGENT, url):
            raise ValueError("robots.txt disallows this list page")
        rate = robots.request_rate(USER_AGENT)
        delay = max(2.0, robots.crawl_delay(USER_AGENT) or 0,
                    rate.seconds / rate.requests if rate and rate.requests else 0)
        status, _, content = fetcher.request(url, delay)
    if status != 200:
        raise ValueError(f"HTTP {status}")
    doc = BeautifulSoup(content, "html.parser")
    last = doc.select_one(".last[href]")
    end = re.search(r"fncPage\('(\d+)'\)", last["href"]) if last else None
    if not end:
        raise ValueError("official pagination marker absent")
    rows = []
    for anchor in doc.select(".item_wrap a[href]"):
        target = urljoin(url, anchor["href"])
        path = urlsplit(target)
        title = anchor.select_one(".itm_tit strong")
        if path.netloc != "baro.gyeongnam.go.kr" or path.path != "/baro/policyView.es" or not title:
            continue
        metadata = {}
        for item in anchor.select(".item_con li"):
            label = item.find("strong")
            value = item.find("span")
            if label and value:
                metadata[label.get_text(" ", strip=True)] = value.get_text(" ", strip=True)
        rows.append({"url": target, "title": title.get_text(" ", strip=True), "metadata": metadata})
    if not rows:
        raise ValueError("no policy detail anchors on the list page")
    return {"page": page, "url": url, "checked_at": timestamp(), "http_status": status,
            "last_page": int(end[1]), "rows": rows}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("--limit", type=int, default=20, help="maximum new pages per run")
    parser.add_argument("--detail-urls", type=Path, help="fetch the official detail URLs listed in this file")
    args = parser.parse_args()
    if args.limit < 1:
        parser.error("--limit must be positive")
    args.output.mkdir(parents=True, exist_ok=True)
    if args.detail_urls:
        detail_batch(args.detail_urls, args.output, args.limit)
        return
    fetcher = GyeongnamFetcher()
    state = {"last_completed": 0, "policy_details": 0}
    completed = {}
    fresh = 0
    page = 1
    while True:
        destination = args.output / f"page-{page:03}.json"
        if destination.is_file():
            record = json.loads(destination.read_text(encoding="utf8"))
        elif fresh >= args.limit:
            break
        else:
            try:
                record = read_page(fetcher, page)
            except (OSError, ValueError) as error:
                state.update(stop_reason=str(error))
                break
            write_json(destination, record)
            fresh += 1
        completed.update({policy["url"]: policy for policy in record["rows"]})
        state.update(last_completed=page, last_page=record["last_page"], policy_details=len(completed))
        if page >= record["last_page"]:
            break
        page += 1
    state["next_page"] = None if state["last_completed"] == state.get("last_page") else page
    write_json(args.output / "checkpoint.json", state)
    write_json(args.output / "catalog.json", list(completed.values()))
    print(json.dumps(state, ensure_ascii=False))


if __name__ == "__main__":
    main()
