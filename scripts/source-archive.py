"""Package the exact tracked source tree for the in-app source offer, never user data."""
from pathlib import Path
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parent.parent
MANIFEST = "SOURCE-FILES.txt"
if (ROOT / ".git").exists():
    names = subprocess.check_output(
        ["git", "ls-files", "-z"], cwd=ROOT).decode().strip("\0").split("\0")
else:
    names = (ROOT / MANIFEST).read_text().splitlines()

out = Path(sys.argv[1])
out.parent.mkdir(parents=True, exist_ok=True)
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as archive:
    for name in names:
        path = ROOT / name
        if name == "macos/Package.resolved" and not path.exists():
            # SwiftPM removes the optional upstream WebRTC resolution for host-only builds.
            if (ROOT / ".git").exists():
                archive.writestr(name, subprocess.check_output(["git", "show", ":" + name], cwd=ROOT))
            continue
        if (not path.is_file() or path.resolve() != path or not path.is_relative_to(ROOT)
                or path.name in ("local.properties", "signing.env", ".env")
                or path.suffix in (".jks", ".keystore", ".p12", ".key")):
            raise ValueError("Unexpected file in source manifest")
        archive.write(path, name)
    archive.writestr(MANIFEST, "\n".join(names) + "\n")
