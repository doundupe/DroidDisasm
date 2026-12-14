# Finds a function by name and changes what it returns.
# The original file is never changed: use Export > Save patched .so afterwards.
import asmbench

NAME = "sub_1000"    # the function to change
APPLY = False        # set to True to really patch

f = asmbench.function(NAME)
if f is None:
    print("No function is called", NAME)
else:
    print("Before:")
    for line in asmbench.disasm(f.address, 4):
        print(" ", line)
    if APPLY:
        asmbench.ret_true(f.address)      # or ret_false, ret_int(a, 999), ret_float(a, 1.5)
        print("After:")
        for line in asmbench.disasm(f.address, 4):
            print(" ", line)
        # asmbench.unpatch(f.address, 16) would undo it.
