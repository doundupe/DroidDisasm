# Overview of the open library.
import droiddisasm as dd

functions = dd.functions()
print(dd.name(), "-", dd.arch())
print("functions:", len(functions))
print("unnamed  :", sum(f.name.startswith("sub_") for f in functions))
print("strings  :", len(dd.strings()))

print("\nBiggest functions:")
for f in sorted(functions, key=lambda f: f.size, reverse=True)[:10]:
    print("  %08X  %6d bytes  %s" % (f.address, f.size, f.name))

# dd.help() prints everything a script can do.
