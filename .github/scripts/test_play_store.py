"""Tests play_store.py against a fake Google Play server.

Run with: python3 -m unittest discover .github/scripts
"""

import contextlib
import http.server
import io
import json
import os
import pathlib
import tempfile
import threading
import unittest
import urllib.parse
from unittest import mock

import play_store

ALL_TRACKS = (
    "production", "beta", "alpha", "WearOs", "internal",
    "wear:production", "wear:beta", "wear:internal", "wear:Alpha",
)


def release(code, status="completed"):
    return [{"status": status, "versionCodes": [str(code)]}]


CLOSED = {"alpha": release(361000301), "wear:Alpha": release(362000301)}
INTERNAL = {"internal": release(361000301), "wear:internal": release(362000301)}


class FakePlay(http.server.BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def answer(self, status, body=None):
        data = json.dumps(body).encode() if body is not None else b""
        self.send_response(status)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def handle_request(self):
        play = self.server.play
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
        path = self.path
        play.requests.append(f"{self.command} {path}")
        if self.headers["Authorization"] != "Bearer token":
            self.answer(401, {"error": "wrong token"})
        elif self.command == "DELETE":
            play.discarded = True
            self.answer(204)
        elif path.endswith("/edits"):
            self.answer(200, {"id": "E1"})
        elif "/bundles?uploadType=media" in path:
            self.answer(200, {"versionCode": int(body)})
        elif path.endswith("/bundles"):
            # Google leaves the list out when it is empty.
            self.answer(200, {"bundles": [{"versionCode": c} for c in play.uploaded]} if play.uploaded else {})
        elif path.endswith("/tracks"):
            self.answer(200, {"tracks": [{"track": n, "releases": play.releases.get(n, [])} for n in play.tracks]})
        elif "/tracks/" in path:
            track = urllib.parse.unquote(path.split("/tracks/")[1])
            if track not in play.tracks:
                self.answer(404, {"error": f"Track not found: {track}"})
            else:
                play.released[track] = json.loads(body)["releases"][0]["versionCodes"]
                self.answer(200, {})
        elif path.endswith(":validate"):
            self.answer(200, {})
        elif ":commit" in path:
            if play.in_review and "ERROR_IF_IN_REVIEW" in path:
                self.answer(400, {"error": "changes in review"})
            else:
                play.committed = True
                self.answer(200, {})
        else:
            self.answer(404, {"error": path})

    do_GET = do_POST = do_PUT = do_DELETE = handle_request


class PlayStoreTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), FakePlay)
        threading.Thread(target=cls.server.serve_forever, daemon=True).start()
        cls.addClassCleanup(cls.server.server_close)
        cls.addClassCleanup(cls.server.shutdown)

    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        bundles = pathlib.Path(folder.name)
        (bundles / "forgelog-mobile-release.aab").write_text("361000301")
        (bundles / "forgelog-wear-release.aab").write_text("362000301")
        for patch in (
            mock.patch.object(play_store, "API", f"http://127.0.0.1:{self.server.server_port}"),
            mock.patch.object(play_store, "BUNDLES", bundles),
            mock.patch.dict(os.environ, {"PLAY_ACCESS_TOKEN": "token"}),
        ):
            patch.start()
            self.addCleanup(patch.stop)

    def run_script(self, *args, notes="Notes\n", uploaded=(), releases=None, tracks=ALL_TRACKS, in_review=False):
        self.requests, self.released = [], {}
        self.uploaded, self.releases, self.tracks, self.in_review = uploaded, releases or {}, tracks, in_review
        self.committed = self.discarded = False
        self.server.play = self
        output = io.StringIO()
        with (
            mock.patch("sys.argv", ["play_store.py", *args]),
            mock.patch("sys.stdin", io.StringIO(notes)),
            contextlib.redirect_stdout(output),
        ):
            try:
                play_store.main()
                self.exit_code = 0
            except SystemExit as error:
                self.exit_code = error.code
        self.output = output.getvalue()

    @property
    def uploads(self):
        return sum("uploadType" in r for r in self.requests)

    def assert_sent(self, released, uploads):
        self.assertEqual(self.exit_code, 0, self.output)
        self.assertEqual(self.released, released)
        self.assertEqual(self.uploads, uploads)
        self.assertTrue(self.committed)
        self.assertFalse(self.discarded)

    def assert_stopped(self, message):
        self.assertEqual(self.exit_code, 1, self.output)
        self.assertIn(message, self.output)
        self.assertFalse(self.committed)
        self.assertTrue(self.discarded)

    # Internal testing

    def test_internal_testing_uploads_phone_and_watch(self):
        self.run_script("internal-testing", "0.3.1")
        self.assert_sent({"internal": ["361000301"], "wear:internal": ["362000301"]}, uploads=2)
        self.assertNotIn("Publishing overview", self.output)

    def test_internal_testing_needs_no_closed_testing_track(self):
        self.run_script("internal-testing", "0.3.1", tracks=("internal", "wear:internal"))
        self.assert_sent({"internal": ["361000301"], "wear:internal": ["362000301"]}, uploads=2)

    def test_internal_testing_accepts_the_documented_track_name(self):
        self.run_script("internal-testing", "0.3.1", tracks=("qa", "wear:qa"))
        self.assert_sent({"qa": ["361000301"], "wear:qa": ["362000301"]}, uploads=2)

    def test_internal_testing_stops_without_a_watch_track(self):
        self.run_script("internal-testing", "0.3.1", tracks=("internal", "wear:production"))
        self.assert_stopped("the tracks are")

    def test_internal_testing_does_not_cancel_a_review(self):
        self.run_script("internal-testing", "0.3.1", in_review=True)
        self.assert_stopped("changes in review")
        self.assertFalse(any("CANCEL_IN_REVIEW" in r for r in self.requests))

    # Closed testing

    def test_closed_testing_uploads_phone_and_watch(self):
        self.run_script("closed-testing", "0.3.1")
        self.assert_sent({"alpha": ["361000301"], "wear:Alpha": ["362000301"]}, uploads=2)
        self.assertIn("Publishing overview", self.output)

    def test_closed_testing_reuses_uploaded_builds(self):
        self.run_script("closed-testing", "0.3.1", uploaded=(361000301, 362000301, 361000300))
        self.assert_sent({"alpha": ["361000301"], "wear:Alpha": ["362000301"]}, uploads=0)

    def test_closed_testing_stops_unless_there_is_one_watch_track(self):
        for tracks in (("alpha", "wear:production"), ("alpha", "wear:a", "wear:b")):
            with self.subTest(tracks=tracks):
                self.run_script("closed-testing", "0.3.1", tracks=tracks)
                self.assert_stopped("the tracks are")

    def test_a_bundle_of_another_version_is_rejected(self):
        self.run_script("closed-testing", "0.3.2")
        self.assert_stopped("which is not 0.3.2")

    # Production

    def test_production_releases_tested_builds_without_uploading(self):
        for name, releases in (("closed", CLOSED), ("internal", INTERNAL)):
            with self.subTest(tested_in=name):
                self.run_script("production", "0.3.1", releases=releases)
                self.assert_sent({"production": ["361000301"], "wear:production": ["362000301"]}, uploads=0)

    def test_production_needs_no_closed_testing_track(self):
        self.run_script("production", "0.3.1", releases=INTERNAL, tracks=(*INTERNAL, "production", "wear:production"))
        self.assert_sent({"production": ["361000301"], "wear:production": ["362000301"]}, uploads=0)

    def test_production_stops_for_untested_builds(self):
        cases = {
            "other version": {"alpha": release(361000300), "wear:Alpha": release(362000300)},
            "watch missing": {"internal": release(361000301)},
            "watch is a draft": {"alpha": release(361000301), "wear:Alpha": release(362000301, "draft")},
            "only in production": {"production": release(361000301), "wear:production": release(362000301)},
        }
        for name, releases in cases.items():
            with self.subTest(name):
                self.run_script("production", "0.3.1", releases=releases)
                self.assert_stopped("is not in testing")

    def test_production_stops_during_a_review(self):
        self.run_script("production", "0.3.1", releases=CLOSED, in_review=True)
        self.assert_stopped("changes in review")

    def test_restart_review_replaces_the_review(self):
        self.run_script("production", "0.3.1", "--restart-review", releases=CLOSED, in_review=True)
        self.assert_sent({"production": ["361000301"], "wear:production": ["362000301"]}, uploads=0)
        self.assertTrue(self.requests[-1].endswith(":commit?changesInReviewBehavior=CANCEL_IN_REVIEW_AND_SUBMIT"))

    def test_dry_run_discards_the_release(self):
        self.run_script("production", "0.3.1", "--dry-run", releases=CLOSED)
        self.assertEqual(self.exit_code, 0, self.output)
        self.assertFalse(self.committed)
        self.assertTrue(self.discarded)

    # Input

    def test_bad_input_stops_before_contacting_google(self):
        for name, version, notes in (
            ("long notes", "0.3.1", "x" * 501),
            ("empty notes", "0.3.1", "\n"),
            ("bad version", "../x", "Notes"),
        ):
            with self.subTest(name):
                self.run_script("production", version, notes=notes, releases=CLOSED)
                self.assertEqual(self.exit_code, 1)
                self.assertEqual(self.requests, [])


if __name__ == "__main__":
    unittest.main()
