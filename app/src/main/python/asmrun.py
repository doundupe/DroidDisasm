"""Runs one user script for the Python screen."""

import ctypes
import io
import linecache
import sys
import threading
import traceback

import droiddisasm as asmbench

SCRIPT = "script.py"

# The thread that is running a script, so that Stop can reach it.
_running = None
_lock = threading.Lock()


class Stopped(BaseException):
    """Raised inside the script when the user presses Stop."""


def _raise_in(thread, exception):
    """Makes a thread raise an exception at its next instruction. None withdraws it."""
    ctypes.pythonapi.PyThreadState_SetAsyncExc(
        ctypes.c_ulong(thread), None if exception is None else ctypes.py_object(exception))


def stop():
    """Called from another thread when the user presses Stop. Costs a running script nothing."""
    with _lock:
        if _running is not None:
            _raise_in(_running, Stopped)


def _arm():
    global _running
    with _lock:
        _running = threading.get_ident()


def _disarm():
    global _running
    with _lock:
        if _running is not None:
            _raise_in(_running, None)
            _running = None


class Writer(io.TextIOBase):
    def __init__(self, host, error):
        self.host = host
        self.error = error
        self.pending = []
        self.size = 0

    def writable(self):
        return True

    def write(self, text):
        self.pending.append(text)
        self.size += len(text)
        if "\n" in text or self.size > 2000:
            self.flush()
        return len(text)

    def flush(self):
        if self.pending:
            text = "".join(self.pending)
            self.pending = []
            self.size = 0
            self.host.print(text, self.error)


def report(error, out):
    """Prints what went wrong, leaving this runner's own frame out."""
    tb = error.__traceback__.tb_next if error.__traceback__ else None
    message = getattr(error, "getMessage", None)
    if message is None:
        traceback.print_exception(type(error), error, tb, file=out)
        return
    # Refused by the app itself: its Java stack means nothing to a script writer.
    frames = [f for f in traceback.extract_tb(tb) if f.filename == SCRIPT]
    if frames:
        out.write("Traceback (most recent call last):\n")
        out.write("".join(traceback.format_list(frames)))
    out.write("%s: %s\n" % (type(error).__name__, message()))


def run(host, code):
    """Returns "ok", "error" or "stopped"."""
    out = Writer(host, False)
    err = Writer(host, True)
    saved = sys.stdin, sys.stdout, sys.stderr
    sys.stdin, sys.stdout, sys.stderr = io.StringIO(), out, err
    asmbench._bind(host)
    # Lets a traceback quote the failing line, although the script is not a file.
    linecache.cache[SCRIPT] = (len(code), None, code.splitlines(True), SCRIPT)
    try:
        compiled = compile(code, SCRIPT, "exec")
        try:
            _arm()
            # Stop may have been pressed while Python was still starting.
            if host.cancelled():
                return "stopped"
            exec(compiled, {"__name__": "__main__", "asmbench": asmbench,
                    "droiddisasm": asmbench})
        finally:
            _disarm()
        return "ok"
    except Stopped:
        return "stopped"
    except SystemExit:
        return "ok"
    except BaseException as e:
        out.flush()
        report(e, err)
        return "error"
    finally:
        _disarm()
        out.flush()
        err.flush()
        sys.stdin, sys.stdout, sys.stderr = saved
        asmbench._bind(None)
