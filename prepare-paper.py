"""Prepare compile-only dependencies from an existing Paper 1.21.11 installation.

Use JDK 21 and a current Maven 3.9 installation. After Paper has unpacked its
libraries, run these commands from the project root:

    python prepare-paper.py "/path/to/paper-server"
    mvn clean verify

The Paper server and its libraries stay local. No server files are packaged.
"""
import argparse
from pathlib import Path
import shutil
import subprocess

VERSION = "1.21.11"
LIBRARIES = {
    "authlib": ("com/mojang", "7.0.61"),
    "brigadier": ("com/mojang", "1.3.10"),
    "datafixerupper": ("com/mojang", "9.0.19"),
    "configurate-core": ("org/spongepowered", "4.2.0"),
}


def dependencies(root):
    versions = root / "versions" / VERSION
    jars = {"paper-server": versions / f"paper-{VERSION}.jar"}
    for name, (group, release) in LIBRARIES.items():
        base = root / "libraries" / group / name
        library = base / release / f"{name}-{release}.jar"
        if not library.is_file():
            # Some distributions update an individual library. Never silently
            # pick an old copy when multiple releases are installed.
            candidates = [p for p in base.glob(f"*/{name}-*.jar")
                          if p.name == f"{name}-{p.parent.name}.jar"]
            if len(candidates) == 1:
                library = candidates[0]
        jars[name] = library
    return jars


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("server", type=Path, help="Paper server directory containing versions/ and libraries/")
    parser.add_argument("maven", nargs="?", default="mvn", help="Maven executable or path to mvn.cmd")
    parser.add_argument("--offline", action="store_true", help="Use the cached Maven Install Plugin")
    args = parser.parse_args()
    mvn = shutil.which(args.maven)
    if not mvn:
        parser.error("Maven not found. Provide the path to the Maven executable.")
    jars = dependencies(args.server.resolve())
    missing = [str(path) for path in jars.values() if not path.is_file()]
    if missing:
        parser.error("Missing Paper compile dependencies:\n" + "\n".join(missing))
    command = [mvn, "-B", "-ntp"]
    if args.offline:
        command.append("-o")
    for name, jar in jars.items():
        subprocess.run([
            *command, "org.apache.maven.plugins:maven-install-plugin:3.1.2:install-file",
            f"-Dfile={jar}", "-DgroupId=local.paper", f"-DartifactId={name}",
            f"-Dversion={VERSION}", "-Dpackaging=jar", "-DgeneratePom=true",
        ], check=True)


if __name__ == "__main__":
    main()
