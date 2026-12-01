"""Switch the existing macOS development listener while preserving its original launch settings."""
import ctypes
import fcntl
import hashlib
import json
import os
import shutil
import signal
import struct
import subprocess
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

root = Path(__file__).resolve().parents[2]
os.chdir(root)
os.umask(0o077)
work = root / ".local/simulation"
original = work / "local-launch.json"
http = urllib.request.build_opener(urllib.request.ProxyHandler({}))

def active():
    p = subprocess.run(["lsof","-nP","-tiTCP:18080","-sTCP:LISTEN"], capture_output=True, text=True)
    return int(p.stdout.strip()) if p.stdout.strip() else None

def inspect(pid):
    args = (ctypes.c_int * 3)(1,49,pid)
    buffer = ctypes.create_string_buffer(1024*1024)
    size = ctypes.c_size_t(len(buffer))
    if ctypes.CDLL(None).sysctl(args,3,buffer,ctypes.byref(size),None,0):
        raise RuntimeError("无法读取现有服务启动配置")
    raw = buffer.raw[:size.value]
    argc = struct.unpack("i",raw[:4])[0]
    fields = raw[raw.index(b"\0",4):].lstrip(b"\0").split(b"\0")
    return {"args":[os.fsdecode(f) for f in fields[:argc]],
            "env":dict(os.fsdecode(f).split("=",1) for f in fields[argc:] if b"=" in f)}

def mode(config):
    args = config["args"]
    jar = Path(args[args.index("-jar")+1]).resolve()
    if "--spring.profiles.active=local" in args and jar.is_relative_to(root):
        return "local"
    if "--spring.profiles.active=test" in args and jar.parent==work:
        return "test"
    raise RuntimeError("18080 并非当前工程的本机 local/test 服务")

def probe(path):
    try:
        with http.open("http://127.0.0.1:18080"+path,timeout=3) as response:
            return response.status
    except urllib.error.HTTPError as error: return error.code
    except OSError: return 0

def healthy(target):
    return probe("/api/public/rules?scene=register")==200 and probe("/api/public/simulation/mode")== (200 if target=="test" else 404)

def start(config,target):
    with (work/(target+".log")).open("ab") as log:
        process = subprocess.Popen(config["args"],env=config["env"],cwd=root,stdout=log,stderr=log,
                                   stdin=subprocess.DEVNULL,start_new_session=True)
    for _ in range(100):
        if process.poll() is not None: break
        if active()==process.pid and healthy(target): return
        time.sleep(.3)
    if process.poll() is None:
        process.terminate()
        process.wait(timeout=30)
    raise RuntimeError("服务未通过健康检查，详见 .local/simulation/"+target+".log")

def switch(target):
    pid = active()
    previous = inspect(pid) if pid else None
    current = mode(previous) if previous else None
    if current=="local":
        tmp=original.with_suffix(".tmp")
        tmp.write_text(json.dumps(previous))
        tmp.replace(original)
    if not original.is_file(): raise RuntimeError("首次切换请先启动本工程 local 服务")
    config = json.loads(original.read_text())
    if target=="test":
        source=root/"target/simulation/mujian-backend-0.1.0.jar"
        if not (work/"runtime.properties").is_file(): raise RuntimeError("请先执行 prepare.py")
        dest=work/("test-"+hashlib.sha256(source.read_bytes()).hexdigest()[:16]+".jar")
        if not dest.exists(): shutil.copyfile(source,dest)
        config={"args":[config["args"][0],"-jar",str(dest),"--spring.profiles.active=test"],
                "env":{k:v for k,v in config["env"].items() if k in ("HOME","USER","PATH","LANG","TMPDIR","JAVA_HOME","TZ")}}
    if current==target and config["args"]==previous["args"] and healthy(target): return
    if pid:
        os.kill(pid,signal.SIGTERM)
        for _ in range(100):
            if not active(): break
            time.sleep(.25)
        if active(): raise RuntimeError("原服务仍在监听，未启动第二个服务")
    try: start(config,target)
    except Exception:
        if previous: start(previous,current)
        raise

if __name__=="__main__":
    if sys.argv[1:] == ["pair"]:
        if not healthy("test"): sys.exit("请先切换到 test")
        import runpy
        runpy.run_path(str(root/"deploy/mini-debug/switch.py"))["simulator"]("pair-simulation")
        sys.exit(0)
    if len(sys.argv)!=2 or sys.argv[1] not in ("local","test"): sys.exit("用法：python3 deploy/simulation/switch.py test|local|pair")
    target=sys.argv[1]
    with (root/".local/recovery/shared-cutover.lock").open("a") as lock:
        fcntl.flock(lock,fcntl.LOCK_EX)
        switch(target)
        print(target, "darkmujian_test / 模拟支付、进件和地图" if target=="test" else "darkmujian / 原开发渠道", "18080 PID",active())
