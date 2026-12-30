"""Exercise the packaged control.sh using Git Bash and a private property store. No ADB."""
from pathlib import Path
import subprocess
import tempfile
import zipfile

root = Path(__file__).resolve().parents[1]
bash = Path(r'C:\Program Files\Git\bin\bash.exe')
tests = 0


def expect(cmd, status, phrase):
    global tests
    proc = subprocess.run([bash, '--noprofile', '--norc', 'control.sh', *cmd.split()],
                          cwd=work, capture_output=True, encoding='utf8', timeout=8)
    if proc.returncode != status or phrase not in proc.stdout + proc.stderr:
        raise AssertionError((cmd, proc.returncode, proc.stdout, proc.stderr))
    tests += 1


with (zipfile.ZipFile(root/'out/QuietTasks-PKX110.zip') as archive,
      tempfile.TemporaryDirectory(dir=root/'wake-tests') as folder):
    work = Path(folder)
    for name in archive.namelist():
        if name.endswith('.sh'):
            subprocess.run([bash, '-n'], input=archive.read(name), check=True)
    script = archive.read('control.sh').decode()
    if script.count('D=/data/adb/quiet_tasks') != 1:
        raise AssertionError('Missing control directory declaration')
    test_env = '''
D="$PWD/state"
id() { echo 0; }
flock() { test "$*" = "-x 9"; }
pidof() {
    case "$1" in system_server) cat "$D/server" ;; quiet_tasks) echo 100 ;; *) return 1 ;; esac
}
getprop() {
    case "$1" in
        ro.product.model) echo PKX110 ;;
        ro.build.version.sdk) echo 37 ;;
        ro.build.display.id) echo 'PKX110_17.0.0.104(CN01)' ;;
        sys.quiettasks.ready|sys.quiettasks.wake) cat "$D/$1" ;;
        *) return 1 ;;
    esac
}
setprop() {
    test "$1" = sys.quiettasks.wake
    printf '%s' "$2" >"$D/$1"
}
'''
    (work/'control.sh').write_text(script.replace('D=/data/adb/quiet_tasks', test_env),
                                   encoding='utf8', newline='\n')
    state = work/'state'
    state.mkdir()
    ready = state/'sys.quiettasks.ready'
    mode = state/'sys.quiettasks.wake'
    marker = state/'wake-on-boot'
    server = state/'server'
    server.write_text('1234')
    ready.write_text('')
    mode.write_text('off')
    expect('wake boot', 0, '未设置开机恢复')
    expect('wake on', 1, '未就绪')
    ready.write_text('051-1233')
    expect('wake on', 1, '未就绪')
    ready.write_text('050-1234')
    expect('wake on', 1, '未就绪')
    ready.write_text('051-1234')
    expect('wake status', 0, '已关闭')
    expect('wake on', 3, '守护进程未运行')
    if marker.exists():
        raise AssertionError('Rejected commands must not opt into automatic enforcement')
    (state/'pid').write_text('100')
    expect('wake audit', 0, '仅审计')
    if mode.read_text() != 'audit-051-1234':
        raise AssertionError('incorrect audit session')
    expect('wake on', 0, '已开启')
    if mode.read_text() != 'on-051-1234' or not marker.is_file():
        raise AssertionError('incorrect enforcement session')
    expect('wake status', 0, '已开启')
    mode.write_text('off')
    server.write_text('5678')
    expect('wake boot', 1, '未就绪')
    ready.write_text('051-5678')
    (state/'pid').unlink()
    expect('wake boot', 3, '守护进程未运行')
    (state/'pid').write_text('100')
    (work/'remove').touch()
    expect('wake boot', 1, '模块已停用')
    (work/'remove').unlink()
    if mode.read_text() != 'off':
        raise AssertionError('Failed restore enabled a rule')
    expect('wake boot', 0, '当前会话 051-5678')
    if mode.read_text() != 'on-051-5678':
        raise AssertionError('Boot did not bind to the new system_server')
    expect('wake audit', 0, '开机自动恢复拦截 · 已关闭')
    mode.write_text('off')
    expect('wake boot', 0, '未设置开机恢复')
    if mode.read_text() != 'off' or marker.exists():
        raise AssertionError('Audit enabled interception after reboot')
    expect('wake on', 0, '开机自动恢复拦截 · 已开启')
    expect('wake invalid', 1, '用法')
    expect('wake on extra', 1, '用法')
    (work/'disable').touch()
    expect('wake on', 1, '模块已停用')
    expect('wake boot', 1, '模块已停用')
    ready.write_text('failed-1234')
    expect('wake status', 1, '未就绪')
    expect('wake off', 0, '已关闭')
    if mode.read_text() != 'off' or marker.exists():
        raise AssertionError('off must be independent of readiness')
    expect('wake boot', 0, '未设置开机恢复')
    print('Packaged shell syntax and', tests, 'wake control cases passed')
