"""Resolve the real constructor against signatures extracted from the test phone, without running ROM code."""
import hashlib
import os
import subprocess
import sys
import tempfile
from pathlib import Path

root = Path(__file__).resolve().parents[1]
rom, jadx = map(lambda x: Path(x).resolve(strict=True), sys.argv[1:])
jdk = Path(r'C:\Program Files\Android\Android Studio\jbr\bin')
sdk = Path.home()/'AppData/Local/Android/Sdk/platforms/android-37.0/android.jar'
inputs = {
    'oplus-services.jar': '7b190a842b1e6baa294aca2e627f26ddec4f00bda087ee1cf1847b3d88f4eab0',
    'services.jar': 'f669c8373f10043d674cc3cd7391627de4d6d958fe5ebb8b5dd303ab46e64270',
    'framework.jar': 'c5687ac90b362607e47959f9b7fb0d893e0fe1dcb49c258fa76cbb07ccb19b37',
    'lsp-compile-check.dex': '8841c7bf6ae4cc09d48774118ac91c59b909617b86f184171eb0327a7cf3b404',
}
for name, sha in inputs.items():
    if hashlib.sha256((rom/name).read_bytes()).hexdigest() != sha:
        raise ValueError('Firmware or LSPosed mismatch: ' + name)
with tempfile.TemporaryDirectory(dir=root/'wake-tests') as scratch:
    cp = os.pathsep.join(map(str, [scratch, jadx, sdk]))
    subprocess.run([jdk/'javac.exe', '-proc:none', '-encoding', 'UTF-8', '-cp', cp, '-d', scratch,
                    root/'shared/PushApps.java', root/'shared/ProcessHold.java', root/'wake/src/WakePolicy.java',
                    root/'wake/src/WakeFramework.java', root/'wake-tests/firmware/VerifyRom.java'], check=True)
    subprocess.run([jdk/'java.exe', '-cp', cp, 'dev.forstnova.quiet.VerifyRom',
                    root/'wake/src/WakeFramework.java', root/'out/QuietTasks-Wake-PKX110.apk',
                    *(rom/name for name in inputs)], check=True)
