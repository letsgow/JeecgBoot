#!/usr/bin/env python3
"""Build and run the development textbook CLI without starting the web application."""
import os
from pathlib import Path
import re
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
    if not any(mode in args for mode in ("--query", "--ask", "--chat", "--verify", "--help", "--coverage")):
        defaults["--graph"] = str(BACKEND.parent / "doc/graph.json")
        if "--blocks-dir" not in args and "--markdown-dir" not in args:
            defaults["--blocks-dir"] = str(BACKEND.parent / "doc/blocks")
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
        cached = sorted((Path.home() / ".m2/wrapper/dists").glob("apache-maven-*/**/bin/mvn"))
        mvn = str(cached[-1]) if cached else None
    if not mvn:
        raise RuntimeError("需要项目现有 Maven；请先安装开发工具或配置 PATH")
    result = subprocess.run([mvn, "-o", "-X", "-Dstyle.color=never", "-f", str(BACKEND / "pom.xml"),
                             "-pl", "jeecg-boot-module/jeecg-boot-module-airag", "-am",
                             "test-compile" if testing else "compile", "-DskipTests=true"],
                            env=env, capture_output=True, text=True, check=False)
    if result.returncode:
        errors = [line for line in result.stdout.splitlines() if "[ERROR]" in line]
        for line in errors[-40:]:
            print(line, file=sys.stderr)
        raise RuntimeError("离线 Maven 编译失败，未运行教材 CLI 或测试")
    classpath = compiler_classpath(result.stdout, testing)
    (MODULE / "target/textbook-classpath.txt").write_text(classpath)
    main_class = MAIN
    if testing:
        main_class = "org.jeecg.modules.airag.textbook.TextbookTestRunner"
        args = []
    else:
        args = command(args)
    java = shutil.which("java", path=env.get("PATH"))
    return subprocess.run([java, "-Dorg.slf4j.simpleLogger.defaultLogLevel=warn", *mockito_agent(testing, classpath),
                           "-cp", classpath,
                           main_class, *args], env=env, check=False).returncode


def compiler_classpath(output, testing):
    output = re.sub(r"\x1b\[[0-9;]*m", "", output)
    field = "testPath" if testing else "compilePath"
    matches = re.findall(rf"\b{field}\s*=\s*\[([^\r\n]*)\]", output)
    if not matches:
        raise RuntimeError(f"无法读取 Maven 编译器的 {field}；未运行教材 CLI 或测试")
    paths = matches[-1].split(", ")
    primary = [str(MODULE / "target/test-classes")] if testing else []
    primary.append(str(MODULE / "target/classes"))
    entries = list(dict.fromkeys(primary + paths))
    if not all(Path(entry).exists() for entry in entries):
        raise RuntimeError("Maven 编译器 classpath 含不存在的本地路径，未运行教材 CLI 或测试")
    return os.pathsep.join(entries)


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
