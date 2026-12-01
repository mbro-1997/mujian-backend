"""Prepare the existing local test copy. Keep credentials and backups in .local only."""
import gzip
import os
import secrets
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
os.chdir(ROOT)
os.umask(0o077)
work = ROOT / ".local/simulation"
work.mkdir(mode=0o700, parents=True, exist_ok=True)
database = "darkmujian_test"
mysql = ["mysql", "--login-path=mujian-d5-maint", "-N", "-B", database]

def query(sql):
    return subprocess.check_output(mysql, input=sql, text=True).strip()

assert query("SELECT DATABASE()") == database
version = query("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1")
backup = work / ("before-setup-v" + version + ".sql.gz")
if not backup.exists():
    dump = subprocess.check_output(["mysqldump", "--login-path=mujian-d5-maint", "--single-transaction",
        "--set-gtid-purged=OFF", "--no-tablespaces", "--hex-blob", database])
    if b"Dump completed" not in dump:
        raise RuntimeError("测试库备份未完成")
    backup.write_bytes(gzip.compress(dump))
    assert gzip.decompress(backup.read_bytes()) == dump

props = {}
for line in Path(".local/runtime.properties").read_text().splitlines():
    if line and not line.startswith("#") and "=" in line:
        k,v=line.split("=",1)
        props[k]=v
url = props["spring.datasource.url"].replace("/darkmujian?", "/darkmujian_test?")
if "/darkmujian_test?" not in url:
    raise ValueError("无法确认测试 JDBC 地址")
def account(user, privilege):
    key = work / (user + ".key")
    if not key.exists():
        key.write_text(secrets.token_hex(30))
    password = key.read_text().strip()
    for host in ("localhost","127.0.0.1"):
        query(f"CREATE USER IF NOT EXISTS '{user}'@'{host}' IDENTIFIED BY '{password}'; GRANT {privilege} ON `darkmujian\\_test`.* TO '{user}'@'{host}';")
    return password
def properties(path, values):
    path.write_text("".join(k+"="+v+"\n" for k,v in values.items()))

runtime = account("mj_mobile_test","SELECT, INSERT, UPDATE, DELETE")
migration = account("mj_mobile_migrate","ALL PRIVILEGES")
props = {k:v for k,v in props.items() if k.startswith(("mj.cos.","mj.wechat.","mj.verification.crypto.","spring.data.redis.")) or k=="server.address"}
props.update({"spring.datasource.url":url,"spring.datasource.username":"mj_mobile_test","spring.datasource.password":runtime,
    "mj.environment":"mobile-test","mj.fulfillment.enabled":"true","mj.wechat.qr-env-version":"develop",
    "spring.session.data.redis.namespace":"mujian:mobile-test:session"})
properties(work/"runtime.properties",props)
properties(work/"migration.properties",{"spring.datasource.url":url,"spring.datasource.username":"mj_mobile_migrate",
    "spring.datasource.password":migration,"mj.environment":"test"})
subprocess.run(["java","-Dloader.main=com.mujian.backend.common.support.DatabaseMigrationCli","-cp",
    "target/simulation/mujian-backend-0.1.0.jar","org.springframework.boot.loader.launch.PropertiesLauncher",
    str(work/"migration.properties")],check=True)
query(Path("deploy/simulation/schema.sql").read_text())
print("测试库已准备", database, "原版本",version)
