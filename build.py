import hashlib, os, secrets, shutil, subprocess, sys, tempfile, zipfile
from pathlib import Path

os.chdir(Path(__file__).resolve().parent)
sdk = Path.home()/'AppData/Local/Android/Sdk'
bt = sdk / 'build-tools/36.0.0'
platform = sdk / 'platforms/android-36/android.jar'
jdk = Path(r'C:\Program Files\Android\Android Studio\jbr\bin')
clang = sdk/'ndk/27.2.12479018/toolchains/llvm/prebuilt/windows-x86_64/bin/clang.exe'
out = Path('out')
out.mkdir(exist_ok=True)

def run(*args):
    subprocess.run(list(map(str, args)), check=True)

def compile_target(name):
    with tempfile.TemporaryDirectory() as temp:
        w = Path(temp)
        classes = w / 'classes'
        classes.mkdir()
        sources = sorted(Path(name).rglob('*.java'))
        if name in ('daemon', 'wake'):
            sources += sorted(Path('shared').glob('*.java'))
        if name == 'daemon':
            sources += sorted(Path('stubs').rglob('*.java'))
        libraries = [platform]
        d8_extra = []
        if name == 'wake':
            api = Path('tools/xposed-api-82.jar')
            if hashlib.sha256(api.read_bytes()).hexdigest() != 'f48c635f1c7469fdec0e00ad2ea0b7a6b2f5b55065784a35b7ca3a84615e8e25':
                raise ValueError('Xposed API 82 checksum mismatch')
            libraries = [sdk/'platforms/android-37.0/android.jar', api]
            d8_extra = ['--classpath', api]
        run(jdk/'javac.exe','-J-Dfile.encoding=UTF-8','--release','8','-Xlint:-options','-encoding','UTF-8',
            '-cp',os.pathsep.join(map(str,libraries)),
            '-d',classes,*sources)
        run(jdk/'jar.exe','cf',w/'classes.jar','-C',classes,'dev' if name in ('daemon','wake') else '.')
        # D8 in Build Tools 36 emits API 36 bytecode. The APK and hook require Android 17.
        run(jdk/'java.exe','-cp',bt/'lib/d8.jar','com.android.tools.r8.D8',
            '--min-api','36' if name == 'wake' else '30','--lib',libraries[0],*d8_extra,'--output',w,w/'classes.jar')
        if name in ('probe','wake','wake-device-tests/target','wake-device-tests/source'):
            key = Path('local.p12')
            pw = Path('local.password')
            if not key.exists():
                with pw.open('x') as f:
                    f.write(secrets.token_hex(24))
                run(jdk/'keytool.exe','-genkeypair','-alias','quiet','-keystore',key,
                    '-storepass:file',pw,'-keyalg','RSA','-keysize',3072,'-validity',10000,
                    '-dname','CN=QuietTasks Local')
            resources = []
            if name == 'wake':
                run(bt/'aapt2.exe','compile','--dir','wake/res','-o',w/'resources.zip')
                resources = ['-A','wake/assets', w/'resources.zip']
            run(bt/'aapt2.exe','link','-I',libraries[0],'--manifest',Path(name)/'AndroidManifest.xml',
                '-o',w/'app.apk',*resources)
            with zipfile.ZipFile(w/'app.apk','a') as z:
                z.write(w/'classes.dex','classes.dex')
            run(bt/'zipalign.exe','-f','4',w/'app.apk',w/'aligned.apk')
            sign = (jdk/'java.exe','-jar',bt/'lib/apksigner.jar')
            run(*sign,'sign','--ks',key,'--ks-pass','file:'+str(pw),'--out',w/'signed.apk',w/'aligned.apk')
            run(*sign,'verify',w/'signed.apk')
            apk = 'QuietTasks-Wake-PKX110.apk' if name == 'wake' else Path(name).name+'.apk'
            shutil.copyfile(w/'signed.apk',out/apk)
        else:
            with zipfile.ZipFile(out/(name+'.jar'),'w') as z:
                z.write(w/'classes.dex','classes.dex')
    print('Built',name)

def package_module():
    compile_target('daemon')
    run(clang,'--target=aarch64-linux-android30','-std=c17','-Wall','-Wextra','-Werror',
        '-O2','-fPIE','-pie','-Wl,-z,relro,-z,now,-z,max-page-size=16384',
        'native/mini_pageout.c','-o',out/'mini_pageout')
    with zipfile.ZipFile(out/'QuietTasks-PKX110.zip', 'w', zipfile.ZIP_DEFLATED) as z:
        for file in ('module.prop', 'service.sh', 'customize.sh', 'control.sh', 'action.sh',
                     'cell.sh', 'uninstall.sh'):
            z.writestr(file, (Path('module')/file).read_text(encoding='utf-8'))
        z.writestr('skip_mount', b'')
        z.write(out/'daemon.jar', 'daemon.jar')
        z.write(out/'mini_pageout', 'mini_pageout')
    print('Built QuietTasks-PKX110.zip')

if len(sys.argv) == 1:
    raise SystemExit('python build.py module wake [probe] [measurement] [wake-device-tests]')
for target in sys.argv[1:]:
    if target == 'module':
        package_module()
    elif target == 'wake-device-tests':
        compile_target('wake-device-tests/target')
        compile_target('wake-device-tests/source')
    elif target in ('daemon','wake','probe','measurement'):
        compile_target(target)
    else:
        raise SystemExit('Unknown build target: ' + target)
