"""Read-only checks for the current process. No login, package install, or file deletion."""
import shutil
import socket
import sys
import os
from pathlib import Path

root = Path(__file__).resolve().parents[1]
gb = shutil.disk_usage(root).free / 1e9
print(f"Free disk: {gb:.1f} GB. PICO spatial emulator minimum: 32 GB. Local target: 50 GB.")
search = [root / "private/cli/bin"]
for var in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
    if os.environ.get(var):
        search.append(Path(os.environ[var]) / "platform-tools")
search.append(Path.home() / "Library/Android/sdk/platform-tools")
path = os.pathsep.join([str(p) for p in search] + [os.environ.get("PATH", "")])
for name in ("git", "node", "npm", "java", "javac", "pico-cli", "adb", "gh"):
    print(name, shutil.which(name, path=path) or "not found in checked locations")
for host in ("registry.npmjs.org", "api.github.com", "services.gradle.org", "dl.google.com"):
    try:
        socket.getaddrinfo(host, 443)
    except OSError as e:
        print(host, "DNS unavailable here:", e)
    else:
        print(host, "DNS OK (no connectivity or auth check)")
if (root / 'pico').exists():
    print("pico/ exists. Never overwrite. Gradle wrapper present:", (root / 'pico/gradlew').is_file())
    print("Debug APK count:", len(list((root / "pico").glob("*/build/outputs/apk/debug/*.apk"))))
print("Python:", sys.version.split()[0])
