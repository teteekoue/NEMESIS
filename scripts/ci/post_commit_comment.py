#!/usr/bin/env python3
"""Best-effort build diagnostic: post the tail of a log as a commit comment.

Used by the CI workflow when a Gradle build fails, so the failure reason is
readable from the GitHub API (step logs/artifacts are not always accessible).
Always exits 0: this must never mask the real build result.

Usage: post_commit_comment.py "<label>" <logfile>
Env: GITHUB_TOKEN, GITHUB_REPOSITORY, GITHUB_SHA, GITHUB_API_URL (optional)
"""
import json
import os
import sys
import urllib.request


def main():
    if len(sys.argv) != 3:
        print("usage: post_commit_comment.py <label> <logfile>")
        return 0
    label, logfile = sys.argv[1], sys.argv[2]
    token = os.environ.get("GITHUB_TOKEN", "")
    repo = os.environ.get("GITHUB_REPOSITORY", "")
    sha = os.environ.get("GITHUB_SHA", "")
    if not (token and repo and sha):
        print("post_commit_comment: missing GITHUB_TOKEN/GITHUB_REPOSITORY/GITHUB_SHA, skipping")
        return 0
    try:
        with open(logfile, errors="replace") as stream:
            log = stream.read()
    except OSError as exc:
        log = "(log unreadable: %s)" % exc
    fence = chr(96) * 3
    body = ("%s\n\n%s\n%s\n%s\n\n_Automatic diagnostic from GitHub Actions; "
            "full log in the gradle-logs artifact of the run._"
            % (label, fence, log[-12000:], fence))
    api = os.environ.get("GITHUB_API_URL", "https://api.github.com").rstrip("/")
    url = "%s/repos/%s/commits/%s/comments" % (api, repo, sha)
    request = urllib.request.Request(
        url,
        data=json.dumps({"body": body}).encode("utf-8"),
        method="POST",
        headers={
            "Authorization": "Bearer " + token,
            "Accept": "application/vnd.github+json",
            "Content-Type": "application/json",
            "X-GitHub-Api-Version": "2022-11-28",
        },
    )
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            print("post_commit_comment: comment posted (HTTP %s)" % response.status)
    except Exception as exc:  # noqa: BLE001 - diagnostic only
        print("post_commit_comment: failed, ignored (%s)" % exc)
    return 0


if __name__ == "__main__":
    sys.exit(main())
