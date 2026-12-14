# Which code uses strings that contain some text?
import asmbench

TEXT = "http"
LIMIT = 10   # searching for references takes a moment per string

found = [s for s in asmbench.strings(TEXT) if s.address >= 0]
print(len(found), "strings contain", repr(TEXT))

for s in found[:LIMIT]:
    print("\n%08X  %r" % (s.address, s.text))
    for address in asmbench.xrefs(s.address, 5):
        f = asmbench.function(address)
        print("    used at %08X in %s" % (address, f.name if f else "?"))
