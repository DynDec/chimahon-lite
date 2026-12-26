"""Run the already-built native tests with fresh generated fixtures each time."""
import argparse
import pathlib
import subprocess
import sys
import tempfile

parser = argparse.ArgumentParser()
parser.add_argument("--native-dir", required=True, type=pathlib.Path)
parser.add_argument("--legacy-dir", required=True, type=pathlib.Path)
args = parser.parse_args()
suffix = ".exe" if sys.platform == "win32" else ""
with tempfile.TemporaryDirectory(prefix="dictionary-storage-") as directory:
    root = pathlib.Path(directory)
    subprocess.run([sys.executable, str(pathlib.Path(__file__).with_name("generate_fixtures.py")), str(root)], check=True)
    importer = args.legacy_dir.resolve() / f"import_fixture{suffix}"
    for name in ("large", "small", "tiny", "metadata"):
        subprocess.run([str(importer), str(root / f"{name}.zip"), str(root / "legacy" / name), "low"], check=True)
    subprocess.run([str(args.native_dir.resolve() / f"storage_tests{suffix}"), str(root)], check=True)
