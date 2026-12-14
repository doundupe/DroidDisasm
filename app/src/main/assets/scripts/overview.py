# Overview of the open library.
import asmbench

functions = asmbench.functions()
print(asmbench.name(), "-", asmbench.arch())
print("functions:", len(functions))
print("unnamed  :", sum(f.name.startswith("sub_") for f in functions))
print("strings  :", len(asmbench.strings()))

print("\nBiggest functions:")
for f in sorted(functions, key=lambda f: f.size, reverse=True)[:10]:
    print("  %08X  %6d bytes  %s" % (f.address, f.size, f.name))

# asmbench.help() prints everything a script can do.
