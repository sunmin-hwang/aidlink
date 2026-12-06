"""Cross-reference the official central welfare CSV with local policy IDs."""

import argparse
import csv
import re
from collections import Counter, defaultdict
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

from policy_source_batch import write_json


def key(text):
    return "".join(char.casefold() for char in text if char.isalnum())


def read_csv(path):
    with path.open(encoding="utf-8-sig", newline="") as stream:
        return list(csv.DictReader(stream))


def exact_welfare_url(source):
    url = urlsplit(source["서비스URL"].strip())
    expected_id = source["서비스아이디"].strip()
    return (url.scheme == "https" and url.netloc == "www.bokjiro.go.kr"
            and url.path == "/ssis-tbu/twataa/wlfareInfo/moveTWAT52011M.do"
            and re.fullmatch(r"WLF[0-9]{8}", expected_id)
            and parse_qs(url.query).get("wlfareInfoId") == [expected_id])


def match(sources, policies):
    local = defaultdict(list)
    for policy in policies:
        local[(key(policy["provider"]), key(policy["name"]))].append(policy)
    for source in sources:
        options = local[(key(source["소관부처명"]), key(source["서비스명"]))]
        if len(options) != 1 or not exact_welfare_url(source):
            continue
        policy = options[0]
        yield {
            "external_id": policy["external_id"],
            "url": source["서비스URL"].strip(),
            "title": source["서비스명"],
            "provider": policy["provider"],
            "metadata": {
                "catalog": "한국사회보장정보원_복지서비스정보",
                "catalog_url": "https://www.data.go.kr/data/15083323/fileData.do",
                "service_id": source["서비스아이디"],
                "department": source["소관조직명"],
                "modified": source["최종수정일"],
                "summary": source["서비스요약"],
                "additional_sites": source["사이트"],
            },
        }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("catalog", type=Path)
    parser.add_argument("ledger", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    sources = read_csv(args.catalog)
    matches = list(match(sources, read_csv(args.ledger)))
    counts = Counter(row["external_id"] for row in matches)
    unique = [row for row in matches if counts[row["external_id"]] == 1]
    write_json(args.output, unique)
    print(f"Catalog rows: {len(sources)}; unique title and issuer matches: {len(unique)}")


if __name__ == "__main__":
    main()
