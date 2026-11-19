"""Select the project JDK without changing the system default."""
import os
from pathlib import Path
import re
import shutil
import subprocess
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]


def project_environment(environment):
    result = dict(environment)
    pom = ET.parse(ROOT / "backend/pom.xml")
    version = int(pom.findtext("{*}properties/{*}java.version", "25"))
    candidates = []
    if result.get("JAVA_HOME"):
        candidates.append(Path(result["JAVA_HOME"]) / "bin/java")
    current = shutil.which("java", path=result.get("PATH"))
    if current:
        candidates.append(Path(current).resolve())
    for directory, pattern in (
        (Path("/usr/lib/jvm"), "*/bin/java"),
        (Path.home() / ".jdks", "*/bin/java"),
        (Path.home() / ".vscode/extensions", "redhat.java-*/jre/*/bin/java"),
    ):
        candidates.extend(sorted(directory.glob(pattern), reverse=True))
    for executable in dict.fromkeys(candidates):
        if not executable.is_file() or not executable.with_name("javac").is_file():
            continue
        probe = subprocess.run([str(executable), "-version"], capture_output=True, text=True, timeout=10)
        first = (probe.stderr or probe.stdout).splitlines()[0]
        match = re.search(r'(\d+)(?:\.|\s|\")', first)
        if probe.returncode == 0 and match and int(match[1]) == version:
            result["JAVA_HOME"] = str(executable.parent.parent)
            result["PATH"] = str(executable.parent) + os.pathsep + result.get("PATH", "")
            return result
    raise ValueError(f"Install a JDK {version} or set JAVA_HOME to match backend/pom.xml.")
