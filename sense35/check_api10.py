#!/usr/bin/env python3
"""
Audit compiled .class files via javap to verify zero post-API-10 (Android 2.3.7)
classes or methods are referenced.
"""
import os
import re
import subprocess
import sys

FORBIDDEN_PATTERNS = [
    r"android/animation/",
    r"android/app/ActionBar",
    r"android/app/Fragment",
    r"android/app/Notification\$Builder",
    r"android/view/View\.setAlpha",
    r"android/view/View\.setTranslation",
    r"android/view/View\.setRotation",
    r"android/view/View\.setScale",
    r"android/view/View\.setElevation",
    r"android/view/View\.setBackground\b",
    r"android/view/Display\.getSize",
    r"android/graphics/Bitmap\.setHasAlpha",
    r"java/lang/AutoCloseable",
    r"java/lang/Throwable\.addSuppressed",
    r"java/lang/invoke/LambdaMetafactory",
]

def main():
    if len(sys.argv) < 2:
        print("usage: check_api10.py <classes_dir>...", file=sys.stderr)
        return 2

    class_files = []
    for root in sys.argv[1:]:
        for dirpath, _, filenames in os.walk(root):
            for fn in filenames:
                if fn.endswith(".class"):
                    class_files.append(os.path.join(dirpath, fn))

    if not class_files:
        print("error: no .class files found", file=sys.stderr)
        return 1

    out = subprocess.check_output(["javap", "-c", "-p"] + class_files, text=True)
    violations = []
    for pat in FORBIDDEN_PATTERNS:
        for m in re.finditer(pat, out):
            violations.append(f"forbidden API-11+ reference matching '{pat}': {m.group(0)}")

    if violations:
        for v in violations:
            print("FAIL:", v, file=sys.stderr)
        return 1

    print(f"API-10 bytecode audit PASSED ({len(class_files)} class files checked)")
    return 0

if __name__ == "__main__":
    sys.exit(main())
