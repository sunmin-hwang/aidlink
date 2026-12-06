import unittest

from policy_public_catalog_detail import address, catalog_error_digest, retryable_receipt, verify


class GangnamDetailTest(unittest.TestCase):
    def test_catalog_error_signature_ignores_normal_detail_and_non_200_responses(self):
        error = {"http_status": 200, "text": "복지 상세\nERROR\n잘못된 주소", "sha256": "digest"}
        self.assertEqual(catalog_error_digest(error), "digest")
        self.assertIsNone(catalog_error_digest({**error, "text": "지원대상\n신청 중 ERROR 표시 문의"}))
        self.assertIsNone(catalog_error_digest({**error, "http_status": 429}))

    def test_former_ministry_name_requires_matching_upstream_identity_and_body(self):
        external = "GOV24:138300000054"
        title = "고립·은둔 청소년 원스톱 패키지 지원"
        current = "성평등가족부"
        policy = {"external_id": external, "name": title, "provider": current,
                  "api_title": title, "api_detail_title": title, "api_provider": current,
                  "api_detail_provider": current, "api_target": "고립·은둔 청소년", "api_period": "상시신청",
                  "api_procedure": "지역 청소년상담복지센터에 신청"}
        text = "\n".join(("인쇄", title, "지원대상", policy["api_target"], "지원내용", "상담 지원",
                          "신청방법", policy["api_procedure"], "구비서류", "신청서", "서비스 정보",
                          "신청기한", policy["api_period"], "소관기관", "여성가족부"))
        receipt = {"http_status": 200, "final_url": address(external), "text": text}
        result = verify(receipt, policy)
        self.assertEqual(result["observed_fields"]["provider"], "여성가족부")
        self.assertIn(result["provider_identity_source"], result["validation_note"])
        for field in ("api_title", "api_detail_provider", "api_target", "api_procedure", "api_period"):
            with self.subTest(field=field):
                self.assertFalse(verify(receipt, {**policy, field: "다른 값"}))

    def test_requires_matching_address_title_provider_and_sections(self):
        policy = {"external_id": "GOV24:B55258300002", "name": "장애인 취업알선 지원금 지급",
                  "provider": "한국장애인고용공단", "api_period": "상시신청", "api_target": "이전 요건",
                  "api_selection": "기관 신고 증빙"}
        url = address(policy["external_id"])
        text = "\n".join(("인쇄", "공공기관", policy["name"], "지원대상", "무료직업소개기관", "선정기준", "기관 신고 증빙", "지원내용", "지원금 지급",
                          "신청방법", "지사 방문 신청", "구비서류", "신청서", "서비스 정보", "신청기한", "상시신청",
                          "소관기관", policy["provider"], "사용자구분"))
        receipt = {"http_status": 200, "final_url": url, "text": text}
        result = verify(receipt, policy)
        self.assertEqual(result["verified_external_ids"], [policy["external_id"]])
        self.assertEqual(result["observed_fields"]["procedure"], "지사 방문 신청")
        self.assertEqual(result["observed_fields"]["target"], "무료직업소개기관")
        self.assertEqual(result["upstream_comparison"], {"target": "TEXT_DIFFERS", "selection": "MATCH", "period": "MATCH"})
        self.assertFalse(verify({**receipt, "final_url": address("GOV24:149200000010")}, policy))
        self.assertFalse(verify({**receipt, "text": "ERROR\n" + policy["name"]}, policy))
        self.assertFalse(verify(receipt, {**policy, "provider": "고용노동부"}))
        self.assertFalse(verify(receipt, {**policy, "name": "다른 정책"}))


class IncheonDetailTest(unittest.TestCase):
    def test_transport_retry_preserves_explicit_denials_and_server_pauses(self):
        self.assertTrue(retryable_receipt({"error": "Connection timed out"}))
        self.assertFalse(retryable_receipt({"http_status": 429, "error": "Temporarily unavailable"}))
        self.assertFalse(retryable_receipt({"error": "robots.txt disallows the application path"}))

    def test_requires_a_matching_service_reference_in_the_body(self):
        external = "GOV24:401000000113"
        policy = {"external_id": external, "name": "출생축하금 지원", "provider": "경기도 시흥시"}
        detail = "https://plus.gov.kr/portal/benefitV2/benefitTotalSrvcList/benefitSrvcDtl?svcId=401000000113"
        text = "\n".join(("인쇄", policy["provider"], policy["name"], "찜", "신청기간", "상시신청", "전화문의", "담당자",
                          "신청방법", "동 주민센터", "지원형태", "현금", "지원대상", "시흥 출산가정", "지원내용", "발급",
                          "제출서류", "신청서", "사업안내", detail))
        receipt = {"http_status": 200, "final_url": address(external, "incheon"), "text": text}
        result = verify(receipt, policy, "incheon")
        self.assertEqual(result["observed_fields"]["target"], "시흥 출산가정")
        self.assertFalse(verify({**receipt, "text": text.replace(detail, detail.replace("113", "114"))}, policy, "incheon"))
        self.assertFalse(verify({**receipt, "text": text.replace("시흥시", "광명시")}, policy, "incheon"))
