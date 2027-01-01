import os, sys, pty, select, struct, fcntl, termios, signal
cols, rows = int(sys.argv[1]), int(sys.argv[2])
pid, fd = pty.fork()
if pid == 0:
    os.execv(sys.argv[3], sys.argv[3:])
def size(c, r):
    fcntl.ioctl(fd, termios.TIOCSWINSZ, struct.pack('HHHH', r, c, 0, 0))
size(cols, rows)
pending = b''
try:
    while True:
        ready = select.select([0, fd], [], [])[0]
        if fd in ready:
            data = os.read(fd, 4096)
            if not data: break
            os.write(1, data)
        if 0 in ready:
            chunk = os.read(0, 4096)
            if not chunk: break
            pending += chunk
            while len(pending) >= 5:
                kind, length = struct.unpack('>BI', pending[:5])
                if len(pending) < 5 + length: break
                body, pending = pending[5:5 + length], pending[5 + length:]
                if kind: size(*struct.unpack('>HH', body))
                else:
                    while body: body = body[os.write(fd, body):]
except OSError:
    pass
finally:
    try: os.kill(pid, signal.SIGKILL)
    except OSError: pass
