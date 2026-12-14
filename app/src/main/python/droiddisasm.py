"""Scripting interface to the library open in DroidDisasm.

Addresses are virtual addresses, the same ones the disassembly shows.
Call droiddisasm.help() for the list of functions.
"""

from collections import namedtuple

Function = namedtuple("Function", "address size name traits is_plt")
String = namedtuple("String", "address offset text")


class Line(namedtuple("Line", "address size mnemonic operands comment note")):
    """One instruction. comment is found by the analysis, note is the one you wrote."""

    def __str__(self):
        text = "%08X  %-8s %s" % (self.address, self.mnemonic, self.operands)
        if self.comment:
            text += "  ; " + self.comment
        if self.note:
            text += "  // " + self.note
        return text


_host = None


def _bind(host):
    global _host
    _host = host


def _function(row):
    if row is None:
        return None
    address, size, name, traits, plt = str(row).split("\t")
    return Function(int(address), int(size), name, tuple(traits.split()), plt == "1")


# Reading

def name():
    """File name of the open library."""
    return str(_host.libraryName())


def arch():
    """"arm64" or "arm"."""
    return str(_host.architecture())


def functions():
    """Every function, in address order."""
    return [_function(row) for row in _host.functions()]


def function(where):
    """The function covering an address, or the one with a name. None if there is none."""
    if isinstance(where, str):
        return _function(_host.functionNamed(where))
    return _function(_host.functionAt(where))


def strings(containing=""):
    """Strings in the file, optionally only those containing some text (any case)."""
    result = []
    for row in _host.strings(containing):
        address, offset, text = str(row).split("\t", 2)
        result.append(String(int(address), int(offset), text))
    return result


def disasm(address, count=1):
    """Instructions starting at an address."""
    result = []
    for row in _host.disassemble(address, count):
        a, size, mnemonic, operands, comment, note = str(row).split("\t")
        result.append(Line(int(a), int(size), mnemonic, operands, comment, note))
    return result


def pseudocode(address):
    """Pseudocode of the function covering an address (ARM64 only)."""
    return str(_host.pseudocode(address))


def xrefs(address, limit=300):
    """Addresses of the instructions that refer to an address."""
    return list(_host.xrefs(address, limit))


def find_bytes(pattern, limit=1000):
    """Addresses matching a byte pattern such as "1F 20 ?? D5"."""
    return list(_host.findBytes(pattern, limit))


def read(address, size):
    """Bytes at an address, as a bytes object."""
    return bytes(b & 0xFF for b in _host.read(address, size))


def offset(address):
    """File offset of an address, or -1."""
    return _host.offsetOf(address)


# Changing. Nothing touches the original file: save a patched copy with Export.

def rename(address, new_name):
    """Renames the function starting at an address. "" restores the original name."""
    _host.rename(address, new_name)


def comment(address, text):
    """Sets the comment at an address. "" removes it."""
    _host.comment(address, text)


def bookmark(address, on=True):
    _host.bookmark(address, on)


def patch(address, data):
    """Writes bytes: patch(a, "1F 20 03 D5") or patch(a, b"\\x1f\\x20\\x03\\xd5")."""
    if not isinstance(data, str):
        data = bytes(data).hex()
    _host.patch(address, "BYTES", data)


def nop(address):
    _host.patch(address, "NOP", None)


def invert_branch(address):
    _host.patch(address, "INVERT", None)


def always_branch(address):
    _host.patch(address, "ALWAYS", None)


def ret(address):
    """Makes the function covering an address return immediately."""
    _host.patch(address, "RETURN", None)


def ret_true(address):
    _host.patch(address, "RETURN_TRUE", None)


def ret_false(address):
    _host.patch(address, "RETURN_FALSE", None)


def ret_int(address, value):
    _host.patch(address, "RETURN_INT", str(int(value)))


def ret_float(address, value):
    _host.patch(address, "RETURN_FLOAT", str(float(value)))


def unpatch(address, size=4):
    """Undoes patches touching the range. Returns how many were undone."""
    return _host.unpatch(address, size)


def help():
    """Prints this list."""
    import inspect
    import sys
    module = sys.modules[__name__]
    for key, value in list(vars(module).items()):
        if key.startswith("_") or not inspect.isfunction(value) or key == "help":
            continue
        doc = (inspect.getdoc(value) or "").split("\n")[0]
        print("%s.%s%s" % (__name__, key, inspect.signature(value)))
        if doc:
            print("    " + doc)
