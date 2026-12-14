# Suggests names for sub_XXXX functions from a string they use.
import re
import asmbench

APPLY = False    # set to True to really rename; Notes lists every renamed function
LIMIT = 100

done = 0
for f in asmbench.functions():
    if not f.name.startswith("sub_") or "str" not in f.traits:
        continue
    words = None
    for line in asmbench.disasm(f.address, min(f.size // 2, 400)):
        if line.address >= f.address + f.size:
            break
        quoted = re.search(r'"([^"]{4,})"', line.comment + " " + line.operands)
        if quoted:
            words = re.findall(r"[A-Za-z][A-Za-z0-9]+", quoted.group(1))[:4]
            if words:
                break
    if not words:
        continue
    new_name = "uses_%s_%X" % ("_".join(words), f.address)
    print("%08X  %s" % (f.address, new_name))
    if APPLY:
        asmbench.rename(f.address, new_name)
    done += 1
    if done >= LIMIT:
        break

print(done, "suggestions", "(applied)" if APPLY else "(nothing changed)")
