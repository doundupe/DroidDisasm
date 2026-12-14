# Lists functions that look like they return true or false, and can bookmark them.
import asmbench

NAME_CONTAINS = ""      # for example "is" or "check"
BOOKMARK = False        # set to True to bookmark every match

count = 0
for f in asmbench.functions():
    if "bool" in f.traits and NAME_CONTAINS.lower() in f.name.lower():
        count += 1
        if count <= 200:
            print("%08X  %s" % (f.address, f.name))
        if BOOKMARK:
            asmbench.bookmark(f.address)

print(count, "functions")
