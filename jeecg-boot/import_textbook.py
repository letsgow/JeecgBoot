#!/usr/bin/env python3
"""Build and run the development textbook CLI without starting the web application."""
import os
from pathlib import Path
import shutil
import subprocess
import sys


BACKEND = Path(__file__).resolve().parent
MODULE = BACKEND / "jeecg-boot-module/jeecg-boot-module-airag"
MAIN = "org.jeecg.modules.airag.textbook.TextbookImportCli"


def java_environment():
    env = os.environ.copy()
    if not env.get("JAVA_HOME") and sys.platform == "darwin":
        for version in ("21", "17"):
            result = subprocess.run(["/usr/libexec/java_home", "-v", version],
                                    capture_output=True, text=True, check=False)
            if result.returncode == 0:
                env["JAVA_HOME"] = result.stdout.strip()
                break
        if not env.get("JAVA_HOME"):
            for home in ("/Library/Java/JavaVirtualMachines/temurin-21.jdk/Contents/Home",
                         "/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home"):
                if (Path(home) / "bin/javac").is_file():
                    env["JAVA_HOME"] = home
                    break
    if env.get("JAVA_HOME"):
        env["PATH"] = str(Path(env["JAVA_HOME"]) / "bin") + os.pathsep + env.get("PATH", "")
    if not shutil.which("javac", path=env.get("PATH")):
        raise RuntimeError("需要已安装的 JDK 17+，请设置 JAVA_HOME")
    return env


def command(args):
    defaults = {
        "--config": str(BACKEND / "jeecg-module-system/jeecg-system-start/src/main/resources/application-dev.yml"),
        "--knowledge-id": "2110277173271003137",
    }
    if not any(mode in args for mode in ("--query", "--ask", "--verify", "--help", "--coverage")):
        defaults.update({"--markdown-dir": str(BACKEND.parent / "doc/markdown"),
                         "--graph": str(BACKEND.parent / "doc/graph.json")})
    for key, value in defaults.items():
        if key not in args:
            args = [key, value, *args]
    return args


def main():
    env = java_environment()
    args = sys.argv[1:]
    testing = args == ["--self-test"]
    mvn = shutil.which("mvn", path=env.get("PATH"))
    if not mvn:
        raise RuntimeError("需要项目现有 Maven；请先安装开发工具或配置 PATH")
    # 离线模式只使用已安装依赖，不修改 ~/.m2 或尝试下载插件。
    subprocess.run([mvn, "-o", "-q", "-f", str(BACKEND / "pom.xml"),
                    "-pl", "jeecg-boot-module/jeecg-boot-module-airag", "-am", "test-compile" if testing else "compile",
                    "org.apache.maven.plugins:maven-dependency-plugin:2.10:build-classpath",
                    "-DskipTests=true", "-Dmdep.outputFile=target/textbook-classpath.txt"],
                   env=env, check=True)
    dependency_path = (MODULE / "target/textbook-classpath.txt").read_text().strip()
    classpath = os.pathsep.join([str(MODULE / "target/classes"), dependency_path])
    main_class = MAIN
    if testing:
        classpath = str(MODULE / "target/test-classes") + os.pathsep + classpath
        main_class = "org.jeecg.modules.airag.textbook.TextbookTestRunner"
        args = []
    else:
        args = command(args)
    java = shutil.which("java", path=env.get("PATH"))
    return subprocess.run([java, "-Dorg.slf4j.simpleLogger.defaultLogLevel=warn", *mockito_agent(testing, classpath),
                           "-cp", classpath,
                           main_class, *args], env=env, check=False).returncode


def mockito_agent(testing, classpath):
    """把 byte-buddy agent 显式挂上，避免 JVM 自附加失败让测试整体红掉。

    Mockito 的 inline mock maker 需要动态附加 agent；在受限环境里自附加会间歇失败
    （Could not self-attach to current VM using external process）。依赖已在离线 classpath 里，
    这里直接以 -javaagent 传入，不改动全局 Maven 配置。
    """
    if not testing:
        return []
    for entry in classpath.split(os.pathsep):
        if Path(entry).name.startswith("byte-buddy-agent-") and entry.endswith(".jar"):
            return [f"-javaagent:{entry}"]
    return []


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, RuntimeError, subprocess.CalledProcessError) as error:
        print(f"教材工具未执行或未完成：{error}", file=sys.stderr)
        sys.exit(1)
