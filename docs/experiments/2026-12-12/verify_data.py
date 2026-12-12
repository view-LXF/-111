"""Offline audit of the 2026-12-12 iQOO 13 5-dimension experiment archive; does not run Android ASR."""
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

    # 1. Verify 113 offline cases + Core_49 reference consistency
    latest_val = json.loads((REPO_ROOT / "docs/latest-validation.json").read_text(encoding="utf-8"))
    ref49 = latest_val["ablation"]["samples"]
    offline = read_json("phone-offline-113.json")
    cases = offline["cases"]
    require(offline["totalCases"] == len(cases) == 113, "Offline case count must be 113")

    core49 = [c for c in cases if c["suite"] == "Core_49"]
    require(len(core49) == 49, "Core_49 count mismatch")
    for c, ref in zip(core49, ref49):
        require(c["id"] == ref["id"], "Core_49 ID mismatch")
        require(c["audioSha256"] == ref["audio_sha256"].upper(), "Core_49 SHA256 mismatch")
        require(c["hostS4Decision"] == ref["S4"], "Core_49 S4 mismatch")

    pos_c, neg_c = Counter(), Counter()
    ds_c = defaultdict(Counter)
    path_c = Counter()
    diffs = []
    for c in cases:
        ds_c[c["dataset"]][c["finalDecision"]] += 1
        path_c[c["reviewPath"]] += 1
        if c["kind"].startswith("neg"):
            neg_c[c["finalDecision"]] += 1
        else:
            pos_c[c["finalDecision"]] += 1
        if c["hostS4Decision"] != c["finalDecision"]:
            diffs.append(c["id"])

    require(offline["positiveSummary"] == {"total": 77, "AUTO": pos_c["AUTO"], "REVIEW": pos_c["REVIEW"], "MISS": pos_c["MISS"]}, "Positive summary mismatch")
    require(offline["negativeSummary"] == {"total": 36, "AUTO": neg_c["AUTO"], "REVIEW": neg_c["REVIEW"], "MISS": neg_c["MISS"]}, "Negative summary mismatch")
    require(offline["reviewPathCounts"] == dict(path_c), "Review path counts mismatch")
    require([d["id"] for d in offline["hostS4Differences"]] == diffs, "Host S4 diffs mismatch")
    require(offline["performance"]["streamMsMedian"] == statistics.median(c["streamMs"] for c in cases), "Median streamMs mismatch")
    require(offline["performance"]["maxPssKib"] == max(c["pssKib"] for c in cases), "Max PSS mismatch")

    # 2. Verify demo_clips WAVs & 34 nearfield trials
    stimuli_by_clip = {s["clip"]: s for s in build["demoClipsUsedInNearfieldAndLockedService"]}
    require(len(stimuli_by_clip) == 10, "Used demo_clips count must be 10")
    for clip, s in stimuli_by_clip.items():
        wav = REPO_ROOT / s["repoPath"]
        require(wav.is_file(), "Missing demo WAV: " + s["repoPath"])
        require(wav.stat().st_size == s["bytes"], "Demo WAV size mismatch: " + clip)
        require(digest(wav) == s["sha256"], "Demo WAV SHA256 mismatch: " + clip)
        with wave.open(str(wav), "rb") as w:
            require((w.getframerate(), w.getnchannels(), w.getsampwidth(), w.getnframes()) == (16000, 1, 2, s["frames"]), "Demo WAV format mismatch: " + clip)

    near = read_json("phone-nearfield-34.json")
    trials = near["trials"]
    require(near["totalTrials"] == len(trials) == 34, "Nearfield trial count must be 34")
    passed_count = 0
    for t in trials:
        s = stimuli_by_clip[t["clip"]]
        require(t["stimulusSha256"] == s["sha256"], "Nearfield stimulus SHA256 mismatch")
        rise = round(t["maxDbfs"] - t["floorDbfs"], 3)
        require(abs(rise - t["levelRiseDb"]) <= 0.002, "Level rise mismatch")
        passed = t["levelRiseDb"] >= 6.0
        require(t["validity"] == ("DELIVERY_SCREEN_PASSED" if passed else "INCONCLUSIVE_DELIVERY"), "Validity mismatch")
        if passed:
            passed_count += 1
        require("primary" not in t and "texts" not in t and "syntheticDecodedText" not in t, "Nearfield must not store transcripts")
    require(near["deliveryScreenPassedCount"] == passed_count, "Nearfield passed count mismatch")

    # 3. Verify 180s locked service stability
    locked = read_json("phone-locked-service-stability.json")
    ticks = locked["healthTicks"]
    require(locked["totalHealthTicks"] == len(ticks) >= 12, "Health ticks count")
    require(locked["allProcessConsistent"] and all(h["processConsistent"] for h in ticks), "Process consistency failed")
    require(locked["allZeroDiskFiles"] and all(h["diskRecordings"] == 0 and h["privateAudioFiles"] == 0 for h in ticks), "Zero-disk invariant failed")
    require(locked["asleepHealthTicks"] == sum(1 for h in ticks if h["wakefulness"] == "Asleep"), "Asleep tick count mismatch")
    require(locked["lockedPlaybackStimuliCount"] == len(locked["lockedPlaybackTrials"]) == 8, "Locked stimuli count must be 8")
    for lt in locked["lockedPlaybackTrials"]:
        require(lt["stimulusSha256"] == stimuli_by_clip[lt["clip"]]["sha256"], "Locked stimulus SHA256 mismatch")

    # 4. Verify subsystems & 4-Tab UI
    sub = read_json("phone-subsystems-integration.json")
    require(len(sub["ticketOcr"]) == 3 and all(x["matchedExpected"] for x in sub["ticketOcr"]), "Ticket OCR check")
    require(sub["pairingAndCrypto"]["roundtripPassed"] == 50 and sub["pairingAndCrypto"]["tamperRejected"] and sub["pairingAndCrypto"]["replayRejected"] and sub["pairingAndCrypto"]["expiredRejected"], "Crypto check")
    require(sub["sensorsAndPocketFilter"]["attenuation60HzDb"] < -15.0 and sub["sensorsAndPocketFilter"]["gain1000HzDb"] > -0.5, "Filter frequency response check")
    require(sub["ringBufferAndReplay"]["diskRecordingCount"] == 0 and sub["ringBufferAndReplay"]["privateDirAudioFiles"] == 0, "Subsystems zero-disk check")
    require(sub["mainActivityUiTabsCheck"]["tabs_checked"] == 4 and sub["mainActivityUiTabsCheck"]["all_pid_consistent"], "UI 4-tab check")

    # 5. Privacy & path scan across all JSON and TXT files in this directory
    forbidden_keys = {
        "texts", "primary", "recognizedTranscript", "appAudio", "appPid", "initialPid", "finalPid",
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
        f"113 offline (pos={pos_c['AUTO']}/{pos_c['REVIEW']}/{pos_c['MISS']}, neg={neg_c['AUTO']}/{neg_c['REVIEW']}/{neg_c['MISS']}); "
        f"34 nearfield ({passed_count}/34 delivered); "
        f"180s locked service ({len(ticks)} ticks, {locked['asleepHealthTicks']} Asleep, 0 disk audio); "
        "subsystems + 4-tab UI verified."
    )


if __name__ == "__main__":
    main()
