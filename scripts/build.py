#!/usr/bin/env python3
"""Build the universal 06Life APK from source. Does not install or launch it."""
from pathlib import Path
import argparse
import hashlib
import json
import os
import platform
import shutil
import struct
import subprocess
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parent.parent


def sha(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def java_home():
    candidates = [os.environ.get('SIXLIFE_JAVA_HOME'), os.environ.get('SIXCAST_JAVA_HOME'), os.environ.get('JAVA_HOME')]
    local = ROOT / '.local/toolchain.json'
    if local.exists():
        configured = json.loads(local.read_text()).get('java_home')
        if configured:
            configured = Path(configured).expanduser()
            candidates.append(configured if configured.is_absolute() else ROOT / configured)
    if platform.system() == 'Darwin':
        result = subprocess.run(['/usr/libexec/java_home', '-v', '17'], capture_output=True, text=True)
        if result.returncode == 0:
            candidates.append(result.stdout.strip())
    for value in candidates:
        if value and (Path(value) / 'bin/javac').is_file():
            return Path(value)
    raise SystemExit('需要 JDK 17：设置 SIXLIFE_JAVA_HOME 或 JAVA_HOME 后重试。')


def resolve(offline=False):
    lock = json.loads((ROOT / 'tooling/lock.json').read_text())
    cache = ROOT / 'tooling/cache'
    cache.mkdir(parents=True, exist_ok=True)
    result = {}
    for name, spec in lock.items():
        target = cache / spec['file']
        if not target.exists() or sha(target) != spec['sha256']:
            if offline:
                raise SystemExit('缺少已验证的构建依赖：' + spec['file'])
            url = spec.get('url') or spec['archive_url']
            download = cache / (spec['file'] + '.download')
            with urllib.request.urlopen(url, timeout=60) as response, download.open('wb') as output:
                shutil.copyfileobj(response, output)
            expected = spec.get('archive_sha256', spec['sha256'])
            if sha(download) != expected:
                raise SystemExit('下载校验失败：' + name)
            if 'member' in spec:
                with zipfile.ZipFile(download) as archive:
                    target.write_bytes(archive.read(spec['member']))
                download.unlink()
            else:
                download.replace(target)
        if sha(target) != spec['sha256']:
            raise SystemExit('工具校验失败：' + name)
        if name == 'aapt2':
            target.chmod(0o755)
        result[name] = target
    return result


def run(label, command, work):
    result = subprocess.run([str(x) for x in command], capture_output=True, text=True)
    (work / (label + '.log')).write_text(result.stdout + result.stderr)
    if result.returncode:
        print((result.stdout + result.stderr)[-12000:])
        raise SystemExit('构建步骤失败：' + label)
    print(label + ': OK', flush=True)
    return result.stdout


def generate_build_config(output, config):
    channel = config['carlife_channel']
    if len(channel) != 8 or not channel.isascii() or not channel.isdigit():
        raise SystemExit('CarLife 渠道配置应为 8 位数字字符串')
    target = Path(output) / 'com/sixcast/receiver/BuildConfig.java'
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text('package com.sixcast.receiver;\n'
        'public final class BuildConfig {\n'
        '  private BuildConfig() {}\n'
        f'  public static final String APP_NAME = {json.dumps(config["name"])};\n'
        f'  public static final String VERSION_NAME = {json.dumps(config["version_name"])};\n'
        f'  public static final int VERSION_CODE = {int(config["version_code"])};\n'
        f'  public static final String CARLIFE_CHANNEL = {json.dumps(channel)};\n'
        '}\n')
    return target


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--offline', action='store_true')
    args = parser.parse_args()
    config = json.loads((ROOT / 'project.json').read_text())
    if platform.system() != 'Darwin':
        raise SystemExit('当前固定工具配置支持 macOS；其他宿主平台尚未验证。')
    tools = resolve(args.offline)
    jdk = java_home()
    java, javac, keytool = [jdk / 'bin' / n for n in ['java', 'javac', 'keytool']]
    work = ROOT / 'build/current'
    if work.is_symlink():
        raise SystemExit('拒绝清理符号链接构建目录')
    if work.exists():
        shutil.rmtree(work)
    for name in ['', 'gen', 'classes', 'dex', 'signer', 'stubs']:
        (work / name).mkdir(parents=True, exist_ok=True)
    run('resources', [tools['aapt2'], 'compile', '--dir', ROOT / 'src/main/res', '-o', work / 'resources.zip'], work)
    run('resource-link', [tools['aapt2'], 'link', '-o', work / 'resources.apk',
        '--manifest', ROOT / 'src/main/AndroidManifest.xml', '-I', tools['framework'],
        '--min-sdk-version', config['min_sdk'], '--target-sdk-version', config['target_sdk'],
        '--version-code', config['version_code'], '--version-name', config['version_name'],
        '--java', work / 'gen', work / 'resources.zip'], work)
    generate_build_config(work / 'gen', config)
    sources = sorted((ROOT / 'src/main/java').rglob('*.java')) + sorted((work / 'gen').rglob('*.java'))
    run('compile-stubs', [javac, '--release', '8', '-cp', tools['android_jar'], '-d', work / 'stubs', *sorted((ROOT / 'tooling/compile-stubs').rglob('*.java'))], work)
    run('java', [javac, '--release', '8', '-encoding', 'UTF-8', '-cp', os.pathsep.join(map(str, [tools['android_jar'], work / 'stubs'])),
        '-d', work / 'classes', *sources], work)
    if (work / 'classes/android').exists():
        raise SystemExit('Android 编译头文件不得打包进应用')
    run('dex', [java, '-cp', tools['r8'], 'com.android.tools.r8.D8', '--min-api', config['min_sdk'],
        '--lib', tools['android_jar'], '--lib', jdk, '--classpath', work / 'stubs', '--output', work / 'dex',
        *sorted((work / 'classes').rglob('*.class'))], work)
    entries = {}
    with zipfile.ZipFile(work / 'resources.apk') as archive:
        entries.update({n: archive.read(n) for n in archive.namelist()})
    for p in (work / 'dex').glob('*.dex'):
        entries[p.name] = p.read_bytes()
    for p in (ROOT / 'src/main/assets').rglob('*'):
        if p.is_file():
            entries['assets/' + p.relative_to(ROOT / 'src/main/assets').as_posix()] = p.read_bytes()
    entries['assets/build-info.json'] = json.dumps(config, ensure_ascii=False).encode()
    entries['assets/NOTICE.txt'] = (ROOT / 'NOTICE.md').read_bytes()
    with zipfile.ZipFile(work / 'unsigned.apk', 'w') as archive:
        for name, data in sorted(entries.items()):
            info = zipfile.ZipInfo(name, (2026, 11, 22, 0, 0, 0))
            info.external_attr = 0o100644 << 16
            info.compress_type = zipfile.ZIP_STORED if name.endswith(('.arsc', '.frames')) else zipfile.ZIP_DEFLATED
            if info.compress_type == zipfile.ZIP_STORED:
                base = archive.fp.tell() + 30 + len(name.encode())
                padding = (-base - 4) % 4
                info.extra = struct.pack('<HH', 0xffff, padding) + bytes(padding)
            archive.writestr(info, data)
    private = ROOT / '.local'
    private.mkdir(exist_ok=True)
    key = private / 'test-signing.p12'
    if not key.exists():
        run('test-key', [keytool, '-genkeypair', '-keystore', key, '-storetype', 'PKCS12', '-storepass', 'android',
            '-keypass', 'android', '-alias', '06cast', '-dname', 'CN=06Life Local Test',
            '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000', '-noprompt'], work)
        key.chmod(0o600)
    run('signer', [javac, '--release', '11', '-cp', tools['apksig'], '-d', work / 'signer', ROOT / 'tooling/ApkSigning.java'], work)
    cp = os.pathsep.join(map(str, [work / 'signer', tools['apksig']]))
    signature = run('signature', [java, '-cp', cp, 'ApkSigning', work / 'unsigned.apk', work / 'signed.apk', key], work)
    if 'verified=true v1=true v2=true v3=true' not in signature:
        raise SystemExit('APK 签名验证失败')
    badging = run('apk-check', [tools['aapt2'], 'dump', 'badging', work / 'signed.apk'], work)
    if "package: name='" + config['application_id'] + "'" not in badging:
        raise SystemExit('安装包标识不匹配')
    if "application-label:'" + config['name'] + "'" not in badging:
        raise SystemExit('安装包显示名称不匹配')
    if "minSdkVersion:'" + str(config['min_sdk']) + "'" not in badging:
        raise SystemExit('安装包最低系统版本不匹配')
    with zipfile.ZipFile(work / 'signed.apk') as archive:
        for name, data in entries.items():
            if archive.read(name) != data:
                raise SystemExit('签名后内容变化：' + name)
        if archive.getinfo('assets/lakeside.frames').compress_type != zipfile.ZIP_STORED:
            raise SystemExit('湖畔晚风帧包必须可直接映射')
        if any(name.startswith('lib/') for name in archive.namelist()):
            raise SystemExit('通用包不应包含架构专属原生库')
    dist = ROOT / 'dist'
    dist.mkdir(exist_ok=True)
    output = dist / (config['name'] + '-' + config['version_name'] + '-universal.apk')
    shutil.copyfile(work / 'signed.apk', output)
    output.with_suffix('.sha256').write_text(sha(output) + '  ' + output.name + '\n')
    audit = {'apk': output.relative_to(ROOT).as_posix(), 'sha256': sha(output), 'size': output.stat().st_size,
        'signature': signature.strip(), 'android_min_api': config['min_sdk'], 'android_target_api': config['target_sdk'],
        'native_libraries': [], 'device_installation': 'not performed',
        'project': config,
        'sources': {p.relative_to(ROOT).as_posix(): sha(p) for p in sources if p.is_relative_to(ROOT / 'src')}}
    (ROOT / 'build/audit.json').write_text(json.dumps(audit, indent=2, ensure_ascii=False) + '\n')
    print(output)


if __name__ == '__main__':
    main()
