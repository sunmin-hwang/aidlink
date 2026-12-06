"""Read policy identity, eligibility and application details from a rendered Bokjiro page."""

import re

from policy_gov24_catalog_compare import key
from policy_source_batch import BeautifulSoup


AREA_CODES = {
    "서울특별시": "02", "부산광역시": "051", "대구광역시": "053", "인천광역시": "032",
    "광주광역시": "062", "대전광역시": "042", "울산광역시": "052", "세종특별자치시": "044",
    "경기도": "031", "강원특별자치도": "033", "충청북도": "043", "충청남도": "041",
    "전북특별자치도": "063", "전라남도": "061", "경상북도": "054", "경상남도": "055",
    "제주특별자치도": "064",
}

MINISTRY_TABS = {"target": "지원대상", "benefit": "서비스 내용", "procedure": "신청방법"}


def agency_key(value):
    return key(value.replace("강원도", "강원특별자치도").replace("전라북도", "전북특별자치도"))


def ministry_detail_fields(title, issuer, tabs, listed_title, provider):
    """Accept only the matching ministry detail with all three distinct, selected tabs."""
    if not key(listed_title) or not agency_key(provider):
        return None
    if key(title) != key(listed_title) or not agency_key(issuer).startswith(agency_key(provider)):
        return None
    fields = {"title": title, "issuer": issuer, "payment_cycle": "", "last_modified": ""}
    for field, label in MINISTRY_TABS.items():
        lines = [line.strip() for line in tabs.get(field, "").splitlines() if line.strip()]
        if len(lines) < 2 or lines[0] != label + " 선택됨":
            return None
        if lines[1] == label:
            lines = lines[2:]
        else:
            lines = lines[1:]
        if not lines:
            return None
        fields[field] = "\n".join(lines)
    return fields


def issuing_body(provider, district, district_shared, location_labels, contacts):
    agency = agency_key(provider)
    direct = next((line for line in contacts if agency_key(line).startswith(agency)), "")
    if direct:
        return direct
    location = next((line for line in location_labels if agency_key(line) == agency), "")
    if location:
        return location
    if not district or key(district) not in {key(line) for line in location_labels}:
        return ""

    # Some local pages show only the district name. A shared name needs a province-level signal.
    matches = [line for line in contacts if key(line).startswith(key(district))]
    if not matches:
        return ""
    if district_shared:
        area = AREA_CODES.get(provider.split()[0])
        if not area or not any(re.match(fr"^{area}\s*-\s*\d", line) for line in contacts):
            return ""
    return matches[0]


def detail_fields(document, listed_title, provider, district="", district_shared=False):
    if not key(listed_title) or not agency_key(provider):
        return None
    page = BeautifulSoup(document, "html.parser", from_encoding="utf8")
    lines = [line.strip() for line in page.get_text("\n", strip=True).splitlines() if line.strip()]
    try:
        heading = next(i for i, line in enumerate(lines) if key(line) == key(listed_title))
        cycle = lines.index("지원주기", heading + 1)
        target_start = lines.index("지원대상", cycle + 1)
        benefit_start = lines.index("서비스 내용", target_start + 1)
        procedure_start = lines.index("신청방법", benefit_start + 1)
        contact_start = lines.index("전화문의", procedure_start + 1)
    except (StopIteration, ValueError):
        return None

    contacts = []
    for line in lines[contact_start + 1:contact_start + 13]:
        if line in {"근거법령", "서식/자료", "최종 수정일(반영일)"}:
            break
        contacts.append(line)
    issuer = issuing_body(provider, district, district_shared, lines[heading + 1:cycle], contacts)
    target = lines[target_start + 1:benefit_start]
    benefit = lines[benefit_start + 1:procedure_start]
    procedure = lines[procedure_start + 1:contact_start]
    if not all((issuer, target, benefit, procedure)):
        return None
    modified = next((date for label, date in zip(lines, lines[1:]) if label == "최종 수정일(반영일)"), "")
    return {
        "title": lines[heading], "issuer": issuer, "target": "\n".join(target),
        "benefit": "\n".join(benefit), "procedure": "\n".join(procedure),
        "payment_cycle": lines[cycle + 1], "last_modified": modified,
    }
