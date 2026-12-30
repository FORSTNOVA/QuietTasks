"""Compile the real daemon and its Android task adapter with host-side service doubles."""
import argparse
import subprocess
import tempfile
from pathlib import Path


tests = Path(__file__).resolve().parent
daemon = tests.parent / 'daemon'
parser = argparse.ArgumentParser()
parser.add_argument('--jdk', type=Path, default=Path(r'C:\Program Files\Android\Android Studio\jbr'))
jdk = parser.parse_args().jdk / 'bin'
sources = [*(src for src in sorted(daemon.glob('*.java')) if src.name != 'KeepDisplay.java'),
           *sorted((tests.parent / 'shared').glob('*.java')),
           *sorted(tests.rglob('*.java'))]

with tempfile.TemporaryDirectory(dir=tests) as scratch:
    subprocess.run([jdk / 'javac', '--release', '8', '-Xlint:-options', '-encoding', 'UTF-8',
                    '-d', scratch, *sources], check=True)
    subprocess.run([jdk / 'java', '-cp', scratch, 'dev.forstnova.quiet.Regression', scratch],
                   check=True, timeout=30)
    subprocess.run([jdk / 'java', '-cp', scratch, 'dev.forstnova.quiet.Verify'],
                   cwd=scratch, check=True, timeout=30)
    for test in ['RecentLocksTest', 'PatrolServicesTest', 'PatrolTest', 'MiniProgramsTest']:
        subprocess.run([jdk / 'java', '-cp', scratch, 'dev.forstnova.quiet.' + test],
                       cwd=scratch, check=True, timeout=30)
