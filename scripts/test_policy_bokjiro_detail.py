import unittest

from policy_bokjiro_detail import detail_fields, ministry_detail_fields


class BokjiroDetailTest(unittest.TestCase):
    def test_ministry_requires_the_policy_and_each_selected_body_tab(self):
        tabs = {
            "target": "지원대상 선택됨\n지원대상\n저소득 구직자",
            "benefit": "서비스 내용 선택됨\n서비스 내용\n취업지원 서비스",
            "procedure": "신청방법 선택됨\n고용센터 방문 신청",
        }
        title = "국민취업지원제도"
        issuer = "고용노동부 국민취업지원기획팀"
        result = ministry_detail_fields(title, issuer, tabs, title, "고용노동부")
        self.assertEqual(result["target"], "저소득 구직자")
        self.assertEqual(result["procedure"], "고용센터 방문 신청")
        self.assertIsNone(ministry_detail_fields(title, issuer, tabs, title, "보건복지부"))
        self.assertIsNone(ministry_detail_fields(title, issuer, tabs, "다른 정책", "고용노동부"))
        stale_tabs = {**tabs, "procedure": tabs["benefit"]}
        self.assertIsNone(ministry_detail_fields(title, issuer, stale_tabs, title, "고용노동부"))
        empty_tabs = {**tabs, "procedure": "신청방법 선택됨\n신청방법"}
        self.assertIsNone(ministry_detail_fields(title, issuer, empty_tabs, title, "고용노동부"))

    def test_shared_district_uses_official_phone_area_code(self):
        page = """<main>
        <h1>저소득 주민 건강보험료 지원</h1><p>지자체</p><p>고성군</p>
        <p>지원주기</p><p>월</p><p>지원대상</p><p>관내 저소득 주민</p>
        <p>서비스 내용</p><p>건강보험료 지원</p><p>신청방법</p><p>관할 읍면 신청</p>
        <p>전화문의</p><p>고성군청 복지과</p><p>033-680-1000</p>
        <p>근거법령</p><p>최종 수정일(반영일)</p><p>2026-08-12</p>
        </main>""".encode()
        title = "저소득 주민 건강보험료 지원"
        match = detail_fields(page, title, "강원특별자치도 고성군", "고성군", district_shared=True)
        self.assertEqual(match["issuer"], "고성군청 복지과")
        self.assertEqual(match["procedure"], "관할 읍면 신청")
        self.assertEqual(match["payment_cycle"], "월")
        self.assertEqual(match["last_modified"], "2026-08-12")
        self.assertIsNone(detail_fields(page, title, "경상남도 고성군", "고성군", district_shared=True))
        self.assertIsNone(detail_fields(page, "다른 정책", "강원특별자치도 고성군", "고성군", district_shared=True))

    def test_full_location_can_identify_issuer_with_short_contact_label(self):
        page = """<main>
        <h1>셋째이상 자녀 양육비 지원</h1><p>지자체</p><p>경기도 광주시</p>
        <p>지원주기</p><p>월</p><p>지원대상</p><p>광주시 주민</p>
        <p>서비스 내용</p><p>자녀 양육비</p><p>신청방법</p><p>행정복지센터에서 신청</p>
        <p>전화문의</p><p>광주시청 홈페이지</p><p>031-760-2000</p>
        </main>""".encode()
        title = "셋째이상 자녀 양육비 지원"
        match = detail_fields(page, title, "경기도 광주시", "광주시")
        self.assertEqual(match["issuer"], "경기도 광주시")
        self.assertIsNone(detail_fields(page, title, "광주광역시"))
