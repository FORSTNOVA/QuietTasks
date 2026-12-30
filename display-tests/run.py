"""Run KeepDisplay against deterministic Android and ColorOS service doubles."""
import argparse
import subprocess
import tempfile
from pathlib import Path


tests = Path(__file__).resolve().parent
parser = argparse.ArgumentParser()
parser.add_argument('--jdk', type=Path, default=Path(r'C:\Program Files\Android\Android Studio\jbr'))
jdk = parser.parse_args().jdk / 'bin'
source = (tests.parent / 'daemon' / 'KeepDisplay.java').read_text(encoding='utf-8')
# Windows has no procfs. Redirect just this input in a temporary compilation unit.
boot = '"/proc/sys/kernel/random/boot_id"'
if source.count(boot) != 1:
    raise RuntimeError("Expected exactly one boot_id path in KeepDisplay.java")
with tempfile.TemporaryDirectory(dir=tests) as scratch:
    root = Path(scratch)
    unit = root / 'KeepDisplay.java'
    unit.write_text(source.replace(boot, '"boot_id"'), encoding='utf-8')
    (root / 'boot_id').write_text('boot-one\n', encoding='ascii')
    subprocess.run([jdk / 'javac', '--release', '8', '-Xlint:-options', '-encoding', 'UTF-8',
                    '-d', root, unit, *sorted((tests / 'src').rglob('*.java'))], check=True)
    subprocess.run([jdk / 'java', '-cp', root, 'dev.forstnova.quiet.DisplayRegression'],
                   cwd=root, check=True, timeout=15)
