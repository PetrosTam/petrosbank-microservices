"""Validate the downloaded, version-pinned agent before mounting it into Java containers."""
from pathlib import Path
import hashlib
import zipfile
import re

path = Path("target/tracing/opentelemetry-javaagent-2.33.1.jar")
if not path.is_file():
    raise SystemExit("Missing version-pinned OpenTelemetry Java agent")
with zipfile.ZipFile(path) as jar:
    if jar.testzip() is not None:
        raise SystemExit("Corrupted Java agent JAR")
    manifest = jar.read("META-INF/MANIFEST.MF").decode("utf-8")
    match = re.search(r"^Premain-Class: ([\w.$]+)\r?$", manifest, re.MULTILINE)
    if not match or not match.group(1).startswith("io.opentelemetry.javaagent."):
        raise SystemExit("Unexpected Java agent premain class")
    if match.group(1).replace(".", "/") + ".class" not in jar.namelist():
        raise SystemExit("Java agent entry point missing")
print("OpenTelemetry Java agent JAR integrity: PASSED")
print("Agent SHA256:", hashlib.sha256(path.read_bytes()).hexdigest())
