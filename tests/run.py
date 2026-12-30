#!/usr/bin/env python3
"""Host-side protocol and HID lifecycle tests. Connects only to loopback; never installs on Android."""
from pathlib import Path
import importlib.util
import json
import subprocess
import sys
import time

root = Path(__file__).resolve().parent.parent
spec = importlib.util.spec_from_file_location('build_tools', root / 'scripts/build.py')
build = importlib.util.module_from_spec(spec)
spec.loader.exec_module(build)
jdk = build.java_home()
out = root / 'build/tests'
out.mkdir(parents=True, exist_ok=True)
generated = build.generate_build_config(out / 'gen', json.loads((root / 'project.json').read_text()))
sources = sorted((root / 'src/main/java/com/sixcast/receiver/core').glob('*.java')) + sorted((root / 'tests').glob('*.java')) + [generated]
subprocess.run([str(jdk / 'bin/javac'), '--release', '8', '-encoding', 'UTF-8', '-d', str(out), *map(str, sources)], check=True)
started = time.monotonic()
result = subprocess.run([str(jdk / 'bin/java'), '-cp', str(out), 'CoreTest'], capture_output=True, text=True, timeout=45)
(out / 'result.txt').write_text(result.stdout + result.stderr)
(out / 'result.json').write_text(json.dumps({'exit_code': result.returncode, 'elapsed_seconds': round(time.monotonic()-started, 3),
    'summary': result.stdout.strip(), 'scope': 'JVM protocol and loopback sockets; no Android runtime or devices'}, indent=2)+'\n')
print(result.stdout + result.stderr)
if result.returncode:
    raise SystemExit(result.returncode)
subprocess.run([sys.executable, str(root / 'tests/desktop_sender_test.py')], check=True)
subprocess.run([sys.executable, str(root / 'tests/hid_profile_test.py')], check=True)
subprocess.run([sys.executable, str(root / 'tests/log_test.py')], check=True)

video = out / 'video'
video.mkdir(exist_ok=True)
video_sources = sorted((root / 'tests/video-stubs').rglob('*.java'))
video_sources.append(root / 'src/main/java/com/sixcast/receiver/VideoSink.java')
subprocess.run([str(jdk / 'bin/javac'), '--release', '8', '-encoding', 'UTF-8', '-cp', str(out),
                '-d', str(video), *map(str, video_sources)], check=True)
subprocess.run([str(jdk / 'bin/java'), '-cp', f'{video}:{out}',
                'com.sixcast.receiver.VideoSinkRecoveryTest'], check=True, timeout=10)

audio = out / 'audio'
audio.mkdir(exist_ok=True)
audio_sources = sorted((root / 'tests/audio-stubs').rglob('*.java'))
audio_sources.extend([root / 'src/main/java/com/sixcast/receiver/AudioSink.java',root / 'src/main/java/com/sixcast/receiver/AacDecoder.java'])
subprocess.run([str(jdk / 'bin/javac'), '--release', '8', '-encoding', 'UTF-8', '-cp', str(out),
                '-d', str(audio), *map(str, audio_sources)], check=True)
subprocess.run([str(jdk / 'bin/java'), '-cp', f'{audio}:{out}',
                'com.sixcast.receiver.AudioSinkTest'], check=True, timeout=15)

touch = out / 'touch'
touch.mkdir(exist_ok=True)
touch_sources = sorted((root / 'tests/touch-stubs').rglob('*.java'))
touch_sources.append(root / 'src/main/java/com/sixcast/receiver/ProjectionTouch.java')
subprocess.run([str(jdk / 'bin/javac'), '--release', '8', '-encoding', 'UTF-8', '-cp', str(out),
                '-d', str(touch), *map(str, touch_sources)], check=True)
subprocess.run([str(jdk / 'bin/java'), '-cp', f'{touch}:{out}',
                'com.sixcast.receiver.ProjectionTouchTest'], check=True, timeout=10)

route = out / 'route'
route.mkdir(exist_ok=True)
route_sources = sorted((root / 'tests/route-stubs').rglob('*.java'))
route_sources.append(root / 'src/main/java/com/sixcast/receiver/E01RouteCard.java')
route_sources.append(root / 'src/main/java/com/sixcast/receiver/E01ClusterWindow.java')
route_sources.append(root / 'src/main/java/com/sixcast/receiver/E01Instrument.java')
route_sources.append(root / 'src/main/java/com/sixcast/receiver/E01Output.java')
route_sources.append(root / 'src/main/java/com/sixcast/receiver/E01Priority.java')
route_sources.append(root / 'src/main/java/com/sixcast/receiver/E01RouteReadback.java')
route_sources.append(root / 'src/main/java/com/sixcast/receiver/E01NavigationService.java')
route_sources.append(root / 'src/main/java/com/sixcast/receiver/E01AmapOutput.java')
import xml.etree.ElementTree as ET
android_ns = '{http://schemas.android.com/apk/res/android}'
manifest = ET.parse(root / 'src/main/AndroidManifest.xml')
overlays = [entry.get(android_ns+'maxSdkVersion') for entry in manifest.findall('uses-permission')
            if entry.get(android_ns+'name') == 'android.permission.SYSTEM_ALERT_WINDOW']
if overlays != ['22']:
    raise AssertionError("E01 window permission must be limited to API 22")
subprocess.run([str(jdk / 'bin/javac'), '--release', '8', '-encoding', 'UTF-8', '-cp', str(out),
                '-d', str(route), *map(str, route_sources)], check=True)
subprocess.run([str(jdk / 'bin/java'), '-cp', f'{route}:{out}',
                'com.sixcast.receiver.RouteCardTest'], check=True, timeout=10)

subprocess.run([str(jdk / 'bin/java'), '-cp', f'{route}:{out}',
                'com.sixcast.receiver.ClusterWindowTest'], check=True, timeout=10)

subprocess.run([str(jdk / 'bin/java'), '-cp', f'{route}:{out}',
                'com.sixcast.receiver.ClusterLifecycleTest'], check=True, timeout=10)
subprocess.run([str(jdk / 'bin/java'), '-cp', f'{route}:{out}',
                'com.sixcast.receiver.OutputTest'], check=True, timeout=10)

subprocess.run([str(jdk / 'bin/java'), '-cp', f'{route}:{out}',
                'com.sixcast.receiver.ReadbackTest'], check=True, timeout=10)

subprocess.run([str(jdk / 'bin/java'), '-cp', f'{route}:{out}',
                'com.sixcast.receiver.AmapOutputTest'], check=True, timeout=10)

# Host cluster rendering
host=out/'cluster'
host.mkdir(exist_ok=True)
source=(root/'src/main/java/com/sixcast/receiver/ShanhaiView.java').read_text()
adapter=host/'ShanhaiView.java'
adapter.write_text(source.replace('import android.content.Context;', 'import static com.sixcast.receiver.ClusterRenderTest.*;')
                   .replace('import android.', '// import android.'))
lakeside=host/'LakesideScene.java'
lakeside.write_text((root/'src/main/java/com/sixcast/receiver/LakesideScene.java').read_text()
                    .replace('import android.content.Context;', 'import static com.sixcast.receiver.ClusterRenderTest.*;')
                    .replace('import android.', '// import android.'))
prairie = host/'PrairieScene.java'
prairie.write_text((root/'src/main/java/com/sixcast/receiver/PrairieScene.java').read_text()
                   .replace('import android.graphics.*;', 'import static com.sixcast.receiver.ClusterRenderTest.*;'))
subprocess.run([str(jdk/'bin/javac'),'--release','8','-encoding','UTF-8','-cp',str(out),'-d',str(host),str(prairie),str(lakeside),
                str(adapter),str(root/'tests/cluster/ClusterRenderTest.java')],check=True)
subprocess.run([str(jdk/'bin/java'),'-Djava.awt.headless=true','-cp',f'{host}:{out}',
                'com.sixcast.receiver.ClusterRenderTest',str(host)],cwd=root,check=True,timeout=30)
