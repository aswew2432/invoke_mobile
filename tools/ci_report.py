#!/usr/bin/env python3
"""CI helper: collect JUnit test failures + gradle log tail into one markdown report.

Outputs the report to /tmp/failreport.md and its base64 to /tmp/failreport.b64.
"""
import base64
import glob
import html
import os
import re

lines = []
files = sorted(glob.glob("app/build/test-results/testDebugUnitTest/*.xml"))
lines.append("xml files: %d" % len(files))
for f in files:
    s = open(f, encoding="utf-8", errors="replace").read()
    lines.append("")
    lines.append("### " + os.path.basename(f))
    for m in re.finditer(r'<(?:failure|error)[^>]*?message="([^"]*)"[^>]*>([^<]*)', s):
        lines.append("- MSG: " + html.unescape(m.group(1)).replace("\n", " ")[:300])
        stack = html.unescape(m.group(2))
        at = [ln.strip() for ln in stack.split("\n") if "at com.invoke" in ln]
        if at:
            lines.append("  AT: " + at[0][:200])
    if "<failure" not in s and "<error" not in s:
        lines.append("- (no failure elements)")
tail = "no log"
if os.path.exists("/tmp/gradle_tests.log"):
    tail = open("/tmp/gradle_tests.log", encoding="utf-8", errors="replace").read()[-4000:]
lines.append("")
lines.append("### gradle_tests.log tail")
fence = chr(96) * 3
lines.append(fence)
lines.append(tail)
lines.append(fence)
report = chr(10).join(lines)
print("REPORT-LEN " + str(len(report)))
open("/tmp/failreport.md", "w", encoding="utf-8").write(report)
open("/tmp/failreport.b64", "w").write(base64.b64encode(report.encode("utf-8")).decode("ascii"))
