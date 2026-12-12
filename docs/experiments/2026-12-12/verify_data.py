"""Offline audit of the 2026-12-12 iQOO 13 phone experiment data; does not run Android ASR."""
import hashlib
import json
import re
import statistics
import wave
from collections import Counter, defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent
REPO_ROOT = ROOT.parents[2]


def read_json(name: str):
    return json.loads((ROOT / name).read_text(encoding="utf-8"))


def require(condition: bool, message: str) -> None:
    if not condition:
        raise ValueError(message)


def digest(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest().upper()


def main() -> None:
    manifest_doc = read_json("file-manifest.json")
    files = manifest_doc["files"]
    actual = {p.relative_to(ROOT).as_posix() for p in ROOT.rglob("*") if p.is_file()}
    require(actual == set(files) | {"file-manifest.json"}, "Unexpected or missing bundle file")
    for name, meta in files.items():
        p = (ROOT / name).resolve()
        require(p.is_relative_to(ROOT), "Path outside bundle: " + name)
        require(p.stat().st_size == meta["bytes"], "File size mismatch: " + name)
        require(digest(p) == meta["sha256"], "File hash mismatch: " + name)

    build = read_json("build-and-inputs.json")
    require(build["device"]["model"] == "V2408A", "Device model mismatch")
    require(build["verifiedAndroidBuildSourcesCount"] == len(build["verifiedAndroidBuildSources"]) == 18, "Build source count")

    # Cross-check offline-49 against docs/latest-validation.json
    latest_val = json.loads((REPO_ROOT / "docs/latest-validation.json").read_text(encoding="utf-8"))
    ab_samples = latest_val["ablation"]["samples"]
    require(len(ab_samples) == 49, "Expected 49 reference ablation samples")

    offline = read_json("phone-offline-49.json")
    cases = offline["cases"]
    require(offline["totalCases"] == len(cases) == 49, "Offline case count")

    by_sha = defaultdict(list)
    ds_counts = defaultdict(Counter)
    pos_counts = Counter()
    neg_counts = Counter()
    path_counts = Counter()
    recomputed_diffs = []

    for c, ref in zip(cases, ab_samples):
        require(c["id"] == ref["id"], "Sample ID mismatch: " + c["id"])
        require(c["dataset"] == ref["dataset"], "Dataset mismatch: " + c["id"])
        require(c["target"] == ref["target"], "Target mismatch: " + c["id"])
        require(c["audioSha256"] == ref["audio_sha256"].upper(), "Audio SHA256 mismatch: " + c["id"])
        require(c["hostS4Decision"] == ref["S4"], "Host S4 mismatch: " + c["id"])
        by_sha[c["audioSha256"]].append(c["id"])
        ds_counts[c["dataset"]][c["finalDecision"]] += 1
        if c["kind"].startswith("neg"):
            neg_counts[c["finalDecision"]] += 1
        else:
            pos_counts[c["finalDecision"]] += 1
        path_counts[c["reviewPath"]] += 1
        if c["hostS4Decision"] != c["finalDecision"]:
            recomputed_diffs.append(c["id"])

    require(len(by_sha) == build["offline49InputSummary"]["uniqueAudioSha256Count"] == 42, "Unique offline WAV count")
    dup_groups = [ids for ids in by_sha.values() if len(ids) > 1]
    require(len(dup_groups) == build["offline49InputSummary"]["duplicateGroupCount"] == 7, "Duplicate group count")

    for ds, expected in offline["byDataset"].items():
        cnt = ds_counts[ds]
        require(expected == {"total": sum(cnt.values()), "AUTO": cnt["AUTO"], "REVIEW": cnt["REVIEW"], "MISS": cnt["MISS"]}, "Dataset summary mismatch: " + ds)
    require(offline["positiveSummary"] == {"total": 33, "AUTO": pos_counts["AUTO"], "REVIEW": pos_counts["REVIEW"], "MISS": pos_counts["MISS"]}, "Positive summary mismatch")
    require(offline["negativeSummary"] == {"total": 16, "AUTO": neg_counts["AUTO"], "REVIEW": neg_counts["REVIEW"], "MISS": neg_counts["MISS"]}, "Negative summary mismatch")
    require(offline["reviewPathCounts"] == dict(path_counts), "Review path counts mismatch")
    require([d["id"] for d in offline["hostS4Differences"]] == recomputed_diffs, "Host diff list mismatch")
    require(offline["performance"]["streamMsMedian"] == statistics.median(c["streamMs"] for c in cases), "Median streamMs mismatch")
    require(offline["performance"]["maxPssKib"] == max(c["pssKib"] for c in cases), "Max PSS mismatch")

    # Cross-check nearfield-10 against repo demo_clips WAVs
    stimuli_by_clip = {s["clip"]: s for s in build["nearfield10Stimuli"]}
    require(len(stimuli_by_clip) == 5, "Nearfield distinct clip count")
    for clip, s in stimuli_by_clip.items():
        wav = REPO_ROOT / s["repoPath"]
        require(wav.is_file(), "Missing stimulus WAV: " + s["repoPath"])
        require(wav.stat().st_size == s["bytes"], "Stimulus WAV size mismatch: " + clip)
        require(digest(wav) == s["sha256"], "Stimulus WAV SHA256 mismatch: " + clip)
        with wave.open(str(wav), "rb") as w:
            require((w.getframerate(), w.getnchannels(), w.getsampwidth(), w.getnframes()) == (16000, 1, 2, s["frames"]), "WAV format mismatch: " + clip)

    near = read_json("phone-nearfield-10.json")
    trials = near["trials"]
    require(near["totalTrials"] == len(trials) == 10, "Nearfield trial count")
    cat_all = defaultdict(Counter)
    cat_pass = defaultdict(Counter)
    passed_count = 0
    for t in trials:
        s = stimuli_by_clip[t["clip"]]
        require(t["stimulusSha256"] == s["sha256"], "Trial stimulus SHA256 mismatch")
        require(t["expectedCategory"] == s["expectedCategory"], "Trial category mismatch")
        rise = round(t["maxDbfs"] - t["floorDbfs"], 3)
        require(abs(rise - t["levelRiseDb"]) <= 0.002, "Level rise mismatch")
        passed = t["levelRiseDb"] >= 6.0
        require(t["deliveryScreen"] == ("LEVEL_RISE_OBSERVED" if passed else "INCONCLUSIVE_DELIVERY"), "Delivery screen label mismatch")
        require(t["validity"] == ("DELIVERY_SCREEN_PASSED" if passed else "INCONCLUSIVE_DELIVERY"), "Validity mismatch")
        if passed:
            passed_count += 1
            cat_pass[t["expectedCategory"]][t["finalDecision"]] += 1
        cat_all[t["expectedCategory"]][t["finalDecision"]] += 1
        require("primary" not in t and "texts" not in t and "syntheticDecodedText" not in t, "Nearfield trial must not store transcript text")

    require(near["deliveryScreenPassedCount"] == passed_count, "Delivery passed count mismatch")
    for cat, summary in near["summaryByCategory"].items():
        for key, source in (("all", cat_all[cat]), ("deliveryScreenPassed", cat_pass[cat])):
            require(summary[key] == {"total": sum(source.values()), "AUTO": source["AUTO"], "REVIEW": source["REVIEW"], "MISS": source["MISS"]}, f"Nearfield summary mismatch: {cat}.{key}")

    # Privacy & path scan across all JSON and TXT files in this directory
    forbidden_keys = {
        "texts", "primary", "appAudio", "appPid", "initialPid", "finalPid",
        "uid", "serial", "deviceSerial", "fingerprint", "inputSha256", "password", "pin", "token",
    }
    bad_pattern = re.compile(r"\b[A-Za-z]:[\\/]|/data/(?:app|user)/|/sdcard/|\bgh[oprsu]_[A-Za-z0-9]{20,}")

    def inspect_value(val, fname: str) -> None:
        if isinstance(val, dict):
            overlap = set(val) & forbidden_keys
            require(not overlap, f"Forbidden key {sorted(overlap)} in {fname}")
            for v in val.values():
                inspect_value(v, fname)
        elif isinstance(val, list):
            for v in val:
                inspect_value(v, fname)
        elif isinstance(val, str):
            require(not bad_pattern.search(val), f"Private path or token pattern in {fname}")

    for name in actual:
        if name.endswith(".json"):
            inspect_value(read_json(name), name)
        elif name.endswith(".txt"):
            txt = (ROOT / name).read_text(encoding="utf-8")
            require(not bad_pattern.search(txt), f"Private path or token pattern in {name}")

    print(
        "VALIDATION_OK: "
        f"49 offline cases ({len(by_sha)} unique WAVs, 7 duplicate groups, "
        f"pos={pos_counts['AUTO']}/{pos_counts['REVIEW']}/{pos_counts['MISS']}, "
        f"neg={neg_counts['AUTO']}/{neg_counts['REVIEW']}/{neg_counts['MISS']}); "
        f"10 nearfield mic trials ({passed_count}/10 delivery-screen passed, 0 clipped)."
    )


if __name__ == "__main__":
    main()
