"""Run Maven normally. Retry a dependency transport failure once via the Google mirror of Central."""
from pathlib import Path
import re
import subprocess
import sys
import tempfile

CENTRAL = "https://repo.maven.apache.org/maven2/"
MIRROR = "https://maven-central.storage-download.googleapis.com/maven2/"
TRANSFER = re.compile(r"could not transfer (?:artifact|metadata)|transfer failed for|"
                      r"(?:HTTP Status|status code)[: ]+(?:429|50[0234])", re.IGNORECASE)


def execute(args):
    network = False
    with subprocess.Popen(["mvn", "-B", "-ntp", *args], stdout=subprocess.PIPE,
                          stderr=subprocess.STDOUT, text=True, errors="replace") as proc:
        for line in proc.stdout:
            print(line, end="", flush=True)
            if TRANSFER.search(line) and ("central" in line.lower() or "repo.maven.apache.org" in line):
                network = True
        return proc.wait(), network


def run(args):
    status, network = execute(args)
    if not status or not network:
        return status
    print("Maven Central 下载暂时失败，将通过 Google 公共镜像重试一次。", flush=True)
    with tempfile.TemporaryDirectory(prefix="dreamspace-maven-") as tmp:
        settings = Path(tmp) / "settings.xml"
        settings.write_text(f"""<settings>
  <mirrors>
    <mirror>
      <id>dreamspace-central-mirror</id>
      <url>{MIRROR}</url>
      <mirrorOf>central</mirrorOf>
    </mirror>
  </mirrors>
</settings>
""", encoding="utf-8")
        return execute(["-s", str(settings), "-U", *args])[0]


if __name__ == "__main__":
    sys.exit(run(sys.argv[1:]))
