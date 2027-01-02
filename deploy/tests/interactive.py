"""Drive first installation through a real terminal on a disposable CI host."""
from pathlib import Path
import errno
import os
import pty
import sys


def run(command, values):
    access = values["OBJECT_STORAGE_ACCESS_KEY"]
    secret = values["OBJECT_STORAGE_SECRET_KEY"]
    password = values["ADMIN_PASSWORD"]
    redis = values["REDIS_URL"].removeprefix("redis://")
    answers = [
        ("也可填完整 JDBC 地址", values["DATABASE_URL"]),
        ("数据库用户", values["DATABASE_USERNAME"]),
        ("数据库密码", values["DATABASE_PASSWORD"]),
        ("连接串", redis),
        ("Redis 密码", ""),
        ("Endpoint", values["OBJECT_STORAGE_ENDPOINT"]),
        ("桶名", values["OBJECT_STORAGE_BUCKET"]),
        ("Access Key", access),
        ("Secret Key", secret),
        ("区域 Region", ""),
        ("虚拟主机式", ""),
        ("新密码", password),
        ("再输一次", password),
    ]
    pid, fd = pty.fork()
    if pid == 0:
        os.execvp(command[0], command)
    output = bytearray()
    index = offset = 0
    try:
        while True:
            try:
                block = os.read(fd, 4096)
            except OSError as exc:
                if exc.errno == errno.EIO:
                    break
                raise
            if not block:
                break
            output.extend(block)
            if index < len(answers) and output.endswith(b"> "):
                label, answer = answers[index]
                if label.encode() not in output[offset:]:
                    raise RuntimeError(f"Unexpected terminal prompt at field {index + 1}")
                offset = len(output)
                os.write(fd, (answer + "\n").encode())
                index += 1
                if index == len(answers):
                    print("Submitted all three dependencies and initial admin password", flush=True)
    finally:
        os.close(fd)
    _, status = os.waitpid(pid, 0)
    if any(value.encode() in output for value in (redis, values["DATABASE_PASSWORD"], access, secret, password)):
        raise RuntimeError("A hidden input appeared in first-install terminal output")
    if status or index != len(answers) or "梦貘 AI 已就绪".encode() not in output:
        raise RuntimeError(f"Interactive setup failed after {index} fields, status {status}")
    print("PASS interactive install, default settings and hidden credentials")


if __name__ == "__main__":
    if os.getenv("GITHUB_ACTIONS") != "true" or os.getenv("RUNNER_ENVIRONMENT") != "github-hosted":
        sys.exit("Only run on a disposable CI host.")
    data = Path(os.environ["RUNNER_TEMP"], "settings.env").read_text().splitlines()
    run(["sudo", "-n", "./install.sh"], dict(line.split("=", 1) for line in data))
