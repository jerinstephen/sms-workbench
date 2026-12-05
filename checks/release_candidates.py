"""Select merged main pull requests that still need release assets."""
import json
import os
from pathlib import Path
import re


def select_candidates(releases, pulls, event_pr=None, can_sign=False):
    merged = {p["number"]: p for p in pulls if p.get("merged_at") and p["base"]["ref"] == "main"}
    published = set()
    drafts = {}
    cursor = ""
    latest_publication = ""
    for release in releases:
        match = re.fullmatch(r"merge-pr-([0-9]+)", release["tag_name"])
        if not match:
            continue
        number = int(match[1])
        if release["draft"]:
            drafts[number] = release
        else:
            published.add(number)
            if number in merged and release["published_at"] > latest_publication:
                latest_publication = release["published_at"]
                cursor = merged[number]["merged_at"]

    candidates = []
    for number, pull in sorted(merged.items(), key=lambda item: (item[1]["merged_at"], item[0])):
        if number in published or (event_pr is not None and number != event_pr):
            continue
        draft = drafts.get(number)
        if draft:
            # A completed unsigned draft needs another build only when signing becomes available.
            assets = {asset["name"] for asset in draft["assets"] if asset.get("state") == "uploaded"}
            if (not can_sign and draft["target_commitish"] == pull["merge_commit_sha"]
                    and {"metadata.json", "SHA256SUMS", "release-notes.md"} <= assets
                    and any(name.endswith("-sideload-UNSIGNED.apk") for name in assets)
                    and sum(name.endswith("-UNSIGNED.aab") for name in assets) == 2):
                continue
        elif event_pr is None and pull["merged_at"] < cursor:
            continue
        candidates.append({"number": number, "sha": pull["merge_commit_sha"], "tag": f"merge-pr-{number}"})
    return candidates[:200]


if __name__ == "__main__":
    releases = json.loads(Path("releases.json").read_text())
    pulls = json.loads(Path("pulls.json").read_text())
    event_pr = int(os.environ["PR"]) if os.environ.get("PR") else None
    candidates = select_candidates(releases, pulls, event_pr, os.environ["CAN_SIGN"] == "true")
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
        print("prs=" + json.dumps(candidates, separators=(",", ":")), file=output)
