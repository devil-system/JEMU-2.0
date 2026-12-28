"""Apply/check the JEMU Java style; third-party source trees are excluded."""
import argparse
import base64
import json
import os
from pathlib import Path
import subprocess
import tempfile
import textwrap

ROOT = Path(__file__).resolve().parents[1]


def header(purpose):
    lines = ["/**", " * Title:        JEMU 2.0",
             " * Description:  The Enhanced Java Emulation Platform"]
    wrapped = textwrap.wrap(purpose, width=80, break_long_words=False,
                            break_on_hyphens=False)
    lines += [" * Purpose:      " + wrapped[0]]
    lines += [" *               " + line for line in wrapped[1:]]
    lines += [" * Copyright:    Copyright (c) 2026", " * Company:      Devil-System",
              " * @author       Markus Hohmann / Richard Wilson",
              " * @version      2.0", " */", ""]
    return "\n".join(lines)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--formatter", required=True, type=Path,
                        help="Path to google-java-format-1.7-all-deps.jar")
    parser.add_argument("--jdk", type=Path, help="JDK directory; otherwise use javac/java on PATH")
    parser.add_argument("--check", action="store_true", help="Verify only; do not write sources")
    args = parser.parse_args()
    formatter = args.formatter.resolve()
    descriptions = json.loads((ROOT / "tools/java_file_descriptions.json").read_text(encoding="utf-8"))
    files = sorted((ROOT / "src/jemu").rglob("*.java"))
    files += sorted((ROOT / "tools").glob("*.java"))
    expected = {p.relative_to(ROOT).as_posix() for p in files}
    if expected != set(descriptions):
        raise SystemExit("Update tools/java_file_descriptions.json for added/removed project sources")
    if not formatter.is_file():
        raise SystemExit("Formatter JAR not found: " + str(formatter))
    suffix = ".exe" if os.name == "nt" else ""
    def executable(name):
        return str(args.jdk / "bin" / (name + suffix)) if args.jdk else name
    with tempfile.TemporaryDirectory(prefix="jemu-style-") as temporary:
        work = Path(temporary)
        manifest = work / "sources.tsv"
        manifest.write_text("\n".join(str(p) + "\t" + base64.b64encode(
            header(descriptions[p.relative_to(ROOT).as_posix()]).encode("utf-8")).decode("ascii")
            for p in files), encoding="utf-8")
        subprocess.run([executable("javac"), "-encoding", "UTF-8", "-cp", str(formatter),
                        "-d", str(work), str(ROOT / "tools/JavaSourceFormatter.java")], check=True)
        command = [executable("java"), "-Xmx2g", "-cp", str(work) + os.pathsep + str(formatter),
                   "JavaSourceFormatter", str(manifest)]
        if args.check:
            command.append("--check")
        subprocess.run(command, check=True)


if __name__ == "__main__":
    main()
