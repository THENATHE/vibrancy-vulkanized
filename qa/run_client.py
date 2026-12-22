"""Launch an isolated Fabric 26.4 test client on a private Xvfb display and run one QA scenario.

Usage: python3 -I qa/run_client.py <label> <scenario> [--api vulkan|opengl] [--validation] [--size WxH] [--distance N]
                                   [--extra-jar PATH ...] [--prop KEY=VALUE ...]
                                   [--pack PATH ...] [--jvm-arg=ARG ...] [--heap SIZE] [--processors N]

Scenarios are listed in src/clientqa/.../VibrancyQa.java. The client has Fabric API, Fabric Language Kotlin, Sodium, the
mod and the QA driver.

The client starts its own Xvfb on a free display (:120 and up) with an environment that has no Wayland variables,
X11 forced for SDL and GLFW, and a private empty XDG_RUNTIME_DIR, so no window can open on the desktop session.
Xvfb only offers software OpenGL. With --gpu-display the display is a headless gamescope instead, which draws nothing on the
desktop either and gives OpenGL the real GPU.
The first check after launch reads /proc/<pid>/environ to confirm it. Results go to qa/runs/<label>: console.log,
qa-result.json, run-summary.json and screenshots/.
"""
import argparse
import atexit
import hashlib
import json
import os
import shutil
import subprocess
import tempfile
import time
import zipfile
from pathlib import Path

QA = Path(__file__).resolve().parent
PROJECT = QA.parent
META = Path.home() / ".local/share/ModrinthApp/meta"
MODULES = Path.home() / ".gradle/caches/modules-2/files-2.1"
JAVA = Path.home() / ".gradle/jdks/microsoft-25-amd64-linux.2/bin/java"
VERSION = (PROJECT / "gradle.properties").read_text().split("mod_version=")[1].split()[0]
FORBIDDEN = ("WAYLAND_DISPLAY", "WAYLAND_SOCKET", "EGL_PLATFORM")

parser = argparse.ArgumentParser()
parser.add_argument("label")
parser.add_argument("scenario")
parser.add_argument("--mod-jar", default=str(PROJECT / f"build/libs/vibrancy-vulkanized-{VERSION}.jar"))
parser.add_argument("--qa-jar", default=str(PROJECT / "build/qa/vibrancy-vulkanized-clientqa-1.jar"), help="the test driver, for comparing with an older build")
parser.add_argument("--api", default="vulkan", choices=("vulkan", "opengl"))
parser.add_argument("--validation", action="store_true", help="core and synchronisation checks; needs the Khronos layer")
parser.add_argument("--layer-path", help="folder with VkLayer_khronos_validation.json, when it isn't installed")
parser.add_argument("--size", default="854x480")
parser.add_argument("--distance", type=int, default=4)
parser.add_argument("--max-fps", type=int, default=60)
parser.add_argument("--username", default="VibrancyTester")
parser.add_argument("--extra-jar", action="append", default=[])
parser.add_argument("--pack", action="append", default=[], help="a resource pack to have switched on from the start, topmost last")
parser.add_argument("--kotlin-jar", help="a Fabric Language Kotlin jar in place of the one built against")
parser.add_argument("--prop", action="append", default=[])
parser.add_argument("--jvm-prop", action="append", default=[], help="KEY=VALUE for a system property of the mod, such as vibrancy.rt.simulateMissing=true")
parser.add_argument("--setting", action="append", default=[], help="ID=JSON to have in the mod's config file from the start, such as rayTracing.enabled=true")
parser.add_argument("--jvm-arg", action="append", default=[], help="another argument for Java, such as --jvm-arg=-Xlog:gc")
parser.add_argument("--heap", default="2G")
parser.add_argument("--processors", type=int, default=4, help="how many processor threads Java may count on, 0 for all")
parser.add_argument("--prepare-only", action="store_true", help="set up the folder and write the command to launch.json without starting anything")
parser.add_argument("--gpu-display", action="store_true", help="headless gamescope in place of Xvfb, for OpenGL on the GPU")
parser.add_argument("--env", action="append", default=[], help="KEY=VALUE for the client, such as Mesa overrides")
parser.add_argument("--game", default="26.4", help="the game version to run, from the launcher's files")
args = parser.parse_args()


def artifact(group, name, version):
    return next((MODULES / group / name / version).glob(f"*/{name}-{version}.jar"))


profile = f"{args.game}-0.20.1"
info = json.loads((META / "versions" / profile / f"{profile}.json").read_text())
# The launcher keeps the game jar under the bare version, or only beside the Fabric profile.
game_jar = META / "versions" / args.game / f"{args.game}.jar"
classpath = [game_jar if game_jar.is_file() else META / "versions" / profile / f"{profile}.jar"]
for library in info["libraries"]:
    download = library.get("downloads", {}).get("artifact", {})
    if download.get("path"):
        path = META / "libraries" / download["path"]
    else:
        group, name, version = library["name"].split(":")[:3]
        path = META / "libraries" / group.replace(".", "/") / name / version / f"{name}-{version}.jar"
    if path.is_file() and "-natives-" not in path.name:
        classpath.append(path)

game = QA / "runs" / args.label
# "data" holds Fabric's record of default packs it already switched on; a fresh profile needs it gone too.
for folder in ("config", "saves", "screenshots", "mods", "resourcepacks", "qa-out", "data"):
    if (game / folder).exists():
        shutil.rmtree(game / folder)
(game / "mods").mkdir(parents=True)
kotlin = Path(args.kotlin_jar) if args.kotlin_jar else artifact("maven.modrinth", "fabric-language-kotlin", "1.13.12+kotlin.2.4.0")
mods = [Path(args.qa_jar),
        artifact("net.fabricmc.fabric-api", "fabric-api", "0.169.2+26.4"),
        artifact("net.fabricmc.fabric-api", "fabric-client-gametest-api-v1", "6.0.25+fae1020b72"),
        kotlin,
        artifact("net.caffeinemc", "sodium-fabric", "0.9.4+mc26.4"),
        Path(args.mod_jar)]
mods += [Path(extra) for extra in args.extra_jar]
for mod in mods:
    shutil.copy2(mod, game / "mods" / mod.name)
options = (f"guiScale:2\npauseOnLostFocus:false\nrenderDistance:{args.distance}\n"
           f"simulationDistance:5\nmaxFps:{args.max_fps}\nonboardAccessibility:false\nrenderClouds:\"false\"\nfov:0.0\n"
           "enableVsync:false\ninactivityFpsLimit:\"minimized\"\nskipMultiplayerWarning:true\njoinedFirstServer:true\ntutorialStep:none\n")
if args.pack:
    (game / "resourcepacks").mkdir()
    for pack in map(Path, args.pack):
        (shutil.copytree if pack.is_dir() else shutil.copy2)(pack, game / "resourcepacks" / pack.name)
    options += f"resourcePacks:{json.dumps(['vanilla'] + ['file/' + Path(pack).name for pack in args.pack])}\n"
(game / "options.txt").write_text(options)
if args.setting:
    (game / "config").mkdir()
    chosen = {key: json.loads(value) for key, value in (entry.split("=", 1) for entry in args.setting)}
    (game / "config/vibrancy_vulkanized.json").write_text(json.dumps(chosen, indent=2))
for stale in ("qa-result.json", "run-summary.json"):
    (game / stale).unlink(missing_ok=True)


def extract_natives():
    """Unpacks the Linux natives listed for the game version into qa/runs/natives-<version>, from the launcher's library files."""
    target = QA / "runs" / f"natives-{args.game}"
    target.mkdir(parents=True, exist_ok=True)
    for library in info["libraries"]:
        path = library.get("downloads", {}).get("artifact", {}).get("path", "")
        if not path.endswith("-natives-linux.jar"):
            continue
        with zipfile.ZipFile(META / "libraries" / path) as archive:
            for name in archive.namelist():
                # The x64 libraries, which LWJGL keeps under linux/x64/ (other jars put theirs at the top).
                if name.endswith(".so") and not name.startswith("META-INF/") and "arm" not in name:
                    data = archive.read(name)
                    place = target / Path(name).name
                    if not place.exists() or place.read_bytes() != data:
                        fresh = place.with_suffix(f".{os.getpid()}")
                        fresh.write_bytes(data)
                        fresh.replace(place)
    return target


natives = extract_natives()
command = ["choom", "-n", "500", "--", str(JAVA), f"-Xmx{args.heap}",
           *([f"-XX:ActiveProcessorCount={args.processors}"] if args.processors else []), *args.jvm_arg, "-Dfabric.client.gametest",
           "-Dfabric.client.gametest.timeout=12000",
           f"-Dvibrancy.qa.scenario={args.scenario}", f"-Dvibrancy.qa.size={args.size}",
           *[f"-Dvibrancy.qa.{prop}" for prop in args.prop],
           *[f"-D{prop}" for prop in args.jvm_prop],
           f"-Dorg.lwjgl.librarypath={natives}", f"-Djava.library.path={natives}", "-Dfabric.log.disableAnsi=true",
           "-cp", os.pathsep.join(map(str, dict.fromkeys(classpath))), "net.fabricmc.loader.impl.launch.knot.KnotClient",
           "--gameDir", str(game), "--version", args.game, "--graphicsBackend", args.api, "--accessToken", "0", "--username", args.username,
           "--assetsDir", str(META / "assets"), "--assetIndex", info["assetIndex"]["id"]]

if args.validation:
    command.append("--vulkanValidation")

if args.prepare_only:
    (game / "launch.json").write_text(json.dumps({"folder": str(game), "command": command}, indent=1))
    print(game / "launch.json")
    raise SystemExit


def free_display():
    for number in range(120, 200):
        if not Path(f"/tmp/.X{number}-lock").exists() and not Path(f"/tmp/.X11-unix/X{number}").exists():
            return number
    raise SystemExit("no free X display between :120 and :199")


def client_environment(display):
    """Only what the client needs: X11 on our Xvfb and nothing that reaches the desktop session."""
    env = {key: value for key, value in os.environ.items()
           if key not in FORBIDDEN + ("QT_QPA_PLATFORM", "GDK_BACKEND", "SDL_VIDEODRIVER", "SDL_VIDEO_DRIVER",
                                      "XAUTHORITY", "DISPLAY")
           and not key.startswith("QT_WAYLAND")}
    env["DISPLAY"] = f":{display}"
    env["XDG_SESSION_TYPE"] = "x11"
    runtime = game / "runtime"
    if runtime.exists():
        shutil.rmtree(runtime)
    runtime.mkdir(mode=0o700)
    env["XDG_RUNTIME_DIR"] = str(runtime)
    env["SDL_VIDEO_DRIVER"] = "x11"
    # Xvfb has no DRI3, so Vulkan on the real GPU presents its frames through Mesa's software path instead.
    env["MESA_VK_WSI_DEBUG"] = "sw"
    env["SDL_VIDEO_X11_FORCE_EGL"] = "1"
    env["SDL_VIDEODRIVER"] = "x11"
    if args.layer_path:
        env["VK_ADD_LAYER_PATH"] = args.layer_path
    if args.validation:
        env["VK_LAYER_VALIDATE_SYNC"] = "1"
    for entry in args.env:
        key, value = entry.split("=", 1)
        if key in FORBIDDEN or key.startswith("WAYLAND"):
            raise SystemExit(f"{key} could reach the desktop session")
        env[key] = value
    return env


def start_xvfb():
    for _ in range(10):
        display = free_display()
        server = subprocess.Popen(["Xvfb", f":{display}", "-screen", "0", "1920x1080x24", "-nolisten", "tcp"],
                                  stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        for _ in range(100):
            time.sleep(0.1)
            # it exits when a client that started at the same moment took the display first
            if server.poll() is not None:
                break
            if Path(f"/tmp/.X11-unix/X{display}").exists() and lock_owner(display) == server.pid:
                return server, display
        server.terminate()
    raise SystemExit("Xvfb didn't start")


def lock_owner(display):
    try:
        return int(Path(f"/tmp/.X{display}-lock").read_text())
    except (OSError, ValueError):
        return None


def start_gamescope():
    """Starts gamescope without an output or a parent session. Its child only reports the X display it was given."""
    # socket paths are limited to 108 bytes, too short for a folder under qa/runs
    runtime = Path(tempfile.mkdtemp(prefix="vibrancy-qa-"))
    atexit.register(shutil.rmtree, runtime, ignore_errors=True)
    env = {key: value for key, value in os.environ.items()
           if key not in FORBIDDEN + ("DISPLAY", "XAUTHORITY") and not key.startswith("QT_WAYLAND")}
    env["XDG_RUNTIME_DIR"] = str(runtime)
    env["XDG_SESSION_TYPE"] = "x11"
    report = runtime / "display"
    server = subprocess.Popen(["gamescope", "--backend", "headless", "-W", "1280", "-H", "720", "--",
                               "sh", "-c", 'echo "$DISPLAY" > "$0"; exec sleep infinity', str(report)],
                              env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    for _ in range(100):
        if report.exists() and report.read_text().strip():
            return server, int(report.read_text().strip().lstrip(":"))
        time.sleep(0.1)
    server.terminate()
    raise SystemExit("gamescope didn't start")


display_server, display = start_gamescope() if args.gpu_display else start_xvfb()
env = client_environment(display)
if any(key in env for key in FORBIDDEN) or env["DISPLAY"] != f":{display}" or any(Path(env["XDG_RUNTIME_DIR"]).iterdir()):
    display_server.terminate()
    raise SystemExit("refusing to launch: the client environment could reach the desktop session")

environ_check = {}
outcome = None
try:
    with (game / "console.log").open("w") as log:
        client = subprocess.Popen(command, cwd=game, env=env, stdout=log, stderr=subprocess.STDOUT)
        # Confirm from the running Java process itself (choom execs into it) that it has no Wayland variables.
        time.sleep(3)
        environ = Path(f"/proc/{client.pid}/environ")
        if environ.exists():
            entries = environ.read_bytes().split(b"\0")
            names = {entry.split(b"=", 1)[0].decode(errors="replace") for entry in entries if entry}
            found = sorted(name for name in names if name in FORBIDDEN or name.startswith("WAYLAND"))
            display_entry = next((entry.decode() for entry in entries if entry.startswith(b"DISPLAY=")), None)
            exe = os.readlink(f"/proc/{client.pid}/exe")
            environ_check = {"pid": client.pid, "exe": exe, "waylandEntries": found, "display": display_entry}
            if found:
                client.kill()
                raise SystemExit(f"client environment has Wayland entries {found}; killed it")
        try:
            outcome = client.wait(timeout=5400)
        except subprocess.TimeoutExpired:
            client.kill()
            outcome = client.wait()
finally:
    display_server.terminate()
    display_server.wait(timeout=30)

summary = {"label": args.label, "scenario": args.scenario, "api": args.api, "display": f":{display}",
           "username": args.username, "exit": outcome, "environCheck": environ_check,
           "mods": [{"file": mod.name, "sha256": hashlib.sha256(mod.read_bytes()).hexdigest()} for mod in mods]}
result = game / "qa-result.json"
if result.exists():
    data = json.loads(result.read_text())
    summary["passed"] = data.get("passed")
    summary["failures"] = data.get("failures")
    summary["checks"] = len(data.get("checks", []))
(game / "run-summary.json").write_text(json.dumps(summary, indent=2))
print(json.dumps(summary, indent=1))
