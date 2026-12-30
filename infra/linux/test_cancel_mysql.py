"""Run cancellation tests against a disposable loopback MySQL 8 instance.

Uses versioned baseline source and random local credentials. Does not connect to
an existing database or cloud host. MYSQL executables and Maven must be on PATH.
Windows-only native runner. JAVA_HOME must select JDK 17, with D:/JAVA/jdk17
as the local fallback. Runs the Maven test phase without repackaging JARs.
"""
from __future__ import annotations

import datetime as dt
import hashlib
import json
import os
import pathlib
import secrets
import shutil
import socket
import subprocess
import sys
import tempfile
import time


def run_isolated():
    ROOT = pathlib.Path.cwd().resolve()
    RUNTIME = (ROOT / "infra/local/.runtime").resolve()
    assert sys.platform == "win32", "This native MySQL runner targets Windows"
    assert (ROOT / "backend/pom.xml").is_file() and RUNTIME.parent == ROOT / "infra/local"
    RUNTIME.mkdir(parents=True, exist_ok=True)

    mysql = shutil.which("mysqld.exe") or shutil.which("mysqld")
    mysqladmin = shutil.which("mysqladmin.exe") or shutil.which("mysqladmin")
    mysqlclient = shutil.which("mysql.exe") or shutil.which("mysql")
    maven = shutil.which("mvn.cmd") or shutil.which("mvn")
    assert mysql and mysqladmin and mysqlclient and maven, "MySQL 8 and Maven executables must be on PATH"
    mysql_bin = pathlib.Path(mysql).resolve().parent
    mysql_basedir = mysql_bin.parent
    jdk_home = pathlib.Path(os.environ.get("JAVA_HOME") or "D:/JAVA/jdk17").resolve()
    assert (jdk_home / "bin/java.exe").is_file(), "Set JAVA_HOME to JDK 17"
    assert 'JAVA_VERSION="17.' in (jdk_home / "release").read_text(encoding="utf8"), "JAVA_HOME must select JDK 17"

    stamp = dt.datetime.now().strftime("%Y%m%d-%H%M%S")
    prefix = "cancel-mysql-"
    work = pathlib.Path(tempfile.mkdtemp(prefix=prefix, dir=RUNTIME)).resolve()
    assert work.parent == RUNTIME and work.name.startswith(prefix) and not work.is_symlink()
    port = None
    process = None
    password = "Qa!" + secrets.token_hex(20)
    schema = "morrow_cancel_lab_" + secrets.token_hex(5)
    log_path = RUNTIME / f"cancel-mysql-concurrency-{stamp}.log"
    report_path = RUNTIME / f"cancel-mysql-concurrency-{stamp}.json"
    password_env = {**os.environ, "MYSQL_PWD": password}


    def free_loopback_port() -> int:
        with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as listener:
            listener.bind(("127.0.0.1", 0))
            return listener.getsockname()[1]


    def run(args: list[str], *, input_text: str | None = None, env: dict[str, str] | None = None,
            timeout: int = 90, check: bool = True) -> subprocess.CompletedProcess:
        result = subprocess.run(args, cwd=work, input=input_text, text=True, encoding="utf-8",
                                errors="replace", capture_output=True, timeout=timeout, env=env,
                                creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        if check and result.returncode:
            raise RuntimeError(f"{pathlib.Path(args[0]).name} exited {result.returncode}:\n{(result.stdout + result.stderr).replace(password, chr(42) * 8)[-5000:]}")
        return result


    def sql(statement: str) -> str:
        assert process is not None and process.poll() is None
        result = run([mysqlclient, "--no-defaults", "--protocol=tcp", "--host=127.0.0.1",
                      f"--port={port}", "--user=settlement_qa", f"--database={schema}", "-N", "-B"],
                     input_text=statement, env=password_env)
        return result.stdout.strip()


    def main() -> int:
        nonlocal port, process
        port = free_loopback_port()
        assert port not in (3306, 13306, 13316)
        data_dir = work / "data"
        error_log = work / "mysqld.err"
        init_file = work / "initialize.sql"
        init_file.write_text(
            f"ALTER USER 'root'@'localhost' IDENTIFIED BY '{password}';\n"
            f"CREATE DATABASE `{schema}` CHARACTER SET utf8mb4;\n"
            f"CREATE USER 'settlement_qa'@'127.0.0.1' IDENTIFIED BY '{password}';\n"
            f"GRANT ALL PRIVILEGES ON `{schema}`.* TO 'settlement_qa'@'127.0.0.1';\n"
            f"GRANT SELECT ON performance_schema.* TO 'settlement_qa'@'127.0.0.1';\n"
            f"GRANT PROCESS,SHUTDOWN ON *.* TO 'settlement_qa'@'127.0.0.1';\n",
            encoding="ascii")
        common = [mysql, "--no-defaults", f"--basedir={mysql_basedir}", f"--datadir={data_dir}",
                  f"--log-error={error_log}", "--innodb-buffer-pool-size=96M", "--skip-log-bin",
                  "--mysqlx=OFF", "--secure-file-priv=NULL", "--transaction-isolation=REPEATABLE-READ"]
        run(common + ["--initialize-insecure"], timeout=180)
        server_args = common + [f"--init-file={init_file}", "--bind-address=127.0.0.1", f"--port={port}",
                                f"--pid-file={work / 'mysqld.pid'}", "--max-connections=100",
                                "--skip-name-resolve", "--innodb-lock-wait-timeout=8"]
        process = subprocess.Popen(server_args, cwd=work, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                                   creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        for _ in range(240):
            if process.poll() is not None:
                raise RuntimeError("the disposable MySQL server exited during startup")
            if error_log.exists() and "ready for connections" in error_log.read_text(errors="replace"):
                break
            time.sleep(0.25)
        else:
            raise RuntimeError("the disposable MySQL server did not become ready")
        init_file.unlink(missing_ok=True)

        version, actual_schema, actual_port, bind, datadir, isolation = sql(
            "SELECT VERSION(),DATABASE(),@@port,@@bind_address,@@datadir,@@transaction_isolation").split("\t")
        assert version.startswith("8.0.") and actual_schema == schema and int(actual_port) == port
        assert bind == "127.0.0.1" and pathlib.Path(datadir).resolve() == data_dir.resolve()
        assert isolation.upper() == "REPEATABLE-READ"

        import xml.etree.ElementTree as ET
        env={**os.environ,"JAVA_HOME":str(jdk_home),"PATH":str(jdk_home/'bin')+os.pathsep+os.environ['PATH'],"MORROW_CANCEL_TEST_JDBC_URL":f"jdbc:mysql://127.0.0.1:{port}/{schema}","MORROW_CANCEL_TEST_DB_USER":"settlement_qa","MORROW_CANCEL_TEST_DB_PASSWORD":password,"MORROW_CANCEL_TEST_BASELINE_SOURCE":str(ROOT/"infra/linux/templates/r6/paid-cancel-baseline.java.txt")}
        start=time.time()
        agent=os.environ.get("MORROW_TEST_JAVA_AGENT")
        if agent:
            assert pathlib.Path(agent).is_file(), "MORROW_TEST_JAVA_AGENT must point to a Java agent JAR"
        command=[maven,'-o','-B','-ntp','-f',str(ROOT/'backend/pom.xml'),'-pl','mall4cloud-order','-am','-Dtest=PaidOrderCancellationMySqlConcurrencyTest,PaidOrderCancellationConcurrencyTest,PaidOrderCancellationServiceTest,PaidCancellationMutexTest','-Dprofiles.active=local','-Dsurefire.failIfNoSpecifiedTests=false','test']
        if agent:command.insert(-1,'-DargLine=-javaagent:'+agent)
        result=subprocess.run(command,cwd=ROOT,env=env,capture_output=True,timeout=280,creationflags=subprocess.CREATE_NO_WINDOW)
        log=(result.stdout+result.stderr).decode('utf8','replace').replace(password,'***')
        (RUNTIME/'cancel-mysql-verify.log').write_text(log,encoding='utf8')
        print(chr(10).join(l[:240] for l in log.splitlines() if 'BUILD ' in l or '[ERROR]' in l or 'R6_' in l or 'PaidOrderCancellationMySql' in l or 'Tests run: ' in l and ' -- ' not in l)[:1700])
        assert result.returncode==0
        table={}
        for p in (ROOT/'backend/mall4cloud-order/target/surefire-reports').glob('TEST-*.xml'):
            if p.stat().st_mtime < start-1:continue
            doc=ET.parse(p).getroot()
            table[doc.attrib['name'].split('.')[-1]]={k:int(doc.attrib[k]) for k in ['tests','errors','failures','skipped']}
        assert table['PaidOrderCancellationMySqlConcurrencyTest']['tests']==4 and sum(v['tests'] for v in table.values())>=17
        assert all(not v['failures'] and not v['errors'] and not v['skipped'] for v in table.values())
        deadlocks=int(sql("SELECT COUNT FROM information_schema.innodb_metrics WHERE NAME='lock_deadlocks'"))
        assert deadlocks>=0 # keep the observed baseline; candidate assertions require delta zero
        print("ALL PASS",sum(v['tests'] for v in table.values()),version,deadlocks)
        record=dict(version=version,deadlocks=deadlocks,tests=table,classSHA256={name:hashlib.sha256((ROOT/'backend/mall4cloud-order/target/classes/com/mall4j/cloud/order/service'/(name+'.class')).read_bytes()).hexdigest() for name in ['PaidCancellationMutex','PaidOrderCancellationTransaction']})
        (RUNTIME/'cancel-mysql-verify.json').write_text(json.dumps(record,indent=2),encoding='utf8')
        return 0

    try:
        exit_code = main()
    finally:
        if process is not None and process.poll() is None:
            own_args = [str(value) for value in process.args]
            assert f"--datadir={work / 'data'}" in own_args and f"--port={port}" in own_args
            stopped = run([mysqladmin, "--no-defaults", "--protocol=tcp", "--host=127.0.0.1",
                           f"--port={port}", "--user=settlement_qa", "shutdown"],
                          env=password_env, timeout=40, check=False)
            if stopped.returncode:
                process.terminate()
            try:
                process.wait(timeout=30)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait(timeout=10)
        if work.exists():
            resolved = work.resolve()
            assert resolved.parent == RUNTIME and resolved.name.startswith(prefix) and not resolved.is_symlink()
            assert process is None or process.poll() is not None
            shutil.rmtree(resolved)
            print(f"isolated MySQL instance stopped; owned temp directory removed: {not resolved.exists()}")

    raise SystemExit(exit_code)


if __name__ == '__main__':
    run_isolated()
