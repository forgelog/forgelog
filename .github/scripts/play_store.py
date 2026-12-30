"""Send a ForgeLog version to Google Play.

internal-testing: upload the phone and watch bundles and release them to the internal testing tracks.
closed-testing:   the same for the closed testing tracks, reusing builds that are already uploaded.
production:       release the exact builds already in testing, without uploading anything.

Phone and watch go in one Play "edit", so they are reviewed together. Release notes are read from
standard input, and bundles from the "bundles" folder.
"""

import argparse
import json
import os
import pathlib
import re
import sys
import urllib.error
import urllib.parse
import urllib.request

PACKAGE = "dev.bishnoi.forgelog.mobile"
API = "https://androidpublisher.googleapis.com"
APP_PATH = f"/androidpublisher/v3/applications/{PACKAGE}"
BUNDLES = pathlib.Path("bundles")
MAX_NOTES = 500

# form factor digit in versionCode, track name prefix, bundle file
FORM_FACTORS = {
    "phone": (1, "", "forgelog-mobile-release.aab"),
    "watch": (2, "wear:", "forgelog-wear-release.aab"),
}
# Tracks every app has; any other watch track is a closed testing one.
INTERNAL_TRACKS = ("internal", "qa")  # Google documents "qa", but this app has no such track
STANDARD_TRACKS = {"production", "beta", *INTERNAL_TRACKS}


class PlayError(Exception):
    pass


def request(method, path, body=None, content_type="application/json"):
    if body is not None and not isinstance(body, bytes):
        body = json.dumps(body).encode()
    # Google asks for a long timeout because it processes a bundle before answering.
    req = urllib.request.Request(API + path, data=body, method=method)
    req.add_header("Authorization", f"Bearer {os.environ['PLAY_ACCESS_TOKEN']}")
    if body is not None:
        req.add_header("Content-Type", content_type)
    try:
        with urllib.request.urlopen(req, timeout=300) as response:
            data = response.read()
    except urllib.error.HTTPError as error:
        raise PlayError(f"{method} {path} failed ({error.code}): {error.read().decode()}") from error
    return json.loads(data) if data else {}


def is_build_of(version_code, version, form_factor):
    """versionCode is [targetSdk:2][formFactor:1][version:6], and 1.2.3 is version 010203."""
    major, minor, patch = (int(part) for part in version.split("."))
    return version_code % 10_000_000 == form_factor * 1_000_000 + major * 10_000 + minor * 100 + patch


def pick(version_codes, version, form_factor):
    return max((c for c in version_codes if is_build_of(c, version, form_factor)), default=None)


def list_tracks(edit):
    return request("GET", f"{edit}/tracks").get("tracks", [])


def internal_testing_track(edit, prefix):
    names = [t["track"] for t in list_tracks(edit)]
    for name in INTERNAL_TRACKS:
        if prefix + name in names:
            return prefix + name
    raise PlayError(f"Expected an internal testing track starting with {prefix!r}, but the tracks are {names}")


def closed_testing_track(edit, prefix):
    if not prefix:
        return "alpha"
    # Play Console shows the watch track as "Alpha", but "wear:alpha" does not exist, so look it up.
    names = [t["track"] for t in list_tracks(edit)]
    closed = [n for n in names if n.startswith(prefix) and n.removeprefix(prefix) not in STANDARD_TRACKS]
    if len(closed) != 1:
        raise PlayError(f"Expected one closed testing track starting with {prefix}, but the tracks are {names}")
    return closed[0]


def track_path(edit, track):
    return f"{edit}/tracks/{urllib.parse.quote(track, safe=':')}"


def testing_code(edit, version, form_factor):
    digit, _, file_name = FORM_FACTORS[form_factor]
    uploaded = request("GET", f"{edit}/bundles").get("bundles", [])
    # A bundle can be uploaded only once, so a repeated run reuses it.
    code = pick([b["versionCode"] for b in uploaded], version, digit)
    if code:
        print(f"{form_factor}: {code} is already on Google Play")
        return code
    result = request(
        "POST",
        f"/upload{edit}/bundles?uploadType=media",
        (BUNDLES / file_name).read_bytes(),
        "application/octet-stream",
    )
    code = result["versionCode"]
    if not is_build_of(code, version, digit):
        raise PlayError(f"{file_name} has versionCode {code}, which is not {version} for {form_factor}")
    print(f"{form_factor}: uploaded {code}")
    return code


def tested_code(edit, version, form_factor):
    digit, prefix, _ = FORM_FACTORS[form_factor]
    # The form factor digit in versionCode tells phone and watch builds apart.
    releases = [r for t in list_tracks(edit) if t["track"] != f"{prefix}production" for r in t.get("releases", [])]
    codes = [int(c) for r in releases if r["status"] == "completed" for c in r.get("versionCodes", [])]
    code = pick(codes, version, digit)
    if not code:
        raise PlayError(f"{version} for {form_factor} is not in testing, so it cannot go to production")
    return code


def release(target, version, notes, restart_review, dry_run):
    edit = f"{APP_PATH}/edits/{request('POST', f'{APP_PATH}/edits', {})['id']}"
    committed = False
    try:
        for form_factor, (_, prefix, _) in FORM_FACTORS.items():
            if target == "production":
                code, track = tested_code(edit, version, form_factor), f"{prefix}production"
            else:
                find_track = internal_testing_track if target == "internal-testing" else closed_testing_track
                track = find_track(edit, prefix)
                code = testing_code(edit, version, form_factor)
            request("PUT", track_path(edit, track), {
                "track": track,
                "releases": [{
                    "name": f"{code} ({version})",
                    "versionCodes": [str(code)],
                    "status": "completed",
                    "releaseNotes": [{"language": "en-US", "text": notes}],
                }],
            })
            print(f"{form_factor}: {code} -> {track}")
        request("POST", f"{edit}:validate")
        if dry_run:
            print("Dry run: Google Play accepted the release; nothing was sent.")
            return
        behavior = "CANCEL_IN_REVIEW_AND_SUBMIT" if restart_review else "ERROR_IF_IN_REVIEW"
        request("POST", f"{edit}:commit?changesInReviewBehavior={behavior}")
        committed = True
        print(f"Sent {version} to {target}.")
        if target != "internal-testing":
            print("Once approved, publish it from Publishing overview in Play Console.")
    finally:
        if not committed:
            try:
                request("DELETE", edit)
            except PlayError as error:
                print(f"Could not discard the unfinished edit (it expires by itself): {error}")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("target", choices=["internal-testing", "closed-testing", "production"])
    parser.add_argument("version")
    parser.add_argument("--restart-review", action="store_true")
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args()

    try:
        if not re.fullmatch(r"\d{1,2}\.\d{1,2}\.\d{1,2}", args.version):
            raise PlayError(f"{args.version!r} is not a version such as 0.3.1")
        notes = sys.stdin.read().strip()
        if not 0 < len(notes) <= MAX_NOTES:
            raise PlayError(f"Release notes must have 1 to {MAX_NOTES} characters, not {len(notes)}")
        release(args.target, args.version, notes, args.restart_review, args.dry_run)
    except PlayError as error:
        print(f"::error::{' '.join(str(error).split())}")
        sys.exit(1)


if __name__ == "__main__":
    main()
