#!/usr/bin/env python3
"""ANR hunt harness for TestActivity on a real TV device (see docs/testing).

Drives launch/exit/skip cells over adb, streams logcat to a file, watches for
ANR markers, and summarises DreamTiming gaps per iteration. Test-only: it
applies pinned configs through the shell-only TestConfigReceiver and leaves
app code untouched. Debuggable (.debug) package assumed for run-as config
push; pass --package for other builds (config then uses --es path on a
shell-readable copy only if the receiver can read it).

Usage:
  python scripts/anr_watch.py --cell warm-loop --iterations 20
  python scripts/anr_watch.py --cell rapid-exit --iterations 50 --engine COMPOSE --cache off
"""

from __future__ import annotations

import argparse
import json
import random
import re
import statistics
import subprocess
import sys
import threading
import time
from pathlib import Path

TIMING_TAG = "AerialDreamTiming"
TIMING_RE = re.compile(rf"{TIMING_TAG}: ([a-zA-Z.]+);(\d+)(?:;(.*))?$")
ANR_MARKERS = (
    "ANR in ",
    "Application Not Responding",
    "Input dispatching timed out",
    "am_anr",
    "timed out waiting to wake",
    "Broadcast of Intent.*timeout",
)
TEST_ACTIVITY = "com.neilturner.aerialviews.ui.screensaver.TestActivity"


class Adb:
    def __init__(self, serial: str | None) -> None:
        self.serial = serial

    def base(self) -> list[str]:
        return ["adb"] + (["-s", self.serial] if self.serial else [])

    def run(self, *args: str, timeout: float = 30.0, stdin: bytes | None = None) -> str:
        result = subprocess.run(
            self.base() + list(args), input=stdin, capture_output=True, timeout=timeout
        )
        return result.stdout.decode("utf-8", "replace")

    def shell(self, command: str, timeout: float = 30.0) -> str:
        return self.run("shell", command, timeout=timeout)


class LogWatcher(threading.Thread):
    """Streams logcat to a file; records timing marks and ANR markers."""

    def __init__(self, adb: Adb, path: Path) -> None:
        super().__init__(daemon=True)
        self.adb = adb
        self.path = path
        self.stop_flag = threading.Event()
        self.marks: list[tuple[str, int, str]] = []
        self.incidents: list[str] = []
        self.lock = threading.Lock()

    def run(self) -> None:
        proc = subprocess.Popen(
            self.adb.base() + ["logcat", "-b", "main,system,events,crash", "-v", "threadtime"],
            stdout=subprocess.PIPE,
            stderr=subprocess.DEVNULL,
            text=True,
            encoding="utf-8",
            errors="replace",
        )
        assert proc.stdout is not None
        with self.path.open("a", encoding="utf-8") as fh:
            for line in proc.stdout:
                if self.stop_flag.is_set():
                    break
                fh.write(line)
                match = TIMING_RE.search(line)
                if match:
                    with self.lock:
                        self.marks.append((match.group(1), int(match.group(2)), match.group(3) or ""))
                if any(re.search(m, line) for m in ANR_MARKERS):
                    with self.lock:
                        self.incidents.append(line.rstrip())
        proc.terminate()

    def stop(self) -> None:
        self.stop_flag.set()

    def marks_since(self, index: int) -> list[tuple[str, int, str]]:
        with self.lock:
            return list(self.marks[index:])

    def mark_count(self) -> int:
        with self.lock:
            return len(self.marks)


def apply_config(adb: Adb, package: str, name: str, engine: str, cache: bool,
                 media: list[str], slideshow: str = "10") -> None:
    config = {
        "name": name,
        "general": {
            "playlistCache": cache,
            "screensaverEngine": engine,
            "startScreensaverOnLaunch": False,
            "shuffleVideos": False,
            "removeDuplicates": False,
            "autoTimeOfDay": False,
            "wifiOnly": False,
            "slideshowSpeed": slideshow,
            "clearPlaylistCache": True,
            "buttonRightPress": "SKIP_NEXT",
        },
        "providers": {
            "local": {
                "enabled": True,
                "searchType": "MEDIA_STORE",
                "mediaSelection": media,
                "filterEnabled": True,
                "filterFolder": "/Movies/AerialViewsBench",
            }
        },
    }
    payload = json.dumps(config)
    # Inline JSON via a single argv (subprocess list form) survives where
    # pwsh string quoting mangles it. Works for debuggable and release
    # packages alike; the receiver is shell-only and exported.
    out = adb.shell(
        f"am broadcast -n {package}/com.neilturner.aerialviews.testconfig.TestConfigReceiver "
        f"-a com.neilturner.aerialviews.testconfig.APPLY "
        f"--es json '{payload}'"
    )
    if "Broadcast completed" not in out:
        raise RuntimeError(f"config broadcast failed: {out.strip()}")
    time.sleep(2.0)  # applier is async; custom-feed style validation can lag
    adb.shell(f"am force-stop {package}")


def wait_for_mark(watcher: LogWatcher, start: int, event: str, timeout: float) -> dict | None:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        for name, ts, detail in watcher.marks_since(start):
            if name == event:
                return {"event": name, "ts": ts, "detail": detail}
        time.sleep(0.2)
    return None


def summarise_marks(marks: list[tuple[str, int, str]]) -> dict:
    first: dict[str, int] = {}
    for name, ts, _ in marks:
        first.setdefault(name, ts)
    base = first.get("app.create", min(first.values()) if first else None)
    out: dict[str, int | None] = {}
    for name, ts in first.items():
        out[name] = None if base is None else ts - base
    return out


def ensure_awake(adb: Adb, timeout: float = 10.0) -> bool:
    """Chromecast sits in mWakefulness=Asleep between cells; launches and key
    injection while asleep silently go nowhere (verified on sabrina)."""
    if "mWakefulness=Awake" in adb.shell("dumpsys power | grep -m1 mWakefulness="):
        return True
    adb.shell("input keyevent 224")  # KEYCODE_WAKEUP
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if "mWakefulness=Awake" in adb.shell("dumpsys power | grep -m1 mWakefulness="):
            return True
        time.sleep(0.5)
    return False


def is_test_activity_up(adb: Adb) -> bool:
    out = adb.shell("dumpsys activity activities | grep -m1 ResumedActivity")
    return "TestActivity" in out


def start_activity(adb: Adb, package: str, wait: bool = True) -> str:
    component = f"{package}/{TEST_ACTIVITY}"
    if wait:
        return adb.shell(f"am start -W -n {component}", timeout=30)
    adb.shell(f"am start -n {component}", timeout=15)
    return ""


def exit_screensaver(adb: Adb, watcher: LogWatcher, timeout: float = 15.0) -> bool:
    ensure_awake(adb)
    adb.shell("input keyevent 4")  # BACK always maps to EXIT in InputHelper
    deadline = time.monotonic() + timeout
    sent = 1
    while time.monotonic() < deadline:
        if not is_test_activity_up(adb):
            return True
        time.sleep(1.0)
        if sent < 3:  # a BACK sent into a busy main thread can be dropped
            adb.shell("input keyevent 4")
            sent += 1
    return False


def trigger_dream(adb: Adb, timeout: float = 45.0) -> bool:
    """Manual GTV trigger (verified on sabrina; cmd dreams needs root and
    dream_start_bench.py's settle cycle did not start a dream here):
    wake, 5s screen-off timeout, sleep key, wake key, poll dumpsys dreams."""
    ensure_awake(adb)
    adb.shell("settings put global stay_on_while_plugged_in 0")
    adb.shell("settings put system screen_off_timeout 5000")
    adb.shell("input keyevent 223")  # KEYCODE_SLEEP
    time.sleep(2)
    adb.shell("input keyevent 224")  # KEYCODE_WAKEUP
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        out = adb.shell("dumpsys dreams | grep -m1 '^mCurrentDream='")
        if "DreamRecord" in out and "null" not in out:
            return True
        time.sleep(1.0)
    return False


def dream_stopped(adb: Adb) -> bool:
    out = adb.shell("dumpsys dreams | grep -m1 '^mCurrentDream='")
    return "null" in out


def capture_incident(adb: Adb, package: str, out_dir: Path, label: str) -> None:
    """Freeze-frame artifacts BEFORE touching a hung UI. Best effort."""
    stamp = time.strftime("%H%M%S")
    prefix = out_dir / f"incident-{label}-{stamp}"
    try:
        shot = subprocess.run(adb.base() + ["exec-out", "screencap", "-p"],
                              capture_output=True, timeout=20)
        prefix.with_suffix(".png").write_bytes(shot.stdout)
    except Exception as exc:  # noqa: BLE001 - diagnostics must not crash the run
        print(f"  screenshot failed: {exc}")
    pid = adb.shell(f"pidof {package}").strip()
    for name, cmd in [
        ("dumpsys-activity", f"dumpsys activity processes {package}"),
        ("dumpsys-dreams", "dumpsys dreams"),
        ("dumpsys-cpuinfo", "dumpsys cpuinfo"),
        ("dropbox-anr", "dumpsys dropbox --print system_app_anr"),
    ]:
        try:
            prefix.with_name(prefix.name + f"-{name}.txt").write_text(
                adb.shell(cmd, timeout=30), encoding="utf-8")
        except Exception as exc:  # noqa: BLE001
            print(f"  {name} failed: {exc}")
    if pid:
        try:  # debuggable builds only; record outcome either way
            out = adb.shell(f"kill -3 {pid}", timeout=10)
            print(f"  kill -3 {pid}: {out.strip()[:120]}")
        except Exception as exc:  # noqa: BLE001
            print(f"  kill -3 failed: {exc}")


def run_cell(adb: Adb, watcher: LogWatcher, out_dir: Path, args: argparse.Namespace) -> list[dict]:
    package = args.package
    rows: list[dict] = []
    rng = random.Random(1234)
    for i in range(1, args.iterations + 1):
        ensure_awake(adb)
        mark_start = watcher.mark_count()
        incident_start = len(watcher.incidents)
        t0 = time.monotonic()
        row: dict = {"iteration": i, "cell": args.cell, "anr": False}
        try:
            if args.cell == "cold":
                adb.shell(f"am force-stop {package}")
                time.sleep(0.5)
                start_activity(adb, package, wait=True)
                hit = wait_for_mark(watcher, mark_start, "media.visible", 25)
                row["reached_first_frame"] = hit is not None
                if not exit_screensaver(adb, watcher):
                    row["exit_timeout"] = True
            elif args.cell == "warm-loop":
                if is_test_activity_up(adb):
                    adb.shell(f"am force-stop {package}")
                    time.sleep(1)
                start_activity(adb, package, wait=False)
                hit = wait_for_mark(watcher, mark_start, "media.visible", 45)
                row["reached_first_frame"] = hit is not None
                if not exit_screensaver(adb, watcher):
                    row["exit_timeout"] = True
            elif args.cell == "rapid-exit":
                delay = rng.choice([0.0, 0.2, 0.5, 1.0, 1.5, 2.5])
                start_activity(adb, package, wait=False)
                time.sleep(delay)
                row["exit_delay_s"] = delay
                row["exited"] = exit_screensaver(adb, watcher, timeout=8)
                adb.shell(f"am force-stop {package}")
                time.sleep(0.5)
            elif args.cell == "skip-storm":
                start_activity(adb, package, wait=False)
                wait_for_mark(watcher, mark_start, "media.visible", 45)
                for _ in range(args.skips):
                    adb.shell("input keyevent 22", timeout=5)  # DPAD_RIGHT -> SKIP_NEXT
                    time.sleep(0.12)
                time.sleep(3)
                row["exited"] = exit_screensaver(adb, watcher, timeout=8)
                adb.shell(f"am force-stop {package}")
                time.sleep(0.5)
            elif args.cell in ("dream-early", "dream-late"):
                adb.shell(f"am force-stop {package}")
                row["dream_started"] = trigger_dream(adb)
                if args.cell == "dream-late":
                    hit = wait_for_mark(watcher, mark_start, "media.visible", 45)
                    row["reached_first_frame"] = hit is not None
                t_exit = time.monotonic()
                adb.shell("input keyevent 4")
                deadline = time.monotonic() + 20
                row["exited"] = False
                while time.monotonic() < deadline:
                    if dream_stopped(adb):
                        row["exited"] = True
                        break
                    time.sleep(0.5)
                row["exit_s"] = round(time.monotonic() - t_exit, 2)
                if not row["exited"]:
                    adb.shell(f"am force-stop {package}")
                time.sleep(1)
            elif args.cell == "soak":
                start_activity(adb, package, wait=False)
                wait_for_mark(watcher, mark_start, "media.visible", 45)
                deadline = time.monotonic() + args.seconds
                while time.monotonic() < deadline:
                    adb.shell("input keyevent 22", timeout=5)
                    time.sleep(4)
                row["exited"] = exit_screensaver(adb, watcher, timeout=8)
            else:
                raise ValueError(f"unknown cell {args.cell}")
        except subprocess.TimeoutExpired:
            row["harness_timeout"] = True
        row["wall_s"] = round(time.monotonic() - t0, 2)
        row["marks_ms"] = summarise_marks(watcher.marks_since(mark_start))
        if len(watcher.incidents) > incident_start:
            row["anr"] = True
            if incident_start == 0:  # one freeze capture per run is enough evidence
                capture_incident(adb, package, out_dir, f"{args.cell}{i}")
            adb.shell(f"am force-stop {package}")
        rows.append(row)
        marks = row["marks_ms"]
        print(f"  {args.cell} {i}: wall={row['wall_s']}s "
              f"screen.built={marks.get('screen.built')} "
              f"media.visible={marks.get('media.visible')} "
              f"playlist={marks.get('playlist.resolved')} anr={row['anr']}"
              + (" EXIT-TIMEOUT" if row.get("exit_timeout") else ""))
    return rows


def stats(rows: list[dict], key: str) -> str:
    vals = sorted(r["marks_ms"][key] for r in rows
                  if r.get("marks_ms", {}).get(key) is not None)
    if not vals:
        return "n/a"
    return (f"median={statistics.median(vals):.0f} p90={vals[min(len(vals)-1, int(0.9*(len(vals)-1)) )]} "
            f"max={vals[-1]} n={len(vals)}")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", default=None)
    parser.add_argument("--package", default="com.neilturner.aerialviews.debug")
    parser.add_argument("--cell", choices=("cold", "warm-loop", "rapid-exit", "skip-storm", "soak",
                                           "dream-early", "dream-late"),
                        default="warm-loop")
    parser.add_argument("--iterations", type=int, default=10)
    parser.add_argument("--engine", choices=("LEGACY", "COMPOSE"), default="LEGACY")
    parser.add_argument("--cache", choices=("on", "off"), default="on")
    parser.add_argument("--media", default="VIDEOS,PHOTOS")
    parser.add_argument("--slideshow", default="10")
    parser.add_argument("--skips", type=int, default=40)
    parser.add_argument("--seconds", type=int, default=1800, help="soak duration")
    parser.add_argument("--skip-config", action="store_true", help="reuse device config")
    args = parser.parse_args()

    adb = Adb(args.serial)
    out_dir = Path("build") / "anr" / time.strftime("%Y%m%d-%H%M%S") / f"{args.cell}-{args.engine}-cache{args.cache}"
    out_dir.mkdir(parents=True, exist_ok=True)
    print(f"output: {out_dir}")

    if not args.skip_config:
        apply_config(adb, args.package, f"anr-{args.cell}",
                     args.engine, args.cache == "on",
                     [m for m in args.media.split(",") if m], args.slideshow)
        print(f"applied config engine={args.engine} cache={args.cache} media={args.media}")

    adb.run("logcat", "-b", "main,system,events,crash", "-c")
    watcher = LogWatcher(adb, out_dir / "logcat.txt")
    watcher.start()
    time.sleep(1)
    try:
        rows = run_cell(adb, watcher, out_dir, args)
    finally:
        watcher.stop()
        time.sleep(0.5)
        adb.shell(f"am force-stop {args.package}")

    (out_dir / "summary.json").write_text(
        json.dumps({"args": vars(args), "rows": rows, "incidents": watcher.incidents}, indent=2),
        encoding="utf-8")
    print("\nsummary:")
    for key in ("screen.built", "playlist.resolved", "media.visible", "video.firstFrame"):
        print(f"  {key:<18} {stats(rows, key)}")
    print(f"  ANR markers: {len(watcher.incidents)}")
    for inc in watcher.incidents[:10]:
        print(f"    {inc}")
    print(f"wrote {out_dir / 'summary.json'}")
    return 1 if watcher.incidents else 0


if __name__ == "__main__":
    sys.exit(main())
