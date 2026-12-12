"""Keep device SDKs and native runtime details out of KoeMemo application code."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[2]
SOURCES = ("apps/phone/android/src/main/java", "apps/watch/wearos/app/src/main/java")
DRIVERS = re.compile(
    r"\b(?:android\.media\.|android\.hardware\.SensorManager|androidx\.media3\.|"
    r"ai\.onnxruntime\.|com\.k2fsa\.|com\.samsung\.sdk\.|ProcessBuilder\s*\(|System\.loadLibrary\s*\(|"
    r"ADSP_LIBRARY_PATH|LD_PRELOAD|GPUOpenCL|HTP0|SM8650)"
)
PLATFORM = re.compile(
    r"^\s*import\s+(?:(?:android|androidx)\.|[\w.]+\.(?:infrastructure|bootstrap|presentation|android)\.)"
)


def check():
    for source in SOURCES:
        folder = ROOT / source
        for path in sorted(folder.rglob("*.kt")):
            business = bool({"domain", "application"}.intersection(path.relative_to(folder).parts))
            for line, text in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
                code = text.partition("//")[0]
                if DRIVERS.search(code) or (business and PLATFORM.search(code)):
                    yield f"{path.relative_to(ROOT)}:{line} platform dependency in application code"


if __name__ == "__main__":
    issues = list(check())
    if issues:
        raise SystemExit("\n".join(issues))
    print("KoeMemo device adapter boundaries verified")
