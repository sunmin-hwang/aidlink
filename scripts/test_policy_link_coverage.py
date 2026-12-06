import json
import tempfile
import unittest
from pathlib import Path

from policy_link_coverage import coverage, observation_index


class SharedPolicySourceTest(unittest.TestCase):
    def test_browser_evidence_requires_a_verified_body_and_keeps_http_status_unknown(self):
        url = "https://example.go.kr/notice/42"
        observed = {"collected_url": url, "final_url": url, "http_status": None,
                    "checked_at": "2026-12-06T09:00:00+00:00",
                    "browser_body_verified": True, "link_type": "OFFICIAL_BODY",
                    "validation_note": "Read the published notice for programme A."}
        records = [
            observed | {"verified_external_ids": ["A"]},
            observed | {"verified_external_ids": ["B"], "browser_body_verified": False},
            observed | {"verified_external_ids": ["C"], "http_status": 503},
            observed | {"verified_external_ids": ["D"], "link_type": "APPLICATION_LINK"},
        ]
        inventory = [
            {"id": index, "external_id": external, "name": external, "provider": "Test provider",
             "source_link_published_usable": False, "lifecycle_status": "SOURCE_REMOVED",
             "raw_application_url": url}
            for index, external in enumerate(("A", "B", "C", "D"), 1)
        ]
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            for index, entry in enumerate(records):
                (directory / f"{index:02}.json").write_text(json.dumps(entry), encoding="utf8")
            latest, verified = observation_index([directory])
            ledger = list(coverage(inventory, latest, verified, {}))

        self.assertEqual(ledger[0]["state"], "CONFIRMED_OFFICIAL_LINK")
        browser_receipt, = json.loads(ledger[0]["http_observations"])
        self.assertIsNone(browser_receipt["http_status"])
        self.assertIs(browser_receipt["browser_body_verified"], True)
        self.assertTrue(all(row["state"] == "COLLECTED_PENDING_VERIFICATION" for row in ledger[1:]))

    def test_uses_each_policy_evidence_from_a_shared_document(self):
        url = "https://example.go.kr/official-policy.pdf"
        evidence = [
            {"collected_url": url, "final_url": url + "#page=2", "http_status": 200,
             "verified_external_ids": ["A"], "validation_note": "First programme"},
            {"collected_url": url, "final_url": url + "#page=2", "http_status": 200,
             "verified_external_ids": ["B"], "validation_note": "Second programme"},
            {"collected_url": url, "final_url": url + "#page=3", "http_status": 200,
             "verified_external_ids": ["C"], "validation_note": "Third programme"},
            {"collected_url": url, "final_url": url, "http_status": 503, "error": "Unavailable"},
        ]
        inventory = [
            {"id": index, "external_id": external, "name": external, "provider": "Test provider",
             "source_link_published_usable": False, "lifecycle_status": "ACTIVE",
             "raw_application_url": url}
            for index, external in enumerate(("A", "B", "C", "D"), 1)
        ]
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            for index, entry in enumerate(evidence):
                (directory / f"{index:02}.json").write_text(json.dumps(entry), encoding="utf8")
            latest, verified = observation_index([directory])
            ledger = list(coverage(inventory, latest, verified, {}))

        for row, expected in zip(ledger[:3], evidence):
            with self.subTest(row=row["external_id"]):
                self.assertEqual(row["state"], "CONFIRMED_OFFICIAL_LINK")
                self.assertEqual(row["confirmed_link_url"], expected["final_url"])
                observations = json.loads(row["http_observations"])
                self.assertEqual([entry["validation_note"] for entry in observations],
                                 [None, expected["validation_note"]])
        self.assertEqual(ledger[3]["state"], "COLLECTED_PENDING_VERIFICATION")
        self.assertEqual(ledger[3]["confirmed_link_url"], "")
        self.assertIsNone(json.loads(ledger[3]["http_observations"])[0]["validation_note"])
