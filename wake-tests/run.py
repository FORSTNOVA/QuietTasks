"""Host-side LSPosed callbacks with a controlled AMS, package snapshots and monotonic clock."""
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
jdk = Path(r'C:\Program Files\Android\Android Studio\jbr\bin')
sources = [p for tree in ('shared', 'wake/src', 'wake-tests/src')
           for p in sorted((root/tree).rglob('*.java'))]
with tempfile.TemporaryDirectory(dir=root/'wake-tests') as temp:
    subprocess.run([jdk/'javac.exe', '--release', '8', '-Xlint:-options', '-encoding', 'UTF-8',
                    '-d', temp, *sources], check=True)
    subprocess.run([jdk/'java.exe', '-cp', temp, 'dev.forstnova.quiet.WakeTest'], check=True, timeout=20)
