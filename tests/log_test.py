#!/usr/bin/env python3
"""Run the production logger against temporary files; never accesses Android devices."""
from pathlib import Path
import importlib.util
import json
import subprocess
import time

root=Path(__file__).resolve().parent.parent
spec=importlib.util.spec_from_file_location('build_tools',root/'scripts/build.py')
build=importlib.util.module_from_spec(spec)
spec.loader.exec_module(build)
jdk=build.java_home()
out=root/'build/tests/log'
out.mkdir(parents=True,exist_ok=True)
generated=build.generate_build_config(out/'gen',json.loads((root/'project.json').read_text()))
sources=sorted((root/'tests/log').rglob('*.java'))+[root/'src/main/java/com/sixcast/receiver/LifeLog.java',generated]
subprocess.run([str(jdk/'bin/javac'),'--release','8','-encoding','UTF-8','-d',str(out),*map(str,sources)],check=True)
started=time.monotonic()
result=subprocess.run([str(jdk/'bin/java'),'-cp',str(out),'com.sixcast.receiver.LifeLogTest'],capture_output=True,text=True,timeout=20)
(out/'result.txt').write_text(result.stdout+result.stderr)
(out/'result.json').write_text(json.dumps({'exit_code':result.returncode,'elapsed_seconds':round(time.monotonic()-started,3),'summary':result.stdout.strip(),'scope':'Production logger with temporary files and minimal host Android API doubles; no device'},indent=2)+'\n')
print(result.stdout+result.stderr)
raise SystemExit(result.returncode)
