#!/usr/bin/env python3
"""Build the source-phone KernelSU companion; never install or access a device."""
import hashlib
import json
from pathlib import Path
import shlex
import zipfile

ROOT = Path(__file__).resolve().parents[1]

def build():
    config = json.loads((ROOT / 'project.json').read_text())['kernelsu_lan_module']
    source = ROOT / 'src/kernelsu/lan_guard'
    files = {p.name: p.read_bytes() for p in source.iterdir() if p.is_file()}
    files['module.prop'] = ('id={id}\nname={name}\nversion={version}\nversionCode={version_code}\n'
                            'author=06Life\ndescription=小米 CarLife / CarWith 局域网放行。支持停用撤销；当前测试内核开机加载待修复。\n').format(**config).encode()
    files['config.sh'] = ('SUPPORTED_FINGERPRINT=' + shlex.quote(config['supported_fingerprint']) + '\n').encode()
    files['LICENSE'] = (ROOT / 'LICENSE').read_bytes()
    files['使用说明.txt'] = ('安装到来源手机的 KernelSU，不能作为 APK 安装。\n'
                           '仅支持本版限定的小米 MI 6 测试 ROM。\n'
                           '当前测试内核未正常执行 KernelSU 开机模块阶段，自动开机验证未通过。\n'
                           '模块完成激活后，可在 KernelSU 点“操作”启动；停用开关会撤销模块所加规则。\n'
                           '状态与日志：/data/adb/06life_lan_guard/\n'
                           '仅处理 com.baidu.carlife.xiaomi 与 com.miui.carlink，按包名识别 UID。\n'
                           '不会修改系统分区、权限数据库、蓝牙共享或其他应用规则。\n').encode()
    destination = ROOT / 'dist' / f"06Life-LAN-Helper-{config['version']}-KernelSU.zip"
    destination.parent.mkdir(exist_ok=True)
    with zipfile.ZipFile(destination, 'w', compression=zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
        for name, data in sorted(files.items()):
            entry = zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0))
            entry.compress_type = zipfile.ZIP_DEFLATED
            entry.create_system = 3
            entry.external_attr = ((0o100755 if name.endswith('.sh') else 0o100644) << 16)
            archive.writestr(entry, data)
    digest = hashlib.sha256(destination.read_bytes()).hexdigest()
    destination.with_suffix('.zip.sha256').write_text(f'{digest}  {destination.name}\n')
    print(f'{destination.relative_to(ROOT)}\nSHA-256 {digest}')
    return destination

if __name__ == '__main__':
    build()
