"""Create the optional local source package from the known project inputs. Python 3.10+."""
from hashlib import sha256
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile

ROOT = Path(__file__).resolve().parents[1]
DIST = ROOT / "dist"
ARCHIVE = DIST / "FinScope-source.zip"

# Explicitly limit the package to sources, project guides and the artificial fixture corpus.
NAMES = """
.gitignore README.md BANK_INTEGRATION.md BUILD.md FORECAST.md TEST_RESULTS.md
build-apks.bat gradle.properties settings.gradle.kts build.gradle.kts gradlew gradlew.bat
gradle/wrapper/gradle-wrapper.jar gradle/wrapper/gradle-wrapper.properties
scripts/build-apks.ps1 scripts/publish-release.ps1 scripts/signing.ps1 scripts/example-pdf.py scripts/package-source.py
app/build.gradle.kts app/proguard-rules.pro app/src/main/assets/demo.packed
core/build.gradle.kts labkit/build.gradle.kts samples/TEST-layout-Belarusbank.pdf
samples/TEST-PKO-JPK-WB.xml samples/custom-columns.csv samples/incorrect.xlsx
""".split()
for bank in ("Belarusbank-BYN", "PKO-Bank-PLN"):
    for ext in ("csv", "xlsx", "pdf", "xml", "mt940"):
        NAMES.append(f"samples/TEST-{bank}.{ext}")
    for prefix in ("issues", "overlap"):
        NAMES.append(f"samples/{prefix}-TEST-{bank}.csv")
for module in ("app", "core", "labkit"):
    for suffix in ("kt", "xml"):
        for path in (ROOT / module / "src").rglob(f"*.{suffix}"):
            NAMES.append(path.relative_to(ROOT).as_posix())
for folder, pattern in (("app/schemas","*.json"), ("docs/screens","*.png")):
    NAMES.extend(path.relative_to(ROOT).as_posix() for path in (ROOT / folder).rglob(pattern))

def build():
    DIST.mkdir(exist_ok=True)
    inputs = sorted(set(NAMES))
    for name in inputs:
        path = ROOT / name
        if not path.is_file() or path.resolve() != path or "build" in path.relative_to(ROOT).parts:
            raise ValueError(f"Unexpected or missing input {name}")
    temp = ARCHIVE.with_suffix(".zip.tmp")
    with ZipFile(temp, "w", ZIP_DEFLATED, compresslevel=8) as output:
        for name in inputs:
            output.write(ROOT / name, name)
    with ZipFile(temp) as check:
        if check.namelist() != inputs or check.testzip() is not None:
            raise ValueError("Source archive verification failed")
        for name in inputs:
            if check.read(name) != (ROOT / name).read_bytes():
                raise ValueError(f"Content differs: {name}")
    temp.replace(ARCHIVE)
    digest=sha256(ARCHIVE.read_bytes()).hexdigest()
    (DIST / "source.sha256").write_text(f"{digest}  {ARCHIVE.name}\n", encoding="ascii")
    print(f"Verified {len(inputs)} files in {ARCHIVE.name} ({ARCHIVE.stat().st_size} bytes)")

if __name__ == "__main__":
    build()
