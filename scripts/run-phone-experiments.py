"""Host runner for EchoGuard debug Android phone experiments over ADB."""
from __future__ import annotations

import argparse
import array
import datetime
import hashlib
import json
import os
import subprocess
import sys
import tempfile
import time
import wave
from collections.abc import Iterator
from contextlib import suppress
from pathlib import Path

try:
    import winsound
except ImportError:  # pragma: no cover - Windows speaker playback only
    winsound = None

DEFAULT_NEARFIELD_CLIPS = [
    "control_a38",
    "control_a380",
    "control_b38",
    "a38_noisy",
    "control_38",
    "a38_noisy",
    "control_b38",
    "control_a38",
    "control_38",
    "control_a380",
]
PLAYBACK_MODES = ("nearfield", "locked_service")


def iso_now() -> str:
    return datetime.datetime.now().astimezone().isoformat(timespec="milliseconds")


def adb_cmd(adb: str, transport: str | None, *args: str) -> list[str]:
    base = [adb]
    if transport:
        if transport.startswith("serial:"):
            base += ["-s", transport.removeprefix("serial:")]
        else:
            base += ["-t", transport]
    return base + list(args)


def adb_check(adb: str, transport: str | None, *args: str, timeout: int = 20) -> str:
    return subprocess.check_output(
        adb_cmd(adb, transport, *args),
        encoding="utf-8",
        errors="replace",
        timeout=timeout,
    )


def play_wav(path: Path, scale: float = 1.0) -> tuple[int, str]:
    if winsound is None:
        raise RuntimeError("Speaker playback requires Windows winsound")
    sha = hashlib.sha256(path.read_bytes()).hexdigest().upper()
    if abs(scale - 1.0) < 1e-6:
        t0 = time.perf_counter()
        winsound.PlaySound(str(path), winsound.SND_FILENAME | winsound.SND_NODEFAULT)
        return round((time.perf_counter() - t0) * 1000), sha

    with wave.open(str(path), "rb") as src:
        params = src.getparams()
        raw = src.readframes(src.getnframes())
    samples = array.array("h")
    samples.frombytes(raw)
    if sys.byteorder != "little":
        samples.byteswap()
    for idx, val in enumerate(samples):
        scaled = int(round(val * scale))
        if scaled > 32767:
            scaled = 32767
        elif scaled < -32768:
            scaled = -32768
        samples[idx] = scaled
    if sys.byteorder != "little":
        samples.byteswap()

    with tempfile.NamedTemporaryFile(suffix=".wav", delete=False) as tmp:
        tmp_path = Path(tmp.name)
    try:
        with wave.open(str(tmp_path), "wb") as dst:
            dst.setparams(params)
            dst.writeframes(samples.tobytes())
        t0 = time.perf_counter()
        winsound.PlaySound(str(tmp_path), winsound.SND_FILENAME | winsound.SND_NODEFAULT)
        return round((time.perf_counter() - t0) * 1000), sha
    finally:
        tmp_path.unlink(missing_ok=True)


def query_battery(adb: str, transport: str | None) -> str:
    return adb_check(
        adb,
        transport,
        "shell",
        'dumpsys battery | grep -E "USB powered:|  level:|  temperature:|  status:"',
    )


def query_wakefulness(adb: str, transport: str | None) -> str:
    return adb_check(adb, transport, "shell", "dumpsys power | grep mWakefulness=").strip()


def playback_steps(inst_args: dict[str, str]) -> Iterator[tuple[str, int | None]]:
    """The two microphone probes emit one result before requesting the next clip."""
    yield "ready", None
    request, result = "play", "result"
    if inst_args["mode"] == "locked_service":
        yield "ready_for_lock", None
        request, result = "lock_play", "lock_trial_result"
    for trial in range(int(inst_args["count"])):
        yield request, trial
        yield result, trial


def check_playback_step(steps: Iterator[tuple[str, int | None]], row: dict) -> None:
    event = row.get("event")
    if event not in ("ready", "ready_for_lock", "play", "result", "lock_play", "lock_trial_result"):
        return  # Health ticks and host log entries may occur between trials.
    expected, trial = next(steps, (None, None))
    index = row.get("trial" if event in ("lock_play", "lock_trial_result") else "i")
    if event != expected or (trial is not None and (type(index) is not int or index != trial)):
        raise RuntimeError("Unexpected playback sequence. Do not replay without checking the log.")


def check_lock_schedule(inst_args: dict[str, str]) -> None:
    # The phone skips malformed integers and waits for every scheduled trial, even past durationSec.
    times = inst_args.get("schedule", "").split(",")
    if len(times) != int(inst_args["count"]) or any(not t.isascii() or not t.isdecimal() for t in times):
        raise ValueError("Expected one integer schedule time per clip")
    seconds = list(map(int, times))
    duration = int(inst_args.get("durationSec", "180"))
    if not seconds[-1] < duration <= 2**31 - 1 or any(a >= b for a, b in zip(seconds, seconds[1:])):
        raise ValueError("Expected an increasing schedule within the lock duration")


def validate_result(inst_args: dict[str, str], events: list[dict], status: str, code: int) -> None:
    """The adb client can exit 0 even if the Android instrumentation itself failed."""
    if code or status != "INSTRUMENTATION_CODE: -1":
        raise RuntimeError(f"Incomplete Android run (adb {code}, {status or 'no final status'}). Check recorded output.")
    if len([e for e in events if e.get("event") == "ready"]) != 1:
        raise RuntimeError("Expected one Android ready event")
    if inst_args["mode"] == "notification_actions":
        results = [e for e in events if e.get("event") == "action_result"]
        if len(results)!=1 or results[0].get("feedbackCount")!=1:
            raise RuntimeError("Missing notification check")
    if inst_args["mode"] == "quiet_wait":
        res = [e for e in events if e.get("event") == "quiet_wait_result"]
        if len(res)!=1 or [v["reason"] for v in res[0]["runs"]]!=["pause","remove","disable","expire","notification"]:
            raise RuntimeError("Missing quiet-wait checks")
    if inst_args["mode"] in PLAYBACK_MODES:
        steps = playback_steps(inst_args)
        for row in events:
            check_playback_step(steps, row)
        if next(steps, None) is not None:
            raise RuntimeError("Incomplete playback sequence")
    if inst_args["mode"] == "nearfield":
        for row in events:
            if row["event"] == "result" and (row.get("decision") not in {"AUTO","REVIEW","MISS"} or
                    row.get("strictQueue") != (inst_args["strictQueue"]=="true") or row.get("primary") is not None):
                raise RuntimeError("Wrong nearfield mode or result")
    if inst_args["mode"] != "offline":
        return
    results = [e for e in events if e.get("event") == "result"]
    first, count = int(inst_args["first"]), int(inst_args["count"])
    if [r.get("i") for r in results] != list(range(first, first+count)) or count < 1:
        raise RuntimeError("Missing, duplicated or out-of-order offline results")
    for r in results:
        if r.get("suite") != inst_args["suite"] or r.get("decision") not in {"AUTO","REVIEW","MISS"}:
            raise RuntimeError("Wrong suite or invalid Android decision")
        if r.get("strictQueue") != (inst_args["strictQueue"] == "true"):
            raise RuntimeError("Android queue policy does not match command")
        if r.get("letterReview", False) != (inst_args.get("letterReview") == "true"):
            raise RuntimeError("Android letter review does not match command")


def require_capture_consent(package: str, inst_args: dict[str, str]) -> None:
    if inst_args['mode'] in ('nearfield', 'quiet_wait', 'locked_service'):
        if package != 'com.echoguard.app.experiment' or inst_args.get('micConsent') != 'true':
            raise ValueError('Microphone tests require an isolated experimental build and explicit consent')


def run_instrument(
    adb: str,
    transport: str | None,
    package: str,
    output: Path,
    inst_args: dict[str, str],
    clips: list[Path] | None = None,
    scale: float = 1.0,
    lock_screen: bool = False,
) -> None:
    require_capture_consent(package, inst_args)
    steps = playback_steps(inst_args) if inst_args["mode"] in PLAYBACK_MODES else None
    if steps is not None and (not clips or len(clips) != int(inst_args['count']) or not 0 < scale <= 1):
        raise ValueError('Expected one playback clip per trial and a volume scale in (0, 1]')
    if inst_args["mode"] == "locked_service":
        check_lock_schedule(inst_args)
    output.parent.mkdir(parents=True, exist_ok=True)
    if output.exists():
        prior = output.with_name(output.name + "." + str(time.time_ns()) + ".bak")
        output.replace(prior)
    events: list[dict] = []
    status = ""

    def record(obj: dict) -> None:
        obj["host_time"] = iso_now()
        with output.open("a", encoding="utf-8", newline="\n") as f:
            f.write(json.dumps(obj, ensure_ascii=False) + "\n")
        print(json.dumps(obj, ensure_ascii=False)[:220], flush=True)

    record({"event": "begin", "battery": query_battery(adb, transport)})

    cmd = adb_cmd(adb, transport, "shell", "am", "instrument", "-w", "-r")
    for k, v in inst_args.items():
        cmd += ["-e", k, str(v)]
    cmd.append(f"{package}/com.echoguard.app.testing.PhoneExperimentInstrumentation")

    def handle_line(line: str) -> None:
        nonlocal status
        if "INSTRUMENTATION_STATUS: data=" in line:
            data = json.loads(line.split("data=", 1)[1])
            if data.get("event") == "health_tick" and lock_screen:
                data["wakefulness"] = query_wakefulness(adb, transport)
                data["battery"] = query_battery(adb, transport)
            events.append(data)
            record(data)

            ev = data.get("event")
            if steps is not None:
                # Checking only at the end would allow an unplanned replay.
                check_playback_step(steps, data)
            if ev == "ready":
                st = adb_check(
                    adb,
                    transport,
                    "shell",
                    "am",
                    "start",
                    "-W",
                    "--user",
                    "0",
                    "-n",
                    f"{package}/com.echoguard.app.testing.PhoneExperimentActivity",
                )
                record({"event": "screen", "status": st.strip()})
            elif ev == "ready_for_lock" and lock_screen:
                time.sleep(0.6)
                adb_check(adb, transport, "shell", "input", "keyevent", "223")
                time.sleep(1.0)
                record({"event": "screen_locked", "wakefulness": query_wakefulness(adb, transport)})
            elif ev in ("play", "lock_play"):
                if steps is None or clips is None or status:
                    raise RuntimeError("Unexpected playback request. Do not replay without checking the log.")
                idx = data["i" if ev == "play" else "trial"]
                wav_path = clips[idx]
                time.sleep(0.84)
                sha = hashlib.sha256(wav_path.read_bytes()).hexdigest().upper()
                record({"event": "speaker_start", "i": idx, "clip": wav_path.stem, "scale": scale, "sha256": sha})
                play_ms, _ = play_wav(wav_path, scale=scale)
                record({"event": "speaker_finish", "i": idx, "play_ms": play_ms})
        elif "INSTRUMENTATION_STATUS_CODE:" not in line and line.strip():
            if line.startswith("INSTRUMENTATION_CODE:"):
                status = line.strip()
            record({"event": "instrument", "text": line.strip()})

    proc = subprocess.Popen(
        cmd,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        encoding="utf-8",
        errors="replace",
        bufsize=1,
    )
    assert proc.stdout is not None
    code = None
    try:
        for line in proc.stdout:
            handle_line(line)
        code = proc.wait()
        validate_result(inst_args, events, status, code)
    except BaseException as exc:
        # Also reap the host client on Ctrl+C. Android may still be recording.
        if code is None:
            proc.kill()
            proc.wait()
        with suppress(OSError, ValueError):  # Logging itself may have failed.
            record({"event": "aborted", "error": type(exc).__name__, "device_state": "unconfirmed"})
        raise
    finally:
        proc.stdout.close()

    record({"event": "end", "battery": query_battery(adb, transport)})


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default=os.environ.get("EG_ADB", "adb"))
    device = parser.add_mutually_exclusive_group()
    device.add_argument("--transport", default=os.environ.get("EG_TRANSPORT"), help="Numeric ADB transport ID")
    device.add_argument("--serial", help="ADB device serial, e.g. emulator-5580")
    parser.add_argument("--package", default="com.echoguard.app")
    parser.add_argument("--repo-root", type=Path, default=Path(__file__).resolve().parent.parent)
    sub = parser.add_subparsers(dest="command", required=True)

    p_off = sub.add_parser("offline")
    p_off.add_argument("--suite", default="bundled")
    p_off.add_argument("--strict-queue", default="on", choices=("on","off"))
    p_off.add_argument("--letter-review", default="off", choices=("on","off"))
    p_off.add_argument("--first", type=int, default=0)
    p_off.add_argument("--count", type=int, required=True)
    p_off.add_argument("--output", type=Path, required=True)

    p_mic = sub.add_parser("nearfield")
    p_mic.add_argument("--targets", default="A38")
    p_mic.add_argument("--strict-queue", default="on", choices=("on","off"))
    p_mic.add_argument("--clips", nargs="*", default=DEFAULT_NEARFIELD_CLIPS)
    p_mic.add_argument("--scale", type=float, default=1.0)
    p_mic.add_argument("--output", type=Path, required=True)

    p_sub = sub.add_parser("subsystems")
    p_sub.add_argument("--output", type=Path, required=True)

    p_actions = sub.add_parser("notification-actions", help="Exercise actions with synthetic PCM and real notifications")
    p_actions.add_argument("--output", type=Path, required=True)

    p_quiet = sub.add_parser("quiet-wait", help="Real microphone service, use only with consent on an empty .experiment install")
    p_quiet.add_argument("--output", type=Path, required=True)

    p_lock = sub.add_parser("locked-service")
    p_lock.add_argument("--duration", type=int, default=180)
    p_lock.add_argument("--schedule", default="10,31,52,73,94,115,136,157")
    p_lock.add_argument("--clips", nargs="+", required=True)
    p_lock.add_argument("--scale", type=float, default=1.0)
    p_lock.add_argument("--output", type=Path, required=True)

    for capture in (p_mic, p_quiet, p_lock):
        capture.add_argument('--consent', action='store_true', required=True,
                             help='Confirm permission for this microphone test from everyone present')
    args = parser.parse_args()
    if getattr(args, 'consent', False) and args.package != 'com.echoguard.app.experiment':
        parser.error('Use --package com.echoguard.app.experiment for microphone tests')
    if args.serial:
        args.transport = "serial:" + args.serial
    if args.command == "offline" and (args.first < 0 or args.count < 1):
        parser.error("--first must be nonnegative and --count positive")
    if args.command == "offline" and args.letter_review == "on" and args.strict_queue == "off":
        parser.error("Letter review requires strict queue matching")
    clips_dir = args.repo_root / "app/src/main/assets/demo_clips"

    if args.command == "offline":
        run_instrument(
            args.adb,
            args.transport,
            args.package,
            args.output,
            {"mode": "offline", "suite": args.suite, "first": str(args.first), "count": str(args.count),
             "strictQueue": str(args.strict_queue == "on").lower(),
             "letterReview": str(args.letter_review == "on").lower()},
        )
    elif args.command == "nearfield":
        if not args.clips or not 0 < args.scale <= 1:
            parser.error("--clips cannot be empty and --scale must be greater than zero and at most one")
        clip_paths = [clips_dir / f"{name}.wav" for name in args.clips]
        for p in clip_paths:
            if p.parent.resolve()!=clips_dir.resolve() or not p.is_file():
                parser.error("Use an existing bundled WAV")
        run_instrument(
            args.adb,
            args.transport,
            args.package,
            args.output,
            {"mode": "nearfield", "micConsent": "true", "targets": args.targets, "first": "0", "count": str(len(clip_paths)),
             "strictQueue": str(args.strict_queue=="on").lower(), "letterReview": "false"},
            clips=clip_paths,
            scale=args.scale,
        )
    elif args.command == "subsystems":
        run_instrument(
            args.adb,
            args.transport,
            args.package,
            args.output,
            {"mode": "subsystems", "count": "1"},
        )
    elif args.command == "notification-actions":
        if args.package != "com.echoguard.app.experiment":
            parser.error("Use an empty .experiment installation with notification permission")
        run_instrument(args.adb, args.transport, args.package, args.output,
                       {"mode": "notification_actions", "count": "3"})
    elif args.command == "quiet-wait":
        if args.package != "com.echoguard.app.experiment":
            parser.error("Use an empty .experiment installation with microphone and notification permissions")
        run_instrument(args.adb, args.transport, args.package, args.output,
                       {"mode": "quiet_wait", "micConsent": "true", "count": "5"})
    elif args.command == "locked-service":
        clip_paths = [clips_dir / f"{name}.wav" for name in args.clips]
        for p in clip_paths:
            assert p.is_file(), f"Missing clip: {p}"
        run_instrument(
            args.adb,
            args.transport,
            args.package,
            args.output,
            {"mode": "locked_service", "micConsent": "true", "durationSec": str(args.duration),
             "schedule": args.schedule, "count": str(len(clip_paths))},
            clips=clip_paths,
            scale=args.scale,
            lock_screen=True,
        )


if __name__ == "__main__":
    main()
