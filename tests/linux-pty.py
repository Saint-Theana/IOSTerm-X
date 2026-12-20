"""Run the demo JAR in an isolated Linux PTY. Only Python 3's standard library is needed."""
import errno
import fcntl
import os
from pathlib import Path
import pty
import re
import select
import signal
import struct
import sys
import tempfile
import termios
import time


def exercise(jar, directory):
    pid, fd = pty.fork()
    if pid == 0:
        os.chdir(directory)
        os.environ["TERM"] = "xterm-256color"
        fcntl.ioctl(1, termios.TIOCSWINSZ, struct.pack("HHHH", 24, 80, 0, 0))
        os.execlp("java", "java", "-Djava.awt.headless=true", "-Dfile.encoding=UTF-8", "-jar", jar)

    data = bytearray()
    height, width = 24, 80
    queries = 0
    status = None
    control = re.compile(rb"\x1b\[[0-?]*[ -/]*[@-~]")

    def pump(seconds, until=None):
        nonlocal queries
        deadline = time.monotonic() + seconds
        start = len(data)
        while time.monotonic() < deadline:
            if not select.select([fd], [], [], 0.02)[0]:
                continue
            try:
                part = os.read(fd, 65536)
            except OSError as ex:
                if ex.errno == errno.EIO:
                    break
                raise
            if not part:
                break
            data.extend(part)
            while data.count(b"\x1b[6n") > queries:
                os.write(fd, ("\033[%d;%dR" % (height, width)).encode())
                queries += 1
            if until and until in control.sub(b"", data[start:]).replace(b" ", b""):
                return
        if until:
            raise AssertionError("Did not see %r. Last bytes %r" % (until, data[-250:]))

    try:
        pump(6, b"IOSTerm-X")
        os.write(fd, b"burst\r")
        for i in range(18):
            height, width = 18 + i % 5, 64 + i % 10
            fcntl.ioctl(fd, termios.TIOCSWINSZ, struct.pack("HHHH", height, width, 0, 0))
            pump(0.045)
        pump(0.25)
        assert b"log-10000" in control.sub(b"", data), data[-250:]
        os.write(fd, b"\x02\x1b[5~")  # browse + Page Up
        pump(0.1)
        os.write(fd, b"\x02\x06")     # resume and freeze
        pump(0.1)
        height, width = 24, 80
        fcntl.ioctl(fd, termios.TIOCSWINSZ, struct.pack("HHHH", height, width, 0, 0))
        pump(0.15)
        os.write(fd, b"\x06")
        pump(0.1)
        os.write(fd, b"mask\r")
        pump(3, b"Hiddeninputready")
        os.write(fd, b"dummyValue502")
        pump(0.1)
        os.write(fd, b"\r")
        pump(3, "已收到".encode())
        os.write(fd, "中文\\test  \r".encode())
        pump(0.1)
        os.write(fd, b"exit\r")
        pump(4)
        for _ in range(100):
            done, result = os.waitpid(pid, os.WNOHANG)
            if done:
                status = result
                break
            time.sleep(0.01)
        assert status == 0, (status, data[-250:])
        assert b"\x1b[?1049l" in data
        assert b"dummyValue502" not in control.sub(b"", data)
        history = (Path(directory) / ".iosterm-demo.history").read_text(encoding="utf-8").splitlines()
        assert history == ["burst", "mask", "中文\\test  ", "exit"], history
        print("PASS: demo JAR, 10000 lines, 19 resizes, browse/freeze, masked line, UTF-8 history, exit")
        print("Cursor position replies:", queries)
    finally:
        if status is None:
            try:
                os.kill(pid, signal.SIGKILL)
                os.waitpid(pid, 0)
            except ProcessLookupError:
                pass
        os.close(fd)


if __name__ == "__main__":
    default_jar = Path(__file__).resolve().parents[1] / "app/build/libs/output-0.1.0.jar"
    with tempfile.TemporaryDirectory() as tmp:
        exercise(str(Path(sys.argv[1] if len(sys.argv) > 1 else default_jar).resolve(strict=True)), tmp)
