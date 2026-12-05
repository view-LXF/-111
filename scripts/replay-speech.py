"""Replay the exact retained synthetic audio through a built speech probe."""
import argparse
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parent.parent


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--corpus", required=True, type=Path)
    parser.add_argument("--desktop-build", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    probe = args.desktop_build / "SpeechAblationProbe.exe"
    runtime = args.desktop_build / "speech-runtime/bin"
    assert probe.is_file() and (runtime / "libvosk.dll").is_file(), "Build the speech tests first"
    rows = []
    for line in (args.corpus / "manifest.tsv").read_text(encoding="utf-8-sig").splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        fields = line.split("\t")
        audio = args.corpus / Path(fields[6]).name
        assert audio.is_file(), audio
        fields[6] = str(audio.resolve())
        rows.append("\t".join(fields))
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="EchoGuardReplay_") as temp:
        manifest = Path(temp) / "manifest.tsv"
        manifest.write_text("\n".join(rows), encoding="utf-8")
        return subprocess.run([str(probe.resolve()), str(ROOT), str(runtime.resolve()),
                               str(manifest), str(args.output.resolve())], check=False).returncode


if __name__ == "__main__":
    raise SystemExit(main())
